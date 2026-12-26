package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.download.DownloadStorageTarget
import com.example.data.download.MediaDownloadEngine
import com.example.data.download.PortalDownloadManager
import com.example.data.download.PortalEnqueueResult
import com.example.data.download.PreStartCheckResult
import com.example.data.download.StorageTargetFactory
import com.example.data.remote.EmbyResult
import com.example.data.repository.EmbyRepository
import com.example.domain.model.AppMode
import com.example.domain.model.AppTab
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.CopyQueueItem
import com.example.domain.model.DetectedPortalMedia
import com.example.domain.model.DownloadHistoryFilter
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadsSection
import com.example.domain.model.EmbySession
import com.example.domain.model.EpisodeItem
import com.example.domain.model.LiveDownloadMetrics
import com.example.domain.model.MediaFormatters
import com.example.domain.model.MediaSortOption
import com.example.domain.model.MovieItem
import com.example.domain.model.PortalDownloadItem
import com.example.domain.model.PortalDownloadStatus
import com.example.domain.model.SeasonItem
import com.example.domain.model.SelectionCheckState
import com.example.domain.model.SeriesItem
import com.example.domain.model.ServerPublicInfo
import com.example.domain.model.StorageSpaceInfo
import com.example.domain.selection.BatchSelectionState
import com.example.domain.selection.LibraryFilterSort
import com.example.security.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverwriteConflictDialogState(
    val conflictingItems: List<CopyQueueItem>,
    val nonConflictingItems: List<CopyQueueItem>,
    val skippedCompletedCount: Int
)

data class MainUiState(
    val appMode: AppMode = AppMode.PORTAL,
    val activeTab: AppTab = AppTab.PORTAL,
    val downloadsSection: DownloadsSection = DownloadsSection.PORTAL_MANAGER,

    // Second Estiraha WebView Portal (http://30.10.10.10/)
    val portalUrl: String = UrlValidator.DEFAULT_PORTAL_URL,
    val portalUrlInput: String = UrlValidator.DEFAULT_PORTAL_URL,
    val detectedPortalMedia: List<DetectedPortalMedia> = emptyList(),
    val portalDownloads: List<PortalDownloadItem> = emptyList(),

    // Emby Client state
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val session: EmbySession? = null,
    val serverPublicInfo: ServerPublicInfo? = null,

    // Credentials & Settings form
    val serverUrlInput: String = UrlValidator.DEFAULT_SERVER_URL,
    val usernameInput: String = "",
    val passwordInput: String = "",
    val hasSavedEncryptedPassword: Boolean = false,
    val rememberPassword: Boolean = true,
    val isTestingConnection: Boolean = false,
    val isAuthenticating: Boolean = false,

    // Feedback banner
    val statusMessage: String? = null,
    val isStatusError: Boolean = false,

    // Movies library
    val allMovies: List<MovieItem> = emptyList(),
    val moviesSearchQuery: String = "",
    val moviesSortOption: MediaSortOption = MediaSortOption.NAME_ASC,
    val isLoadingMovies: Boolean = false,

    // Series library
    val allSeries: List<SeriesItem> = emptyList(),
    val seriesSearchQuery: String = "",
    val seriesSortOption: MediaSortOption = MediaSortOption.NAME_ASC,
    val isLoadingSeries: Boolean = false,

    // Seasons & Episodes drill-down
    val activeSeries: SeriesItem? = null,
    val seasonsBySeriesId: Map<String, List<SeasonItem>> = emptyMap(),
    val activeSeason: SeasonItem? = null,
    val episodesBySeasonId: Map<String, List<EpisodeItem>> = emptyMap(),
    val episodesBySeriesId: Map<String, List<EpisodeItem>> = emptyMap(),
    val episodesSearchQuery: String = "",
    val isLoadingSeasons: Boolean = false,
    val isLoadingEpisodes: Boolean = false,

    // Explorer-style batch selection
    val selection: BatchSelectionState = BatchSelectionState(),
    val resolvingSelectionIds: Set<String> = emptySet(),

    // Phase 3: Download Engine, Storage, Progress & History
    val copyQueue: List<CopyQueueItem> = emptyList(),
    val liveDownloadMetrics: Map<String, LiveDownloadMetrics> = emptyMap(),
    val maxConcurrentDownloads: Int = 2,
    val downloadTreeUri: String = "",
    val storageSpaceInfo: StorageSpaceInfo? = null,
    val downloadHistoryFilter: DownloadHistoryFilter = DownloadHistoryFilter.ALL,
    val overwriteConflict: OverwriteConflictDialogState? = null
) {
    val filteredMovies: List<MovieItem>
        get() = LibraryFilterSort.filterAndSortMovies(allMovies, moviesSearchQuery, moviesSortOption)

    val filteredSeries: List<SeriesItem>
        get() = LibraryFilterSort.filterAndSortSeries(allSeries, seriesSearchQuery, seriesSortOption)

    val activeSeasons: List<SeasonItem>
        get() = activeSeries?.let { seasonsBySeriesId[it.id] }.orEmpty()

    val activeEpisodes: List<EpisodeItem>
        get() {
            val raw = activeSeason?.let { episodesBySeasonId[it.id] }.orEmpty()
            return LibraryFilterSort.filterEpisodes(raw, episodesSearchQuery)
        }

    val filteredDownloadHistory: List<CopyQueueItem>
        get() = when (downloadHistoryFilter) {
            DownloadHistoryFilter.ALL -> copyQueue
            DownloadHistoryFilter.ACTIVE -> copyQueue.filter {
                it.downloadStatus == DownloadStatus.DOWNLOADING ||
                    it.downloadStatus == DownloadStatus.QUEUED ||
                    it.downloadStatus == DownloadStatus.PREPARED
            }
            DownloadHistoryFilter.PAUSED -> copyQueue.filter {
                it.downloadStatus == DownloadStatus.PAUSED
            }
            DownloadHistoryFilter.COMPLETED -> copyQueue.filter {
                it.downloadStatus == DownloadStatus.COMPLETED
            }
            DownloadHistoryFilter.FAILED -> copyQueue.filter {
                it.downloadStatus == DownloadStatus.FAILED || it.downloadStatus == DownloadStatus.CANCELED
            }
        }

    val activeDownloadCount: Int
        get() = copyQueue.count {
            it.downloadStatus == DownloadStatus.DOWNLOADING || it.downloadStatus == DownloadStatus.QUEUED
        }

    val totalDownloadsBadgeCount: Int
        get() = portalDownloads.size + copyQueue.size
}

class MainViewModel(
    private val repository: EmbyRepository,
    private val downloadEngine: MediaDownloadEngine,
    private val storageTargetFactory: StorageTargetFactory,
    private val portalDownloadManager: PortalDownloadManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var currentStorageTarget: DownloadStorageTarget = storageTargetFactory.defaultTarget()

    init {
        viewModelScope.launch {
            val loaded = repository.loadOrCreateSettings()
            currentStorageTarget = storageTargetFactory.resolveTarget(
                savedTreeUri = loaded.downloadTreeUri,
                savedDisplayPath = loaded.downloadDisplayPath
            )
            downloadEngine.updateConcurrency(loaded.maxConcurrentDownloads)
            val spaceInfo = withContext(Dispatchers.IO) { currentStorageTarget.getStorageSpaceInfo() }

            _uiState.update {
                it.copy(
                    portalUrl = loaded.portalUrl,
                    portalUrlInput = loaded.portalUrl,
                    serverUrlInput = loaded.serverUrl,
                    usernameInput = loaded.username,
                    hasSavedEncryptedPassword = loaded.hasSavedEncryptedPassword,
                    rememberPassword = loaded.rememberPassword,
                    maxConcurrentDownloads = loaded.maxConcurrentDownloads,
                    downloadTreeUri = loaded.downloadTreeUri,
                    storageSpaceInfo = spaceInfo
                )
            }
        }

        viewModelScope.launch {
            repository.observeCopyQueue().collect { queue ->
                _uiState.update { it.copy(copyQueue = queue) }
            }
        }

        viewModelScope.launch {
            portalDownloadManager.observeDownloads().collect { items ->
                _uiState.update { it.copy(portalDownloads = items) }
            }
        }

        // Poll Android DownloadManager statuses smoothly while any portal download is in progress
        viewModelScope.launch {
            while (isActive) {
                val hasActivePortal = _uiState.value.portalDownloads.any {
                    it.status == PortalDownloadStatus.PENDING ||
                        it.status == PortalDownloadStatus.RUNNING ||
                        it.status == PortalDownloadStatus.PAUSED
                }
                if (hasActivePortal) {
                    portalDownloadManager.syncDownloadStatuses()
                }
                delay(1500L)
            }
        }

        viewModelScope.launch {
            downloadEngine.liveMetrics.collect { metrics ->
                _uiState.update { it.copy(liveDownloadMetrics = metrics) }
            }
        }

        viewModelScope.launch {
            repository.activeSession.collect { activeSession ->
                _uiState.update { state ->
                    if (activeSession != null) {
                        state.copy(
                            session = activeSession,
                            connectionStatus = ConnectionStatus.CONNECTED
                        )
                    } else if (state.connectionStatus == ConnectionStatus.CONNECTED) {
                        state.copy(
                            session = null,
                            connectionStatus = ConnectionStatus.DISCONNECTED
                        )
                    } else {
                        state.copy(session = null)
                    }
                }
            }
        }
    }

    // --- Mode & Tab Navigation ---

    fun selectAppMode(mode: AppMode) {
        _uiState.update { state ->
            val nextTab = when (mode) {
                AppMode.PORTAL -> if (state.activeTab == AppTab.DOWNLOADS || state.activeTab == AppTab.SETTINGS) {
                    state.activeTab
                } else {
                    AppTab.PORTAL
                }
                AppMode.EMBY -> if (state.activeTab == AppTab.PORTAL) AppTab.MOVIES else state.activeTab
            }
            val nextDownloadsSection = if (mode == AppMode.PORTAL) {
                DownloadsSection.PORTAL_MANAGER
            } else {
                DownloadsSection.EMBY_ENGINE
            }
            state.copy(
                appMode = mode,
                activeTab = nextTab,
                downloadsSection = nextDownloadsSection
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.DOWNLOADS) {
            refreshStorageSpace()
            refreshPortalDownloads()
        }
    }

    fun selectDownloadsSection(section: DownloadsSection) {
        _uiState.update { it.copy(downloadsSection = section) }
        if (section == DownloadsSection.PORTAL_MANAGER) {
            refreshPortalDownloads()
        } else {
            refreshStorageSpace()
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusMessage = null, isStatusError = false) }
    }

    // --- Second Estiraha WebView Portal & Android DownloadManager ---

    fun updatePortalUrlInput(value: String) {
        _uiState.update { it.copy(portalUrlInput = value) }
    }

    fun savePortalUrl() {
        val raw = _uiState.value.portalUrlInput
        viewModelScope.launch {
            when (val res = repository.savePortalUrl(raw)) {
                is EmbyResult.Success -> {
                    _uiState.update {
                        it.copy(
                            portalUrl = res.data,
                            portalUrlInput = res.data,
                            statusMessage = "تم حفظ عنوان بوابة الاستراحة: ${res.data}",
                            isStatusError = false
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update {
                        it.copy(statusMessage = res.message, isStatusError = true)
                    }
                }
            }
        }
    }

    fun resetPortalUrlToDefault() {
        _uiState.update { it.copy(portalUrlInput = UrlValidator.DEFAULT_PORTAL_URL) }
        savePortalUrl()
    }

    fun clearPortalCookies() {
        portalDownloadManager.clearPortalCookies {
            _uiState.update {
                it.copy(
                    detectedPortalMedia = emptyList(),
                    statusMessage = "تم مسح جلسة وملفات Cookies بوابة الاستراحة من الجهاز.",
                    isStatusError = false
                )
            }
        }
    }

    fun onPortalMediaDetected(media: DetectedPortalMedia) {
        _uiState.update { state ->
            if (state.detectedPortalMedia.any { it.url == media.url }) {
                state
            } else {
                state.copy(
                    detectedPortalMedia = (listOf(media) + state.detectedPortalMedia).take(20)
                )
            }
        }
    }

    fun clearDetectedPortalMedia() {
        _uiState.update { it.copy(detectedPortalMedia = emptyList()) }
    }

    fun enqueuePortalDownload(
        url: String,
        refererUrl: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        displayTitle: String?
    ) {
        val portalHome = _uiState.value.portalUrl
        viewModelScope.launch {
            when (
                val result = portalDownloadManager.enqueuePortalDownload(
                    rawUrl = url,
                    portalHomeUrl = portalHome,
                    refererUrl = refererUrl,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    displayTitle = displayTitle
                )
            ) {
                is PortalEnqueueResult.Enqueued -> {
                    _uiState.update {
                        it.copy(
                            downloadsSection = DownloadsSection.PORTAL_MANAGER,
                            statusMessage = "بدأ تنزيل «${result.fileName}» عبر Android DownloadManager.",
                            isStatusError = false
                        )
                    }
                    portalDownloadManager.syncDownloadStatuses()
                }
                is PortalEnqueueResult.Error -> {
                    _uiState.update {
                        it.copy(
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun refreshPortalDownloads() {
        viewModelScope.launch {
            portalDownloadManager.syncDownloadStatuses()
        }
    }

    fun cancelPortalDownload(systemDownloadId: Long) {
        viewModelScope.launch {
            portalDownloadManager.cancelDownload(systemDownloadId)
        }
    }

    fun retryPortalDownload(item: PortalDownloadItem) {
        enqueuePortalDownload(
            url = item.sourceUrl,
            refererUrl = item.refererUrl,
            userAgent = null,
            contentDisposition = null,
            mimeType = item.mimeType,
            displayTitle = item.title
        )
    }

    fun removePortalDownload(systemDownloadId: Long) {
        viewModelScope.launch {
            portalDownloadManager.removeRecord(systemDownloadId)
        }
    }

    fun clearPortalDownloads() {
        viewModelScope.launch {
            portalDownloadManager.clearAllRecords()
            _uiState.update {
                it.copy(
                    statusMessage = "تم تفريغ سجل تنزيلات البوابة.",
                    isStatusError = false
                )
            }
        }
    }

    // --- Existing Emby Settings & Auth ---

    fun updateServerUrlInput(value: String) {
        _uiState.update { it.copy(serverUrlInput = value) }
    }

    fun updateUsernameInput(value: String) {
        _uiState.update { it.copy(usernameInput = value) }
    }

    fun updatePasswordInput(value: String) {
        _uiState.update { it.copy(passwordInput = value) }
    }

    fun updateRememberPassword(value: Boolean) {
        _uiState.update { it.copy(rememberPassword = value) }
    }

    fun testServerConnection() {
        val url = _uiState.value.serverUrlInput
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingConnection = true,
                    connectionStatus = if (it.session == null) ConnectionStatus.CONNECTING else it.connectionStatus,
                    statusMessage = null
                )
            }
            when (val result = repository.testConnection(url)) {
                is EmbyResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            serverPublicInfo = result.data,
                            connectionStatus = if (it.session != null) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                            statusMessage = "تم الاتصال بنجاح بخادم ${result.data.serverName} (الإصدار ${result.data.version})",
                            isStatusError = false
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isTestingConnection = false,
                            connectionStatus = if (it.session != null) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun saveSettings() {
        val state = _uiState.value
        viewModelScope.launch {
            when (
                val result = repository.saveServerSettings(
                    rawServerUrl = state.serverUrlInput,
                    username = state.usernameInput,
                    password = state.passwordInput.takeIf { it.isNotEmpty() },
                    rememberPassword = state.rememberPassword
                )
            ) {
                is EmbyResult.Success -> {
                    val refreshed = repository.loadOrCreateSettings()
                    _uiState.update {
                        it.copy(
                            serverUrlInput = result.data,
                            hasSavedEncryptedPassword = refreshed.hasSavedEncryptedPassword,
                            statusMessage = "تم حفظ إعدادات خادم Emby في قاعدة البيانات المحلية.",
                            isStatusError = false
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update {
                        it.copy(
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun clearSavedCredentials() {
        viewModelScope.launch {
            repository.clearSavedCredentials()
            _uiState.update {
                it.copy(
                    usernameInput = "",
                    passwordInput = "",
                    hasSavedEncryptedPassword = false,
                    statusMessage = "تم مسح بيانات الدخول المحفوظة والمشفّرة من الجهاز.",
                    isStatusError = false
                )
            }
        }
    }

    fun login() {
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAuthenticating = true,
                    connectionStatus = ConnectionStatus.CONNECTING,
                    statusMessage = null
                )
            }

            when (
                val result = repository.login(
                    rawServerUrl = state.serverUrlInput,
                    username = state.usernameInput,
                    password = state.passwordInput,
                    rememberPassword = state.rememberPassword
                )
            ) {
                is EmbyResult.Success -> {
                    val refreshedSettings = repository.loadOrCreateSettings()
                    _uiState.update {
                        it.copy(
                            isAuthenticating = false,
                            connectionStatus = ConnectionStatus.CONNECTED,
                            session = result.data,
                            serverUrlInput = result.data.serverUrl,
                            passwordInput = "",
                            hasSavedEncryptedPassword = refreshedSettings.hasSavedEncryptedPassword,
                            statusMessage = "تم تسجيل الدخول بنجاح باسم ${result.data.userName}. جارٍ تحميل المكتبة…",
                            isStatusError = false
                        )
                    }
                    refreshLibraries()
                }
                is EmbyResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticating = false,
                            connectionStatus = ConnectionStatus.DISCONNECTED,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun logout() {
        downloadEngine.pauseAll()
        repository.logout()
        _uiState.update {
            it.copy(
                connectionStatus = ConnectionStatus.DISCONNECTED,
                session = null,
                passwordInput = "",
                allMovies = emptyList(),
                allSeries = emptyList(),
                activeSeries = null,
                activeSeason = null,
                seasonsBySeriesId = emptyMap(),
                episodesBySeasonId = emptyMap(),
                episodesBySeriesId = emptyMap(),
                selection = BatchSelectionState(),
                resolvingSelectionIds = emptySet(),
                statusMessage = "تم تسجيل الخروج وإيقاف التنزيلات النشطة مؤقتاً.",
                isStatusError = false
            )
        }
    }

    fun refreshLibraries() {
        if (_uiState.value.session == null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMovies = true,
                    isLoadingSeries = true
                )
            }
            val moviesDeferred = async { repository.fetchMovies() }
            val seriesDeferred = async { repository.fetchSeries() }

            val moviesResult = moviesDeferred.await()
            val seriesResult = seriesDeferred.await()

            var errorMessage: String? = null
            var expired = false

            val movies = when (moviesResult) {
                is EmbyResult.Success -> moviesResult.data
                is EmbyResult.Error -> {
                    errorMessage = moviesResult.message
                    expired = expired || moviesResult.isSessionExpired
                    _uiState.value.allMovies
                }
            }

            val series = when (seriesResult) {
                is EmbyResult.Success -> seriesResult.data
                is EmbyResult.Error -> {
                    if (errorMessage == null) errorMessage = seriesResult.message
                    expired = expired || seriesResult.isSessionExpired
                    _uiState.value.allSeries
                }
            }

            _uiState.update { state ->
                state.copy(
                    allMovies = movies,
                    allSeries = series,
                    isLoadingMovies = false,
                    isLoadingSeries = false,
                    connectionStatus = if (expired) ConnectionStatus.SESSION_EXPIRED else state.connectionStatus,
                    statusMessage = errorMessage ?: "تم تحديث المكتبة: ${movies.size} فيلم و ${series.size} مسلسل.",
                    isStatusError = errorMessage != null
                )
            }
        }
    }

    // --- Search & Sort ---

    fun updateMoviesSearch(query: String) {
        _uiState.update { it.copy(moviesSearchQuery = query) }
    }

    fun updateMoviesSort(option: MediaSortOption) {
        _uiState.update { it.copy(moviesSortOption = option) }
    }

    fun updateSeriesSearch(query: String) {
        _uiState.update { it.copy(seriesSearchQuery = query) }
    }

    fun updateSeriesSort(option: MediaSortOption) {
        _uiState.update { it.copy(seriesSortOption = option) }
    }

    fun updateEpisodesSearch(query: String) {
        _uiState.update { it.copy(episodesSearchQuery = query) }
    }

    // --- Series -> Seasons -> Episodes Drill-down ---

    fun openSeries(series: SeriesItem) {
        _uiState.update {
            it.copy(
                activeTab = AppTab.SEASONS_EPISODES,
                activeSeries = series,
                activeSeason = null,
                episodesSearchQuery = ""
            )
        }
        if (_uiState.value.seasonsBySeriesId.containsKey(series.id)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSeasons = true) }
            when (val result = repository.fetchSeasons(series.id, series.name)) {
                is EmbyResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingSeasons = false,
                            seasonsBySeriesId = state.seasonsBySeriesId + (series.id to result.data)
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingSeasons = false,
                            connectionStatus = if (result.isSessionExpired) ConnectionStatus.SESSION_EXPIRED else state.connectionStatus,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun openSeason(season: SeasonItem) {
        _uiState.update {
            it.copy(
                activeSeason = season,
                episodesSearchQuery = ""
            )
        }
        if (_uiState.value.episodesBySeasonId.containsKey(season.id)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingEpisodes = true) }
            when (
                val result = repository.fetchEpisodes(
                    seriesId = season.seriesId,
                    seriesName = season.seriesName,
                    seasonId = season.id,
                    seasonName = season.name
                )
            ) {
                is EmbyResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingEpisodes = false,
                            episodesBySeasonId = state.episodesBySeasonId + (season.id to result.data)
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingEpisodes = false,
                            connectionStatus = if (result.isSessionExpired) ConnectionStatus.SESSION_EXPIRED else state.connectionStatus,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun navigateBackFromEpisodesToSeasons() {
        _uiState.update {
            it.copy(
                activeSeason = null,
                episodesSearchQuery = ""
            )
        }
    }

    fun navigateBackToSeriesTab() {
        _uiState.update {
            it.copy(activeTab = AppTab.SERIES)
        }
    }

    // --- Windows-Explorer-Style Batch Selection ---

    fun toggleMovieSelection(movie: MovieItem) {
        _uiState.update { it.copy(selection = it.selection.toggleMovie(movie)) }
    }

    fun selectAllFilteredMovies() {
        val visible = _uiState.value.filteredMovies
        _uiState.update { it.copy(selection = it.selection.selectMovies(visible)) }
    }

    fun deselectFilteredMovies() {
        val visibleIds = _uiState.value.filteredMovies.map { it.id }
        _uiState.update { it.copy(selection = it.selection.deselectMovies(visibleIds)) }
    }

    fun selectAllMovies() {
        val all = _uiState.value.allMovies
        _uiState.update {
            it.copy(
                selection = it.selection.selectMovies(all),
                statusMessage = if (all.isNotEmpty()) "تم تحديد جميع الأفلام (${all.size})." else null,
                isStatusError = false
            )
        }
    }

    fun toggleEpisodeSelection(episode: EpisodeItem) {
        _uiState.update { it.copy(selection = it.selection.toggleEpisode(episode)) }
    }

    fun selectAllVisibleEpisodes() {
        val visible = _uiState.value.activeEpisodes
        _uiState.update { it.copy(selection = it.selection.selectEpisodes(visible)) }
    }

    fun deselectAllVisibleEpisodes() {
        val visibleIds = _uiState.value.activeEpisodes.map { it.id }
        _uiState.update { it.copy(selection = it.selection.deselectEpisodes(visibleIds)) }
    }

    fun toggleSeasonSelection(season: SeasonItem) {
        val state = _uiState.value
        val cachedEpisodes = state.episodesBySeasonId[season.id]
        val currentCheckState = state.selection.seasonCheckState(
            seasonId = season.id,
            loadedSeasonEpisodes = cachedEpisodes,
            expectedEpisodeCount = season.episodeCount
        )

        if (currentCheckState == SelectionCheckState.CHECKED) {
            _uiState.update { it.copy(selection = it.selection.deselectSeason(season.id)) }
            return
        }

        if (cachedEpisodes != null) {
            _uiState.update { it.copy(selection = it.selection.selectEpisodes(cachedEpisodes)) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(resolvingSelectionIds = it.resolvingSelectionIds + season.id) }
            when (
                val result = repository.fetchEpisodes(
                    seriesId = season.seriesId,
                    seriesName = season.seriesName,
                    seasonId = season.id,
                    seasonName = season.name
                )
            ) {
                is EmbyResult.Success -> {
                    _uiState.update { s ->
                        s.copy(
                            resolvingSelectionIds = s.resolvingSelectionIds - season.id,
                            episodesBySeasonId = s.episodesBySeasonId + (season.id to result.data),
                            selection = s.selection.selectEpisodes(result.data)
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update { s ->
                        s.copy(
                            resolvingSelectionIds = s.resolvingSelectionIds - season.id,
                            connectionStatus = if (result.isSessionExpired) ConnectionStatus.SESSION_EXPIRED else s.connectionStatus,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun toggleSeriesSelection(series: SeriesItem) {
        val state = _uiState.value
        val cachedEpisodes = state.episodesBySeriesId[series.id]
        val currentCheckState = state.selection.seriesCheckState(
            seriesId = series.id,
            loadedSeriesEpisodes = cachedEpisodes,
            expectedEpisodeCount = series.episodeCount
        )

        if (currentCheckState == SelectionCheckState.CHECKED) {
            _uiState.update { it.copy(selection = it.selection.deselectSeries(series.id)) }
            return
        }

        if (cachedEpisodes != null) {
            _uiState.update { it.copy(selection = it.selection.selectEpisodes(cachedEpisodes)) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(resolvingSelectionIds = it.resolvingSelectionIds + series.id) }
            when (
                val result = repository.fetchEpisodes(
                    seriesId = series.id,
                    seriesName = series.name,
                    seasonId = null,
                    seasonName = null
                )
            ) {
                is EmbyResult.Success -> {
                    val groupedBySeason = result.data
                        .filter { it.seasonId.isNotBlank() }
                        .groupBy { it.seasonId }
                    _uiState.update { s ->
                        s.copy(
                            resolvingSelectionIds = s.resolvingSelectionIds - series.id,
                            episodesBySeriesId = s.episodesBySeriesId + (series.id to result.data),
                            episodesBySeasonId = s.episodesBySeasonId + groupedBySeason,
                            selection = s.selection.selectEpisodes(result.data)
                        )
                    }
                }
                is EmbyResult.Error -> {
                    _uiState.update { s ->
                        s.copy(
                            resolvingSelectionIds = s.resolvingSelectionIds - series.id,
                            connectionStatus = if (result.isSessionExpired) ConnectionStatus.SESSION_EXPIRED else s.connectionStatus,
                            statusMessage = result.message,
                            isStatusError = true
                        )
                    }
                }
            }
        }
    }

    fun selectAllFilteredSeries() {
        val visibleSeries = _uiState.value.filteredSeries
        if (visibleSeries.isEmpty()) return
        viewModelScope.launch {
            for (series in visibleSeries) {
                val state = _uiState.value
                val cached = state.episodesBySeriesId[series.id]
                if (cached != null) {
                    _uiState.update { it.copy(selection = it.selection.selectEpisodes(cached)) }
                } else {
                    _uiState.update { it.copy(resolvingSelectionIds = it.resolvingSelectionIds + series.id) }
                    when (
                        val result = repository.fetchEpisodes(
                            seriesId = series.id,
                            seriesName = series.name
                        )
                    ) {
                        is EmbyResult.Success -> {
                            val grouped = result.data.filter { it.seasonId.isNotBlank() }.groupBy { it.seasonId }
                            _uiState.update { s ->
                                s.copy(
                                    resolvingSelectionIds = s.resolvingSelectionIds - series.id,
                                    episodesBySeriesId = s.episodesBySeriesId + (series.id to result.data),
                                    episodesBySeasonId = s.episodesBySeasonId + grouped,
                                    selection = s.selection.selectEpisodes(result.data)
                                )
                            }
                        }
                        is EmbyResult.Error -> {
                            _uiState.update { s ->
                                s.copy(
                                    resolvingSelectionIds = s.resolvingSelectionIds - series.id,
                                    connectionStatus = if (result.isSessionExpired) ConnectionStatus.SESSION_EXPIRED else s.connectionStatus,
                                    statusMessage = result.message,
                                    isStatusError = true
                                )
                            }
                            return@launch
                        }
                    }
                }
            }
        }
    }

    fun deselectAllFilteredSeries() {
        val visibleSeriesIds = _uiState.value.filteredSeries.map { it.id }.toSet()
        _uiState.update { state ->
            var nextSelection = state.selection
            visibleSeriesIds.forEach { id -> nextSelection = nextSelection.deselectSeries(id) }
            state.copy(selection = nextSelection)
        }
    }

    fun clearAllSelections() {
        _uiState.update { it.copy(selection = BatchSelectionState()) }
    }

    fun prepareAggregatedCopyQueue() {
        val items = _uiState.value.selection.buildAggregatedCopyQueue()
        if (items.isEmpty()) return

        viewModelScope.launch {
            val savedCount = repository.savePreparedCopyQueue(items)
            refreshStorageSpace()
            _uiState.update {
                it.copy(
                    activeTab = AppTab.DOWNLOADS,
                    downloadsSection = DownloadsSection.EMBY_ENGINE,
                    selection = BatchSelectionState(),
                    statusMessage = if (savedCount > 0) {
                        "تمت إضافة $savedCount عنصر إلى قائمة تنزيلات Emby (مع الحفاظ على المكتمل مسبقاً)."
                    } else {
                        "جميع العناصر المحددة مكتملة أو قيد التنزيل بالفعل."
                    },
                    isStatusError = false
                )
            }
        }
    }

    // --- Phase 3 Emby Storage, Concurrency, Download Controls & History ---

    fun refreshStorageSpace() {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { currentStorageTarget.getStorageSpaceInfo() }
            _uiState.update { it.copy(storageSpaceInfo = info) }
        }
    }

    fun onDestinationFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            val label = storageTargetFactory.extractFriendlyLabel(treeUri)
            val uriString = treeUri.toString()
            repository.saveDownloadPreferences(
                downloadTreeUri = uriString,
                downloadDisplayPath = label
            )
            currentStorageTarget = storageTargetFactory.resolveTarget(uriString, label)
            val spaceInfo = withContext(Dispatchers.IO) { currentStorageTarget.getStorageSpaceInfo() }
            _uiState.update {
                it.copy(
                    downloadTreeUri = uriString,
                    storageSpaceInfo = spaceInfo,
                    statusMessage = "تم اختيار مجلد الحفظ: ${spaceInfo.displayPath}",
                    isStatusError = false
                )
            }
        }
    }

    fun resetDestinationToDefault() {
        viewModelScope.launch {
            repository.saveDownloadPreferences(downloadTreeUri = "", downloadDisplayPath = "")
            currentStorageTarget = storageTargetFactory.defaultTarget()
            val spaceInfo = withContext(Dispatchers.IO) { currentStorageTarget.getStorageSpaceInfo() }
            _uiState.update {
                it.copy(
                    downloadTreeUri = "",
                    storageSpaceInfo = spaceInfo,
                    statusMessage = "تمت إعادة مجلد التنزيل إلى المسار الافتراضي على الجهاز.",
                    isStatusError = false
                )
            }
        }
    }

    fun updateMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(1, 6)
        downloadEngine.updateConcurrency(clamped)
        _uiState.update { it.copy(maxConcurrentDownloads = clamped) }
        viewModelScope.launch {
            repository.saveDownloadPreferences(maxConcurrentDownloads = clamped)
        }
    }

    fun updateDownloadHistoryFilter(filter: DownloadHistoryFilter) {
        _uiState.update { it.copy(downloadHistoryFilter = filter) }
    }

    fun startAllPendingDownloads() {
        val state = _uiState.value
        if (state.session == null) {
            _uiState.update {
                it.copy(
                    statusMessage = "يرجى تسجيل الدخول إلى خادم Emby قبل بدء التنزيل.",
                    isStatusError = true
                )
            }
            return
        }

        val candidates = state.copyQueue.filter {
            it.downloadStatus != DownloadStatus.DOWNLOADING && it.downloadStatus != DownloadStatus.QUEUED
        }
        if (candidates.isEmpty()) return

        runPreFlightAndStart(candidates)
    }

    fun resumeOrRetryDownload(item: CopyQueueItem) {
        if (_uiState.value.session == null) {
            _uiState.update {
                it.copy(
                    statusMessage = "يرجى تسجيل الدخول إلى خادم Emby لاستئناف التنزيل.",
                    isStatusError = true
                )
            }
            return
        }
        runPreFlightAndStart(listOf(item))
    }

    private fun runPreFlightAndStart(
        candidates: List<CopyQueueItem>,
        approvedOverwriteIds: Set<String> = emptySet(),
        skipOverwriteIds: Set<String> = emptySet()
    ) {
        viewModelScope.launch {
            val check = withContext(Dispatchers.IO) {
                downloadEngine.inspectPreStart(
                    items = candidates,
                    storageTarget = currentStorageTarget,
                    approvedOverwriteIds = approvedOverwriteIds,
                    skipOverwriteIds = skipOverwriteIds
                )
            }
            val spaceInfo = withContext(Dispatchers.IO) { currentStorageTarget.getStorageSpaceInfo() }
            _uiState.update { it.copy(storageSpaceInfo = spaceInfo) }

            when (check) {
                is PreStartCheckResult.Ready -> {
                    downloadEngine.enqueueDownloads(
                        items = check.itemsToDownload,
                        storageTarget = currentStorageTarget,
                        maxConcurrent = _uiState.value.maxConcurrentDownloads,
                        approvedOverwriteIds = approvedOverwriteIds,
                        onSessionExpired = {
                            _uiState.update {
                                it.copy(
                                    connectionStatus = ConnectionStatus.SESSION_EXPIRED,
                                    statusMessage = "انتهت صلاحية الجلسة. يرجى إعادة تسجيل الدخول.",
                                    isStatusError = true
                                )
                            }
                        }
                    )
                    val skippedSuffix = if (check.skippedCompletedCount > 0) {
                        " (تم تخطي ${check.skippedCompletedCount} ملف مكتمل مسبقاً)"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(
                            overwriteConflict = null,
                            statusMessage = "بدأ تنزيل ${check.itemsToDownload.size} ملف بالتوازي (${it.maxConcurrentDownloads} متزامن)$skippedSuffix.",
                            isStatusError = false
                        )
                    }
                }
                is PreStartCheckResult.NeedsOverwriteApproval -> {
                    _uiState.update {
                        it.copy(
                            overwriteConflict = OverwriteConflictDialogState(
                                conflictingItems = check.conflictingItems,
                                nonConflictingItems = check.nonConflictingItems,
                                skippedCompletedCount = check.skippedCompletedCount
                            )
                        )
                    }
                }
                is PreStartCheckResult.InsufficientSpace -> {
                    _uiState.update {
                        it.copy(
                            overwriteConflict = null,
                            statusMessage = "المساحة المتوفرة غير كافية! المطلوب ${MediaFormatters.formatFileSize(check.requiredBytes)} والمتوفر ${MediaFormatters.formatFileSize(check.availableBytes)}.",
                            isStatusError = true
                        )
                    }
                }
                is PreStartCheckResult.NothingToDownload -> {
                    _uiState.update {
                        it.copy(
                            overwriteConflict = null,
                            statusMessage = if (check.skippedCompletedCount > 0) {
                                "جميع الملفات (${check.skippedCompletedCount}) مكتملة وموجودة بالفعل ولم تتم إعادة تنزيلها."
                            } else {
                                "لا توجد ملفات بحاجة للتنزيل حالياً."
                            },
                            isStatusError = false
                        )
                    }
                }
            }
        }
    }

    fun resolveOverwriteConflict(overwriteExisting: Boolean) {
        val conflict = _uiState.value.overwriteConflict ?: return
        _uiState.update { it.copy(overwriteConflict = null) }
        val allCandidates = conflict.nonConflictingItems + conflict.conflictingItems
        if (overwriteExisting) {
            runPreFlightAndStart(
                candidates = allCandidates,
                approvedOverwriteIds = conflict.conflictingItems.map { it.embyItemId }.toSet()
            )
        } else {
            runPreFlightAndStart(
                candidates = conflict.nonConflictingItems,
                skipOverwriteIds = conflict.conflictingItems.map { it.embyItemId }.toSet()
            )
        }
    }

    fun dismissOverwriteConflict() {
        _uiState.update { it.copy(overwriteConflict = null) }
    }

    fun pauseDownload(itemId: String) {
        downloadEngine.pauseDownload(itemId)
    }

    fun pauseAllDownloads() {
        downloadEngine.pauseAll()
        _uiState.update {
            it.copy(
                statusMessage = "تم إيقاف التنزيلات النشطة مؤقتاً مع حفظ التقدم للاستئناف.",
                isStatusError = false
            )
        }
    }

    fun cancelDownload(item: CopyQueueItem) {
        downloadEngine.cancelDownload(item, currentStorageTarget)
    }

    fun removeQueueItem(embyItemId: String) {
        val targetItem = _uiState.value.copyQueue.firstOrNull { it.embyItemId == embyItemId }
        if (targetItem != null && (
                targetItem.downloadStatus == DownloadStatus.DOWNLOADING ||
                    targetItem.downloadStatus == DownloadStatus.QUEUED
                )
        ) {
            downloadEngine.cancelDownload(targetItem, currentStorageTarget)
        }
        viewModelScope.launch {
            repository.removeCopyQueueItem(embyItemId)
        }
    }

    fun clearCopyQueue() {
        downloadEngine.pauseAll()
        viewModelScope.launch {
            repository.clearCopyQueue()
            _uiState.update {
                it.copy(
                    statusMessage = "تم تفريغ سجل وقائمة التنزيلات.",
                    isStatusError = false
                )
            }
        }
    }

    class Factory(
        private val repository: EmbyRepository,
        private val downloadEngine: MediaDownloadEngine,
        private val storageTargetFactory: StorageTargetFactory,
        private val portalDownloadManager: PortalDownloadManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                repository = repository,
                downloadEngine = downloadEngine,
                storageTargetFactory = storageTargetFactory,
                portalDownloadManager = portalDownloadManager
            ) as T
        }
    }
}
