package com.example

import com.example.data.local.AppSettingsEntity
import com.example.data.local.DownloadRecordDao
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.SettingsDao
import com.example.data.remote.AuthenticateRequestDto
import com.example.data.remote.EmbyApiClient
import com.example.data.remote.EmbyApiService
import com.example.data.remote.EmbyResult
import com.example.data.repository.EmbyRepository
import com.example.domain.model.EpisodeItem
import com.example.domain.model.MediaFormatters
import com.example.domain.model.MediaSortOption
import com.example.domain.model.MovieItem
import com.example.domain.model.SelectionCheckState
import com.example.domain.model.SeriesItem
import com.example.domain.selection.BatchSelectionState
import com.example.domain.selection.LibraryFilterSort
import com.example.security.SecretCipher
import com.example.security.UrlValidator
import com.squareup.moshi.Moshi
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

class EmbyCoreAndSelectionTest {

    private class JvmAesGcmCipher : SecretCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val rng = SecureRandom()

        override fun encrypt(plaintext: String): String {
            if (plaintext.isEmpty()) return ""
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(iv + encrypted)
        }

        override fun decrypt(ciphertextBase64: String): String? {
            if (ciphertextBase64.isBlank()) return null
            return runCatching {
                val combined = Base64.getDecoder().decode(ciphertextBase64)
                val iv = combined.copyOfRange(0, 12)
                val data = combined.copyOfRange(12, combined.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(data), Charsets.UTF_8)
            }.getOrNull()
        }
    }

    private class InMemorySettingsDao : SettingsDao {
        private val flow = MutableStateFlow<AppSettingsEntity?>(null)
        override fun observeSettings(): Flow<AppSettingsEntity?> = flow
        override suspend fun getSettingsOnce(): AppSettingsEntity? = flow.value
        override suspend fun upsertSettings(settings: AppSettingsEntity) {
            flow.value = settings
        }
        override suspend fun clearEncryptedPassword(updatedAt: Long) {
            flow.value = flow.value?.copy(encryptedPassword = "", updatedAt = updatedAt)
        }
    }

    private class InMemoryDownloadRecordDao : DownloadRecordDao {
        private val flow = MutableStateFlow<List<DownloadRecordEntity>>(emptyList())
        override fun observeAllRecords(): Flow<List<DownloadRecordEntity>> = flow
        override suspend fun getAllRecordsOnce(): List<DownloadRecordEntity> = flow.value
        override suspend fun getRecordById(itemId: String): DownloadRecordEntity? =
            flow.value.firstOrNull { it.embyItemId == itemId }
        override suspend fun upsertRecord(record: DownloadRecordEntity) {
            upsertRecords(listOf(record))
        }
        override suspend fun upsertRecords(records: List<DownloadRecordEntity>) {
            val map = flow.value.associateBy { it.embyItemId }.toMutableMap()
            records.forEach { map[it.embyItemId] = it }
            flow.value = map.values.sortedByDescending { it.createdAt }
        }
        override suspend fun updateProgress(
            itemId: String,
            downloadedBytes: Long,
            totalBytes: Long,
            status: String,
            relativePath: String
        ) {
            val existing = getRecordById(itemId) ?: return
            upsertRecord(
                existing.copy(
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    status = status,
                    relativePath = relativePath,
                    errorMessage = null
                )
            )
        }
        override suspend fun updateState(
            itemId: String,
            status: String,
            downloadedBytes: Long,
            totalBytes: Long,
            relativePath: String,
            destinationUri: String,
            errorMessage: String?,
            verifiedIntegrity: Boolean,
            completedAt: Long?
        ) {
            val existing = getRecordById(itemId) ?: return
            upsertRecord(
                existing.copy(
                    status = status,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    relativePath = relativePath,
                    destinationUri = destinationUri,
                    errorMessage = errorMessage,
                    verifiedIntegrity = verifiedIntegrity,
                    completedAt = completedAt
                )
            )
        }
        override suspend fun deleteByItemId(itemId: String) {
            flow.value = flow.value.filterNot { it.embyItemId == itemId }
        }
        override suspend fun clearAll() {
            flow.value = emptyList()
        }
    }

    private fun createMockClient(handler: (okhttp3.Request) -> Pair<Int, String>): EmbyApiClient {
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val (code, json) = handler(req)
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "ERR")
                .body(json.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val okHttp = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val retrofit = Retrofit.Builder()
            .baseUrl("http://localhost/")
            .client(okHttp)
            .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build()))
            .build()
        return EmbyApiClient(retrofit.create(EmbyApiService::class.java))
    }

    @Test
    fun urlValidator_acceptsDefaultAndRejectsUnsafeSchemes() {
        assertEquals("http://30.30.30.30:8096", UrlValidator.normalizeOrNull("http://30.30.30.30:8096/"))
        assertEquals("https://media.example.com", UrlValidator.normalizeOrNull(" https://media.example.com/ "))
        assertNull(UrlValidator.normalizeOrNull("javascript:alert(1)"))
        assertNull(UrlValidator.normalizeOrNull("file:///etc/passwd"))
        assertNull(UrlValidator.normalizeOrNull("http://user:secret@30.30.30.30:8096"))
    }

    @Test
    fun loginEncryptsPassword_redactsSecrets_andRecoversFrom401Expiry() = runTest {
        var authCalls = 0
        var moviesCalls = 0
        val secretPassword = "SuperSecretPassword!99"
        val firstToken = "TOKEN_FIRST_EXPIRED_123"
        val refreshedToken = "TOKEN_REFRESHED_456"

        val apiClient = createMockClient { req ->
            val path = req.url.encodedPath
            when {
                path.endsWith("/emby/System/Info/Public") -> {
                    200 to """{"ServerName":"Estiraha Server","Version":"4.8.10.0","Id":"srv-1"}"""
                }
                path.endsWith("/emby/Users/AuthenticateByName") -> {
                    authCalls++
                    val token = if (authCalls == 1) firstToken else refreshedToken
                    200 to """{"AccessToken":"$token","ServerId":"srv-1","User":{"Id":"u-42","Name":"أحمد"}}"""
                }
                path.endsWith("/emby/Users/u-42/Items") -> {
                    moviesCalls++
                    // Ensure internal server Path is never requested
                    assertFalse(req.url.queryParameter("Fields").orEmpty().contains("Path"))
                    val sentToken = req.header("X-Emby-Token")
                    if (sentToken == firstToken) {
                        401 to """{"Message":"Token expired"}"""
                    } else {
                        assertEquals(refreshedToken, sentToken)
                        200 to """
                            {
                              "TotalRecordCount": 1,
                              "Items": [
                                {
                                  "Id": "m-1",
                                  "Name": "رحلة الصحراء",
                                  "Type": "Movie",
                                  "ProductionYear": 2024,
                                  "DateCreated": "2026-05-01T10:00:00Z",
                                  "ImageTags": {"Primary": "tag123"},
                                  "MediaSources": [
                                    {
                                      "Id": "ms-1",
                                      "Size": 2147483648,
                                      "Container": "mkv",
                                      "MediaStreams": [
                                        {"Type": "Video", "Codec": "hevc", "Width": 1920, "Height": 1080}
                                      ]
                                    }
                                  ]
                                }
                              ]
                            }
                        """.trimIndent()
                    }
                }
                else -> 404 to "{}"
            }
        }

        val settingsDao = InMemorySettingsDao()
        val queueDao = InMemoryDownloadRecordDao()
        val repo = EmbyRepository(settingsDao, queueDao, apiClient, JvmAesGcmCipher())

        // Default URL check
        val defaults = repo.loadOrCreateSettings()
        assertEquals("http://30.30.30.30:8096", defaults.serverUrl)

        // Login and verify password is encrypted in DB (never plaintext)
        val loginRes = repo.login("http://30.30.30.30:8096", "ahmed", secretPassword, rememberPassword = true)
        assertTrue(loginRes is EmbyResult.Success)
        val session = (loginRes as EmbyResult.Success).data
        assertFalse(session.toString().contains(firstToken))
        assertFalse(AuthenticateRequestDto("ahmed", secretPassword).toString().contains(secretPassword))

        val savedEntity = settingsDao.getSettingsOnce()!!
        assertTrue(savedEntity.encryptedPassword.isNotBlank())
        assertNotEquals(secretPassword, savedEntity.encryptedPassword)
        assertFalse(savedEntity.encryptedPassword.contains(secretPassword))

        // Fetch movies: first call hits 401 -> silent re-auth -> second call succeeds!
        val moviesRes = repo.fetchMovies()
        assertTrue(moviesRes is EmbyResult.Success)
        assertEquals(2, authCalls)
        assertEquals(2, moviesCalls)

        val movies = (moviesRes as EmbyResult.Success).data
        assertEquals(1, movies.size)
        assertEquals("رحلة الصحراء", movies[0].name)
        assertEquals("1080p • HEVC", movies[0].qualityLabel)
        // Token must never be placed in poster URL query string
        assertFalse(movies[0].posterUrl.orEmpty().contains(refreshedToken))
        assertFalse(movies[0].posterUrl.orEmpty().contains("api_key"))
    }

    @Test
    fun invalidLoginErrorNeverLeaksCredentials() = runTest {
        val secretPw = "MyPrivatePass#77"
        val apiClient = createMockClient { req ->
            if (req.url.encodedPath.endsWith("/Public")) {
                200 to """{"ServerName":"Estiraha","Version":"4.8","Id":"srv"}"""
            } else {
                401 to """{"Error":"Invalid credentials for $secretPw"}"""
            }
        }
        val result = apiClient.login("http://30.30.30.30:8096", "user1", secretPw, "dev-1")
        assertTrue(result is EmbyResult.Error)
        val error = result as EmbyResult.Error
        assertTrue(error.isAuthFailure)
        assertFalse(error.message.contains(secretPw))
    }

    @Test
    fun batchSelectionEngine_handlesMoviesSeasonsMultipleSeriesAndDeduplication() = runTest {
        val m1 = MovieItem("m1", "ألف ليلة", 2022, "2026-01-01", 1_000_000_000L, "1080p • MKV", "mkv", null, null)
        val m2 = MovieItem("m2", "بداية جديدة", 2024, "2026-06-01", 2_000_000_000L, "4K UHD • HEVC", "mkv", null, null)

        val s1e1 = EpisodeItem("e1", "ser1", "مسلسل 1", "sea1", "الموسم 1", "الحلقة الأولى", 1, 1, null, 500_000_000L, "1080p", "mp4", null)
        val s1e2 = EpisodeItem("e2", "ser1", "مسلسل 1", "sea1", "الموسم 1", "الحلقة الثانية", 1, 2, null, 600_000_000L, "1080p", "mp4", null)
        val s1e3 = EpisodeItem("e3", "ser1", "مسلسل 1", "sea2", "الموسم 2", "الحلقة الأولى", 2, 1, null, 700_000_000L, "1080p", "mp4", null)
        val s2e1 = EpisodeItem("e4", "ser2", "مسلسل 2", "sea3", "الموسم 1", "البداية", 1, 1, null, 800_000_000L, "720p", "mkv", null)

        var state = BatchSelectionState()

        // Select single episode -> season 1 & series 1 must be INDETERMINATE
        state = state.toggleEpisode(s1e1)
        assertEquals(
            SelectionCheckState.INDETERMINATE,
            state.seasonCheckState("sea1", listOf(s1e1, s1e2), 2)
        )
        assertEquals(
            SelectionCheckState.INDETERMINATE,
            state.seriesCheckState("ser1", listOf(s1e1, s1e2, s1e3), 3)
        )

        // Select whole season 1 -> season 1 CHECKED, series 1 still INDETERMINATE
        state = state.selectEpisodes(listOf(s1e1, s1e2))
        assertEquals(
            SelectionCheckState.CHECKED,
            state.seasonCheckState("sea1", listOf(s1e1, s1e2), 2)
        )
        assertEquals(
            SelectionCheckState.INDETERMINATE,
            state.seriesCheckState("ser1", listOf(s1e1, s1e2, s1e3), 3)
        )

        // Select whole series 1 AND series 2 (multiple series) + all movies
        state = state.selectEpisodes(listOf(s1e1, s1e2, s1e3))
            .selectEpisodes(listOf(s2e1))
            .selectMovies(listOf(m1, m2))

        assertEquals(SelectionCheckState.CHECKED, state.seriesCheckState("ser1", listOf(s1e1, s1e2, s1e3), 3))
        assertEquals(SelectionCheckState.CHECKED, state.seriesCheckState("ser2", listOf(s2e1), 1))
        assertEquals(2, state.selectedMovieCount)
        assertEquals(4, state.selectedEpisodeCount)
        assertEquals(6, state.totalSelectedCount)
        assertEquals(5_600_000_000L, state.totalEstimatedBytes)

        // Build deduplicated aggregated copy queue
        val queue = state.buildAggregatedCopyQueue()
        assertEquals(6, queue.size)
        assertEquals(listOf("m1", "m2", "e1", "e2", "e3", "e4"), queue.map { it.embyItemId })

        // Deselect season 1 -> remaining episodes are e3 and e4
        state = state.deselectSeason("sea1")
        assertEquals(2, state.selectedEpisodeCount)
        assertEquals(SelectionCheckState.UNCHECKED, state.seasonCheckState("sea1", listOf(s1e1, s1e2), 2))

        // Search and sort verification
        val sortedByDateDesc = LibraryFilterSort.filterAndSortMovies(listOf(m1, m2), "", MediaSortOption.DATE_DESC)
        assertEquals(listOf("m2", "m1"), sortedByDateDesc.map { it.id })
        val searched = LibraryFilterSort.filterAndSortMovies(listOf(m1, m2), "بداية", MediaSortOption.NAME_ASC)
        assertEquals(listOf("m2"), searched.map { it.id })

        val seriesList = listOf(
            SeriesItem("ser1", "بيت", 2020, "2025-01-01", 2, 3, null, null),
            SeriesItem("ser2", "أمل", 2023, "2026-02-01", 1, 1, null, null)
        )
        assertEquals(
            listOf("ser2", "ser1"),
            LibraryFilterSort.filterAndSortSeries(seriesList, "", MediaSortOption.NAME_ASC).map { it.id }
        )

        // Formatter check
        assertEquals("S01E02", MediaFormatters.formatEpisodeCode(1, 2))
        assertEquals("2.00 GB", MediaFormatters.formatFileSize(2L * 1024 * 1024 * 1024))

        // Queue DAO persistence check
        val queueDao = InMemoryDownloadRecordDao()
        val settingsDao = InMemorySettingsDao()
        val apiClient = createMockClient { 200 to "{}" }
        val repo = EmbyRepository(settingsDao, queueDao, apiClient, JvmAesGcmCipher())
        repo.savePreparedCopyQueue(queue)
        assertEquals(6, repo.observeCopyQueue().first().size)
        repo.removeCopyQueueItem("m1")
        assertEquals(5, repo.observeCopyQueue().first().size)
    }
}
