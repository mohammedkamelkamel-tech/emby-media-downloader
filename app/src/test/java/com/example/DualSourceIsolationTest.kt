package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettingsEntity
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.PortalDownloadEntity
import com.example.data.remote.PortalConnectivityChecker
import com.example.data.remote.PortalProbeResult
import com.example.security.UrlValidator
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DualSourceIsolationTest {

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
    fun portalConnectivityChecker_probesPortalIndependentlyWithoutEmbyHeaders() = runTest {
        var capturedUrl: String? = null
        var capturedEmbyToken: String? = null
        var capturedEmbyAuth: String? = null
        var capturedCookie: String? = null

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrl = req.url.toString()
                capturedEmbyToken = req.header("X-Emby-Token")
                capturedEmbyAuth = req.header("X-Emby-Authorization")
                capturedCookie = req.header("Cookie")

                val html = """
                    <html>
                      <head><title>بوابة الاستراحة الثانية</title></head>
                      <body>
                        <form><input type="password" name="pwd" /></form>
                        <video src="/stream/sample.mp4"></video>
                        <a href="/files/movie1.mp4">Download</a>
                        <a href="/files/ep01.mkv">Download MKV</a>
                      </body>
                    </html>
                """.trimIndent()

                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/html; charset=utf-8")
                    .header("Server", "nginx")
                    .body(html.toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()

        val checker = PortalConnectivityChecker(
            plainHttpClient = fakeClient,
            cookieLookup = { url -> if (url == "http://30.10.10.10/") "SID=portal_only_cookie" else null }
        )

        val result = checker.probePortal("http://30.10.10.10/")
        assertTrue(result is PortalProbeResult.Reachable)
        val report = (result as PortalProbeResult.Reachable).report

        assertEquals("http://30.10.10.10/", capturedUrl)
        assertNull("Portal probe must never send X-Emby-Token", capturedEmbyToken)
        assertNull("Portal probe must never send X-Emby-Authorization", capturedEmbyAuth)
        assertEquals("SID=portal_only_cookie", capturedCookie)

        assertEquals(200, report.httpCode)
        assertEquals("بوابة الاستراحة الثانية", report.pageTitle)
        assertTrue(report.hasLoginForm)
        assertTrue(report.hasVideoPlayerTags)
        assertTrue(report.hasDirectMediaLinks)
        assertEquals(3, report.detectedLinksCount)
        assertTrue(report.hasSessionCookies)
    }

    @Test
    fun portalConnectivityChecker_reportsUnreachableIndependently() = runTest {
        val failingClient = OkHttpClient.Builder()
            .addInterceptor {
                throw IOException("Simulated unreachable Second Estiraha network")
            }
            .build()

        val checker = PortalConnectivityChecker(
            plainHttpClient = failingClient,
            cookieLookup = { null }
        )

        val result = checker.probePortal(UrlValidator.DEFAULT_PORTAL_URL)
        assertTrue(result is PortalProbeResult.Unreachable)

        val invalidScheme = checker.probePortal("smb://30.10.10.10/media")
        assertTrue(invalidScheme is PortalProbeResult.Unreachable)
    }

    @Test
    fun sourceSettingsAndDownloads_remainStrictlyIsolatedInRoom() = runTest {
        val settingsDao = database.settingsDao()
        val embyDownloadsDao = database.downloadRecordDao()
        val portalDownloadsDao = database.portalDownloadDao()

        // Configure both independent sources
        settingsDao.upsertSettings(
            AppSettingsEntity(
                serverUrl = UrlValidator.DEFAULT_SERVER_URL,
                portalUrl = UrlValidator.DEFAULT_PORTAL_URL,
                username = "emby_source1_user",
                encryptedPassword = "ENC_SOURCE1_ONLY"
            )
        )

        // Add downloads to both independent tables
        embyDownloadsDao.upsertRecords(
            listOf(
                DownloadRecordEntity(
                    embyItemId = "emby-item-1",
                    title = "فيلم الاستراحة الأولى",
                    mediaType = DownloadRecordEntity.TYPE_MOVIE
                )
            )
        )
        portalDownloadsDao.upsert(
            PortalDownloadEntity(
                systemDownloadId = 9001L,
                title = "فيلم الاستراحة الثانية",
                fileName = "source2_movie.mp4",
                sourceUrl = "http://30.10.10.10/movies/source2_movie.mp4"
            )
        )

        // Updating Source 2 URL must NOT alter Source 1 Emby URL or credentials
        val before = settingsDao.getSettingsOnce()!!
        settingsDao.upsertSettings(before.copy(portalUrl = "http://30.10.10.10/portal/"))
        val afterPortalUpdate = settingsDao.getSettingsOnce()!!
        assertEquals("http://30.30.30.30:8096", afterPortalUpdate.serverUrl)
        assertEquals("emby_source1_user", afterPortalUpdate.username)
        assertEquals("ENC_SOURCE1_ONLY", afterPortalUpdate.encryptedPassword)
        assertEquals("http://30.10.10.10/portal/", afterPortalUpdate.portalUrl)

        // Clearing Source 2 downloads must NOT touch Source 1 Emby download records
        portalDownloadsDao.clearAll()
        assertEquals(0, portalDownloadsDao.observeAll().first().size)
        assertEquals(1, embyDownloadsDao.observeAllRecords().first().size)
        assertFalse(embyDownloadsDao.observeAllRecords().first().isEmpty())
    }
}
