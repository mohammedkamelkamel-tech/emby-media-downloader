package com.example.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AppTab {
    SOURCES,
    PORTAL,
    MOVIES,
    SERIES,
    SEASONS_EPISODES,
    DOWNLOADS,
    SETTINGS
}

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    REAUTHENTICATING,
    SESSION_EXPIRED
}

enum class MediaSortOption {
    NAME_ASC,
    NAME_DESC,
    DATE_DESC,
    DATE_ASC
}

enum class SelectionCheckState {
    UNCHECKED,
    INDETERMINATE,
    CHECKED
}

enum class DownloadStatus(val raw: String) {
    PREPARED("PREPARED"),
    QUEUED("QUEUED"),
    DOWNLOADING("DOWNLOADING"),
    PAUSED("PAUSED"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    CANCELED("CANCELED");

    companion object {
        fun fromRaw(value: String?): DownloadStatus {
            return entries.firstOrNull { it.raw.equals(value, ignoreCase = true) } ?: PREPARED
        }
    }
}

enum class DownloadHistoryFilter {
    ALL,
    ACTIVE,
    PAUSED,
    COMPLETED,
    FAILED
}

data class LiveDownloadMetrics(
    val embyItemId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long?,
    val supportsResume: Boolean
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

data class StorageSpaceInfo(
    val displayPath: String,
    val availableBytes: Long,
    val totalBytes: Long,
    val isExternalSaf: Boolean
)

data class EmbySession(
    val serverUrl: String,
    val serverId: String,
    val serverName: String,
    val userId: String,
    val userName: String,
    val accessToken: String
) {
    /** Never leak the accessToken via toString() in logs or crash traces. */
    override fun toString(): String =
        "EmbySession(serverUrl=$serverUrl, serverName=$serverName, userId=$userId, userName=$userName, token=[REDACTED])"
}

data class ServerPublicInfo(
    val serverName: String,
    val version: String,
    val serverId: String
)

data class MovieItem(
    val id: String,
    val name: String,
    val productionYear: Int?,
    val dateCreatedIso: String?,
    val fileSizeBytes: Long?,
    val qualityLabel: String?,
    val container: String?,
    val posterUrl: String?,
    val overview: String?
)

data class SeriesItem(
    val id: String,
    val name: String,
    val productionYear: Int?,
    val dateCreatedIso: String?,
    val seasonCount: Int?,
    val episodeCount: Int?,
    val posterUrl: String?,
    val overview: String?
)

data class SeasonItem(
    val id: String,
    val seriesId: String,
    val seriesName: String,
    val name: String,
    val seasonNumber: Int?,
    val episodeCount: Int?,
    val posterUrl: String?
)

data class EpisodeItem(
    val id: String,
    val seriesId: String,
    val seriesName: String,
    val seasonId: String,
    val seasonName: String,
    val name: String,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val dateCreatedIso: String?,
    val fileSizeBytes: Long?,
    val qualityLabel: String?,
    val container: String?,
    val posterUrl: String?
)

data class CopyQueueItem(
    val embyItemId: String,
    val title: String,
    val isMovie: Boolean,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val fileSizeBytes: Long? = null,
    val qualityLabel: String? = null,
    val container: String? = null,
    val posterUrl: String? = null,
    val status: String = DownloadStatus.PREPARED.raw,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val relativePath: String = "",
    val destinationUri: String = "",
    val errorMessage: String? = null,
    val verifiedIntegrity: Boolean = false,
    val completedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val downloadStatus: DownloadStatus
        get() = DownloadStatus.fromRaw(status)

    val effectiveTotalBytes: Long
        get() = when {
            totalBytes > 0L -> totalBytes
            (fileSizeBytes ?: 0L) > 0L -> fileSizeBytes ?: 0L
            else -> 0L
        }
}

object MediaFormatters {
    fun formatFileSize(bytes: Long?): String {
        if (bytes == null || bytes <= 0L) return "غير متوفر"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val tb = gb * 1024.0
        return when {
            bytes >= tb -> String.format(Locale.US, "%.2f TB", bytes / tb)
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytesPerSec >= mb -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / mb)
            bytesPerSec >= kb -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / kb)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatEta(seconds: Long?): String {
        if (seconds == null || seconds < 0L) return "--:--"
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatTimestamp(epochMillis: Long?): String {
        if (epochMillis == null || epochMillis <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
        return sdf.format(Date(epochMillis))
    }

    fun formatEpisodeCode(seasonNumber: Int?, episodeNumber: Int?): String {
        val s = seasonNumber?.let { String.format(Locale.US, "S%02d", it) } ?: "S--"
        val e = episodeNumber?.let { String.format(Locale.US, "E%02d", it) } ?: "E--"
        return "$s$e"
    }

    fun formatQuality(width: Int?, height: Int?, codec: String?, container: String?): String? {
        val resolution = when {
            height != null && height >= 2000 || width != null && width >= 3800 -> "4K UHD"
            height != null && height >= 1000 || width != null && width >= 1900 -> "1080p"
            height != null && height >= 680 || width != null && width >= 1200 -> "720p"
            height != null && height >= 440 -> "480p"
            height != null && height > 0 -> "${height}p"
            else -> null
        }
        val cleanCodec = codec?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val cleanContainer = container?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val parts = listOfNotNull(resolution, cleanCodec ?: cleanContainer)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    }
}
