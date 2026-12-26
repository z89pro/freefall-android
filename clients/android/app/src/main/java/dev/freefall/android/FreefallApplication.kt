package dev.freefall.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

/**
 * Application entry point creating notification channels for foreground
 * screen capture and optional floating companion overlay.
 */
class FreefallApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        val captureChannel = NotificationChannel(
            CHANNEL_CAPTURE,
            "Screen Sharing",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shown while Freefall captures the screen for the active session."
            setShowBadge(false)
        }

        val overlayChannel = NotificationChannel(
            CHANNEL_OVERLAY,
            "Floating Companion Pill",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Shown while the optional floating status pill and Stop control are visible."
            setShowBadge(false)
        }

        manager.createNotificationChannel(captureChannel)
        manager.createNotificationChannel(overlayChannel)
    }

    companion object {
        const val CHANNEL_CAPTURE = "freefall_capture"
        const val CHANNEL_OVERLAY = "freefall_overlay"
        const val NOTIFICATION_ID_CAPTURE = 1001
        const val NOTIFICATION_ID_OVERLAY = 1002
    }
}
