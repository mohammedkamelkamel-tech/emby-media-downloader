package com.example.security

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UrlValidator {
    const val DEFAULT_SERVER_URL = "http://30.30.30.30:8096"

    /**
     * Validates and normalizes an Emby server URL.
     * Allows only http:// or https:// schemes with a non-blank host and strips trailing slashes.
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
            // Never allow credentials embedded inside URLs
            return null
        }
        return parsed.newBuilder()
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .trimEnd('/')
    }
}
