package com.jieli.bt.sdk.ui.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.jieli.bt.sdk.R

/**
 * PiHomeService
 *
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 杰理之家服务(前台服务)
 */
class PiHomeService : Service() {

    companion object {

        private const val CHANNEL_ID = "pi_home_channel"

        private const val NOTIFICATION_ID = 0x1086
    }

    inner class LocalBinder : Binder() {
        fun getService(): PiHomeService = this@PiHomeService
    }

    private val binder = LocalBinder()


    override fun onBind(intent: Intent): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()
        startForegroundCompat()
    }

    override fun onDestroy() {
        super.onDestroy()

        stopForeground(NOTIFICATION_ID)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.app_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.service_channel_desc)
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        notificationManager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat() {
        val pendingIntent = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_content))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}