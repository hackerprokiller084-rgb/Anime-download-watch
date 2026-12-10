package com.example.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.storage.FormatUtils
import com.example.storage.MediaStoreStorageManager

class DownloadNotificationHelper(
    private val context: Context,
    private val storageManager: MediaStoreStorageManager
) {

    companion object {
        const val CHANNEL_PROGRESS = "axion_download_progress"
        const val CHANNEL_COMPLETE = "axion_download_complete"
        const val FOREGROUND_NOTIFICATION_ID = 4101
    }

    init {
        createChannels()
    }

    fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                context.getString(R.string.notif_channel_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live progress for active anime episode downloads."
                setShowBadge(false)
            }

            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE,
                context.getString(R.string.notif_channel_complete_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when episode downloads finish or fail."
            }

            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(completeChannel)
        }
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildForegroundProgressNotification(
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): Notification {
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_TARGET_TAB, MainActivity.TAB_DOWNLOADS)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    fun updateForegroundProgress(
        title: String,
        progressPercent: Int,
        speedBytesPerSec: Long,
        indeterminate: Boolean,
        enabled: Boolean
    ) {
        if (!enabled || !hasNotificationPermission()) return
        val speedText = if (speedBytesPerSec > 0) " · ${FormatUtils.formatSpeed(speedBytesPerSec)}" else ""
        val subtitle = if (indeterminate) "Downloading$speedText" else "$progressPercent%$speedText"
        val notification = buildForegroundProgressNotification(
            title = title,
            subtitle = subtitle,
            progressPercent = progressPercent,
            indeterminate = indeterminate
        )
        runCatching {
            NotificationManagerCompat.from(context).notify(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    fun showDownloadCompleteNotification(
        downloadId: String,
        animeTitle: String,
        episodeName: String,
        contentUri: String,
        mimeType: String,
        enabled: Boolean
    ) {
        if (!enabled || !hasNotificationPermission()) return

        val playIntent = storageManager.createSafeMediaPlayIntent(contentUri, mimeType)
            ?: Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_TARGET_TAB, MainActivity.TAB_HISTORY)
            }

        val pendingIntent = PendingIntent.getActivity(
            context,
            downloadId.hashCode(),
            playIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.notif_download_complete_title))
            .setContentText("$animeTitle · $episodeName saved to Download/AXION_ANIME")
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(downloadId.hashCode(), notification)
        }
    }

    fun showDownloadFailedNotification(
        downloadId: String,
        animeTitle: String,
        reason: String,
        enabled: Boolean
    ) {
        if (!enabled || !hasNotificationPermission()) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_TARGET_TAB, MainActivity.TAB_DOWNLOADS)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            downloadId.hashCode() + 1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.notif_download_failed_title))
            .setContentText("$animeTitle: $reason")
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(downloadId.hashCode(), notification)
        }
    }
}
