package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.example.di.AppContainer
import com.example.ui.EstirahaApp
import com.example.ui.MainViewModel
import com.example.ui.theme.EstirahaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val container = AppContainer.getInstance(applicationContext)
        val viewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(
                repository = container.repository,
                downloadEngine = container.downloadEngine,
                storageTargetFactory = container.storageTargetFactory
            )
        )[MainViewModel::class.java]

        setContent {
            EstirahaTheme {
                EstirahaApp(
                    viewModel = viewModel,
                    imageLoader = container.imageLoader
                )
            }
        }
    }
}
