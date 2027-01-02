package com.insta360lite.app.core.sdk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.insta360lite.app.core.i18n.trStatic

/** Keeps the camera Wi-Fi/BLE session alive across background pickers and brief app switches. */
class CameraSessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        val chId = "insta_lite_camera_session"
        nm?.createNotificationChannel(
            NotificationChannel(chId, trStatic("Camera Connection"), NotificationManager.IMPORTANCE_LOW).apply {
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
            .setContentText(trStatic("Camera session active"))
            .setContentIntent(pi)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        return START_NOT_STICKY
    }

    companion object {
        fun start(ctx: Context) {
            runCatching {
                ctx.startForegroundService(Intent(ctx, CameraSessionService::class.java))
            }
        }

        fun stop(ctx: Context) {
            runCatching {
                ctx.stopService(Intent(ctx, CameraSessionService::class.java))
            }
        }
    }
}
