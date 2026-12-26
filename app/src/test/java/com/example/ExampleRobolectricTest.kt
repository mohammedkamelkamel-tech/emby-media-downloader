package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettingsEntity
import com.example.data.local.DownloadRecordEntity
import com.example.security.UrlValidator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
                username = "guest_user",
                encryptedPassword = "ENC_BASE64_VALUE"
            )
        )
        val loadedSettings = settingsDao.getSettingsOnce()
        assertEquals("http://30.30.30.30:8096", loadedSettings?.serverUrl)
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
}
