package com.insta360lite.app.core.sdk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/** Keeps the camera Wi-Fi/BLE session alive across background pickers and brief app switches. */
class CameraSessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        val chId = "insta_lite_camera_session"
        nm?.createNotificationChannel(
            NotificationChannel(chId, "Camera Connection", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        val pi = PendingIntent.getActivity(
            this, 1,
            run {
                val li = packageManager.getLaunchIntentForPackage(packageName)
                li?.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                li
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif: Notification = NotificationCompat.Builder(this, chId)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Insta360 Lite")
            .setContentText("Camera session active")
            .setContentIntent(pi)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(1001, notif)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ACTION_STOP = "com.insta360lite.app.action.STOP_SESSION"

        fun start(ctx: Context) {
            runCatching {
                ctx.startForegroundService(Intent(ctx, CameraSessionService::class.java))
            }
        }

        fun stop(ctx: Context) {
            runCatching {
                ctx.startService(Intent(ctx, CameraSessionService::class.java).apply { action = ACTION_STOP })
            }
        }
    }
}
