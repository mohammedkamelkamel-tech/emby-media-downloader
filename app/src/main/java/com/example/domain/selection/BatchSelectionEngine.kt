package com.example.domain.selection

import com.example.domain.model.CopyQueueItem
import com.example.domain.model.EpisodeItem
import com.example.domain.model.MediaSortOption
import com.example.domain.model.MovieItem
import com.example.domain.model.SelectionCheckState
import com.example.domain.model.SeriesItem

/**
 * Immutable Windows-Explorer-style batch selection engine.
 * Supports individual movies/episodes, select all/none, entire seasons,
 * entire series, multiple series, all movies, and deduplicated copy queue generation.
 */
data class BatchSelectionState(
    val selectedMovies: Map<String, MovieItem> = emptyMap(),
    val selectedEpisodes: Map<String, EpisodeItem> = emptyMap()
) {
    val selectedMovieCount: Int get() = selectedMovies.size
    val selectedEpisodeCount: Int get() = selectedEpisodes.size
    val totalSelectedCount: Int get() = selectedMovies.size + selectedEpisodes.size
    val hasSelection: Boolean get() = totalSelectedCount > 0

    val totalEstimatedBytes: Long
        get() {
            val movieBytes = selectedMovies.values.sumOf { it.fileSizeBytes ?: 0L }
            val episodeBytes = selectedEpisodes.values.sumOf { it.fileSizeBytes ?: 0L }
            return movieBytes + episodeBytes
        }

    fun isMovieSelected(movieId: String): Boolean = selectedMovies.containsKey(movieId)

    fun isEpisodeSelected(episodeId: String): Boolean = selectedEpisodes.containsKey(episodeId)

    fun selectedCountForSeason(seasonId: String): Int =
        selectedEpisodes.values.count { it.seasonId == seasonId }

    fun selectedCountForSeries(seriesId: String): Int =
        selectedEpisodes.values.count { it.seriesId == seriesId }

    fun seasonCheckState(
        seasonId: String,
        loadedSeasonEpisodes: List<EpisodeItem>?,
        expectedEpisodeCount: Int?
    ): SelectionCheckState {
        if (!loadedSeasonEpisodes.isNullOrEmpty()) {
            val selectedCount = loadedSeasonEpisodes.count { selectedEpisodes.containsKey(it.id) }
            return when {
                selectedCount == 0 -> SelectionCheckState.UNCHECKED
                selectedCount >= loadedSeasonEpisodes.size -> SelectionCheckState.CHECKED
                else -> SelectionCheckState.INDETERMINATE
            }
        }
        val selectedCount = selectedCountForSeason(seasonId)
        if (selectedCount == 0) return SelectionCheckState.UNCHECKED
        if (expectedEpisodeCount != null && expectedEpisodeCount > 0 && selectedCount >= expectedEpisodeCount) {
            return SelectionCheckState.CHECKED
        }
        return SelectionCheckState.INDETERMINATE
    }

    fun seriesCheckState(
        seriesId: String,
        loadedSeriesEpisodes: List<EpisodeItem>?,
        expectedEpisodeCount: Int?
    ): SelectionCheckState {
        if (!loadedSeriesEpisodes.isNullOrEmpty()) {
            val selectedCount = loadedSeriesEpisodes.count { selectedEpisodes.containsKey(it.id) }
            return when {
                selectedCount == 0 -> SelectionCheckState.UNCHECKED
                selectedCount >= loadedSeriesEpisodes.size -> SelectionCheckState.CHECKED
                else -> SelectionCheckState.INDETERMINATE
            }
        }
        val selectedCount = selectedCountForSeries(seriesId)
        if (selectedCount == 0) return SelectionCheckState.UNCHECKED
        if (expectedEpisodeCount != null && expectedEpisodeCount > 0 && selectedCount >= expectedEpisodeCount) {
            return SelectionCheckState.CHECKED
        }
        return SelectionCheckState.INDETERMINATE
    }

    fun toggleMovie(movie: MovieItem): BatchSelectionState {
        val next = selectedMovies.toMutableMap()
        if (next.containsKey(movie.id)) {
            next.remove(movie.id)
        } else {
            next[movie.id] = movie
        }
        return copy(selectedMovies = next)
    }

    fun selectMovies(movies: Collection<MovieItem>): BatchSelectionState {
        if (movies.isEmpty()) return this
        val next = selectedMovies.toMutableMap()
        movies.forEach { next[it.id] = it }
        return copy(selectedMovies = next)
    }

    fun deselectMovies(movieIds: Collection<String>): BatchSelectionState {
        if (movieIds.isEmpty()) return this
        val next = selectedMovies.toMutableMap()
        movieIds.forEach { next.remove(it) }
        return copy(selectedMovies = next)
    }

    fun toggleEpisode(episode: EpisodeItem): BatchSelectionState {
        val next = selectedEpisodes.toMutableMap()
        if (next.containsKey(episode.id)) {
            next.remove(episode.id)
        } else {
            next[episode.id] = episode
        }
        return copy(selectedEpisodes = next)
    }

    fun selectEpisodes(episodes: Collection<EpisodeItem>): BatchSelectionState {
        if (episodes.isEmpty()) return this
        val next = selectedEpisodes.toMutableMap()
        episodes.forEach { next[it.id] = it }
        return copy(selectedEpisodes = next)
    }

    fun deselectEpisodes(episodeIds: Collection<String>): BatchSelectionState {
        if (episodeIds.isEmpty()) return this
        val next = selectedEpisodes.toMutableMap()
        episodeIds.forEach { next.remove(it) }
        return copy(selectedEpisodes = next)
    }

    fun deselectSeason(seasonId: String): BatchSelectionState {
        val filtered = selectedEpisodes.filterValues { it.seasonId != seasonId }
        return copy(selectedEpisodes = filtered)
    }

    fun deselectSeries(seriesId: String): BatchSelectionState {
        val filtered = selectedEpisodes.filterValues { it.seriesId != seriesId }
        return copy(selectedEpisodes = filtered)
    }

    fun clearAll(): BatchSelectionState = BatchSelectionState()

    /**
     * Produces a deduplicated, cleanly ordered copy queue ready for SQLite storage and Phase 3.
     */
    fun buildAggregatedCopyQueue(): List<CopyQueueItem> {
        val movieQueue = selectedMovies.values
            .sortedBy { it.name.lowercase() }
            .map { movie ->
                CopyQueueItem(
                    embyItemId = movie.id,
                    title = movie.name,
                    isMovie = true,
                    fileSizeBytes = movie.fileSizeBytes,
                    qualityLabel = movie.qualityLabel,
                    container = movie.container,
                    posterUrl = movie.posterUrl
                )
            }

        val episodeQueue = selectedEpisodes.values
            .sortedWith(
                compareBy<EpisodeItem>(
                    { it.seriesName.lowercase() },
                    { it.seasonNumber ?: Int.MAX_VALUE },
                    { it.episodeNumber ?: Int.MAX_VALUE },
                    { it.name.lowercase() }
                )
            )
            .map { ep ->
                CopyQueueItem(
                    embyItemId = ep.id,
                    title = ep.name,
                    isMovie = false,
                    seriesId = ep.seriesId,
                    seriesName = ep.seriesName,
                    seasonId = ep.seasonId,
                    seasonNumber = ep.seasonNumber,
                    episodeNumber = ep.episodeNumber,
                    fileSizeBytes = ep.fileSizeBytes,
                    qualityLabel = ep.qualityLabel,
                    container = ep.container,
                    posterUrl = ep.posterUrl
                )
            }

        // Deduplicate by Emby Item ID while keeping deterministic ordering
        return (movieQueue + episodeQueue).distinctBy { it.embyItemId }
    }
}

object LibraryFilterSort {
    fun filterAndSortMovies(
        movies: List<MovieItem>,
        query: String,
        sortOption: MediaSortOption
    ): List<MovieItem> {
        val q = query.trim()
        val filtered = if (q.isEmpty()) {
            movies
        } else {
            movies.filter { it.name.contains(q, ignoreCase = true) }
        }
        return when (sortOption) {
            MediaSortOption.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            MediaSortOption.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            MediaSortOption.DATE_DESC -> filtered.sortedByDescending { it.dateCreatedIso.orEmpty() }
            MediaSortOption.DATE_ASC -> filtered.sortedBy { it.dateCreatedIso.orEmpty() }
        }
    }

    fun filterAndSortSeries(
        series: List<SeriesItem>,
        query: String,
        sortOption: MediaSortOption
    ): List<SeriesItem> {
        val q = query.trim()
        val filtered = if (q.isEmpty()) {
            series
        } else {
            series.filter { it.name.contains(q, ignoreCase = true) }
        }
        return when (sortOption) {
            MediaSortOption.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            MediaSortOption.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            MediaSortOption.DATE_DESC -> filtered.sortedByDescending { it.dateCreatedIso.orEmpty() }
            MediaSortOption.DATE_ASC -> filtered.sortedBy { it.dateCreatedIso.orEmpty() }
        }
    }

    fun filterEpisodes(
        episodes: List<EpisodeItem>,
        query: String
    ): List<EpisodeItem> {
        val q = query.trim()
        val filtered = if (q.isEmpty()) {
            episodes
        } else {
            episodes.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.episodeNumber?.toString() == q
            }
        }
        return filtered.sortedWith(
            compareBy<EpisodeItem>(
                { it.seasonNumber ?: Int.MAX_VALUE },
                { it.episodeNumber ?: Int.MAX_VALUE },
                { it.name.lowercase() }
            )
        )
    }
}
