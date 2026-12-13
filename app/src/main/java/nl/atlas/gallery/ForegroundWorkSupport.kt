package nl.atlas.gallery

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import kotlinx.coroutines.CancellationException
import nl.atlas.gallery.featureidentity.install.IdentityModelInstallWorker

/**
 * LIFE-2 (#1794): shared foreground-service promotion and native notification
 * helpers for user-initiated expedited WorkManager jobs (manual face scan and
 * speed test). Reuses the manifest's already-declared `dataSync` service type
 * (#619) and the Lapis held-sphere notification mark (#803).
 */
internal object ForegroundWorkSupport {
    private const val WORK_FOREGROUND_SERVICE = "androidx.work.impl.foreground.SystemForegroundService"
    private const val DATA_SYNC_PERMISSION = "android.permission.FOREGROUND_SERVICE_DATA_SYNC"

    val accentColor: Int get() = IdentityModelInstallWorker.ACCENT

    fun smallIcon(context: Context): Icon = IdentityModelInstallWorker.smallIcon(context)

    fun notificationManager(context: Context): NotificationManager =
        context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun areNotificationsEnabled(context: Context): Boolean = try {
        notificationManager(context).areNotificationsEnabled()
    } catch (error: RuntimeException) {
        // Keep the original failure in the log; callers only get the safe fallback.
        Log.w("ForegroundWork", "Notification permission query failed", error)
        false
    }

    fun ensureSilentChannel(context: Context, channelId: String, name: String) {
        notificationManager(context).createNotificationChannel(
            NotificationChannel(channelId, name, NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun launchAtlasIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context.applicationContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context.applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** True when the merged manifest gives SystemForegroundService the dataSync type (and its permission on 14+). */
    fun dataSyncDeclared(context: Context): Boolean = try {
        val app = context.applicationContext
        val component = ComponentName(app.packageName, WORK_FOREGROUND_SERVICE)
        val pm = app.packageManager
        val service = if (Build.VERSION.SDK_INT >= 33) {
            pm.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.getServiceInfo(component, 0)
        }
        val typed = service.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0
        typed && (Build.VERSION.SDK_INT < 34 ||
            app.checkSelfPermission(DATA_SYNC_PERMISSION) == PackageManager.PERMISSION_GRANTED)
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun dataSyncForegroundInfo(
        context: Context,
        notificationId: Int,
        notification: Notification
    ): ForegroundInfo? {
        val dataSync = dataSyncDeclared(context)
        return when {
            Build.VERSION.SDK_INT >= 34 ->
                if (dataSync) ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else null
            dataSync -> ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(notificationId, notification)
        }
    }

    /**
     * Promotes [worker] to a foreground service when the platform permits it.
     * Returns null on success, or the full raw diagnostic text when promotion
     * was refused so callers can retain and surface the real cause.
     */
    suspend fun tryStartForeground(
        worker: CoroutineWorker,
        notificationId: Int,
        notification: Notification,
        logTag: String
    ): String? {
        val info = dataSyncForegroundInfo(worker.applicationContext, notificationId, notification)
            ?: return "dataSync foreground service type unavailable in manifest".also {
                Log.w(logTag, it)
            }
        return try {
            worker.setForeground(info)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalStateException) {
            // Includes ForegroundServiceStartNotAllowedException on Android 12+.
            val trace = error.stackTraceToString()
            Log.w(logTag, "Foreground promotion refused", error)
            notifyProgress(worker.applicationContext, notificationId, notification, logTag)
            trace
        } catch (error: SecurityException) {
            val trace = error.stackTraceToString()
            Log.w(logTag, "Foreground promotion denied by security policy", error)
            notifyProgress(worker.applicationContext, notificationId, notification, logTag)
            trace
        }
    }

    /**
     * Updates the ongoing notification only when Android allows posting for this app.
     * Returns true when posted, false when notifications are denied or blocked.
     */
    fun notifyProgress(
        context: Context,
        notificationId: Int,
        notification: Notification,
        logTag: String
    ): Boolean {
        val manager = notificationManager(context)
        if (!manager.areNotificationsEnabled()) return false
        return try {
            manager.notify(notificationId, notification)
            true
        } catch (error: SecurityException) {
            Log.w(logTag, "Notification update denied", error)
            false
        }
    }

    fun clearNotification(context: Context, notificationId: Int) {
        try {
            notificationManager(context).cancel(notificationId)
        } catch (error: RuntimeException) {
            Log.w("ForegroundWork", "Notification cleanup failed for id=$notificationId", error)
        }
    }
}
