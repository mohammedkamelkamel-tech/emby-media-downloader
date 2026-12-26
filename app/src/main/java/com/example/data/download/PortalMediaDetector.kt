package com.example.data.download

import com.example.domain.download.DownloadPathOrganizer
import com.example.security.UrlValidator
import java.net.URLDecoder
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Passively inspects portal navigation / media resource URLs to identify downloadable video files
 * without assuming any proprietary backend API or altering portal behavior.
 */
object PortalMediaDetector {
    private val DIRECT_VIDEO_EXTENSIONS = setOf("mp4", "mkv", "m4v", "webm", "mov", "avi")

    fun isDirectVideoUrl(rawUrl: String): Boolean {
        val valid = UrlValidator.validateWebOrDownloadUrl(rawUrl) ?: return false
        val parsed = valid.toHttpUrlOrNull() ?: return false
        val lastSegment = parsed.pathSegments.lastOrNull().orEmpty()
        val ext = lastSegment.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext in DIRECT_VIDEO_EXTENSIONS) return true

        // Check query parameters that sometimes carry a filename or format
        val formatParam = parsed.queryParameter("format")?.lowercase(Locale.US)
        if (formatParam in DIRECT_VIDEO_EXTENSIONS) return true
        return false
    }

    fun isDownloadableMimeType(mimeType: String?): Boolean {
        if (mimeType.isNullOrBlank()) return false
        val lower = mimeType.lowercase(Locale.US)
        return lower.startsWith("video/") ||
            lower == "application/octet-stream" ||
            lower == "application/x-matroska"
    }

    fun buildSafeFileName(
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null,
        fallbackTitle: String? = null
    ): String {
        val dispositionName = extractFileNameFromDisposition(contentDisposition)
        val urlSegmentName = url.toHttpUrlOrNull()
            ?.pathSegments
            ?.lastOrNull { it.isNotBlank() }
            ?.let { raw -> runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }

        val candidate = when {
            !dispositionName.isNullOrBlank() -> dispositionName
            !urlSegmentName.isNullOrBlank() && urlSegmentName.contains('.') -> urlSegmentName
            !fallbackTitle.isNullOrBlank() -> fallbackTitle
            else -> "estiraha_video_${System.currentTimeMillis()}"
        }

        val rawDot = candidate.lastIndexOf('.')
        val (baseRaw, extRaw) = if (rawDot > 0 && rawDot < candidate.length - 1) {
            candidate.substring(0, rawDot) to candidate.substring(rawDot + 1)
        } else {
            candidate to extensionFromMimeType(mimeType)
        }

        val safeBase = DownloadPathOrganizer.sanitizeSegment(baseRaw, fallback = "estiraha_video")
        val safeExt = DownloadPathOrganizer.sanitizeExtension(extRaw ?: "mp4")
        return "$safeBase.$safeExt"
    }

    private fun extractFileNameFromDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            val encoded = utf8Match.groupValues[1].trim()
            return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
        }
        val basicMatch = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)
        return basicMatch?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extensionFromMimeType(mimeType: String?): String? {
        val lower = mimeType?.lowercase(Locale.US) ?: return null
        return when {
            lower.contains("mp4") -> "mp4"
            lower.contains("matroska") || lower.contains("mkv") -> "mkv"
            lower.contains("webm") -> "webm"
            lower.contains("quicktime") -> "mov"
            lower.contains("x-msvideo") || lower.contains("avi") -> "avi"
            else -> null
        }
    }
}
