package com.raceiq.pro

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.ocr.AndroidScreenshotReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class RaceIQApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val repository: EnginePreferencesRepository by lazy {
        EnginePreferencesRepository(applicationContext)
    }

    val engine: RaceIQEngine by lazy {
        RaceIQEngine()
    }

    val screenshotReader: AndroidScreenshotReader by lazy {
        AndroidScreenshotReader(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        appScope.launch {
            val saved = repository.dataFlow.first()
            engine.restore(saved.snapshot)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID_OVERLAY,
                "RaceIQ Live Auto-Logger",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "ফ্লোটিং HUD ও লাইভ Chamet Race অটো-ফিল সার্ভিস"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID_OVERLAY = "raceiq_overlay_channel"
    }
}
