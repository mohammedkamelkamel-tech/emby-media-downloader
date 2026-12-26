package com.example.data.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.CookieManager
import com.example.data.local.PortalDownloadDao
import com.example.data.local.PortalDownloadEntity
import com.example.domain.model.PortalDownloadItem
import com.example.domain.model.PortalDownloadStatus
import com.example.security.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

sealed interface PortalEnqueueResult {
    data class Enqueued(val downloadId: Long, val fileName: String) : PortalEnqueueResult
    data class Error(val message: String) : PortalEnqueueResult
}

/**
 * Manages video downloads from the Estiraha web portal via Android's native DownloadManager.
 * Preserves the user's active WebView session cookies on portal downloads without logging cookies
 * or requiring broad storage permissions.
 */
class PortalDownloadManager(
    private val context: Context,
    private val portalDownloadDao: PortalDownloadDao,
    private val cookieLookup: (String) -> String? = { url ->
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
    }
) {
    private val systemDownloadManager: DownloadManager? =
        context.getSystemService(DownloadManager::class.java)

    fun observeDownloads(): Flow<List<PortalDownloadItem>> {
        return portalDownloadDao.observeAll().map { list ->
            list.map { it.toDomain() }
        }
    }

    suspend fun enqueuePortalDownload(
        rawUrl: String,
        portalHomeUrl: String,
        refererUrl: String? = null,
        userAgent: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null,
        displayTitle: String? = null
    ): PortalEnqueueResult = withContext(Dispatchers.IO) {
        val validUrl = UrlValidator.validateWebOrDownloadUrl(rawUrl)
            ?: return@withContext PortalEnqueueResult.Error("رابط التنزيل غير صالح. يُسمح فقط بروابط http أو https.")

        val dm = systemDownloadManager
            ?: return@withContext PortalEnqueueResult.Error("خدمة Android DownloadManager غير متوفرة على هذا الجهاز.")

        val safeFileName = PortalMediaDetector.buildSafeFileName(
            url = validUrl,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            fallbackTitle = displayTitle
        )
        val cleanTitle = displayTitle?.trim()?.takeIf { it.isNotEmpty() } ?: safeFileName

        return@withContext try {
            val request = DownloadManager.Request(Uri.parse(validUrl)).apply {
                setTitle(cleanTitle)
                setDescription("ناسخ مكتبة الاستراحة – تنزيل من بوابة الاستراحة")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)

                if (!mimeType.isNullOrBlank()) {
                    setMimeType(mimeType)
                }

                // Attach session Cookie strictly for portal/matching URLs; never logged
                val cookieForUrl = resolveSessionCookie(validUrl, portalHomeUrl, refererUrl)
                if (!cookieForUrl.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookieForUrl)
                }
                if (!userAgent.isNullOrBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
                val validReferer = refererUrl?.let { UrlValidator.validateWebOrDownloadUrl(it) }
                if (!validReferer.isNullOrBlank()) {
                    addRequestHeader("Referer", validReferer)
                }

                // Zero-permission destination across API 24-37+
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        "EstirahaPortal/$safeFileName"
                    )
                } else {
                    setDestinationInExternalFilesDir(
                        context,
                        Environment.DIRECTORY_DOWNLOADS,
                        "EstirahaPortal/$safeFileName"
                    )
                }
            }

            val downloadId = dm.enqueue(request)
            portalDownloadDao.upsert(
                PortalDownloadEntity(
                    systemDownloadId = downloadId,
                    title = cleanTitle,
                    fileName = safeFileName,
                    sourceUrl = validUrl,
                    refererUrl = refererUrl,
                    mimeType = mimeType,
                    status = PortalDownloadEntity.STATUS_PENDING,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    localUri = "",
                    errorMessage = null,
                    createdAt = System.currentTimeMillis()
                )
            )
            PortalEnqueueResult.Enqueued(downloadId = downloadId, fileName = safeFileName)
        } catch (_: SecurityException) {
            PortalEnqueueResult.Error("تعذر بدء التنزيل عبر DownloadManager بسبب صلاحيات التخزين.")
        } catch (_: Exception) {
            PortalEnqueueResult.Error("تعذر إضافة الملف إلى Android DownloadManager.")
        }
    }

    /**
     * Queries Android DownloadManager for current status, bytes, and error reason of tracked items.
     */
    suspend fun syncDownloadStatuses() = withContext(Dispatchers.IO) {
        val dm = systemDownloadManager ?: return@withContext
        val tracked = portalDownloadDao.getAllOnce()
        if (tracked.isEmpty()) return@withContext

        for (entry in tracked) {
            if (entry.status == PortalDownloadEntity.STATUS_CANCELED) continue
            val query = DownloadManager.Query().setFilterById(entry.systemDownloadId)
            runCatching {
                dm.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        val downloadedCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        val totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                        val localUriCol = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                        val reasonCol = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)

                        val dmStatus = if (statusCol >= 0) cursor.getInt(statusCol) else -1
                        val downloaded = if (downloadedCol >= 0) cursor.getLong(downloadedCol).coerceAtLeast(0L) else entry.downloadedBytes
                        val total = if (totalCol >= 0) cursor.getLong(totalCol).coerceAtLeast(0L) else entry.totalBytes
                        val localUri = if (localUriCol >= 0) cursor.getString(localUriCol).orEmpty() else entry.localUri
                        val reason = if (reasonCol >= 0) cursor.getInt(reasonCol) else 0

                        val mappedStatus = when (dmStatus) {
                            DownloadManager.STATUS_PENDING -> PortalDownloadEntity.STATUS_PENDING
                            DownloadManager.STATUS_RUNNING -> PortalDownloadEntity.STATUS_RUNNING
                            DownloadManager.STATUS_PAUSED -> PortalDownloadEntity.STATUS_PAUSED
                            DownloadManager.STATUS_SUCCESSFUL -> PortalDownloadEntity.STATUS_SUCCESSFUL
                            DownloadManager.STATUS_FAILED -> PortalDownloadEntity.STATUS_FAILED
                            else -> entry.status
                        }

                        val errorText = if (dmStatus == DownloadManager.STATUS_FAILED) {
                            mapDownloadManagerErrorReason(reason)
                        } else {
                            null
                        }

                        portalDownloadDao.updateStatus(
                            downloadId = entry.systemDownloadId,
                            status = mappedStatus,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            localUri = localUri,
                            errorMessage = errorText
                        )
                    }
                }
            }
        }
    }

    suspend fun cancelDownload(systemDownloadId: Long) = withContext(Dispatchers.IO) {
        runCatching { systemDownloadManager?.remove(systemDownloadId) }
        val existing = portalDownloadDao.getAllOnce().firstOrNull { it.systemDownloadId == systemDownloadId }
        if (existing != null) {
            portalDownloadDao.updateStatus(
                downloadId = systemDownloadId,
                status = PortalDownloadEntity.STATUS_CANCELED,
                downloadedBytes = existing.downloadedBytes,
                totalBytes = existing.totalBytes,
                localUri = "",
                errorMessage = null
            )
        }
    }

    suspend fun removeRecord(systemDownloadId: Long) = withContext(Dispatchers.IO) {
        runCatching { systemDownloadManager?.remove(systemDownloadId) }
        portalDownloadDao.deleteById(systemDownloadId)
    }

    suspend fun clearAllRecords() = withContext(Dispatchers.IO) {
        val all = portalDownloadDao.getAllOnce()
        all.forEach { entry ->
            if (entry.status == PortalDownloadEntity.STATUS_RUNNING ||
                entry.status == PortalDownloadEntity.STATUS_PENDING ||
                entry.status == PortalDownloadEntity.STATUS_PAUSED
            ) {
                runCatching { systemDownloadManager?.remove(entry.systemDownloadId) }
            }
        }
        portalDownloadDao.clearAll()
    }

    fun clearPortalCookies(onComplete: () -> Unit = {}) {
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                cookieManager.flush()
                onComplete()
            }
        }.onFailure { onComplete() }
    }

    internal fun resolveSessionCookie(
        downloadUrl: String,
        portalHomeUrl: String,
        refererUrl: String?
    ): String? {
        val directCookie = cookieLookup(downloadUrl)?.trim()?.takeIf { it.isNotEmpty() }
        if (directCookie != null) return directCookie
        if (UrlValidator.isSameOriginOrHost(downloadUrl, portalHomeUrl)) {
            val portalCookie = cookieLookup(portalHomeUrl)?.trim()?.takeIf { it.isNotEmpty() }
            if (portalCookie != null) return portalCookie
        }
        if (!refererUrl.isNullOrBlank() && UrlValidator.isSameOriginOrHost(downloadUrl, refererUrl)) {
            return cookieLookup(refererUrl)?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun mapDownloadManagerErrorReason(reason: Int): String {
        return when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "المساحة المتوفرة على الجهاز غير كافية لإكمال التنزيل."
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "حدث خطأ في بيانات الاستجابة من بوابة الاستراحة."
            DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "تكررت إعادة التوجيه بشكل زائد أثناء التنزيل."
            DownloadManager.ERROR_CANNOT_RESUME -> "تعذر استكمال هذا التنزيل من الخادم."
            DownloadManager.ERROR_FILE_ERROR -> "تعذر حفظ الملف على وحدة التخزين."
            DownloadManager.ERROR_DEVICE_NOT_FOUND -> "وحدة التخزين غير متاحة حالياً."
            401, 403 -> "انتهت جلسة البوابة أو الرابط غير مصرح به. أعد تسجيل الدخول في البوابة ثم حاول مجدداً."
            404 -> "ملف الفيديو غير موجود على البوابة."
            else -> "تعذر إكمال التنزيل عبر Android DownloadManager (رمز $reason)."
        }
    }

    private fun PortalDownloadEntity.toDomain(): PortalDownloadItem {
        return PortalDownloadItem(
            systemDownloadId = systemDownloadId,
            title = title,
            fileName = fileName,
            sourceUrl = sourceUrl,
            refererUrl = refererUrl,
            mimeType = mimeType,
            status = PortalDownloadStatus.fromRaw(status),
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            localUri = localUri,
            errorMessage = errorMessage,
            createdAt = createdAt
        )
    }
}
