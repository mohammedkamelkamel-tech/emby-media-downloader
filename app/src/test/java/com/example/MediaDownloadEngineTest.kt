package com.example

import com.example.data.download.DownloadStorageTarget
import com.example.data.download.FinalizedFileInfo
import com.example.data.download.LocalDirectoryStorageTarget
import com.example.data.download.MediaDownloadEngine
import com.example.data.download.PreStartCheckResult
import com.example.data.local.DownloadRecordDao
import com.example.data.local.DownloadRecordEntity
import com.example.domain.download.DownloadPathOrganizer
import com.example.domain.download.OrganizedDownloadPath
import com.example.domain.model.CopyQueueItem
import com.example.domain.model.DownloadStatus
import com.example.domain.model.EmbySession
import com.example.domain.model.StorageSpaceInfo
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MediaDownloadEngineTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("estiraha_dl_test").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    private class FakeDownloadDao : DownloadRecordDao {
        private val flow = MutableStateFlow<List<DownloadRecordEntity>>(emptyList())
        override fun observeAllRecords(): Flow<List<DownloadRecordEntity>> = flow
        override suspend fun getAllRecordsOnce(): List<DownloadRecordEntity> = flow.value
        override suspend fun getRecordById(itemId: String): DownloadRecordEntity? =
            flow.value.firstOrNull { it.embyItemId == itemId }
        override suspend fun upsertRecord(record: DownloadRecordEntity) {
            upsertRecords(listOf(record))
        }
        override suspend fun upsertRecords(records: List<DownloadRecordEntity>) {
            val map = flow.value.associateBy { it.embyItemId }.toMutableMap()
            records.forEach { map[it.embyItemId] = it }
            flow.value = map.values.toList()
        }
        override suspend fun updateProgress(
            itemId: String,
            downloadedBytes: Long,
            totalBytes: Long,
            status: String,
            relativePath: String
        ) {
            val cur = getRecordById(itemId) ?: return
            upsertRecord(
                cur.copy(
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    status = status,
                    relativePath = relativePath,
                    errorMessage = null
                )
            )
        }
        override suspend fun updateState(
            itemId: String,
            status: String,
            downloadedBytes: Long,
            totalBytes: Long,
            relativePath: String,
            destinationUri: String,
            errorMessage: String?,
            verifiedIntegrity: Boolean,
            completedAt: Long?
        ) {
            val cur = getRecordById(itemId) ?: return
            upsertRecord(
                cur.copy(
                    status = status,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    relativePath = relativePath,
                    destinationUri = destinationUri,
                    errorMessage = errorMessage,
                    verifiedIntegrity = verifiedIntegrity,
                    completedAt = completedAt
                )
            )
        }
        override suspend fun deleteByItemId(itemId: String) {
            flow.value = flow.value.filterNot { it.embyItemId == itemId }
        }
        override suspend fun clearAll() {
            flow.value = emptyList()
        }
    }

    @Test
    fun pathOrganizer_createsExactMoviesAndTvShowsStructureAndBlocksTraversal() {
        val movie = CopyQueueItem(
            embyItemId = "m1",
            title = "رحلة الصحراء",
            isMovie = true,
            container = "mkv"
        )
        val moviePath = DownloadPathOrganizer.organize(movie)
        assertEquals("Movies/رحلة الصحراء/رحلة الصحراء.mkv", moviePath.relativePath)

        // Content-Disposition preserves original extension
        val movieWithDisposition = DownloadPathOrganizer.organize(
            movie,
            contentDisposition = "attachment; filename=\"desert_trip.mp4\""
        )
        assertEquals("Movies/رحلة الصحراء/رحلة الصحراء.mp4", movieWithDisposition.relativePath)

        val episode = CopyQueueItem(
            embyItemId = "e1",
            title = "البداية",
            isMovie = false,
            seriesName = "مسلسل الاستراحة",
            seasonNumber = 1,
            episodeNumber = 1,
            container = "mp4"
        )
        val episodePath = DownloadPathOrganizer.organize(episode)
        assertEquals("TV Shows/مسلسل الاستراحة/Season 01/S01E01.mp4", episodePath.relativePath)

        // Path traversal is neutralized
        val malicious = CopyQueueItem(
            embyItemId = "m2",
            title = "../../etc/passwd:*?",
            isMovie = true,
            container = "mp4"
        )
        val safePath = DownloadPathOrganizer.organize(malicious)
        assertFalse(safePath.relativePath.contains(".."))
        assertTrue(safePath.relativePath.startsWith("Movies/"))
    }

    @Test
    fun downloadEngine_supportsRangeResume_401Reauth_andIntegrityVerification() = runTest {
        val fullPayload = ByteArray(256) { (it % 127).toByte() }
        val partialPrefix = fullPayload.copyOfRange(0, 100)
        val remainingSuffix = fullPayload.copyOfRange(100, 256)

        val item = CopyQueueItem(
            embyItemId = "ep-101",
            title = "الحلقة الأولى",
            isMovie = false,
            seriesId = "ser-1",
            seriesName = "مسلسل الاستراحة",
            seasonId = "sea-1",
            seasonNumber = 1,
            episodeNumber = 1,
            fileSizeBytes = fullPayload.size.toLong(),
            container = "mp4"
        )
        val storage = LocalDirectoryStorageTarget(tempRoot)
        val organizedPath = DownloadPathOrganizer.organize(item)

        // Seed partial file of 100 bytes to test HTTP Range resume
        storage.openPartOutputStream(organizedPath, append = false).use { it.write(partialPrefix) }
        assertEquals(100L, storage.existingPartFileSize(organizedPath))

        val dao = FakeDownloadDao()
        dao.upsertRecord(
            DownloadRecordEntity(
                embyItemId = item.embyItemId,
                title = item.title,
                mediaType = DownloadRecordEntity.TYPE_EPISODE,
                seriesId = item.seriesId,
                seriesName = item.seriesName,
                seasonId = item.seasonId,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
                fileSizeBytes = item.fileSizeBytes,
                container = item.container,
                status = DownloadRecordEntity.STATUS_PAUSED,
                downloadedBytes = 100L,
                totalBytes = fullPayload.size.toLong(),
                relativePath = organizedPath.relativePath
            )
        )

        var currentSession = EmbySession("http://30.30.30.30:8096", "srv", "Estiraha", "u1", "أحمد", "EXPIRED_TOKEN")
        var rangeHeaderSeen: String? = null
        var downloadAttempts = 0

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                downloadAttempts++
                assertTrue(req.url.encodedPath.endsWith("/emby/Items/ep-101/Download"))
                assertFalse(req.url.toString().contains("EXPIRED_TOKEN"))
                assertFalse(req.url.toString().contains("NEW_TOKEN"))
                rangeHeaderSeen = req.header("Range")

                if (req.header("X-Emby-Token") == "EXPIRED_TOKEN") {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                } else {
                    assertEquals("bytes=100-", rangeHeaderSeen)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Accept-Ranges", "bytes")
                        .header("Content-Range", "bytes 100-255/256")
                        .header("Content-Length", remainingSuffix.size.toString())
                        .body(remainingSuffix.toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                }
            })
            .build()

        val engine = MediaDownloadEngine(
            okHttpClient = client,
            downloadRecordDao = dao,
            sessionProvider = { currentSession },
            deviceIdProvider = { "dev-1" },
            reauthenticateProvider = {
                currentSession = currentSession.copy(accessToken = "NEW_TOKEN")
                currentSession
            },
            ioDispatcher = Dispatchers.IO
        )

        engine.downloadOneSynchronouslyForTest(item, storage)

        assertEquals(2, downloadAttempts)
        assertEquals("bytes=100-", rangeHeaderSeen)

        val record = dao.getRecordById("ep-101")!!
        assertEquals(DownloadRecordEntity.STATUS_COMPLETED, record.status)
        assertTrue(record.verifiedIntegrity)
        assertEquals(256L, record.downloadedBytes)

        val finalFile = File(tempRoot, "TV Shows/مسلسل الاستراحة/Season 01/S01E01.mp4")
        assertTrue(finalFile.exists())
        assertArrayEquals(fullPayload, finalFile.readBytes())
        assertEquals(0L, storage.existingPartFileSize(organizedPath))
    }

    @Test
    fun downloadEngine_detectsTruncatedIntegrityFailure() = runTest {
        val truncatedBytes = ByteArray(40) { 7 }
        val item = CopyQueueItem(
            embyItemId = "m-corrupt",
            title = "فيلم غير مكتمل",
            isMovie = true,
            fileSizeBytes = 200L,
            container = "mp4"
        )
        val storage = LocalDirectoryStorageTarget(tempRoot)
        val dao = FakeDownloadDao()
        dao.upsertRecord(
            DownloadRecordEntity(
                embyItemId = item.embyItemId,
                title = item.title,
                mediaType = DownloadRecordEntity.TYPE_MOVIE,
                fileSizeBytes = 200L,
                container = "mp4",
                totalBytes = 200L
            )
        )

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Range", "bytes 0-199/200")
                    .body(truncatedBytes.toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            })
            .build()

        val session = EmbySession("http://30.30.30.30:8096", "srv", "Estiraha", "u1", "أحمد", "VALID_TOKEN")
        val engine = MediaDownloadEngine(
            okHttpClient = client,
            downloadRecordDao = dao,
            sessionProvider = { session },
            deviceIdProvider = { "dev-1" },
            reauthenticateProvider = { null },
            ioDispatcher = Dispatchers.IO
        )

        engine.downloadOneSynchronouslyForTest(item, storage)

        val record = dao.getRecordById("m-corrupt")!!
        assertEquals(DownloadRecordEntity.STATUS_FAILED, record.status)
        assertFalse(record.verifiedIntegrity)
        assertTrue(record.errorMessage.orEmpty().contains("سلامة الملف"))
        assertFalse(File(tempRoot, "Movies/فيلم غير مكتمل/فيلم غير مكتمل.mp4").exists())
    }

    @Test
    fun preStartCheck_protectsOverwrite_skipsCompleted_andChecksFreeSpace() {
        val storage = LocalDirectoryStorageTarget(tempRoot)
        val dao = FakeDownloadDao()
        val engine = MediaDownloadEngine(
            okHttpClient = OkHttpClient(),
            downloadRecordDao = dao,
            sessionProvider = { null },
            deviceIdProvider = { "dev-1" },
            reauthenticateProvider = { null }
        )

        // 1. Existing file on disk triggers Overwrite Approval dialog when item is PREPARED
        val existingMovie = CopyQueueItem(
            embyItemId = "m-exists",
            title = "فيلم موجود",
            isMovie = true,
            fileSizeBytes = 100L,
            container = "mp4",
            status = DownloadStatus.PREPARED.raw
        )
        val movieFile = File(tempRoot, "Movies/فيلم موجود/فيلم موجود.mp4").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(100) { 1 })
        }
        assertTrue(movieFile.exists())

        val conflictResult = engine.inspectPreStart(listOf(existingMovie), storage)
        assertTrue(conflictResult is PreStartCheckResult.NeedsOverwriteApproval)

        // 2. Completed item whose verified file exists on disk is skipped (no re-download)
        val completedMovie = existingMovie.copy(
            status = DownloadStatus.COMPLETED.raw,
            totalBytes = 100L,
            downloadedBytes = 100L
        )
        val skipResult = engine.inspectPreStart(listOf(completedMovie), storage)
        assertTrue(skipResult is PreStartCheckResult.NothingToDownload)
        assertEquals(1, (skipResult as PreStartCheckResult.NothingToDownload).skippedCompletedCount)

        // 3. Insufficient free space blocks download before starting
        val lowSpaceTarget = object : DownloadStorageTarget {
            override val displayLabel: String = "LowSpaceDisk"
            override val isExternalSaf: Boolean = true
            override fun getStorageSpaceInfo(): StorageSpaceInfo =
                StorageSpaceInfo("LowSpaceDisk", availableBytes = 100L * 1024 * 1024, totalBytes = 1000L * 1024 * 1024, isExternalSaf = true)
            override fun existingFinalFileSize(path: OrganizedDownloadPath): Long? = null
            override fun existingPartFileSize(path: OrganizedDownloadPath): Long = 0L
            override fun openPartOutputStream(path: OrganizedDownloadPath, append: Boolean): OutputStream = throw UnsupportedOperationException()
            override fun finalizeDownload(path: OrganizedDownloadPath, overwriteFinal: Boolean): FinalizedFileInfo = throw UnsupportedOperationException()
            override fun deletePartFile(path: OrganizedDownloadPath) {}
        }
        val hugeMovie = CopyQueueItem(
            embyItemId = "m-huge",
            title = "فيلم ضخم",
            isMovie = true,
            fileSizeBytes = 2L * 1024 * 1024 * 1024,
            container = "mkv"
        )
        val spaceResult = engine.inspectPreStart(listOf(hugeMovie), lowSpaceTarget)
        assertTrue(spaceResult is PreStartCheckResult.InsufficientSpace)
    }
}
