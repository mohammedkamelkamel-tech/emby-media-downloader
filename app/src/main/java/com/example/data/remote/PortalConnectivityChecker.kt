package com.example.data.remote

import android.webkit.CookieManager
import com.example.domain.model.PortalInspectionReport
import com.example.security.UrlValidator
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface PortalProbeResult {
    data class Reachable(val report: PortalInspectionReport) : PortalProbeResult
    data class Unreachable(val message: String) : PortalProbeResult
}

/**
 * Independently tests connectivity and passively inspects the Second Estiraha web portal
 * (default: http://30.10.10.10/) using a clean HTTP client with ZERO Emby API headers or assumptions.
 */
class PortalConnectivityChecker(
    private val plainHttpClient: OkHttpClient,
    private val cookieLookup: (String) -> String? = { url ->
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
    }
) {
    companion object {
        private const val MAX_INSPECT_BYTES = 32 * 1024L
        private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val PASSWORD_INPUT_REGEX = Regex("<input[^>]*type\\s*=\\s*[\"']?password[\"']?", RegexOption.IGNORE_CASE)
        private val VIDEO_TAG_REGEX = Regex("<video\\b|<source[^>]*video/", RegexOption.IGNORE_CASE)
        private val DIRECT_MEDIA_HREF_REGEX = Regex(
            "(href|src)\\s*=\\s*[\"'][^\"']*\\.(mp4|mkv|m4v|webm|mov|avi)(\\?[^\"']*)?[\"']",
            RegexOption.IGNORE_CASE
        )

        /**
         * Pure passive HTML inspector (no script execution, safe on untrusted HTML).
         */
        fun inspectHtmlSnippet(
            testedUrl: String,
            httpCode: Int,
            contentType: String?,
            serverHeader: String?,
            htmlSnippet: String,
            latencyMs: Long,
            hasSessionCookies: Boolean
        ): PortalInspectionReport {
            val title = TITLE_REGEX.find(htmlSnippet)
                ?.groupValues
                ?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(100)
                ?.takeIf { it.isNotEmpty() }

            val hasLogin = PASSWORD_INPUT_REGEX.containsMatchIn(htmlSnippet)
            val hasVideo = VIDEO_TAG_REGEX.containsMatchIn(htmlSnippet)
            val directMatches = DIRECT_MEDIA_HREF_REGEX.findAll(htmlSnippet).count()

            return PortalInspectionReport(
                testedUrl = testedUrl,
                httpCode = httpCode,
                contentType = contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() },
                serverHeader = serverHeader?.trim()?.take(60)?.takeIf { it.isNotEmpty() },
                pageTitle = title,
                latencyMs = latencyMs,
                hasLoginForm = hasLogin,
                hasVideoPlayerTags = hasVideo,
                hasDirectMediaLinks = directMatches > 0,
                detectedLinksCount = directMatches,
                hasSessionCookies = hasSessionCookies
            )
        }
    }

    fun hasSavedPortalCookies(portalUrl: String): Boolean {
        val normalized = UrlValidator.normalizePortalHomeUrl(portalUrl) ?: return false
        return !cookieLookup(normalized).isNullOrBlank()
    }

    suspend fun probePortal(rawPortalUrl: String): PortalProbeResult = withContext(Dispatchers.IO) {
        val validUrl = UrlValidator.normalizePortalHomeUrl(rawPortalUrl)
            ?: return@withContext PortalProbeResult.Unreachable(
                "عنوان الاستراحة الثانية غير صالح. استخدم عنوان http:// أو https:// صحيحاً (مثل http://30.10.10.10/)."
            )

        val existingCookie = cookieLookup(validUrl)?.trim()?.takeIf { it.isNotEmpty() }
        val requestBuilder = Request.Builder()
            .url(validUrl)
            .get()
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")

        // Attach ONLY this portal's own cookie (never Emby tokens or Source 1 data)
        if (!existingCookie.isNullOrBlank()) {
            requestBuilder.header("Cookie", existingCookie)
        }

        val startNanos = System.nanoTime()
        return@withContext try {
            plainHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
                val contentType = response.header("Content-Type")
                val serverHeader = response.header("Server")

                val snippet = if (contentType.orEmpty().lowercase(Locale.US).contains("text/") ||
                    contentType.orEmpty().lowercase(Locale.US).contains("html") ||
                    contentType.isNullOrBlank()
                ) {
                    runCatching {
                        response.peekBody(MAX_INSPECT_BYTES).string()
                    }.getOrDefault("")
                } else {
                    ""
                }

                // Any HTTP response from the portal (2xx/3xx/401/403 login wall) confirms reachability
                if (response.code in 200..499) {
                    val report = inspectHtmlSnippet(
                        testedUrl = validUrl,
                        httpCode = response.code,
                        contentType = contentType,
                        serverHeader = serverHeader,
                        htmlSnippet = snippet,
                        latencyMs = elapsedMs,
                        hasSessionCookies = !existingCookie.isNullOrBlank()
                    )
                    PortalProbeResult.Reachable(report)
                } else {
                    PortalProbeResult.Unreachable(
                        "استجابت بوابة الاستراحة الثانية برمز خطأ خادم (HTTP ${response.code})."
                    )
                }
            }
        } catch (_: SocketTimeoutException) {
            PortalProbeResult.Unreachable(
                "انتهت مهلة الاتصال بالاستراحة الثانية ($validUrl). تأكد من اتصالك بشبكة البوابة."
            )
        } catch (_: ConnectException) {
            PortalProbeResult.Unreachable(
                "تعذر الاتصال بالاستراحة الثانية ($validUrl). قد تكون البوابة غير متاحة على شبكتك الحالية."
            )
        } catch (_: UnknownHostException) {
            PortalProbeResult.Unreachable(
                "تعذر العثور على عنوان الاستراحة الثانية ($validUrl)."
            )
        } catch (_: IOException) {
            PortalProbeResult.Unreachable(
                "تعذر الوصول إلى بوابة الاستراحة الثانية ($validUrl). تحقق من الشبكة ثم أعد المحاولة."
            )
        } catch (_: Exception) {
            PortalProbeResult.Unreachable(
                "حدث خطأ غير متوقع أثناء فحص اتصال الاستراحة الثانية."
            )
        }
    }
}
