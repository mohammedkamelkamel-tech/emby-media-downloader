package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.security.UrlValidator
import java.util.UUID

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val serverUrl: String = UrlValidator.DEFAULT_SERVER_URL,
    val username: String = "",
    /** Encrypted via Android Keystore AES-GCM; never stores plaintext passwords. */
    val encryptedPassword: String = "",
    val rememberPassword: Boolean = true,
    val deviceId: String = UUID.randomUUID().toString(),
    val lastServerName: String = "",
    val maxConcurrentDownloads: Int = DEFAULT_CONCURRENCY,
    val downloadTreeUri: String = "",
    val downloadDisplayPath: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val SINGLETON_ID = 1
        const val DEFAULT_CONCURRENCY = 2
    }
}

@Entity(tableName = "download_records")
data class DownloadRecordEntity(
    @PrimaryKey val embyItemId: String,
    val title: String,
    val mediaType: String, // "Movie" or "Episode"
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val fileSizeBytes: Long? = null,
    val qualityLabel: String? = null,
    val container: String? = null,
    val posterUrl: String? = null,
    val status: String = STATUS_PREPARED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val relativePath: String = "",
    val destinationUri: String = "",
    val errorMessage: String? = null,
    val verifiedIntegrity: Boolean = false,
    val completedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_MOVIE = "Movie"
        const val TYPE_EPISODE = "Episode"

        const val STATUS_PREPARED = "PREPARED"
        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_DOWNLOADING = "DOWNLOADING"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELED = "CANCELED"
    }
}
