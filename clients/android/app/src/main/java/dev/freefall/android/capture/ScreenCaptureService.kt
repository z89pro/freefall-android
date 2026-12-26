package dev.freefall.android.capture

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.freefall.android.FreefallApplication
import dev.freefall.android.MainActivity
import dev.freefall.android.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground service hosting an active Android MediaProjection session.
 *
 * Uses `foregroundServiceType="mediaProjection"` on Android 10+ and surfaces
 * a persistent notification with a one-tap Stop action so the user is always
 * aware when the screen is being shared.
 */
class ScreenCaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                onStopRequested?.invoke("Screen sharing stopped from notification")
                stopCaptureInternal()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                startForegroundCompat()
                _isRunning.value = true
                onStarted?.invoke()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCaptureInternal()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                FreefallApplication.NOTIFICATION_ID_CAPTURE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(FreefallApplication.NOTIFICATION_ID_CAPTURE, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, FreefallApplication.CHANNEL_CAPTURE)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_stop),
                stopPendingIntent,
            )
            .build()
    }

    private fun stopCaptureInternal() {
        _isRunning.value = false
        clearPendingProjection()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        const val ACTION_START = "dev.freefall.android.capture.START"
        const val ACTION_STOP = "dev.freefall.android.capture.STOP"

        data class ProjectionGrant(
            val resultCode: Int,
            val data: Intent,
        )

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        private var pendingGrant: ProjectionGrant? = null

        @Volatile
        var onStarted: (() -> Unit)? = null

        @Volatile
        var onStopRequested: ((String) -> Unit)? = null

        fun setPendingProjection(resultCode: Int, data: Intent) {
            if (resultCode == Activity.RESULT_OK) {
                pendingGrant = ProjectionGrant(resultCode, data)
            }
        }

        fun consumePendingProjection(): ProjectionGrant? {
            val grant = pendingGrant
            pendingGrant = null
            return grant
        }

        fun peekPendingProjection(): ProjectionGrant? = pendingGrant

        fun clearPendingProjection() {
            pendingGrant = null
        }

        fun start(context: Context) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
            _isRunning.value = false
            clearPendingProjection()
        }
    }
}
