package com.example.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.example.AxionAnimeApp
import com.example.R

/**
 * Foreground service (dataSync) that keeps active anime media downloads reliable
 * across Android 10–16 while updating live notification progress.
 */
class DownloadForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.example.download.ACTION_START"
        const val ACTION_STOP = "com.example.download.ACTION_STOP"
        const val EXTRA_TITLE = "extra_title"

        fun start(context: Context, title: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.stopService(intent)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as? AxionAnimeApp
        val helper = app?.container?.notificationHelper
        val title = intent?.getStringExtra(EXTRA_TITLE)
            ?: getString(R.string.notif_downloading_title)

        if (helper != null) {
            val notification = helper.buildForegroundProgressNotification(
                title = title,
                subtitle = "Preparing secure download…",
                progressPercent = 0,
                indeterminate = true
            )
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        DownloadNotificationHelper.FOREGROUND_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(
                        DownloadNotificationHelper.FOREGROUND_NOTIFICATION_ID,
                        notification
                    )
                }
            }
        }

        return START_NOT_STICKY
    }
}
