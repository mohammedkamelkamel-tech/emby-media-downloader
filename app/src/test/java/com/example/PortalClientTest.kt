package com.example

import com.example.data.download.PortalMediaDetector
import com.example.security.UrlValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalClientTest {

    @Test
    fun urlValidator_acceptsDefaultEstirahaPortalAndBlocksUnsafeSchemes() {
        assertEquals("http://30.10.10.10/", UrlValidator.DEFAULT_PORTAL_URL)
        assertEquals("http://30.10.10.10/", UrlValidator.normalizePortalHomeUrl("30.10.10.10"))
        assertEquals("http://30.10.10.10/", UrlValidator.normalizePortalHomeUrl("http://30.10.10.10/"))
        assertEquals(
            "http://30.10.10.10/movies/item.mp4",
            UrlValidator.validateWebOrDownloadUrl("http://30.10.10.10/movies/item.mp4")
        )

        // Block dangerous schemes and embedded credentials
        assertNull(UrlValidator.validateWebOrDownloadUrl("javascript:alert(1)"))
        assertNull(UrlValidator.validateWebOrDownloadUrl("file:///etc/passwd"))
        assertNull(UrlValidator.validateWebOrDownloadUrl("content://com.example/secret"))
        assertNull(UrlValidator.validateWebOrDownloadUrl("smb://30.10.10.10/share/movie.mp4"))
        assertNull(UrlValidator.validateWebOrDownloadUrl("http://user:pass@30.10.10.10/"))
    }

    @Test
    fun urlValidator_sameOriginOrHostPreventsCookieLeakage() {
        assertTrue(
            UrlValidator.isSameOriginOrHost(
                "http://30.10.10.10/videos/movie.mp4",
                "http://30.10.10.10/"
            )
        )
        assertFalse(
            UrlValidator.isSameOriginOrHost(
                "http://evil.example.com/movie.mp4",
                "http://30.10.10.10/"
            )
        )
        assertFalse(
            UrlValidator.isSameOriginOrHost(
                "https://30.10.10.10/movie.mp4",
                "http://30.10.10.10/"
            )
        )
    }

    @Test
    fun portalMediaDetector_identifiesDirectVideosAndSanitizesFilenames() {
        assertTrue(PortalMediaDetector.isDirectVideoUrl("http://30.10.10.10/media/film_1080p.mp4"))
        assertTrue(PortalMediaDetector.isDirectVideoUrl("http://30.10.10.10/series/ep01.mkv?token=abc"))
        assertFalse(PortalMediaDetector.isDirectVideoUrl("http://30.10.10.10/index.html"))
        assertFalse(PortalMediaDetector.isDirectVideoUrl("javascript:void(0)"))

        val fromDisposition = PortalMediaDetector.buildSafeFileName(
            url = "http://30.10.10.10/download?id=55",
            contentDisposition = "attachment; filename=\"../../escape/Movie Name.mkv\"",
            mimeType = "video/x-matroska"
        )
        assertFalse(fromDisposition.contains(".."))
        assertFalse(fromDisposition.contains("/"))
        assertFalse(fromDisposition.contains("\\"))
        assertTrue(fromDisposition.endsWith(".mkv"))

        val arabicTitle = PortalMediaDetector.buildSafeFileName(
            url = "http://30.10.10.10/stream?id=7",
            contentDisposition = null,
            mimeType = "video/mp4",
            fallbackTitle = "مسلسل الاستراحة - الحلقة 1"
        )
        assertNotNull(arabicTitle)
        assertTrue(arabicTitle.endsWith(".mp4"))
    }
}
