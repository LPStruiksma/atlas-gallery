package nl.atlas.gallery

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Pure notification state for the user-initiated foreground speed test. */
internal data class SpeedTestNotificationState(
    val step: Int = 0,
    val steps: Int = 0,
    val detail: String? = null,
    val preparing: Boolean = false,
    val stopping: Boolean = false,
    val waitingForForeground: Boolean = false
)

/** Notification body text under title "Running speed test": plain sentence case, no middle dots. */
internal fun speedTestNotificationText(state: SpeedTestNotificationState): String = when {
    state.stopping -> "Stopping speed test"
    state.waitingForForeground -> "Return to Atlas for on-screen steps"
    state.preparing || state.steps <= 0 -> "Preparing speed test"
    else -> "Step ${state.step.coerceAtLeast(1)} of ${state.steps}"
}

/**
 * LIFE-2 (#1794): schedules user-initiated expedited foreground WorkManager
 * work for "Run speed test". No private library data enters WorkManager Data.
 */
object SpeedTestWorkScheduler {
    const val UNIQUE_NAME = "atlas-speed-test-v1"

    fun request(): OneTimeWorkRequest =
        OneTimeWorkRequest.Builder(SpeedTestWorker::class.java)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(
                Constraints.Builder()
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
 * LIFE-2 (#1794): runs the user-started speed test as foreground WorkManager
 * work with a native ongoing notification and Stop action so leaving Atlas for
 * several minutes does not drop or kill the run.
 */
class SpeedTestWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val CHANNEL = "atlas-speed-test"
        const val NOTIFICATION_ID = 26021
        private const val TAG = "ATLAS_SPEED_WORKER"
        private const val PROGRESS_INTERVAL_MS = 250L

        internal fun buildNotification(
            context: Context,
            state: SpeedTestNotificationState,
            cancel: PendingIntent?
        ): Notification {
            ForegroundWorkSupport.ensureSilentChannel(context, CHANNEL, "Speed test")
            val title = when {
                state.stopping -> "Stopping speed test"
                else -> "Running speed test"
            }
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(ForegroundWorkSupport.smallIcon(context))
                .setColor(ForegroundWorkSupport.accentColor)
                .setContentTitle(title)
                .setContentText(speedTestNotificationText(state))
                .setContentIntent(ForegroundWorkSupport.launchAtlasIntent(context, NOTIFICATION_ID))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (!state.stopping && cancel != null) {
                builder.addAction(Notification.Action.Builder(null, "Stop", cancel).build())
            }
            if (!state.preparing && !state.stopping && !state.waitingForForeground && state.steps > 0) {
                builder.setProgress(state.steps, state.step.coerceIn(0, state.steps), false)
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
        val state = SpeedTestSession.currentNotificationState()
        val notification = notification(state)
        return ForegroundWorkSupport.dataSyncForegroundInfo(applicationContext, NOTIFICATION_ID, notification)
            ?: ForegroundInfo(NOTIFICATION_ID, notification)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val claimed = SpeedTestSession.claimWorkerRun() ?: run {
            // Process death ended the earlier run and no in-memory task exists in
            // this new process. Never auto-start a benchmark; last completed report
            // remains restored from SpeedTestReportStore.
            clearNotification(applicationContext)
            return@withContext Result.success()
        }
        val initial = SpeedTestNotificationState(preparing = true)
        var lastSentMs = SystemClock.elapsedRealtime()
        var lastState = initial
        try {
            // Foreground promotion is inside the cleanup boundary: a Stop that cancels
            // the worker while setForeground is suspended must still release the claim.
            val fgError = ForegroundWorkSupport.tryStartForeground(
                this@SpeedTestWorker,
                NOTIFICATION_ID,
                notification(initial),
                TAG
            )
            SpeedTestSession.updateForegroundStatus(
                runId = claimed.id,
                notificationsEnabled = ForegroundWorkSupport.areNotificationsEnabled(applicationContext),
                foregroundError = fgError
            )
            SpeedTestSession.executeClaimedRun(
                run = claimed,
                isWorkerStopped = { isStopped },
                onNotificationState = { next ->
                    val now = SystemClock.elapsedRealtime()
                    val force = next.stopping || next.waitingForForeground != lastState.waitingForForeground ||
                        next.step != lastState.step
                    if (force || now - lastSentMs >= PROGRESS_INTERVAL_MS) {
                        lastState = next
                        lastSentMs = now
                        ForegroundWorkSupport.notifyProgress(
                            applicationContext, NOTIFICATION_ID, notification(next), TAG
                        )
                    }
                }
            )
            Result.success()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                if (isStopped) {
                    Log.i(TAG, "Speed test worker stopped via WorkManager/notification")
                    SpeedTestSession.finishStoppedByWorker(claimed.id)
                } else {
                    SpeedTestSession.finishCancelledExternally(claimed.id, cancelled)
                }
            }
            throw cancelled
        } finally {
            withContext(NonCancellable) {
                clearNotification(applicationContext)
            }
        }
    }

    private fun notification(state: SpeedTestNotificationState): Notification = buildNotification(
        applicationContext,
        state,
        WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    )
}
