package com.raceiq.pro

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import com.raceiq.pro.service.LiveOverlayBus
import com.raceiq.pro.ui.RaceIQApp
import com.raceiq.pro.ui.RaceIQTheme
import com.raceiq.pro.ui.RaceIQViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: RaceIQViewModel by viewModels {
        val app = application as RaceIQApplication
        RaceIQViewModel.Factory(
            storage = app.repository,
            engine = app.engine,
            screenshotAnalyzer = app.screenshotReader,
            liveOverlayFlow = LiveOverlayBus.state,
            modelManager = app.modelManager,
            onDeviceJudge = app.onDeviceJudge,
            remoteJudgeClient = app.remoteJudgeClient
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            handleSharedScreenshotIntent(intent)
        }

        setContent {
            RaceIQTheme {
                RaceIQApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedScreenshotIntent(intent)
    }

    private fun handleSharedScreenshotIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        if (intent.type?.startsWith("image/") != true) return
        val imageUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: return
        viewModel.analyzeScreenshot(imageUri)
    }
}
