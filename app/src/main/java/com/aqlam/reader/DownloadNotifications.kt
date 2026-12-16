package com.aqlam.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.ForegroundInfo
import java.util.concurrent.Executors

internal const val DOWNLOAD_ACTION_PAUSE = "com.aqlam.reader.download.PAUSE"
internal const val DOWNLOAD_ACTION_CANCEL = "com.aqlam.reader.download.CANCEL"
private const val DOWNLOAD_CHANNEL = "aqlam-download-transfers"
private const val NOTIFICATION_IDS = "aqlam-download-notification-ids"
private const val FIRST_DOWNLOAD_ID = 0x41000000

internal fun downloadNotificationPercent(bytes: Long, total: Long): Int? =
    if (total <= 0L) null else (bytes.coerceIn(0L, total).toDouble() / total * 100).toInt().coerceIn(0, 100)

internal fun downloadNotificationAction(action: String?, rawId: String?): Pair<String, Long>? {
    if (action != DOWNLOAD_ACTION_PAUSE && action != DOWNLOAD_ACTION_CANCEL) return null
    val id = rawId?.toLongOrNull()?.takeIf { it > 0L && it.toString() == rawId } ?: return null
    return action to id
}

internal object DownloadNotifications {
    private val idLock = Any()

    private fun notificationId(context: Context, id: Long): Int = synchronized(idLock) {
        val preferences = context.getSharedPreferences(NOTIFICATION_IDS, Context.MODE_PRIVATE)
        val key = "download:$id"
        preferences.getInt(key, 0).takeIf { it >= FIRST_DOWNLOAD_ID }?.let { return@synchronized it }
        val next = preferences.getLong("next", FIRST_DOWNLOAD_ID.toLong())
        check(next in FIRST_DOWNLOAD_ID.toLong()..Int.MAX_VALUE.toLong()) { "No download notification ID available" }
        check(preferences.edit().putInt(key, next.toInt()).putLong("next", next + 1L).commit()) {
            "Unable to persist download notification ID"
        }
        next.toInt()
    }

    fun foreground(context: Context, id: Long, title: String, downloadedBytes: Long, totalBytes: Long): ForegroundInfo {
        require(id > 0L)
        val ar = context.getSharedPreferences("mira", Context.MODE_PRIVATE).getBoolean("arabic", true)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(DOWNLOAD_CHANNEL,
            if (ar) "تنزيلات أقلام" else "AQLAM downloads", NotificationManager.IMPORTANCE_LOW).apply {
            description = if (ar) "تقدم تنزيل الكتب وإدارته"
            else "Book download progress and controls"
            setShowBadge(false)
        })
        val percent = downloadNotificationPercent(downloadedBytes, totalBytes)
        val notice = Notification.Builder(context, DOWNLOAD_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.take(180).ifBlank { if (ar) "تنزيل كتاب" else "Downloading a book" })
            .setContentText(if (ar) "جارٍ التنزيل" else "Downloading")
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent ?: 0, percent == null)
            .addAction(Notification.Action.Builder(null, if (ar) "إيقاف مؤقت" else "Pause",
                actionIntent(context, id, DOWNLOAD_ACTION_PAUSE)).build())
            .addAction(Notification.Action.Builder(null, if (ar) "إلغاء" else "Cancel",
                actionIntent(context, id, DOWNLOAD_ACTION_CANCEL)).build())
            .build()
        val notificationId = notificationId(context, id)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(notificationId, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(notificationId, notice)
    }

    fun clear(context: Context, id: Long) {
        val key = "download:$id"
        val value = context.getSharedPreferences(NOTIFICATION_IDS, Context.MODE_PRIVATE).getInt(key, 0)
        if (value >= FIRST_DOWNLOAD_ID) context.getSystemService(NotificationManager::class.java)?.cancel(value)
    }

    private fun actionIntent(context: Context, id: Long, action: String): PendingIntent {
        val data = Uri.Builder().scheme("aqlam").authority("download-action").appendPath(id.toString()).build()
        val intent = Intent(context, DownloadActionReceiver::class.java).setAction(action).setData(data)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }
}

/** Private manifest receiver: receives only immutable app-owned PendingIntents, never a URL/path. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.data ?: return
        if (data.scheme != "aqlam" || data.authority != "download-action" || data.pathSegments.size != 1 ||
            data.query != null || data.fragment != null) return
        val (action, id) = downloadNotificationAction(intent.action, data.pathSegments.single()) ?: return
        val app = context.applicationContext
        val pending = goAsync()
        try {
            actions.execute {
                try {
                    val downloads = ResumableDownloads(app)
                    synchronized(ResumableDownloads.lock) {
                        if (downloads.record(id) != null && downloads.active(id)) {
                            if (action == DOWNLOAD_ACTION_PAUSE) downloads.pause(id) else downloads.remove(id)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("AQLAM", "Unable to handle download notification", e)
                } finally {
                    pending.finish()
                }
            }
        } catch (e: Exception) {
            pending.finish()
            Log.w("AQLAM", "Unable to queue download notification action", e)
        }
    }

    companion object {
        private val actions = Executors.newSingleThreadExecutor()
    }
}
