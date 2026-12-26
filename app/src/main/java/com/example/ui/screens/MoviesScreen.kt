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
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import com.example.domain.model.MediaFormatters
import com.example.domain.model.MediaSortOption
import com.example.domain.model.MovieItem
import com.example.ui.MainUiState
import com.example.ui.components.EmbyPosterThumbnail
import com.example.ui.components.MediaSearchAndSortBar
import com.example.ui.components.MetadataPill

@Composable
fun MoviesScreen(
    state: MainUiState,
    imageLoader: ImageLoader,
    onSearchChange: (String) -> Unit,
    onSortChange: (MediaSortOption) -> Unit,
    onToggleMovie: (MovieItem) -> Unit,
    onSelectAllVisible: () -> Unit,
    onDeselectVisible: () -> Unit,
    onSelectAllMovies: () -> Unit
) {
    val visibleMovies = state.filteredMovies
    val allVisibleSelected = visibleMovies.isNotEmpty() && visibleMovies.all { state.selection.isMovieSelected(it.id) }

    Column(modifier = Modifier.fillMaxSize()) {
        MediaSearchAndSortBar(
            query = state.moviesSearchQuery,
            placeholder = stringResource(R.string.search_movies_placeholder),
            onQueryChange = onSearchChange,
            sortOption = state.moviesSortOption,
            onSortChange = onSortChange,
            shownCount = visibleMovies.size,
            totalCount = state.allMovies.size,
            itemTypeLabel = stringResource(R.string.tab_movies),
            searchTestTag = "movies_search"
        )

        // Explorer-style batch toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = allVisibleSelected,
                onClick = {
                    if (allVisibleSelected) onDeselectVisible() else onSelectAllVisible()
                },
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
                enabled = visibleMovies.isNotEmpty(),
                modifier = Modifier.testTag("movies_select_all_visible_chip")
            )

            FilterChip(
                selected = state.allMovies.isNotEmpty() && state.selection.selectedMovieCount == state.allMovies.size,
                onClick = onSelectAllMovies,
                label = { Text("${stringResource(R.string.action_select_all_movies)} (${state.allMovies.size})") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.DoneAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                enabled = state.allMovies.isNotEmpty(),
                modifier = Modifier.testTag("movies_select_all_library_chip")
            )
        }

        when {
            state.isLoadingMovies && state.allMovies.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "جارٍ جلب قائمة الأفلام من Emby…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            visibleMovies.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocalMovies,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.empty_movies_title),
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
                        .testTag("movies_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = if (state.selection.hasSelection) 92.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = visibleMovies, key = { it.id }) { movie ->
                        val isSelected = state.selection.isMovieSelected(movie.id)
                        MovieRowCard(
                            movie = movie,
                            isSelected = isSelected,
                            imageLoader = imageLoader,
                            onToggle = { onToggleMovie(movie) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MovieRowCard(
    movie: MovieItem,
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
            .testTag("movie_card_${movie.id}")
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
                modifier = Modifier.testTag("movie_checkbox_${movie.id}")
            )
            Spacer(modifier = Modifier.width(6.dp))
            EmbyPosterThumbnail(
                posterUrl = movie.posterUrl,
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
                    text = movie.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    movie.productionYear?.let { year ->
                        MetadataPill(text = year.toString())
                    }
                    movie.qualityLabel?.let { quality ->
                        MetadataPill(text = quality, highlighted = true)
                    }
                    MetadataPill(text = MediaFormatters.formatFileSize(movie.fileSizeBytes))
                }
            }
        }
    }
}
