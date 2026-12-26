package com.example.di

import android.content.Context
import androidx.room.Room
import coil.ImageLoader
import com.example.data.download.MediaDownloadEngine
import com.example.data.download.StorageTargetFactory
import com.example.data.local.AppDatabase
import com.example.data.remote.EmbyApiClient
import com.example.data.remote.EmbyApiService
import com.example.data.repository.EmbyRepository
import com.example.security.AndroidKeystoreCipher
import com.squareup.moshi.Moshi
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
        }
    }

    private val database: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        "estiraha_emby_downloader.db"
    )
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
        .build()

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Dedicated streaming client for large video downloads without body/header logging. */
    private val downloadOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val moshi: Moshi = Moshi.Builder().build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl("http://localhost/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    private val embyApiService: EmbyApiService = retrofit.create(EmbyApiService::class.java)
    private val embyApiClient: EmbyApiClient = EmbyApiClient(embyApiService)
    private val secretCipher = AndroidKeystoreCipher()

    val repository: EmbyRepository = EmbyRepository(
        settingsDao = database.settingsDao(),
        downloadRecordDao = database.downloadRecordDao(),
        apiClient = embyApiClient,
        secretCipher = secretCipher
    )

    val storageTargetFactory: StorageTargetFactory = StorageTargetFactory(appContext)

    val downloadEngine: MediaDownloadEngine = MediaDownloadEngine(
        okHttpClient = downloadOkHttpClient,
        downloadRecordDao = database.downloadRecordDao(),
        sessionProvider = { repository.activeSession.value },
        deviceIdProvider = { repository.getCurrentDeviceId() },
        reauthenticateProvider = { repository.reauthenticateSilently() }
    )

    val portalDownloadManager: com.example.data.download.PortalDownloadManager =
        com.example.data.download.PortalDownloadManager(
            context = appContext,
            portalDownloadDao = database.portalDownloadDao()
        )

    /** Independent HTTP probe for Source 2 (Second Estiraha) — never shares Emby headers or tokens. */
    val portalConnectivityChecker: com.example.data.remote.PortalConnectivityChecker =
        com.example.data.remote.PortalConnectivityChecker(
            plainHttpClient = okHttpClient
        )

    /**
     * Authenticated Coil ImageLoader that attaches X-Emby-Token strictly to requests targeting
     * the authenticated Emby server host/port (never via query params and never to other hosts).
     */
    val imageLoader: ImageLoader = ImageLoader.Builder(appContext)
        .okHttpClient {
            okHttpClient.newBuilder()
                .addInterceptor { chain ->
                    val original = chain.request()
                    val session = repository.activeSession.value
                    val sessionUrl = session?.serverUrl?.toHttpUrlOrNull()
                    val shouldAttachToken = session != null &&
                        sessionUrl != null &&
                        original.url.host.equals(sessionUrl.host, ignoreCase = true) &&
                        original.url.port == sessionUrl.port

                    val request = if (shouldAttachToken) {
                        original.newBuilder()
                            .header("X-Emby-Token", session.accessToken)
                            .build()
                    } else {
                        original
                    }
                    chain.proceed(request)
                }
                .build()
        }
        .crossfade(true)
        .build()
}
