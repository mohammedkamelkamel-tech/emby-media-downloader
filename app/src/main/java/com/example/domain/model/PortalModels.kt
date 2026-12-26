package com.example.domain.model

import com.example.data.local.PortalDownloadEntity

enum class AppMode {
    EMBY,
    PORTAL
}

enum class DownloadsSection {
    EMBY_ENGINE,
    PORTAL_MANAGER
}

enum class PortalConnectionStatus {
    UNTESTED,
    TESTING,
    REACHABLE,
    UNREACHABLE
}

/**
 * Result of passively inspecting the Second Estiraha web portal (http://30.10.10.10/).
 * Does NOT assume Emby API; reports only observed HTTP & HTML capabilities available to the user.
 */
data class PortalInspectionReport(
    val testedUrl: String,
    val httpCode: Int,
    val contentType: String?,
    val serverHeader: String?,
    val pageTitle: String?,
    val latencyMs: Long,
    val hasLoginForm: Boolean,
    val hasVideoPlayerTags: Boolean,
    val hasDirectMediaLinks: Boolean,
    val detectedLinksCount: Int = 0,
    val hasSessionCookies: Boolean = false,
    val checkedAtMillis: Long = System.currentTimeMillis()
) {
    val capabilitySummary: String
        get() {
            val hints = mutableListOf<String>()
            if (hasLoginForm) hints += "نموذج تسجيل دخول ويب"
            if (hasVideoPlayerTags) hints += "مشغل فيديو HTML5"
            if (hasDirectMediaLinks || detectedLinksCount > 0) hints += "روابط تنزيل مباشر"
            if (hints.isEmpty()) hints += "تصفح بوابة ويب قياسية (WebView)"
            return hints.joinToString(" • ")
        }
}

enum class PortalDownloadStatus(val raw: String) {
    PENDING(PortalDownloadEntity.STATUS_PENDING),
    RUNNING(PortalDownloadEntity.STATUS_RUNNING),
    PAUSED(PortalDownloadEntity.STATUS_PAUSED),
    SUCCESSFUL(PortalDownloadEntity.STATUS_SUCCESSFUL),
    FAILED(PortalDownloadEntity.STATUS_FAILED),
    CANCELED(PortalDownloadEntity.STATUS_CANCELED);

    companion object {
        fun fromRaw(value: String?): PortalDownloadStatus {
            return entries.firstOrNull { it.raw.equals(value, ignoreCase = true) } ?: PENDING
        }
    }
}

data class DetectedPortalMedia(
    val url: String,
    val displayTitle: String,
    val suggestedFileName: String,
    val mimeType: String?,
    val refererUrl: String?,
    val detectedAt: Long = System.currentTimeMillis()
)

data class PortalDownloadItem(
    val systemDownloadId: Long,
    val title: String,
    val fileName: String,
    val sourceUrl: String,
    val refererUrl: String? = null,
    val mimeType: String? = null,
    val status: PortalDownloadStatus = PortalDownloadStatus.PENDING,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val localUri: String = "",
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = when {
            status == PortalDownloadStatus.SUCCESSFUL -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}
