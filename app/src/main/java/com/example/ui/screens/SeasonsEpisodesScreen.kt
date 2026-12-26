package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.example.R
import com.example.domain.model.EpisodeItem
import com.example.domain.model.MediaFormatters
import com.example.domain.model.SeasonItem
import com.example.domain.model.SelectionCheckState
import com.example.domain.model.SeriesItem
import com.example.ui.MainUiState
import com.example.ui.components.EmbyPosterThumbnail
import com.example.ui.components.MediaSearchAndSortBar
import com.example.ui.components.MetadataPill
import com.example.ui.components.TriStateCheckControl

@Composable
fun SeasonsEpisodesScreen(
    state: MainUiState,
    imageLoader: ImageLoader,
    onNavigateToSeriesTab: () -> Unit,
    onBackToSeasons: () -> Unit,
    onOpenSeason: (SeasonItem) -> Unit,
    onToggleSeriesSelection: (SeriesItem) -> Unit,
    onToggleSeasonSelection: (SeasonItem) -> Unit,
    onToggleEpisodeSelection: (EpisodeItem) -> Unit,
    onEpisodesSearchChange: (String) -> Unit,
    onSelectAllVisibleEpisodes: () -> Unit,
    onDeselectAllVisibleEpisodes: () -> Unit
) {
    val activeSeries = state.activeSeries
    val activeSeason = state.activeSeason

    if (activeSeries == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.empty_seasons_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.empty_seasons_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onNavigateToSeriesTab,
                    modifier = Modifier.testTag("goto_series_tab_button")
                ) {
                    Text(stringResource(R.string.tab_series))
                }
            }
        }
        return
    }

    BackHandler(enabled = activeSeason != null) {
        onBackToSeasons()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Explorer-style Breadcrumb bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (activeSeason != null) onBackToSeasons() else onNavigateToSeriesTab()
                    },
                    modifier = Modifier.testTag("seasons_breadcrumb_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (activeSeason != null) {
                            stringResource(R.string.action_back_to_seasons)
                        } else {
                            stringResource(R.string.action_back_to_series)
                        }
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activeSeason != null) {
                            "${activeSeries.name}  /  ${activeSeason.name}"
                        } else {
                            activeSeries.name
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (activeSeason != null) {
                            "الحلقات (${state.activeEpisodes.size})"
                        } else {
                            "المواسم (${state.activeSeasons.size})"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (activeSeason == null) {
                    val seriesState = state.selection.seriesCheckState(
                        seriesId = activeSeries.id,
                        loadedSeriesEpisodes = state.episodesBySeriesId[activeSeries.id],
                        expectedEpisodeCount = activeSeries.episodeCount
                    )
                    val isResolvingSeries = state.resolvingSelectionIds.contains(activeSeries.id)
                    FilledTonalButton(
                        onClick = { onToggleSeriesSelection(activeSeries) },
                        enabled = !isResolvingSeries,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("select_whole_series_button")
                    ) {
                        if (isResolvingSeries) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.DoneAll,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (seriesState == SelectionCheckState.CHECKED) {
                                    stringResource(R.string.action_deselect_all)
                                } else {
                                    stringResource(R.string.action_select_whole_series)
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }

        if (activeSeason == null) {
            SeasonsListContent(
                state = state,
                imageLoader = imageLoader,
                onOpenSeason = onOpenSeason,
                onToggleSeasonSelection = onToggleSeasonSelection
            )
        } else {
            EpisodesListContent(
                state = state,
                activeSeason = activeSeason,
                imageLoader = imageLoader,
                onSearchChange = onEpisodesSearchChange,
                onToggleSeasonSelection = { onToggleSeasonSelection(activeSeason) },
                onToggleEpisode = onToggleEpisodeSelection,
                onSelectAllVisible = onSelectAllVisibleEpisodes,
                onDeselectVisible = onDeselectAllVisibleEpisodes
            )
        }
    }
}

@Composable
private fun SeasonsListContent(
    state: MainUiState,
    imageLoader: ImageLoader,
    onOpenSeason: (SeasonItem) -> Unit,
    onToggleSeasonSelection: (SeasonItem) -> Unit
) {
    when {
        state.isLoadingSeasons && state.activeSeasons.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        state.activeSeasons.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "لا توجد مواسم متاحة لهذا المسلسل.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        else -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("seasons_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = if (state.selection.hasSelection) 92.dp else 20.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items = state.activeSeasons, key = { it.id }) { season ->
                    val checkState = state.selection.seasonCheckState(
                        seasonId = season.id,
                        loadedSeasonEpisodes = state.episodesBySeasonId[season.id],
                        expectedEpisodeCount = season.episodeCount
                    )
                    val selectedInSeason = state.selection.selectedCountForSeason(season.id)
                    val isResolving = state.resolvingSelectionIds.contains(season.id)
                    val isHighlighted = checkState != SelectionCheckState.UNCHECKED

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isHighlighted) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                        border = BorderStroke(
                            width = if (isHighlighted) 1.5.dp else 1.dp,
                            color = if (isHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSeason(season) }
                            .testTag("season_card_${season.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TriStateCheckControl(
                                checkState = checkState,
                                isLoading = isResolving,
                                onClick = { onToggleSeasonSelection(season) },
                                testTag = "season_checkbox_${season.id}"
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            EmbyPosterThumbnail(
                                posterUrl = season.posterUrl ?: state.activeSeries?.posterUrl,
                                imageLoader = imageLoader,
                                width = 54.dp,
                                height = 78.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = season.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    season.episodeCount?.let { count ->
                                        MetadataPill(text = "$count حلقة", mono = false)
                                    }
                                    if (selectedInSeason > 0) {
                                        MetadataPill(
                                            text = "محدد $selectedInSeason",
                                            highlighted = true,
                                            mono = false
                                        )
                                    }
                                }
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.cd_open_season),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodesListContent(
    state: MainUiState,
    activeSeason: SeasonItem,
    imageLoader: ImageLoader,
    onSearchChange: (String) -> Unit,
    onToggleSeasonSelection: () -> Unit,
    onToggleEpisode: (EpisodeItem) -> Unit,
    onSelectAllVisible: () -> Unit,
    onDeselectVisible: () -> Unit
) {
    val visibleEpisodes = state.activeEpisodes
    val totalInSeason = state.episodesBySeasonId[activeSeason.id]?.size ?: visibleEpisodes.size
    val allVisibleSelected = visibleEpisodes.isNotEmpty() && visibleEpisodes.all {
        state.selection.isEpisodeSelected(it.id)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MediaSearchAndSortBar(
            query = state.episodesSearchQuery,
            placeholder = stringResource(R.string.search_episodes_placeholder),
            onQueryChange = onSearchChange,
            sortOption = null,
            onSortChange = null,
            shownCount = visibleEpisodes.size,
            totalCount = totalInSeason,
            itemTypeLabel = "الحلقات",
            searchTestTag = "episodes_search"
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = allVisibleSelected,
                onClick = { if (allVisibleSelected) onDeselectVisible() else onSelectAllVisible() },
                label = {
                    Text(
                        if (allVisibleSelected) stringResource(R.string.action_deselect_all)
                        else stringResource(R.string.action_select_all)
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (allVisibleSelected) Icons.Filled.Deselect else Icons.Filled.SelectAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                enabled = visibleEpisodes.isNotEmpty(),
                modifier = Modifier.testTag("episodes_select_all_chip")
            )

            FilterChip(
                selected = state.selection.seasonCheckState(
                    seasonId = activeSeason.id,
                    loadedSeasonEpisodes = state.episodesBySeasonId[activeSeason.id],
                    expectedEpisodeCount = activeSeason.episodeCount
                ) == SelectionCheckState.CHECKED,
                onClick = onToggleSeasonSelection,
                label = { Text(stringResource(R.string.action_select_whole_season)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.DoneAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                enabled = totalInSeason > 0,
                modifier = Modifier.testTag("episodes_select_whole_season_chip")
            )
        }

        when {
            state.isLoadingEpisodes && visibleEpisodes.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            visibleEpisodes.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "لا توجد حلقات مطابقة في هذا الموسم.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("episodes_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = if (state.selection.hasSelection) 92.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = visibleEpisodes, key = { it.id }) { episode ->
                        val isSelected = state.selection.isEpisodeSelected(episode.id)
                        EpisodeRowCard(
                            episode = episode,
                            isSelected = isSelected,
                            imageLoader = imageLoader,
                            onToggle = { onToggleEpisode(episode) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: EpisodeItem,
    isSelected: Boolean,
    imageLoader: ImageLoader,
    onToggle: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .testTag("episode_card_${episode.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onToggle() },
                modifier = Modifier.testTag("episode_checkbox_${episode.id}")
            )
            Spacer(modifier = Modifier.width(6.dp))
            EmbyPosterThumbnail(
                posterUrl = episode.posterUrl,
                imageLoader = imageLoader,
                width = 76.dp,
                height = 54.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = episode.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    MetadataPill(
                        text = MediaFormatters.formatEpisodeCode(episode.seasonNumber, episode.episodeNumber),
                        highlighted = true
                    )
                    MetadataPill(text = MediaFormatters.formatFileSize(episode.fileSizeBytes))
                    episode.qualityLabel?.let { quality ->
                        MetadataPill(text = quality)
                    }
                }
            }
        }
    }
}
