package com.example.security

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UrlValidator {
    const val DEFAULT_SERVER_URL = "http://30.30.30.30:8096"
    const val DEFAULT_PORTAL_URL = "http://30.10.10.10/"

    /**
     * Validates and normalizes an Emby server URL (no trailing slash).
     * Allows only http:// or https:// schemes with a non-blank host and no embedded credentials.
     */
    fun normalizeOrNull(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        if (parsed.host.isBlank()) return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return null
        }
        return parsed.newBuilder()
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .trimEnd('/')
    }

    /**
     * Validates a web portal or direct media download URL (preserves path & query string for media tokens/sessions).
     * Strictly restricts schemes to http:// or https:// and blocks embedded URL credentials.
     */
    fun validateWebOrDownloadUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        if (parsed.host.isBlank()) return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return null
        }
        return parsed.toString()
    }

    /**
     * Normalizes the portal home URL (keeps trailing slash for root URLs like http://30.10.10.10/).
     * Accepts bare LAN hosts (e.g. 30.10.10.10) by prepending http:// only when no scheme separator
     * exists, while strictly rejecting non-http(s) schemes such as javascript:, file:, or smb:.
     */
    fun normalizePortalHomeUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (!trimmed.contains("://") && !trimmed.contains(':')) {
            "http://$trimmed"
        } else {
            trimmed
        }
        val valid = validateWebOrDownloadUrl(candidate) ?: return null
        val parsed = valid.toHttpUrlOrNull() ?: return null
        return parsed.newBuilder()
            .fragment(null)
            .build()
            .toString()
    }

    fun isSameOriginOrHost(urlA: String?, urlB: String?): Boolean {
        if (urlA.isNullOrBlank() || urlB.isNullOrBlank()) return false
        val a = urlA.toHttpUrlOrNull() ?: return false
        val b = urlB.toHttpUrlOrNull() ?: return false
        return a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port
    }
}
