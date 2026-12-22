package nl.atlas.gallery.featureidentity.install

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.R
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featureidentity.local.IdentityModelManifest

/**
 * IDS-19 (#619): downloads and verifies the OD-1 model set after the user's tap. Foreground
 * work with a progress notification and a Cancel action where the platform allows it; it
 * resumes from the partial file after the app is killed and retries with backoff when the
 * connection drops. A wrong hash or size fails at once and is not retried.
 *
 * Foreground on Android 14+: WorkManager's SystemForegroundService needs the `dataSync`
 * service type and FOREGROUND_SERVICE_DATA_SYNC in the app manifest (a protected path, its
 * own PR for Lukas). Until those exist, the worker runs as ordinary background work with the
 * same notification, still resumable; it checks the manifest at run time and never asks the
 * platform for a type the manifest does not declare.
 *
 * BRAND-V17 (#803): the notification wears the Lapis held-sphere mark (the BRAND-L3 monochrome
 * launcher layer, cropped to fill the status-bar icon box) and the Lapis accent, and says the
 * real downloaded and total megabytes. Android owns the notification's layout and type.
 */
class IdentityModelInstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        private const val CHANNEL = "atlas-identity-models"
        private const val NOTIFICATION_ID = 26019
        /** Connection drops retried with exponential backoff (30 s doubling) before failing. */
        const val MAX_ATTEMPTS = 8
        private const val PROGRESS_INTERVAL_MS = 500L
        /** WorkManager's own foreground service (named, not imported: it is library-internal API). */
        private const val WORK_FOREGROUND_SERVICE = "androidx.work.impl.foreground.SystemForegroundService"
        private const val DATA_SYNC_PERMISSION = "android.permission.FOREGROUND_SERVICE_DATA_SYNC"

        /** Lapis brand fill (BRAND-L2 light role); Android adjusts it for contrast in a dark shade. */
        internal val ACCENT = AtlasTokens.Colors.Light.BrandFill.toArgb()

        /**
         * Share of the 108 dp monochrome layer's height taken by the mark (y 31.7 to 79.0 after
         * its 0.77 safe-zone scale) and the mark's centre on that canvas, so the layer can be drawn
         * enlarged and the mark fills 20 of the status bar icon's 24 dp, like platform icons.
         */
        private const val MARK_HEIGHT = 47.3f / 108f
        private const val MARK_CENTRE_X = 54f / 108f
        private const val MARK_CENTRE_Y = 55.35f / 108f
        private const val ICON_FILL = 20f / 24f

        @Volatile private var markIcon: Icon? = null

        /** The held-sphere mark as an alpha-only small icon; Android tints it. */
        internal fun smallIcon(context: Context): Icon = markIcon ?: synchronized(this) {
            markIcon ?: run {
                val size = (24 * context.resources.displayMetrics.density).toInt().coerceAtLeast(24)
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val layer = requireNotNull(context.getDrawable(R.drawable.ic_launcher_monochrome)).mutate()
                val drawn = size * ICON_FILL / MARK_HEIGHT
                val left = size / 2f - drawn * MARK_CENTRE_X
                val top = size / 2f - drawn * MARK_CENTRE_Y
                layer.setBounds(left.toInt(), top.toInt(), (left + drawn).toInt(), (top + drawn).toInt())
                layer.setTint(android.graphics.Color.WHITE)
                layer.draw(Canvas(bitmap))
                Icon.createWithBitmap(bitmap).also { markIcon = it }
            }
        }

        /** "12 of 41 MB": whole megabytes, the total never rounded below what was counted. */
        internal fun progressText(bytes: Long, total: Long): String {
            val mb = 1_000_000.0
            val totalMb = kotlin.math.ceil(total / mb).toLong().coerceAtLeast(1)
            val doneMb = (bytes / mb).toLong().coerceIn(0, totalMb)
            return String.format(Locale.US, "%d of %d MB", doneMb, totalMb)
        }

        /**
         * The install notification for [state]. Kept free of worker state so the evidence test
         * posts exactly what the worker posts; [cancel] is WorkManager's cancel intent.
         */
        internal fun buildNotification(
            context: Context,
            state: InstallState,
            cancel: android.app.PendingIntent?
        ): Notification {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Swap person setup", NotificationManager.IMPORTANCE_LOW))
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(smallIcon(context))
                .setColor(ACCENT)
                .setContentTitle("Downloading Swap person")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (cancel != null) builder.addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            when (state) {
                is InstallState.Downloading -> {
                    val permille = if (state.total > 0) (state.bytes * 1000 / state.total).toInt().coerceIn(0, 1000) else 0
                    builder.setProgress(1000, permille, false)
                        .setContentText(progressText(state.bytes, state.total))
                }
                InstallState.Verifying -> builder.setProgress(0, 0, true).setContentText("Checking files")
                else -> Unit
            }
            return builder.build()
        }

        /** Drops the progress notification, also one a killed process left behind. */
        fun clearNotification(context: Context) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        }
    }

    private val entries = IdentityModelManifest.entries

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val set = IdentityModelInstaller.install(applicationContext, entries)
        goForeground(InstallState.Downloading(set.doneBytes(), set.totalBytes))
        var lastSent = 0L
        val outcome = set.run(isCancelled = { isStopped }) { state ->
            val now = SystemClock.elapsedRealtime()
            if (state is InstallState.Downloading && now - lastSent < PROGRESS_INTERVAL_MS) return@run
            lastSent = now
            setProgressAsync(
                workDataOf(
                    IdentityModelInstaller.PROGRESS_BYTES to ((state as? InstallState.Downloading)?.bytes ?: set.totalBytes),
                    IdentityModelInstaller.PROGRESS_VERIFYING to (state is InstallState.Verifying)
                )
            )
            notifyProgress(state)
        }
        clearNotification(applicationContext)
        when (outcome) {
            ModelSetInstall.Outcome.Installed -> Result.success()
            ModelSetInstall.Outcome.Blocked -> Result.failure()
            ModelSetInstall.Outcome.Cancelled -> {
                // The user's Cancel frees the space (IdentityModelInstaller.cancel does the same after
                // the work is gone, which also covers queued work); a stop for lost connection or
                // quota keeps the partial file so the next run resumes it.
                if (stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) set.discardUnfinished()
                Result.retry()
            }
            is ModelSetInstall.Outcome.Failed ->
                if (outcome.retryable && runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry()
                else Result.failure(workDataOf(IdentityModelInstaller.OUTPUT_FAILURE to outcome.reason.name))
        }
    }

    private suspend fun goForeground(state: InstallState) {
        val info = foregroundInfo(notification(state)) ?: run { notifyProgress(state); return }
        try {
            setForeground(info)
        } catch (_: IllegalStateException) {
            // Not allowed now (for example started from the background on Android 12+): carry on
            // as background work; the partial file makes it resumable either way.
            notifyProgress(state)
        }
    }

    private fun foregroundInfo(notification: Notification): ForegroundInfo? {
        val dataSync = dataSyncDeclared()
        return when {
            Build.VERSION.SDK_INT >= 34 ->
                if (dataSync) ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else null
            dataSync -> ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    /** True when the merged manifest gives SystemForegroundService the dataSync type (and its permission on 14+). */
    private fun dataSyncDeclared(): Boolean = try {
        val component = ComponentName(applicationContext.packageName, WORK_FOREGROUND_SERVICE)
        val pm = applicationContext.packageManager
        val service = if (Build.VERSION.SDK_INT >= 33) {
            pm.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.getServiceInfo(component, 0)
        }
        val typed = service.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0
        typed && (Build.VERSION.SDK_INT < 34 ||
            applicationContext.checkSelfPermission(DATA_SYNC_PERMISSION) == PackageManager.PERMISSION_GRANTED)
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun manager() = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(state: InstallState): Notification = buildNotification(
        applicationContext, state, WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    )

    /** Posting needs the notification permission on Android 13+; without it this is a quiet no-op. */
    private fun notifyProgress(state: InstallState) {
        val manager = manager()
        if (!manager.areNotificationsEnabled()) return
        try { manager.notify(NOTIFICATION_ID, notification(state)) } catch (_: SecurityException) { }
    }

}
