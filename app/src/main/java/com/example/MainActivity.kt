package com.example

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.example.di.AppContainer
import com.example.ui.EstirahaApp
import com.example.ui.MainViewModel
import com.example.ui.theme.EstirahaTheme

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: MainViewModel
    private var downloadCompleteReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val container = AppContainer.getInstance(applicationContext)
        viewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(
                repository = container.repository,
                downloadEngine = container.downloadEngine,
                storageTargetFactory = container.storageTargetFactory,
                portalDownloadManager = container.portalDownloadManager,
                portalConnectivityChecker = container.portalConnectivityChecker
            )
        )[MainViewModel::class.java]

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
                    viewModel.refreshPortalDownloads()
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
        downloadCompleteReceiver = receiver

        setContent {
            EstirahaTheme {
                EstirahaApp(
                    viewModel = viewModel,
                    imageLoader = container.imageLoader
                )
            }
        }
    }

    override fun onDestroy() {
        downloadCompleteReceiver?.let { runCatching { unregisterReceiver(it) } }
        downloadCompleteReceiver = null
        super.onDestroy()
    }
}
