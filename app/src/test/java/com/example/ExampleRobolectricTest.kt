package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.download.PortalDownloadManager
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettingsEntity
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.PortalDownloadEntity
import com.example.security.UrlValidator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun appName_matchesArabicTitle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("ناسخ مكتبة الاستراحة", context.getString(R.string.app_name))
    }

    @Test
    fun roomSqlite_persistsSettingsAndDownloadQueue() = runTest {
        val settingsDao = database.settingsDao()
        val queueDao = database.downloadRecordDao()

        settingsDao.upsertSettings(
            AppSettingsEntity(
                serverUrl = UrlValidator.DEFAULT_SERVER_URL,
                portalUrl = UrlValidator.DEFAULT_PORTAL_URL,
                username = "guest_user",
                encryptedPassword = "ENC_BASE64_VALUE"
            )
        )
        val loadedSettings = settingsDao.getSettingsOnce()
        assertEquals("http://30.30.30.30:8096", loadedSettings?.serverUrl)
        assertEquals("http://30.10.10.10/", loadedSettings?.portalUrl)
        assertEquals("guest_user", loadedSettings?.username)

        queueDao.upsertRecords(
            listOf(
                DownloadRecordEntity(
                    embyItemId = "movie-99",
                    title = "فيلم الاستراحة",
                    mediaType = DownloadRecordEntity.TYPE_MOVIE,
                    fileSizeBytes = 1_500_000_000L,
                    qualityLabel = "1080p • MKV"
                )
            )
        )
        val queue = queueDao.observeAllRecords().first()
        assertEquals(1, queue.size)
        assertEquals("movie-99", queue[0].embyItemId)
    }

    @Test
    fun roomSqlite_persistsPortalDownloadsAndResolvesCookiesSafely() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val portalDao = database.portalDownloadDao()

        portalDao.upsert(
            PortalDownloadEntity(
                systemDownloadId = 4041L,
                title = "فيلم من بوابة الاستراحة",
                fileName = "estiraha_film.mp4",
                sourceUrl = "http://30.10.10.10/videos/estiraha_film.mp4",
                refererUrl = "http://30.10.10.10/movies",
                mimeType = "video/mp4",
                status = PortalDownloadEntity.STATUS_RUNNING,
                downloadedBytes = 50_000_000L,
                totalBytes = 200_000_000L
            )
        )

        val stored = portalDao.observeAll().first()
        assertEquals(1, stored.size)
        assertEquals(4041L, stored[0].systemDownloadId)
        assertEquals("estiraha_film.mp4", stored[0].fileName)

        // Verify session cookies are attached to same-host portal downloads and never leaked off-origin
        val fakeCookies = mapOf("http://30.10.10.10/" to "PHPSESSID=portal_session_abc")
        val manager = PortalDownloadManager(
            context = context,
            portalDownloadDao = portalDao,
            cookieLookup = { url -> fakeCookies[url] }
        )

        val portalCookie = manager.resolveSessionCookie(
            downloadUrl = "http://30.10.10.10/videos/estiraha_film.mp4",
            portalHomeUrl = "http://30.10.10.10/",
            refererUrl = "http://30.10.10.10/movies"
        )
        assertEquals("PHPSESSID=portal_session_abc", portalCookie)

        val thirdPartyCookie = manager.resolveSessionCookie(
            downloadUrl = "http://untrusted.example.org/file.mp4",
            portalHomeUrl = "http://30.10.10.10/",
            refererUrl = "http://30.10.10.10/movies"
        )
        assertNull(thirdPartyCookie)
    }
}
