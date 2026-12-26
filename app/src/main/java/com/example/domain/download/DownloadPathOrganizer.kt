package com.example.domain.download

import com.example.domain.model.CopyQueueItem
import java.util.Locale

data class OrganizedDownloadPath(
    val directories: List<String>,
    val fileName: String,
    val extension: String
) {
    val relativePath: String
        get() = (directories + fileName).joinToString("/")

    val partFileName: String
        get() = "$fileName.part"
}

/**
 * Organizes Emby downloads into clean, portable folder trees:
 * - Movies/<Movie Name>/<Movie Name>.<ext>
 * - TV Shows/<Series Name>/Season 01/S01E01.<ext>
 *
 * Strictly sanitizes path segments to prevent path traversal and invalid filesystem characters.
 */
object DownloadPathOrganizer {
    private val INVALID_CHARS_REGEX = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val MULTIPLE_SPACES_REGEX = Regex("\\s+")
    private val FILENAME_STAR_REGEX = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
    private val FILENAME_REGEX = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)

    fun organize(
        item: CopyQueueItem,
        contentDisposition: String? = null
    ): OrganizedDownloadPath {
        val serverExtension = extractExtensionFromContentDisposition(contentDisposition)
        val extension = sanitizeExtension(serverExtension ?: item.container)

        return if (item.isMovie) {
            val safeMovieName = sanitizeSegment(item.title, fallback = "Movie_${item.embyItemId}")
            OrganizedDownloadPath(
                directories = listOf("Movies", safeMovieName),
                fileName = "$safeMovieName.$extension",
                extension = extension
            )
        } else {
            val safeSeriesName = sanitizeSegment(
                item.seriesName?.takeIf { it.isNotBlank() } ?: item.title,
                fallback = "Series_${item.seriesId ?: item.embyItemId}"
            )
            val seasonNum = (item.seasonNumber ?: 1).coerceAtLeast(0)
            val episodeNum = (item.episodeNumber ?: 1).coerceAtLeast(0)
            val seasonFolder = String.format(Locale.US, "Season %02d", seasonNum)
            val episodeCode = String.format(Locale.US, "S%02dE%02d", seasonNum, episodeNum)

            OrganizedDownloadPath(
                directories = listOf("TV Shows", safeSeriesName, seasonFolder),
                fileName = "$episodeCode.$extension",
                extension = extension
            )
        }
    }

    fun extractExtensionFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val rawName = FILENAME_STAR_REGEX.find(header)?.groupValues?.getOrNull(1)
            ?: FILENAME_REGEX.find(header)?.groupValues?.getOrNull(1)
            ?: return null
        val cleaned = rawName.trim().substringAfterLast('/').substringAfterLast('\\')
        val dotIndex = cleaned.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= cleaned.length - 1) return null
        return cleaned.substring(dotIndex + 1)
    }

    fun sanitizeSegment(raw: String, fallback: String): String {
        val cleaned = raw
            .replace("..", "")
            .replace(INVALID_CHARS_REGEX, " ")
            .replace(MULTIPLE_SPACES_REGEX, " ")
            .trim()
            .trim('.')
            .take(120)
        return cleaned.ifBlank { fallback }
    }

    fun sanitizeExtension(raw: String?): String {
        val ext = raw.orEmpty()
            .trim()
            .removePrefix(".")
            .lowercase(Locale.US)
            .filter { it.isLetterOrDigit() }
            .take(8)
        return ext.ifBlank { "mp4" }
    }
}
