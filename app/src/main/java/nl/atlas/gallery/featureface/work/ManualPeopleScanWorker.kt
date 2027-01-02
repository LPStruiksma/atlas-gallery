package nl.atlas.gallery.featureface.work

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nl.atlas.gallery.ForegroundWorkSupport
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.restorePeopleScanInBackground

/**
 * Pure presentation state for the user-initiated foreground "Scan now"
 * notification and Settings row. Counts come directly from [PeopleDiscoveryHost].
 */
internal data class ManualScanNotificationState(
    val processed: Int = 0,
    val total: Int = 0,
    val preparing: Boolean = false,
    val stopping: Boolean = false
)

/** One Atlas ongoing-scan copy ("Finding faces, 12,340 of 271,000"), sentence case, no middle dots. */
internal fun manualScanProgressLine(
    processed: Int,
    total: Int,
    locale: Locale = Locale.getDefault()
): String {
    if (total <= 0) return "Preparing face scan"
    val numbers = NumberFormat.getIntegerInstance(locale)
    return "Finding faces, ${numbers.format(processed.coerceAtLeast(0))} of ${numbers.format(total)}"
}

/** Notification body under title "Finding faces": plain counts or state, never identities or filenames. */
internal fun manualScanNotificationText(
    state: ManualScanNotificationState,
    locale: Locale = Locale.getDefault()
): String = when {
    state.stopping -> "Stopping face scan"
    state.preparing || state.total <= 0 -> "Preparing face scan"
    else -> {
        val numbers = NumberFormat.getIntegerInstance(locale)
        "${numbers.format(state.processed.coerceAtLeast(0))} of ${numbers.format(state.total)}"
    }
}

/**
 * LIFE-2 (#1794): schedules user-initiated foreground "Scan now" work on its own
 * unique WorkManager chain, completely separate from charging-only
 * [PeopleScanWorkScheduler]. No media keys, URIs or opt-in flags enter WorkManager Data.
 */
object ManualPeopleScanScheduler {
    const val UNIQUE_NAME = "atlas-native-people-manual-scan-v1"

    fun request(): OneTimeWorkRequest =
        OneTimeWorkRequest.Builder(ManualPeopleScanWorker::class.java)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresStorageNotLow(true)
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .build()
            )
            .build()

    fun enqueue(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request())
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_NAME)
    }
}

/**
 * LIFE-2 (#1794): user-initiated expedited foreground worker for "Scan now".
 * Continues across ON_PAUSE/ON_STOP (share sheet, trash prompt, Home -> back)
 * with a native ongoing notification and Stop action, while preserving every
 * live battery, thermal, storage and photo-grant hold.
 */
class ManualPeopleScanWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val CHANNEL = "atlas-manual-face-scan"
        const val NOTIFICATION_ID = 26020
        private const val TAG = "ATLAS_FACE_MANUAL"
        private const val PROGRESS_INTERVAL_MS = 500L

        internal fun buildNotification(
            context: Context,
            state: ManualScanNotificationState,
            cancel: PendingIntent?,
            locale: Locale = Locale.getDefault()
        ): Notification {
            ForegroundWorkSupport.ensureSilentChannel(context, CHANNEL, "Face scanning")
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(ForegroundWorkSupport.smallIcon(context))
                .setColor(ForegroundWorkSupport.accentColor)
                .setContentTitle("Finding faces")
                .setContentText(manualScanNotificationText(state, locale))
                .setContentIntent(ForegroundWorkSupport.launchAtlasIntent(context, NOTIFICATION_ID))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (!state.stopping && cancel != null) {
                builder.addAction(Notification.Action.Builder(null, "Stop", cancel).build())
            }
            if (!state.preparing && !state.stopping && state.total > 0) {
                builder.setProgress(state.total, state.processed.coerceIn(0, state.total), false)
            } else {
                builder.setProgress(0, 0, true)
            }
            return builder.build()
        }

        fun clearNotification(context: Context) {
            ForegroundWorkSupport.clearNotification(context, NOTIFICATION_ID)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val state = try {
            PeopleDiscoveryHost.forApp(applicationContext).manualScanProgress()
        } catch (error: Exception) {
            Log.w(TAG, "Manual scan foreground state unavailable; showing preparing", error)
            ManualScanNotificationState(preparing = true)
        }
        val notification = notification(state)
        return ForegroundWorkSupport.dataSyncForegroundInfo(applicationContext, NOTIFICATION_ID, notification)
            ?: ForegroundInfo(NOTIFICATION_ID, notification)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val host = PeopleDiscoveryHost.forApp(applicationContext)
        val token = host.activeManualToken() ?: run {
            // Ordinary process death while running (not force-stop, which cancels WorkManager):
            // rebuild only after independently re-verifying opt-in, live grant, battery and thermal.
            if (!PeopleScanWorkRuntime.installed()) {
                restorePeopleScanInBackground(applicationContext)
            }
            host.resumeManualAfterProcessDeath()
        } ?: run {
            clearNotification(applicationContext)
            return@withContext Result.success()
        }
        host.markManualWorkerRunning(token)

        val initial = host.manualScanProgress()
        var stoppedFor: String? = null
        var lastSentMs = SystemClock.elapsedRealtime()
        var lastState = initial
        try {
            // Foreground promotion is inside the cleanup boundary: a Stop that cancels
            // the worker while setForeground is suspended must still end the manual scan.
            val fgError = ForegroundWorkSupport.tryStartForeground(
                this@ManualPeopleScanWorker,
                NOTIFICATION_ID,
                notification(initial),
                TAG
            )
            host.setManualForegroundDiagnostic(
                notificationsEnabled = ForegroundWorkSupport.areNotificationsEnabled(applicationContext),
                foregroundError = fgError
            )
            while (!isStopped && !host.isManualStopRequested(token) && host.manualScanActive(token)) {
                val hold = host.manualHoldReason(token)
                if (hold != null) {
                    stoppedFor = hold
                    break
                }
                val batch = runPeopleScanBatch(
                    applicationContext,
                    manualForeground = true,
                    isStopped = {
                        isStopped || host.isManualStopRequested(token) || !host.manualScanActive(token)
                    }
                ) ?: break
                val now = SystemClock.elapsedRealtime()
                val progress = host.manualScanProgress()
                if (progress != lastState && (now - lastSentMs >= PROGRESS_INTERVAL_MS || progress.processed >= progress.total)) {
                    lastState = progress
                    lastSentMs = now
                    val posted = ForegroundWorkSupport.notifyProgress(
                        applicationContext, NOTIFICATION_ID, notification(progress), TAG
                    )
                    host.setManualForegroundDiagnostic(
                        notificationsEnabled = posted || ForegroundWorkSupport.areNotificationsEnabled(applicationContext),
                        foregroundError = fgError
                    )
                }
                when (batch.stop) {
                    FaceBatchStop.PHOTO_LIMIT, FaceBatchStop.TIME_LIMIT, FaceBatchStop.PHOTO_FAILED,
                    FaceBatchStop.IN_USE -> Unit // Scan now never gives way: the user asked for it.
                    FaceBatchStop.DETECTOR_PENDING, FaceBatchStop.DETECTOR_STALLED -> delay(5_000)
                    FaceBatchStop.HELD -> {
                        stoppedFor = host.manualHoldReason(token)
                            ?: "Waiting for safe scan conditions"
                        break
                    }
                    FaceBatchStop.PERMISSION_STALE -> {
                        stoppedFor = "Waiting for current photo access"
                        break
                    }
                    FaceBatchStop.NO_PENDING -> break
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            Log.i(TAG, "Manual face scan worker cancelled (isStopped=$isStopped)")
            throw cancelled
        } finally {
            withContext(NonCancellable) {
                clearNotification(applicationContext)
                host.stopManualForeground(token, stoppedFor)
            }
        }
    }

    private fun notification(state: ManualScanNotificationState): Notification = buildNotification(
        applicationContext,
        state,
        WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    )
}
