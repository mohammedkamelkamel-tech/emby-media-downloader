package com.example.data.remote

import com.example.domain.model.EmbySession
import com.example.domain.model.EpisodeItem
import com.example.domain.model.MediaFormatters
import com.example.domain.model.MovieItem
import com.example.domain.model.SeasonItem
import com.example.domain.model.SeriesItem
import com.example.domain.model.ServerPublicInfo
import com.example.security.UrlValidator
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import retrofit2.Response

sealed interface EmbyResult<out T> {
    data class Success<T>(val data: T) : EmbyResult<T>
    data class Error(
        val message: String,
        val isSessionExpired: Boolean = false,
        val isAuthFailure: Boolean = false
    ) : EmbyResult<Nothing>
}

/**
 * Official Emby REST API client using user-scoped endpoints only.
 * Never logs credentials/tokens, never exposes sensitive details in error messages,
 * and handles HTTP 401 session expiration via automatic single-attempt re-authentication.
 */
class EmbyApiClient(
    private val apiService: EmbyApiService
) {

    fun buildClientAuthorizationHeader(deviceId: String, token: String? = null): String {
        val safeDeviceId = deviceId.replace("\"", "").ifBlank { "estiraha-android" }
        val base = "MediaBrowser Client=\"EstirahaLibraryCopier\", Device=\"Android\", DeviceId=\"$safeDeviceId\", Version=\"1.0.0\""
        return if (!token.isNullOrBlank()) "$base, Token=\"$token\"" else base
    }

    suspend fun testConnection(rawServerUrl: String): EmbyResult<ServerPublicInfo> {
        val baseUrl = UrlValidator.normalizeOrNull(rawServerUrl)
            ?: return EmbyResult.Error("عنوان الخادم غير صالح. يجب أن يبدأ بـ http:// أو https://")

        return safeApiCall {
            val response = apiService.getPublicSystemInfo("$baseUrl/emby/System/Info/Public")
            if (response.isSuccessful) {
                val body = response.body()
                if (body != null) {
                    EmbyResult.Success(
                        ServerPublicInfo(
                            serverName = body.serverName?.ifBlank { "خادم Emby" } ?: "خادم Emby",
                            version = body.version?.ifBlank { "غير محدد" } ?: "غير محدد",
                            serverId = body.id.orEmpty()
                        )
                    )
                } else {
                    EmbyResult.Error("استجابة غير مكتملة من خادم Emby.")
                }
            } else {
                mapHttpError(response.code())
            }
        }
    }

    suspend fun login(
        rawServerUrl: String,
        username: String,
        password: String,
        deviceId: String
    ): EmbyResult<EmbySession> {
        val baseUrl = UrlValidator.normalizeOrNull(rawServerUrl)
            ?: return EmbyResult.Error("عنوان الخادم غير صالح. يجب أن يبدأ بـ http:// أو https://")
        val cleanUser = username.trim()
        if (cleanUser.isEmpty()) {
            return EmbyResult.Error("يرجى إدخال اسم المستخدم.")
        }

        val serverInfo = (testConnection(baseUrl) as? EmbyResult.Success)?.data
        val authHeader = buildClientAuthorizationHeader(deviceId)

        return safeApiCall {
            val response = apiService.authenticateByName(
                url = "$baseUrl/emby/Users/AuthenticateByName",
                embyAuthorization = authHeader,
                request = AuthenticateRequestDto(username = cleanUser, pw = password)
            )
            when {
                response.isSuccessful -> {
                    val body = response.body()
                    val token = body?.accessToken
                    val userId = body?.user?.id
                    val userName = body?.user?.name ?: cleanUser
                    if (token.isNullOrBlank() || userId.isNullOrBlank()) {
                        EmbyResult.Error("تعذر إكمال المصادقة مع خادم Emby.")
                    } else {
                        EmbyResult.Success(
                            EmbySession(
                                serverUrl = baseUrl,
                                serverId = body.serverId ?: serverInfo?.serverId.orEmpty(),
                                serverName = serverInfo?.serverName ?: "خادم Emby",
                                userId = userId,
                                userName = userName,
                                accessToken = token
                            )
                        )
                    }
                }
                response.code() == 401 || response.code() == 400 -> {
                    EmbyResult.Error(
                        message = "تعذر تسجيل الدخول. يرجى التحقق من اسم المستخدم وكلمة المرور.",
                        isAuthFailure = true
                    )
                }
                response.code() == 403 -> {
                    EmbyResult.Error(
                        message = "هذا الحساب غير مصرح له بالدخول إلى خادم Emby.",
                        isAuthFailure = true
                    )
                }
                else -> mapHttpError(response.code())
            }
        }
    }

    suspend fun getMovies(
        session: EmbySession,
        deviceId: String,
        onReauthenticate: suspend () -> EmbySession?
    ): EmbyResult<List<MovieItem>> {
        return executeAuthenticated(session, onReauthenticate) { activeSession ->
            val response = apiService.getUserItems(
                url = "${activeSession.serverUrl}/emby/Users/${activeSession.userId}/Items",
                accessToken = activeSession.accessToken,
                embyAuthorization = buildClientAuthorizationHeader(deviceId, activeSession.accessToken),
                query = mapOf(
                    "IncludeItemTypes" to "Movie",
                    "Recursive" to "true",
                    "Fields" to "PrimaryImageAspectRatio,DateCreated,MediaSources,ProductionYear,Overview,Container",
                    "SortBy" to "SortName",
                    "SortOrder" to "Ascending"
                )
            )
            response to { dto: EmbyItemsResponseDto ->
                dto.items.map { it.toMovieItem(activeSession.serverUrl) }
            }
        }
    }

    suspend fun getSeries(
        session: EmbySession,
        deviceId: String,
        onReauthenticate: suspend () -> EmbySession?
    ): EmbyResult<List<SeriesItem>> {
        return executeAuthenticated(session, onReauthenticate) { activeSession ->
            val response = apiService.getUserItems(
                url = "${activeSession.serverUrl}/emby/Users/${activeSession.userId}/Items",
                accessToken = activeSession.accessToken,
                embyAuthorization = buildClientAuthorizationHeader(deviceId, activeSession.accessToken),
                query = mapOf(
                    "IncludeItemTypes" to "Series",
                    "Recursive" to "true",
                    "Fields" to "PrimaryImageAspectRatio,DateCreated,ProductionYear,Overview,ChildCount,RecursiveItemCount",
                    "SortBy" to "SortName",
                    "SortOrder" to "Ascending"
                )
            )
            response to { dto: EmbyItemsResponseDto ->
                dto.items.map { it.toSeriesItem(activeSession.serverUrl) }
            }
        }
    }

    suspend fun getSeasons(
        session: EmbySession,
        deviceId: String,
        seriesId: String,
        seriesName: String,
        onReauthenticate: suspend () -> EmbySession?
    ): EmbyResult<List<SeasonItem>> {
        return executeAuthenticated(session, onReauthenticate) { activeSession ->
            val response = apiService.getSeasons(
                url = "${activeSession.serverUrl}/emby/Shows/$seriesId/Seasons",
                accessToken = activeSession.accessToken,
                embyAuthorization = buildClientAuthorizationHeader(deviceId, activeSession.accessToken),
                query = mapOf(
                    "UserId" to activeSession.userId,
                    "Fields" to "PrimaryImageAspectRatio,DateCreated,ChildCount,RecursiveItemCount"
                )
            )
            response to { dto: EmbyItemsResponseDto ->
                dto.items.map { it.toSeasonItem(activeSession.serverUrl, seriesId, seriesName) }
            }
        }
    }

    suspend fun getEpisodes(
        session: EmbySession,
        deviceId: String,
        seriesId: String,
        seriesName: String,
        seasonId: String? = null,
        seasonName: String? = null,
        onReauthenticate: suspend () -> EmbySession?
    ): EmbyResult<List<EpisodeItem>> {
        return executeAuthenticated(session, onReauthenticate) { activeSession ->
            val query = buildMap {
                put("UserId", activeSession.userId)
                if (!seasonId.isNullOrBlank()) {
                    put("SeasonId", seasonId)
                }
                put("Fields", "MediaSources,DateCreated,PrimaryImageAspectRatio,Container")
            }
            val response = apiService.getEpisodes(
                url = "${activeSession.serverUrl}/emby/Shows/$seriesId/Episodes",
                accessToken = activeSession.accessToken,
                embyAuthorization = buildClientAuthorizationHeader(deviceId, activeSession.accessToken),
                query = query
            )
            response to { dto: EmbyItemsResponseDto ->
                dto.items.map {
                    it.toEpisodeItem(
                        baseUrl = activeSession.serverUrl,
                        fallbackSeriesId = seriesId,
                        fallbackSeriesName = seriesName,
                        fallbackSeasonId = seasonId,
                        fallbackSeasonName = seasonName
                    )
                }
            }
        }
    }

    private suspend fun <DTO, OUT> executeAuthenticated(
        initialSession: EmbySession,
        onReauthenticate: suspend () -> EmbySession?,
        call: suspend (EmbySession) -> Pair<Response<DTO>, (DTO) -> OUT>
    ): EmbyResult<OUT> {
        return safeApiCall {
            val (firstResponse, mapper) = call(initialSession)
            if (firstResponse.isSuccessful) {
                val body = firstResponse.body()
                    ?: return@safeApiCall EmbyResult.Error("استجابة غير مكتملة من خادم Emby.")
                return@safeApiCall EmbyResult.Success(mapper(body))
            }

            if (firstResponse.code() == 401) {
                val refreshedSession = onReauthenticate()
                    ?: return@safeApiCall EmbyResult.Error(
                        message = "انتهت صلاحية الجلسة. يرجى تسجيل الدخول مرة أخرى.",
                        isSessionExpired = true
                    )
                val (retryResponse, retryMapper) = call(refreshedSession)
                if (retryResponse.isSuccessful) {
                    val retryBody = retryResponse.body()
                        ?: return@safeApiCall EmbyResult.Error("استجابة غير مكتملة من خادم Emby.")
                    return@safeApiCall EmbyResult.Success(retryMapper(retryBody))
                }
                if (retryResponse.code() == 401) {
                    return@safeApiCall EmbyResult.Error(
                        message = "انتهت صلاحية الجلسة وتعذر تجديدها تلقائياً. يرجى إعادة تسجيل الدخول.",
                        isSessionExpired = true
                    )
                }
                return@safeApiCall mapHttpError(retryResponse.code())
            }

            mapHttpError(firstResponse.code())
        }
    }

    private suspend fun <T> safeApiCall(block: suspend () -> EmbyResult<T>): EmbyResult<T> {
        return try {
            block()
        } catch (_: SocketTimeoutException) {
            EmbyResult.Error("انتهت مهلة الاتصال بالخادم. تحقق من الشبكة وعنوان الخادم.")
        } catch (_: UnknownHostException) {
            EmbyResult.Error("تعذر العثور على الخادم. تحقق من العنوان واتصال الشبكة.")
        } catch (_: IOException) {
            EmbyResult.Error("تعذر الوصول إلى خادم Emby. تأكد من تشغيل الخادم والاتصال بنفس الشبكة.")
        } catch (_: Exception) {
            EmbyResult.Error("حدث خطأ غير متوقع أثناء الاتصال بخادم Emby.")
        }
    }

    private fun mapHttpError(code: Int): EmbyResult.Error {
        return when (code) {
            401 -> EmbyResult.Error("انتهت صلاحية الجلسة. يرجى إعادة تسجيل الدخول.", isSessionExpired = true)
            403 -> EmbyResult.Error("ليس لدى هذا الحساب صلاحية الوصول إلى هذا المحتوى.")
            404 -> EmbyResult.Error("تعذر العثور على المسار المطلوب على خادم Emby.")
            in 500..599 -> EmbyResult.Error("واجه خادم Emby خطأً داخلياً (رمز $code).")
            else -> EmbyResult.Error("تعذر إتمام الطلب من خادم Emby (رمز $code).")
        }
    }

    private fun buildPosterUrl(baseUrl: String, itemId: String, imageTags: Map<String, String>?): String? {
        val tag = imageTags?.get("Primary") ?: return null
        // Token is sent via HTTP header in Coil's OkHttpClient, never inside the URL query string.
        return "$baseUrl/emby/Items/$itemId/Images/Primary?maxWidth=420&quality=88&tag=$tag"
    }

    private fun EmbyItemDto.extractSizeAndQuality(): Pair<Long?, String?> {
        val primarySource = mediaSources?.firstOrNull()
        val sizeBytes = primarySource?.size
        val videoStream = primarySource?.mediaStreams?.firstOrNull {
            it.type.equals("Video", ignoreCase = true)
        }
        val quality = MediaFormatters.formatQuality(
            width = videoStream?.width,
            height = videoStream?.height,
            codec = videoStream?.codec,
            container = primarySource?.container ?: container
        )
        return sizeBytes to quality
    }

    private fun EmbyItemDto.toMovieItem(baseUrl: String): MovieItem {
        val (sizeBytes, quality) = extractSizeAndQuality()
        return MovieItem(
            id = id,
            name = name?.ifBlank { "فيلم بدون عنوان" } ?: "فيلم بدون عنوان",
            productionYear = productionYear,
            dateCreatedIso = dateCreated ?: premiereDate,
            fileSizeBytes = sizeBytes,
            qualityLabel = quality,
            container = mediaSources?.firstOrNull()?.container ?: container,
            posterUrl = buildPosterUrl(baseUrl, id, imageTags),
            overview = overview
        )
    }

    private fun EmbyItemDto.toSeriesItem(baseUrl: String): SeriesItem {
        return SeriesItem(
            id = id,
            name = name?.ifBlank { "مسلسل بدون عنوان" } ?: "مسلسل بدون عنوان",
            productionYear = productionYear,
            dateCreatedIso = dateCreated ?: premiereDate,
            seasonCount = childCount,
            episodeCount = recursiveItemCount,
            posterUrl = buildPosterUrl(baseUrl, id, imageTags),
            overview = overview
        )
    }

    private fun EmbyItemDto.toSeasonItem(baseUrl: String, seriesId: String, seriesName: String): SeasonItem {
        return SeasonItem(
            id = id,
            seriesId = seriesId,
            seriesName = seriesName,
            name = name?.ifBlank {
                indexNumber?.let { "الموسم $it" } ?: "موسم"
            } ?: "موسم",
            seasonNumber = indexNumber,
            episodeCount = childCount ?: recursiveItemCount,
            posterUrl = buildPosterUrl(baseUrl, id, imageTags)
        )
    }

    private fun EmbyItemDto.toEpisodeItem(
        baseUrl: String,
        fallbackSeriesId: String,
        fallbackSeriesName: String,
        fallbackSeasonId: String?,
        fallbackSeasonName: String?
    ): EpisodeItem {
        val (sizeBytes, quality) = extractSizeAndQuality()
        return EpisodeItem(
            id = id,
            seriesId = seriesId ?: fallbackSeriesId,
            seriesName = seriesName ?: fallbackSeriesName,
            seasonId = seasonId ?: fallbackSeasonId.orEmpty(),
            seasonName = seasonName ?: fallbackSeasonName ?: parentIndexNumber?.let { "الموسم $it" }.orEmpty(),
            name = name?.ifBlank {
                indexNumber?.let { "الحلقة $it" } ?: "حلقة"
            } ?: "حلقة",
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            dateCreatedIso = dateCreated ?: premiereDate,
            fileSizeBytes = sizeBytes,
            qualityLabel = quality,
            container = mediaSources?.firstOrNull()?.container ?: container,
            posterUrl = buildPosterUrl(baseUrl, id, imageTags)
        )
    }
}
