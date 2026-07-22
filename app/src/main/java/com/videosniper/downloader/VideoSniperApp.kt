package com.videosniper.downloader

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

/**
 * VideoSniperApp — Application subclass.
 *
 * Responsibilities:
 *  • Create notification channels on API 26+ at startup.
 *  • Lightweight — no global singletons or heavy SDK initializations.
 */
class VideoSniperApp : Application() {

    companion object {
        const val CHANNEL_DOWNLOAD  = "download_channel"
        const val CHANNEL_SERVICE   = "service_channel"
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannels()
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        // Download progress / completion channel
        NotificationChannel(
            CHANNEL_DOWNLOAD,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows video download progress and completion"
            setShowBadge(false)
            nm.createNotificationChannel(this)
        }

        // Accessibility service status channel (required for foreground service)
        NotificationChannel(
            CHANNEL_SERVICE,
            "Sniffing Service",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Background service that monitors for video playback"
            setShowBadge(false)
            nm.createNotificationChannel(this)
        }
    }
}
