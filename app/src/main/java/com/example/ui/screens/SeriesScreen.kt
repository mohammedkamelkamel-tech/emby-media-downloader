package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.example.domain.model.MediaSortOption
import com.example.domain.model.SelectionCheckState
import com.example.domain.model.SeriesItem
import com.example.ui.MainUiState
import com.example.ui.components.EmbyPosterThumbnail
import com.example.ui.components.MediaSearchAndSortBar
import com.example.ui.components.MetadataPill
import com.example.ui.components.TriStateCheckControl

@Composable
fun SeriesScreen(
    state: MainUiState,
    imageLoader: ImageLoader,
    onSearchChange: (String) -> Unit,
    onSortChange: (MediaSortOption) -> Unit,
    onOpenSeries: (SeriesItem) -> Unit,
    onToggleSeriesSelection: (SeriesItem) -> Unit,
    onSelectAllVisibleSeries: () -> Unit,
    onDeselectAllVisibleSeries: () -> Unit
) {
    val visibleSeries = state.filteredSeries
    val allVisibleChecked = visibleSeries.isNotEmpty() && visibleSeries.all { series ->
        state.selection.seriesCheckState(
            seriesId = series.id,
            loadedSeriesEpisodes = state.episodesBySeriesId[series.id],
            expectedEpisodeCount = series.episodeCount
        ) == SelectionCheckState.CHECKED
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MediaSearchAndSortBar(
            query = state.seriesSearchQuery,
            placeholder = stringResource(R.string.search_series_placeholder),
            onQueryChange = onSearchChange,
            sortOption = state.seriesSortOption,
            onSortChange = onSortChange,
            shownCount = visibleSeries.size,
            totalCount = state.allSeries.size,
            itemTypeLabel = stringResource(R.string.tab_series),
            searchTestTag = "series_search"
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = allVisibleChecked,
                onClick = {
                    if (allVisibleChecked) onDeselectAllVisibleSeries() else onSelectAllVisibleSeries()
                },
                label = {
                    Text(
                        if (allVisibleChecked) stringResource(R.string.action_deselect_all)
                        else stringResource(R.string.action_select_all)
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (allVisibleChecked) Icons.Filled.Deselect else Icons.Filled.SelectAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                enabled = visibleSeries.isNotEmpty() && state.resolvingSelectionIds.isEmpty(),
                modifier = Modifier.testTag("series_select_all_chip")
            )
        }

        when {
            state.isLoadingSeries && state.allSeries.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "جارٍ جلب قائمة المسلسلات من Emby…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            visibleSeries.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tv,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.empty_series_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("series_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = if (state.selection.hasSelection) 92.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = visibleSeries, key = { it.id }) { series ->
                        val checkState = state.selection.seriesCheckState(
                            seriesId = series.id,
                            loadedSeriesEpisodes = state.episodesBySeriesId[series.id],
                            expectedEpisodeCount = series.episodeCount
                        )
                        val selectedCount = state.selection.selectedCountForSeries(series.id)
                        val isResolving = state.resolvingSelectionIds.contains(series.id)

                        SeriesRowCard(
                            series = series,
                            checkState = checkState,
                            selectedEpisodeCount = selectedCount,
                            isResolving = isResolving,
                            imageLoader = imageLoader,
                            onOpenSeries = { onOpenSeries(series) },
                            onToggleSeries = { onToggleSeriesSelection(series) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesRowCard(
    series: SeriesItem,
    checkState: SelectionCheckState,
    selectedEpisodeCount: Int,
    isResolving: Boolean,
    imageLoader: ImageLoader,
    onOpenSeries: () -> Unit,
    onToggleSeries: () -> Unit
) {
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
            .clickable(onClick = onOpenSeries)
            .testTag("series_card_${series.id}")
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
                onClick = onToggleSeries,
                testTag = "series_checkbox_${series.id}"
            )
            Spacer(modifier = Modifier.width(6.dp))
            EmbyPosterThumbnail(
                posterUrl = series.posterUrl,
                imageLoader = imageLoader,
                width = 58.dp,
                height = 84.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = series.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    series.productionYear?.let { year ->
                        MetadataPill(text = year.toString())
                    }
                    series.seasonCount?.let { count ->
                        MetadataPill(text = "$count مواسم", mono = false)
                    }
                    series.episodeCount?.let { count ->
                        MetadataPill(text = "$count حلقة", mono = false)
                    }
                    if (selectedEpisodeCount > 0) {
                        MetadataPill(
                            text = "محدد $selectedEpisodeCount",
                            highlighted = true,
                            mono = false
                        )
                    }
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.cd_open_series),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
