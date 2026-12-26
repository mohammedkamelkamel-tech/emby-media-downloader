package com.example.data.download

import com.example.data.local.DownloadRecordDao
import com.example.data.local.DownloadRecordEntity
import com.example.domain.download.DownloadPathOrganizer
import com.example.domain.download.OrganizedDownloadPath
import com.example.domain.model.CopyQueueItem
import com.example.domain.model.DownloadStatus
import com.example.domain.model.EmbySession
import com.example.domain.model.LiveDownloadMetrics
import com.example.domain.model.MediaFormatters
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

sealed interface PreStartCheckResult {
    data class Ready(
        val itemsToDownload: List<CopyQueueItem>,
        val skippedCompletedCount: Int,
        val requiredBytes: Long,
        val availableBytes: Long
    ) : PreStartCheckResult

    data class NeedsOverwriteApproval(
        val conflictingItems: List<CopyQueueItem>,
        val nonConflictingItems: List<CopyQueueItem>,
        val skippedCompletedCount: Int
    ) : PreStartCheckResult

    data class InsufficientSpace(
        val requiredBytes: Long,
        val availableBytes: Long
    ) : PreStartCheckResult

    data class NothingToDownload(
        val skippedCompletedCount: Int
    ) : PreStartCheckResult
}

/**
 * Parallel HTTP download engine backed by OkHttpClient with:
 * - Configurable concurrent worker slots (Semaphore)
 * - Authorized Emby /emby/Items/{id}/Download endpoint with X-Emby-Token header only
 * - HTTP 401 silent re-authentication & retry
 * - HTTP Range resume (206 Partial Content) with automatic fallback when Range isn't supported
 * - Automatic Movies/ and TV Shows/Season XX/SXXEXX.ext organization
 * - Free-space verification, existing-file overwrite protection, skip-completed guard
 * - Post-download size/integrity verification before finalizing
 */
class MediaDownloadEngine(
    private val okHttpClient: OkHttpClient,
    private val downloadRecordDao: DownloadRecordDao,
    private val sessionProvider: () -> EmbySession?,
    private val deviceIdProvider: () -> String,
    private val reauthenticateProvider: suspend () -> EmbySession?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedItems = ConcurrentHashMap.newKeySet<String>()
    private val canceledItems = ConcurrentHashMap.newKeySet<String>()

    private val _liveMetrics = MutableStateFlow<Map<String, LiveDownloadMetrics>>(emptyMap())
    val liveMetrics: StateFlow<Map<String, LiveDownloadMetrics>> = _liveMetrics.asStateFlow()

    private val _activeConcurrency = MutableStateFlow(2)
    private var semaphore = Semaphore(2)

    fun updateConcurrency(maxConcurrent: Int) {
        val clamped = maxConcurrent.coerceIn(1, 6)
        if (_activeConcurrency.value != clamped) {
            _activeConcurrency.value = clamped
            semaphore = Semaphore(clamped)
        }
    }

    /**
     * Pre-flight validation before starting downloads:
     * 1) Never re-download already completed & verified files still present on disk.
     * 2) Detect existing destination files and require explicit user approval before overwriting.
     * 3) Verify destination drive free space against remaining download bytes + safety margin.
     */
    fun inspectPreStart(
        items: List<CopyQueueItem>,
        storageTarget: DownloadStorageTarget,
        approvedOverwriteIds: Set<String> = emptySet(),
        skipOverwriteIds: Set<String> = emptySet()
    ): PreStartCheckResult {
        var skippedCompleted = 0
        val conflicts = mutableListOf<CopyQueueItem>()
        val ready = mutableListOf<CopyQueueItem>()

        for (item in items) {
            if (activeJobs[item.embyItemId]?.isActive == true) continue
            if (skipOverwriteIds.contains(item.embyItemId)) continue

            val organized = DownloadPathOrganizer.organize(item)
            val existingFinalSize = storageTarget.existingFinalFileSize(organized)

            // Rule: Do not re-download completed files when the verified file is intact on disk
            if (item.downloadStatus == DownloadStatus.COMPLETED &&
                existingFinalSize != null &&
                existingFinalSize > 0L &&
                (item.effectiveTotalBytes <= 0L || existingFinalSize == item.effectiveTotalBytes)
            ) {
                skippedCompleted++
                continue
            }

            // Rule: Never overwrite an existing destination file without explicit user consent
            if (existingFinalSize != null && existingFinalSize > 0L && !approvedOverwriteIds.contains(item.embyItemId)) {
                conflicts.add(item)
                continue
            }

            ready.add(item)
        }

        if (conflicts.isNotEmpty()) {
            return PreStartCheckResult.NeedsOverwriteApproval(
                conflictingItems = conflicts,
                nonConflictingItems = ready,
                skippedCompletedCount = skippedCompleted
            )
        }

        if (ready.isEmpty()) {
            return PreStartCheckResult.NothingToDownload(skippedCompletedCount = skippedCompleted)
        }

        val space = storageTarget.getStorageSpaceInfo()
        val requiredBytes = ready.sumOf { item ->
            val organized = DownloadPathOrganizer.organize(item)
            val existingPart = storageTarget.existingPartFileSize(organized)
            val targetTotal = item.effectiveTotalBytes
            if (targetTotal > 0L) (targetTotal - existingPart).coerceAtLeast(0L) else 0L
        }

        val safetyMargin = if (requiredBytes > 0L) MIN_FREE_SPACE_BUFFER_BYTES else 0L
        if (space.availableBytes > 0L && requiredBytes + safetyMargin > space.availableBytes) {
            return PreStartCheckResult.InsufficientSpace(
                requiredBytes = requiredBytes,
                availableBytes = space.availableBytes
            )
        }

        return PreStartCheckResult.Ready(
            itemsToDownload = ready,
            skippedCompletedCount = skippedCompleted,
            requiredBytes = requiredBytes,
            availableBytes = space.availableBytes
        )
    }

    fun enqueueDownloads(
        items: List<CopyQueueItem>,
        storageTarget: DownloadStorageTarget,
        maxConcurrent: Int,
        approvedOverwriteIds: Set<String> = emptySet(),
        onSessionExpired: () -> Unit = {}
    ) {
        updateConcurrency(maxConcurrent)
        val currentSemaphore = semaphore

        items.forEach { item ->
            if (activeJobs[item.embyItemId]?.isActive == true) return@forEach
            pausedItems.remove(item.embyItemId)
            canceledItems.remove(item.embyItemId)

            val job = engineScope.launch {
                val initialPath = DownloadPathOrganizer.organize(item)
                val existingPartBytes = storageTarget.existingPartFileSize(initialPath)
                downloadRecordDao.updateProgress(
                    itemId = item.embyItemId,
                    downloadedBytes = existingPartBytes,
                    totalBytes = item.effectiveTotalBytes,
                    status = DownloadRecordEntity.STATUS_QUEUED,
                    relativePath = initialPath.relativePath
                )

                currentSemaphore.withPermit {
                    executeSingleDownload(
                        item = item,
                        storageTarget = storageTarget,
                        overwriteApproved = approvedOverwriteIds.contains(item.embyItemId),
                        onSessionExpired = onSessionExpired
                    )
                }
            }
            activeJobs[item.embyItemId] = job
            job.invokeOnCompletion {
                activeJobs.remove(item.embyItemId, job)
            }
        }
    }

    fun pauseDownload(itemId: String) {
        pausedItems.add(itemId)
        activeJobs[itemId]?.cancel()
        engineScope.launch {
            val existing = downloadRecordDao.getRecordById(itemId)
            val metric = _liveMetrics.value[itemId]
            if (existing != null) {
                downloadRecordDao.updateState(
                    itemId = itemId,
                    status = DownloadRecordEntity.STATUS_PAUSED,
                    downloadedBytes = metric?.downloadedBytes ?: existing.downloadedBytes,
                    totalBytes = metric?.totalBytes ?: existing.totalBytes,
                    relativePath = existing.relativePath,
                    destinationUri = existing.destinationUri,
                    errorMessage = null,
                    verifiedIntegrity = false,
                    completedAt = null
                )
            }
            removeLiveMetric(itemId)
        }
    }

    fun pauseAll() {
        val ids = activeJobs.keys.toList()
        ids.forEach { pauseDownload(it) }
    }

    fun cancelDownload(item: CopyQueueItem, storageTarget: DownloadStorageTarget) {
        canceledItems.add(item.embyItemId)
        pausedItems.remove(item.embyItemId)
        activeJobs[item.embyItemId]?.cancel()
        engineScope.launch {
            val path = DownloadPathOrganizer.organize(item)
            storageTarget.deletePartFile(path)
            downloadRecordDao.updateState(
                itemId = item.embyItemId,
                status = DownloadRecordEntity.STATUS_CANCELED,
                downloadedBytes = 0L,
                totalBytes = item.effectiveTotalBytes,
                relativePath = path.relativePath,
                destinationUri = "",
                errorMessage = null,
                verifiedIntegrity = false,
                completedAt = null
            )
            removeLiveMetric(item.embyItemId)
        }
    }

    fun isAnyDownloadActive(): Boolean = activeJobs.values.any { it.isActive }

    suspend fun downloadOneSynchronouslyForTest(
        item: CopyQueueItem,
        storageTarget: DownloadStorageTarget,
        overwriteApproved: Boolean = false
    ) {
        executeSingleDownload(
            item = item,
            storageTarget = storageTarget,
            overwriteApproved = overwriteApproved,
            onSessionExpired = {}
        )
    }

    private suspend fun executeSingleDownload(
        item: CopyQueueItem,
        storageTarget: DownloadStorageTarget,
        overwriteApproved: Boolean,
        onSessionExpired: () -> Unit
    ) {
        var organizedPath = DownloadPathOrganizer.organize(item)
        var currentSession = sessionProvider()
        if (currentSession == null) {
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = storageTarget.existingPartFileSize(organizedPath),
                totalBytes = item.effectiveTotalBytes,
                message = "انتهت الجلسة. يرجى تسجيل الدخول لاستئناف التنزيل."
            )
            onSessionExpired()
            return
        }

        var existingPartBytes = storageTarget.existingPartFileSize(organizedPath)
        var expectedTotalBytes = item.effectiveTotalBytes

        try {
            var response = openAuthorizedDownloadResponse(
                session = currentSession,
                itemId = item.embyItemId,
                resumeFromBytes = existingPartBytes
            )

            // Handle 401 session expiry transparently with single silent re-auth
            if (response.code == 401) {
                response.close()
                val refreshed = reauthenticateProvider()
                if (refreshed == null) {
                    markFailed(
                        item = item,
                        relativePath = organizedPath.relativePath,
                        downloadedBytes = existingPartBytes,
                        totalBytes = expectedTotalBytes,
                        message = "انتهت صلاحية الجلسة وتعذر تجديدها تلقائياً."
                    )
                    onSessionExpired()
                    return
                }
                currentSession = refreshed
                response = openAuthorizedDownloadResponse(
                    session = currentSession,
                    itemId = item.embyItemId,
                    resumeFromBytes = existingPartBytes
                )
            }

            response.use { res ->
                // Preserve original server extension if Content-Disposition specifies one
                val contentDisposition = res.header("Content-Disposition")
                val refinedPath = DownloadPathOrganizer.organize(item, contentDisposition)
                if (refinedPath.relativePath != organizedPath.relativePath) {
                    organizedPath = refinedPath
                    existingPartBytes = storageTarget.existingPartFileSize(organizedPath)
                }

                // Handle 416 when partial file already equals full expected file
                if (res.code == 416 && existingPartBytes > 0L) {
                    val contentRangeTotal = parseContentRangeTotal(res.header("Content-Range"))
                    val targetExpected = contentRangeTotal ?: expectedTotalBytes
                    if (targetExpected > 0L && existingPartBytes == targetExpected) {
                        finalizeAndVerify(
                            item = item,
                            storageTarget = storageTarget,
                            organizedPath = organizedPath,
                            expectedTotalBytes = targetExpected,
                            overwriteApproved = overwriteApproved
                        )
                        return
                    } else {
                        // Reset corrupted partial and fail cleanly so retry starts fresh
                        storageTarget.deletePartFile(organizedPath)
                        markFailed(
                            item = item,
                            relativePath = organizedPath.relativePath,
                            downloadedBytes = 0L,
                            totalBytes = targetExpected,
                            message = "تعذر استكمال الملف الجزئي وتمت إعادة ضبطه. اضغط إعادة المحاولة."
                        )
                        return
                    }
                }

                if (!res.isSuccessful) {
                    markFailed(
                        item = item,
                        relativePath = organizedPath.relativePath,
                        downloadedBytes = existingPartBytes,
                        totalBytes = expectedTotalBytes,
                        message = mapDownloadHttpError(res.code)
                    )
                    return
                }

                val isPartialResume = res.code == 206 && existingPartBytes > 0L
                val acceptRangesHeader = res.header("Accept-Ranges")
                val supportsResume = isPartialResume ||
                    acceptRangesHeader.equals("bytes", ignoreCase = true)

                val contentLength = res.body?.contentLength()?.takeIf { it > 0L }
                val totalFromRange = parseContentRangeTotal(res.header("Content-Range"))
                expectedTotalBytes = when {
                    totalFromRange != null && totalFromRange > 0L -> totalFromRange
                    isPartialResume && contentLength != null -> existingPartBytes + contentLength
                    !isPartialResume && contentLength != null -> contentLength
                    else -> item.effectiveTotalBytes
                }

                val body = res.body ?: throw IOException("استجابة التنزيل فارغة من الخادم.")
                var downloadedBytes = if (isPartialResume) existingPartBytes else 0L

                downloadRecordDao.updateProgress(
                    itemId = item.embyItemId,
                    downloadedBytes = downloadedBytes,
                    totalBytes = expectedTotalBytes,
                    status = DownloadRecordEntity.STATUS_DOWNLOADING,
                    relativePath = organizedPath.relativePath
                )

                val startTimeMs = System.currentTimeMillis()
                var lastUiUpdateMs = startTimeMs
                var lastDbUpdateMs = startTimeMs
                var windowStartMs = startTimeMs
                var windowBytes = 0L

                body.byteStream().use { input ->
                    storageTarget.openPartOutputStream(organizedPath, append = isPartialResume).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE_BYTES)
                        while (true) {
                            engineScope.ensureActive()
                            if (pausedItems.contains(item.embyItemId) || canceledItems.contains(item.embyItemId)) {
                                throw CancellationException("Download paused or canceled")
                            }

                            val read = input.read(buffer)
                            if (read == -1) break

                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            windowBytes += read

                            val now = System.currentTimeMillis()
                            val uiElapsed = now - lastUiUpdateMs
                            if (uiElapsed >= UI_UPDATE_INTERVAL_MS) {
                                val windowElapsedMs = (now - windowStartMs).coerceAtLeast(1L)
                                val speedBps = (windowBytes * 1000L) / windowElapsedMs
                                val remaining = (expectedTotalBytes - downloadedBytes).coerceAtLeast(0L)
                                val eta = if (speedBps > 0L && expectedTotalBytes > 0L) remaining / speedBps else null

                                _liveMetrics.update { map ->
                                    map + (
                                        item.embyItemId to LiveDownloadMetrics(
                                            embyItemId = item.embyItemId,
                                            downloadedBytes = downloadedBytes,
                                            totalBytes = expectedTotalBytes,
                                            speedBytesPerSec = speedBps,
                                            etaSeconds = eta,
                                            supportsResume = supportsResume
                                        )
                                    )
                                }
                                lastUiUpdateMs = now
                                if (windowElapsedMs >= 1500L) {
                                    windowStartMs = now
                                    windowBytes = 0L
                                }
                            }

                            if (now - lastDbUpdateMs >= DB_CHECKPOINT_INTERVAL_MS) {
                                downloadRecordDao.updateProgress(
                                    itemId = item.embyItemId,
                                    downloadedBytes = downloadedBytes,
                                    totalBytes = expectedTotalBytes,
                                    status = DownloadRecordEntity.STATUS_DOWNLOADING,
                                    relativePath = organizedPath.relativePath
                                )
                                lastDbUpdateMs = now
                            }
                        }
                        output.flush()
                    }
                }

                // Final post-download integrity verification & atomic promotion
                finalizeAndVerify(
                    item = item,
                    storageTarget = storageTarget,
                    organizedPath = organizedPath,
                    expectedTotalBytes = expectedTotalBytes,
                    overwriteApproved = overwriteApproved
                )
            }
        } catch (_: CancellationException) {
            removeLiveMetric(item.embyItemId)
            if (canceledItems.contains(item.embyItemId)) {
                storageTarget.deletePartFile(organizedPath)
            } else {
                val actualPart = storageTarget.existingPartFileSize(organizedPath)
                downloadRecordDao.updateState(
                    itemId = item.embyItemId,
                    status = DownloadRecordEntity.STATUS_PAUSED,
                    downloadedBytes = actualPart,
                    totalBytes = expectedTotalBytes,
                    relativePath = organizedPath.relativePath,
                    destinationUri = "",
                    errorMessage = null,
                    verifiedIntegrity = false,
                    completedAt = null
                )
            }
        } catch (_: IOException) {
            val actualPart = storageTarget.existingPartFileSize(organizedPath)
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = actualPart,
                totalBytes = expectedTotalBytes,
                message = "انقطع الاتصال أثناء التنزيل. يمكنك الاستئناف من حيث توقف."
            )
        } catch (_: SecurityException) {
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = 0L,
                totalBytes = expectedTotalBytes,
                message = "تم رفض المسار أو انتهت صلاحية الوصول لمجلد الحفظ."
            )
        } catch (_: Exception) {
            val actualPart = storageTarget.existingPartFileSize(organizedPath)
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = actualPart,
                totalBytes = expectedTotalBytes,
                message = "حدث خطأ غير متوقع أثناء التنزيل."
            )
        } finally {
            removeLiveMetric(item.embyItemId)
        }
    }

    private suspend fun finalizeAndVerify(
        item: CopyQueueItem,
        storageTarget: DownloadStorageTarget,
        organizedPath: OrganizedDownloadPath,
        expectedTotalBytes: Long,
        overwriteApproved: Boolean
    ) {
        val partSize = storageTarget.existingPartFileSize(organizedPath)
        if (partSize <= 0L) {
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = 0L,
                totalBytes = expectedTotalBytes,
                message = "فشل التحقق من سلامة الملف: الملف الناتج فارغ."
            )
            return
        }

        if (expectedTotalBytes > 0L && partSize != expectedTotalBytes) {
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = partSize,
                totalBytes = expectedTotalBytes,
                message = "فشل التحقق من سلامة الملف: تم تنزيل ${MediaFormatters.formatFileSize(partSize)} من أصل ${MediaFormatters.formatFileSize(expectedTotalBytes)}."
            )
            return
        }

        val finalized = storageTarget.finalizeDownload(
            path = organizedPath,
            overwriteFinal = overwriteApproved
        )

        if (finalized.actualSizeBytes <= 0L || (expectedTotalBytes > 0L && finalized.actualSizeBytes != expectedTotalBytes)) {
            markFailed(
                item = item,
                relativePath = organizedPath.relativePath,
                downloadedBytes = finalized.actualSizeBytes,
                totalBytes = expectedTotalBytes,
                message = "فشل التحقق من سلامة الملف النهائي بعد الحفظ."
            )
            return
        }

        downloadRecordDao.updateState(
            itemId = item.embyItemId,
            status = DownloadRecordEntity.STATUS_COMPLETED,
            downloadedBytes = finalized.actualSizeBytes,
            totalBytes = finalized.actualSizeBytes,
            relativePath = organizedPath.relativePath,
            destinationUri = finalized.destinationUri,
            errorMessage = null,
            verifiedIntegrity = true,
            completedAt = System.currentTimeMillis()
        )
    }

    private fun openAuthorizedDownloadResponse(
        session: EmbySession,
        itemId: String,
        resumeFromBytes: Long
    ): Response {
        val safeDeviceId = deviceIdProvider().replace("\"", "").ifBlank { "estiraha-android" }
        val authHeader = "MediaBrowser Client=\"EstirahaLibraryCopier\", Device=\"Android\", DeviceId=\"$safeDeviceId\", Version=\"1.0.0\", Token=\"${session.accessToken}\""
        val url = "${session.serverUrl}/emby/Items/$itemId/Download"

        val builder = Request.Builder()
            .url(url)
            .header("X-Emby-Token", session.accessToken)
            .header("X-Emby-Authorization", authHeader)

        if (resumeFromBytes > 0L) {
            builder.header("Range", "bytes=$resumeFromBytes-")
        }

        return okHttpClient.newCall(builder.build()).execute()
    }

    private suspend fun markFailed(
        item: CopyQueueItem,
        relativePath: String,
        downloadedBytes: Long,
        totalBytes: Long,
        message: String
    ) {
        downloadRecordDao.updateState(
            itemId = item.embyItemId,
            status = DownloadRecordEntity.STATUS_FAILED,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            relativePath = relativePath,
            destinationUri = "",
            errorMessage = message,
            verifiedIntegrity = false,
            completedAt = null
        )
    }

    private fun removeLiveMetric(itemId: String) {
        _liveMetrics.update { it - itemId }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        // Format: "bytes 100-999/1000" or "bytes */1000"
        val slashIndex = header.lastIndexOf('/')
        if (slashIndex < 0 || slashIndex >= header.length - 1) return null
        return header.substring(slashIndex + 1).trim().toLongOrNull()
    }

    private fun mapDownloadHttpError(code: Int): String {
        return when (code) {
            401 -> "انتهت صلاحية الجلسة. يرجى تسجيل الدخول مرة أخرى."
            403 -> "لا يملك هذا الحساب صلاحية تنزيل هذا الملف من خادم Emby."
            404 -> "الملف المطلوب غير موجود على خادم Emby."
            in 500..599 -> "واجه خادم Emby خطأً داخلياً أثناء التنزيل (رمز $code)."
            else -> "فشل التنزيل من الخادم (رمز $code)."
        }
    }

    companion object {
        private const val BUFFER_SIZE_BYTES = 64 * 1024
        private const val UI_UPDATE_INTERVAL_MS = 250L
        private const val DB_CHECKPOINT_INTERVAL_MS = 1000L
        const val MIN_FREE_SPACE_BUFFER_BYTES = 50L * 1024L * 1024L
    }
}
