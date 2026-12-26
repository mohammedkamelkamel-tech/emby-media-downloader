package com.example.data.repository

import com.example.data.local.AppSettingsEntity
import com.example.data.local.DownloadRecordDao
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.SettingsDao
import com.example.data.remote.EmbyApiClient
import com.example.data.remote.EmbyResult
import com.example.domain.download.DownloadPathOrganizer
import com.example.domain.model.CopyQueueItem
import com.example.domain.model.EmbySession
import com.example.domain.model.EpisodeItem
import com.example.domain.model.MovieItem
import com.example.domain.model.SeasonItem
import com.example.domain.model.SeriesItem
import com.example.domain.model.ServerPublicInfo
import com.example.security.SecretCipher
import com.example.security.UrlValidator
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LoadedSettings(
    val serverUrl: String,
    val username: String,
    val decryptedPassword: String,
    val hasSavedEncryptedPassword: Boolean,
    val rememberPassword: Boolean,
    val deviceId: String,
    val lastServerName: String,
    val maxConcurrentDownloads: Int,
    val downloadTreeUri: String,
    val downloadDisplayPath: String,
    val portalUrl: String
)

class EmbyRepository(
    private val settingsDao: SettingsDao,
    private val downloadRecordDao: DownloadRecordDao,
    private val apiClient: EmbyApiClient,
    private val secretCipher: SecretCipher
) {
    private val _activeSession = MutableStateFlow<EmbySession?>(null)
    val activeSession: StateFlow<EmbySession?> = _activeSession.asStateFlow()

    /** Volatile in-memory password for the current active session only (cleared on logout). */
    private var activeSessionPassword: String? = null
    private var activeSessionUsername: String? = null
    private var activeDeviceId: String = UUID.randomUUID().toString()
    private val reauthMutex = Mutex()

    fun getCurrentDeviceId(): String = activeDeviceId

    fun observeCopyQueue(): Flow<List<CopyQueueItem>> {
        return downloadRecordDao.observeAllRecords().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    suspend fun loadOrCreateSettings(): LoadedSettings {
        val existing = settingsDao.getSettingsOnce()
        if (existing == null) {
            val initial = AppSettingsEntity(
                serverUrl = UrlValidator.DEFAULT_SERVER_URL,
                deviceId = activeDeviceId,
                maxConcurrentDownloads = AppSettingsEntity.DEFAULT_CONCURRENCY,
                portalUrl = UrlValidator.DEFAULT_PORTAL_URL
            )
            settingsDao.upsertSettings(initial)
            return LoadedSettings(
                serverUrl = initial.serverUrl,
                username = "",
                decryptedPassword = "",
                hasSavedEncryptedPassword = false,
                rememberPassword = true,
                deviceId = initial.deviceId,
                lastServerName = "",
                maxConcurrentDownloads = initial.maxConcurrentDownloads,
                downloadTreeUri = "",
                downloadDisplayPath = "",
                portalUrl = initial.portalUrl
            )
        }

        activeDeviceId = existing.deviceId.ifBlank { UUID.randomUUID().toString() }
        val decrypted = if (existing.encryptedPassword.isNotBlank()) {
            secretCipher.decrypt(existing.encryptedPassword).orEmpty()
        } else {
            ""
        }
        return LoadedSettings(
            serverUrl = existing.serverUrl.ifBlank { UrlValidator.DEFAULT_SERVER_URL },
            username = existing.username,
            decryptedPassword = decrypted,
            hasSavedEncryptedPassword = existing.encryptedPassword.isNotBlank(),
            rememberPassword = existing.rememberPassword,
            deviceId = activeDeviceId,
            lastServerName = existing.lastServerName,
            maxConcurrentDownloads = existing.maxConcurrentDownloads.coerceIn(1, 6),
            downloadTreeUri = existing.downloadTreeUri,
            downloadDisplayPath = existing.downloadDisplayPath,
            portalUrl = existing.portalUrl.ifBlank { UrlValidator.DEFAULT_PORTAL_URL }
        )
    }

    suspend fun saveServerSettings(
        rawServerUrl: String,
        username: String,
        password: String?,
        rememberPassword: Boolean,
        lastServerName: String? = null
    ): EmbyResult<String> {
        val normalizedUrl = UrlValidator.normalizeOrNull(rawServerUrl)
            ?: return EmbyResult.Error("عنوان الخادم غير صالح. يجب أن يبدأ بـ http:// أو https://")

        val existing = settingsDao.getSettingsOnce()
        val deviceId = existing?.deviceId?.ifBlank { activeDeviceId } ?: activeDeviceId
        activeDeviceId = deviceId

        val encryptedPassword = when {
            !rememberPassword -> ""
            !password.isNullOrEmpty() -> secretCipher.encrypt(password)
            else -> existing?.encryptedPassword.orEmpty()
        }

        settingsDao.upsertSettings(
            AppSettingsEntity(
                id = AppSettingsEntity.SINGLETON_ID,
                serverUrl = normalizedUrl,
                username = username.trim(),
                encryptedPassword = encryptedPassword,
                rememberPassword = rememberPassword,
                deviceId = deviceId,
                lastServerName = lastServerName ?: existing?.lastServerName.orEmpty(),
                maxConcurrentDownloads = existing?.maxConcurrentDownloads ?: AppSettingsEntity.DEFAULT_CONCURRENCY,
                downloadTreeUri = existing?.downloadTreeUri.orEmpty(),
                downloadDisplayPath = existing?.downloadDisplayPath.orEmpty(),
                portalUrl = existing?.portalUrl?.ifBlank { UrlValidator.DEFAULT_PORTAL_URL }
                    ?: UrlValidator.DEFAULT_PORTAL_URL,
                updatedAt = System.currentTimeMillis()
            )
        )
        return EmbyResult.Success(normalizedUrl)
    }

    suspend fun savePortalUrl(rawPortalUrl: String): EmbyResult<String> {
        val normalized = UrlValidator.normalizePortalHomeUrl(rawPortalUrl)
            ?: return EmbyResult.Error("عنوان بوابة الاستراحة غير صالح. يجب أن يبدأ بـ http:// أو https://")
        val current = settingsDao.getSettingsOnce() ?: AppSettingsEntity(deviceId = activeDeviceId)
        settingsDao.upsertSettings(
            current.copy(
                portalUrl = normalized,
                updatedAt = System.currentTimeMillis()
            )
        )
        return EmbyResult.Success(normalized)
    }

    suspend fun saveDownloadPreferences(
        maxConcurrentDownloads: Int? = null,
        downloadTreeUri: String? = null,
        downloadDisplayPath: String? = null
    ) {
        val current = settingsDao.getSettingsOnce() ?: AppSettingsEntity(deviceId = activeDeviceId)
        settingsDao.upsertSettings(
            current.copy(
                maxConcurrentDownloads = (maxConcurrentDownloads ?: current.maxConcurrentDownloads).coerceIn(1, 6),
                downloadTreeUri = downloadTreeUri ?: current.downloadTreeUri,
                downloadDisplayPath = downloadDisplayPath ?: current.downloadDisplayPath,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearSavedCredentials() {
        val existing = settingsDao.getSettingsOnce() ?: return
        settingsDao.upsertSettings(
            existing.copy(
                username = "",
                encryptedPassword = "",
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun testConnection(rawServerUrl: String): EmbyResult<ServerPublicInfo> {
        return apiClient.testConnection(rawServerUrl)
    }

    suspend fun login(
        rawServerUrl: String,
        username: String,
        password: String,
        rememberPassword: Boolean
    ): EmbyResult<EmbySession> {
        val currentSettings = loadOrCreateSettings()
        val deviceId = currentSettings.deviceId

        val effectivePassword = if (password.isEmpty() && currentSettings.hasSavedEncryptedPassword) {
            currentSettings.decryptedPassword
        } else {
            password
        }

        val result = apiClient.login(
            rawServerUrl = rawServerUrl,
            username = username,
            password = effectivePassword,
            deviceId = deviceId
        )

        if (result is EmbyResult.Success) {
            val session = result.data
            _activeSession.value = session
            activeSessionUsername = username.trim()
            activeSessionPassword = effectivePassword
            saveServerSettings(
                rawServerUrl = session.serverUrl,
                username = username.trim(),
                password = if (rememberPassword) effectivePassword else null,
                rememberPassword = rememberPassword,
                lastServerName = session.serverName
            )
        }

        return result
    }

    fun logout() {
        _activeSession.value = null
        activeSessionPassword = null
        activeSessionUsername = null
    }

    suspend fun fetchMovies(): EmbyResult<List<MovieItem>> {
        val session = _activeSession.value
            ?: return EmbyResult.Error("يرجى تسجيل الدخول أولاً.", isSessionExpired = true)
        return apiClient.getMovies(
            session = session,
            deviceId = activeDeviceId,
            onReauthenticate = ::reauthenticateSilently
        )
    }

    suspend fun fetchSeries(): EmbyResult<List<SeriesItem>> {
        val session = _activeSession.value
            ?: return EmbyResult.Error("يرجى تسجيل الدخول أولاً.", isSessionExpired = true)
        return apiClient.getSeries(
            session = session,
            deviceId = activeDeviceId,
            onReauthenticate = ::reauthenticateSilently
        )
    }

    suspend fun fetchSeasons(seriesId: String, seriesName: String): EmbyResult<List<SeasonItem>> {
        val session = _activeSession.value
            ?: return EmbyResult.Error("يرجى تسجيل الدخول أولاً.", isSessionExpired = true)
        return apiClient.getSeasons(
            session = session,
            deviceId = activeDeviceId,
            seriesId = seriesId,
            seriesName = seriesName,
            onReauthenticate = ::reauthenticateSilently
        )
    }

    suspend fun fetchEpisodes(
        seriesId: String,
        seriesName: String,
        seasonId: String? = null,
        seasonName: String? = null
    ): EmbyResult<List<EpisodeItem>> {
        val session = _activeSession.value
            ?: return EmbyResult.Error("يرجى تسجيل الدخول أولاً.", isSessionExpired = true)
        return apiClient.getEpisodes(
            session = session,
            deviceId = activeDeviceId,
            seriesId = seriesId,
            seriesName = seriesName,
            seasonId = seasonId,
            seasonName = seasonName,
            onReauthenticate = ::reauthenticateSilently
        )
    }

    suspend fun savePreparedCopyQueue(items: List<CopyQueueItem>): Int {
        if (items.isEmpty()) return 0
        val existingById = downloadRecordDao.getAllRecordsOnce().associateBy { it.embyItemId }
        val now = System.currentTimeMillis()
        var newlyAddedOrUpdated = 0

        val entities = items.mapIndexedNotNull { index, item ->
            val existing = existingById[item.embyItemId]
            // Preserve already completed or actively downloading records without resetting them
            if (existing != null && (
                    existing.status == DownloadRecordEntity.STATUS_COMPLETED ||
                        existing.status == DownloadRecordEntity.STATUS_DOWNLOADING
                    )
            ) {
                return@mapIndexedNotNull null
            }

            newlyAddedOrUpdated++
            val organized = DownloadPathOrganizer.organize(item)
            DownloadRecordEntity(
                embyItemId = item.embyItemId,
                title = item.title,
                mediaType = if (item.isMovie) DownloadRecordEntity.TYPE_MOVIE else DownloadRecordEntity.TYPE_EPISODE,
                seriesId = item.seriesId,
                seriesName = item.seriesName,
                seasonId = item.seasonId,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
                fileSizeBytes = item.fileSizeBytes,
                qualityLabel = item.qualityLabel,
                container = item.container,
                posterUrl = item.posterUrl,
                status = existing?.status?.takeIf { it == DownloadRecordEntity.STATUS_PAUSED }
                    ?: DownloadRecordEntity.STATUS_PREPARED,
                downloadedBytes = existing?.downloadedBytes ?: 0L,
                totalBytes = item.effectiveTotalBytes,
                relativePath = organized.relativePath,
                destinationUri = existing?.destinationUri.orEmpty(),
                errorMessage = null,
                verifiedIntegrity = false,
                completedAt = null,
                createdAt = existing?.createdAt ?: (now + index)
            )
        }

        if (entities.isNotEmpty()) {
            downloadRecordDao.upsertRecords(entities)
        }
        return newlyAddedOrUpdated
    }

    suspend fun removeCopyQueueItem(embyItemId: String) {
        downloadRecordDao.deleteByItemId(embyItemId)
    }

    suspend fun clearCopyQueue() {
        downloadRecordDao.clearAll()
    }

    /**
     * Triggered automatically on HTTP 401 by API calls or MediaDownloadEngine.
     * Uses encrypted saved credentials or the active session credentials to refresh the token.
     */
    suspend fun reauthenticateSilently(): EmbySession? {
        return reauthMutex.withLock {
            val currentSession = _activeSession.value ?: return@withLock null
            val settings = loadOrCreateSettings()
            val username = activeSessionUsername?.takeIf { it.isNotBlank() } ?: settings.username
            val password = activeSessionPassword ?: settings.decryptedPassword

            if (username.isBlank()) {
                _activeSession.value = null
                return@withLock null
            }

            val result = apiClient.login(
                rawServerUrl = currentSession.serverUrl,
                username = username,
                password = password,
                deviceId = activeDeviceId
            )

            if (result is EmbyResult.Success) {
                _activeSession.value = result.data
                result.data
            } else {
                _activeSession.value = null
                null
            }
        }
    }

    private fun DownloadRecordEntity.toDomain(): CopyQueueItem {
        return CopyQueueItem(
            embyItemId = embyItemId,
            title = title,
            isMovie = mediaType == DownloadRecordEntity.TYPE_MOVIE,
            seriesId = seriesId,
            seriesName = seriesName,
            seasonId = seasonId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            fileSizeBytes = fileSizeBytes,
            qualityLabel = qualityLabel,
            container = container,
            posterUrl = posterUrl,
            status = status,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            relativePath = relativePath,
            destinationUri = destinationUri,
            errorMessage = errorMessage,
            verifiedIntegrity = verifiedIntegrity,
            completedAt = completedAt,
            createdAt = createdAt
        )
    }
}
