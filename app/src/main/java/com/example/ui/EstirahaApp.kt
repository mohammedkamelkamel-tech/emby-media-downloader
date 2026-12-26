package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import com.example.R
import com.example.domain.model.AppTab
import com.example.ui.components.BatchSelectionSummaryBar
import com.example.ui.components.LoginPromptPanel
import com.example.ui.components.StatusFeedbackBanner
import com.example.ui.components.TopConnectionHeader
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.MoviesScreen
import com.example.ui.screens.SeasonsEpisodesScreen
import com.example.ui.screens.SeriesScreen
import com.example.ui.screens.SettingsScreen

private data class NavTabSpec(
    val tab: AppTab,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
)

private val AppNavTabs = listOf(
    NavTabSpec(AppTab.MOVIES, R.string.tab_movies, Icons.Filled.LocalMovies, "nav_tab_movies"),
    NavTabSpec(AppTab.SERIES, R.string.tab_series, Icons.Filled.Tv, "nav_tab_series"),
    NavTabSpec(AppTab.SEASONS_EPISODES, R.string.tab_seasons_episodes, Icons.Filled.FolderCopy, "nav_tab_seasons"),
    NavTabSpec(AppTab.DOWNLOADS, R.string.tab_downloads, Icons.Filled.Download, "nav_tab_downloads"),
    NavTabSpec(AppTab.SETTINGS, R.string.tab_settings, Icons.Filled.Settings, "nav_tab_settings")
)

@Composable
fun EstirahaApp(
    viewModel: MainViewModel,
    imageLoader: ImageLoader
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Force Arabic RTL layout direction regardless of host system locale
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BackHandler(enabled = state.activeTab != AppTab.MOVIES) {
            if (state.activeTab == AppTab.SEASONS_EPISODES && state.activeSeason != null) {
                viewModel.navigateBackFromEpisodesToSeasons()
            } else {
                viewModel.selectTab(AppTab.MOVIES)
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 640.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopConnectionHeader(
                        connectionStatus = state.connectionStatus,
                        session = state.session,
                        isRefreshing = state.isLoadingMovies || state.isLoadingSeries,
                        onRefresh = viewModel::refreshLibraries,
                        onLogout = viewModel::logout,
                        onOpenSettings = { viewModel.selectTab(AppTab.SETTINGS) },
                        modifier = Modifier.statusBarsPadding()
                    )
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            AppNavTabs.forEach { spec ->
                                val badgeCount = badgeForTab(spec.tab, state)
                                NavigationBarItem(
                                    selected = state.activeTab == spec.tab,
                                    onClick = { viewModel.selectTab(spec.tab) },
                                    icon = { TabIconWithBadge(spec.icon, badgeCount) },
                                    label = {
                                        Text(
                                            text = stringResource(spec.labelRes),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag(spec.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            AppNavTabs.forEach { spec ->
                                val badgeCount = badgeForTab(spec.tab, state)
                                NavigationRailItem(
                                    selected = state.activeTab == spec.tab,
                                    onClick = { viewModel.selectTab(spec.tab) },
                                    icon = { TabIconWithBadge(spec.icon, badgeCount) },
                                    label = {
                                        Text(
                                            text = stringResource(spec.labelRes),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag(spec.testTag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            StatusFeedbackBanner(
                                message = state.statusMessage,
                                isError = state.isStatusError,
                                onDismiss = viewModel::dismissBanner
                            )

                            Box(modifier = Modifier.weight(1f)) {
                                when (state.activeTab) {
                                    AppTab.MOVIES -> {
                                        if (state.session == null) {
                                            LoginPromptPanel(
                                                state = state,
                                                onServerUrlChange = viewModel::updateServerUrlInput,
                                                onUsernameChange = viewModel::updateUsernameInput,
                                                onPasswordChange = viewModel::updatePasswordInput,
                                                onRememberPasswordChange = viewModel::updateRememberPassword,
                                                onTestConnection = viewModel::testServerConnection,
                                                onLogin = viewModel::login
                                            )
                                        } else {
                                            MoviesScreen(
                                                state = state,
                                                imageLoader = imageLoader,
                                                onSearchChange = viewModel::updateMoviesSearch,
                                                onSortChange = viewModel::updateMoviesSort,
                                                onToggleMovie = viewModel::toggleMovieSelection,
                                                onSelectAllVisible = viewModel::selectAllFilteredMovies,
                                                onDeselectVisible = viewModel::deselectFilteredMovies,
                                                onSelectAllMovies = viewModel::selectAllMovies
                                            )
                                        }
                                    }

                                    AppTab.SERIES -> {
                                        if (state.session == null) {
                                            LoginPromptPanel(
                                                state = state,
                                                onServerUrlChange = viewModel::updateServerUrlInput,
                                                onUsernameChange = viewModel::updateUsernameInput,
                                                onPasswordChange = viewModel::updatePasswordInput,
                                                onRememberPasswordChange = viewModel::updateRememberPassword,
                                                onTestConnection = viewModel::testServerConnection,
                                                onLogin = viewModel::login
                                            )
                                        } else {
                                            SeriesScreen(
                                                state = state,
                                                imageLoader = imageLoader,
                                                onSearchChange = viewModel::updateSeriesSearch,
                                                onSortChange = viewModel::updateSeriesSort,
                                                onOpenSeries = viewModel::openSeries,
                                                onToggleSeriesSelection = viewModel::toggleSeriesSelection,
                                                onSelectAllVisibleSeries = viewModel::selectAllFilteredSeries,
                                                onDeselectAllVisibleSeries = viewModel::deselectAllFilteredSeries
                                            )
                                        }
                                    }

                                    AppTab.SEASONS_EPISODES -> {
                                        if (state.session == null) {
                                            LoginPromptPanel(
                                                state = state,
                                                onServerUrlChange = viewModel::updateServerUrlInput,
                                                onUsernameChange = viewModel::updateUsernameInput,
                                                onPasswordChange = viewModel::updatePasswordInput,
                                                onRememberPasswordChange = viewModel::updateRememberPassword,
                                                onTestConnection = viewModel::testServerConnection,
                                                onLogin = viewModel::login
                                            )
                                        } else {
                                            SeasonsEpisodesScreen(
                                                state = state,
                                                imageLoader = imageLoader,
                                                onNavigateToSeriesTab = viewModel::navigateBackToSeriesTab,
                                                onBackToSeasons = viewModel::navigateBackFromEpisodesToSeasons,
                                                onOpenSeason = viewModel::openSeason,
                                                onToggleSeriesSelection = viewModel::toggleSeriesSelection,
                                                onToggleSeasonSelection = viewModel::toggleSeasonSelection,
                                                onToggleEpisodeSelection = viewModel::toggleEpisodeSelection,
                                                onEpisodesSearchChange = viewModel::updateEpisodesSearch,
                                                onSelectAllVisibleEpisodes = viewModel::selectAllVisibleEpisodes,
                                                onDeselectAllVisibleEpisodes = viewModel::deselectAllVisibleEpisodes
                                            )
                                        }
                                    }

                                    AppTab.DOWNLOADS -> {
                                        DownloadsScreen(
                                            state = state,
                                            imageLoader = imageLoader,
                                            onFolderPicked = viewModel::onDestinationFolderPicked,
                                            onResetDefaultFolder = viewModel::resetDestinationToDefault,
                                            onRefreshStorageSpace = viewModel::refreshStorageSpace,
                                            onConcurrencyChange = viewModel::updateMaxConcurrentDownloads,
                                            onFilterChange = viewModel::updateDownloadHistoryFilter,
                                            onStartAllDownloads = viewModel::startAllPendingDownloads,
                                            onPauseAllDownloads = viewModel::pauseAllDownloads,
                                            onPauseItem = viewModel::pauseDownload,
                                            onResumeOrRetryItem = viewModel::resumeOrRetryDownload,
                                            onCancelItem = viewModel::cancelDownload,
                                            onRemoveQueueItem = viewModel::removeQueueItem,
                                            onClearQueue = viewModel::clearCopyQueue,
                                            onResolveOverwrite = viewModel::resolveOverwriteConflict,
                                            onDismissOverwrite = viewModel::dismissOverwriteConflict
                                        )
                                    }

                                    AppTab.SETTINGS -> {
                                        SettingsScreen(
                                            state = state,
                                            onServerUrlChange = viewModel::updateServerUrlInput,
                                            onUsernameChange = viewModel::updateUsernameInput,
                                            onPasswordChange = viewModel::updatePasswordInput,
                                            onRememberPasswordChange = viewModel::updateRememberPassword,
                                            onTestConnection = viewModel::testServerConnection,
                                            onSaveSettings = viewModel::saveSettings,
                                            onLogin = viewModel::login,
                                            onLogout = viewModel::logout,
                                            onClearSavedCredentials = viewModel::clearSavedCredentials
                                        )
                                    }
                                }
                            }
                        }

                        if (state.activeTab != AppTab.DOWNLOADS && state.activeTab != AppTab.SETTINGS) {
                            BatchSelectionSummaryBar(
                                selection = state.selection,
                                onPrepareCopyQueue = viewModel::prepareAggregatedCopyQueue,
                                onClearSelection = viewModel::clearAllSelections,
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun badgeForTab(tab: AppTab, state: MainUiState): Int {
    return when (tab) {
        AppTab.MOVIES -> state.selection.selectedMovieCount
        AppTab.SERIES -> state.selection.selectedEpisodeCount
        AppTab.DOWNLOADS -> state.copyQueue.size
        else -> 0
    }
}

@Composable
private fun TabIconWithBadge(
    icon: ImageVector,
    badgeCount: Int
) {
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = null)
        }
    } else {
        Icon(imageVector = icon, contentDescription = null)
    }
}
