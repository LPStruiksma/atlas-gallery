package nl.atlas.gallery.featureface.work

import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.FaceBatchBudget
import nl.atlas.gallery.featureface.FaceBatchResult
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceScanBatchPolicy
import nl.atlas.gallery.featureface.FaceScanStepResult
import nl.atlas.gallery.featureface.FaceScanStep
import nl.atlas.gallery.featurevisual.VisualScanResult
import nl.atlas.gallery.AtlasInUse
import nl.atlas.gallery.PerformanceSession

/**
 * Bounded WorkManager bridge. SQLite alone checkpoints scan progress.
 * Each invocation independently acquires a *current* in-process opt-in/grant,
 * never reconstructs one from WorkManager inputs or a previous process.
 */
class PeopleScanWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // #43: after process death no host has installed a provider. Rebuild
        // it from stored, re-checked state instead of ending the chain.
        if (!PeopleScanWorkRuntime.installed()) {
            nl.atlas.gallery.restorePeopleScanInBackground(applicationContext)
        }
        // Never spin or spend WorkManager retry on a transient hold: the
        // session decides in afterBatch whether a next bounded batch follows.
        // #552: "now" runs here, in this execution, for up to MAX_RUN_MS.
        when (runPeopleScanRun(applicationContext) { isStopped }) {
            PeopleScanRunPlan.Decision.ENQUEUE_NOW ->
                PeopleScanWorkScheduler.enqueueNextBatch(applicationContext)
            PeopleScanRunPlan.Decision.ENQUEUE_LATER ->
                PeopleScanWorkScheduler.enqueueNextBatch(applicationContext, delayed = true)
            else -> Unit
        }
        Result.success()
    }
}

/**
 * #552: consecutive bounded batches in one execution while the host keeps
 * asking for the next one now. Returns how the run ended; the caller hands
 * over to WorkManager (after the plan is no longer active) when asked to.
 *
 * While [inUse] the run waits before its next batch, and a batch ends after the
 * photo it is on: the scan has hours on the charger, the user is here now.
 */
suspend fun runPeopleScanRun(
    context: Context,
    plan: PeopleScanRunPlan = PeopleScanRunPlan(clockMs = { SystemClock.elapsedRealtime() }),
    thermalAllowed: () -> Boolean = { thermalAllowsScan(context.applicationContext) },
    inUse: () -> Boolean = { AtlasInUse.now() },
    isStopped: () -> Boolean
): PeopleScanRunPlan.Decision {
    PeopleScanWorkScheduler.beginRun(plan)
    val startMs = SystemClock.elapsedRealtime()
    var photos = 0
    var batches = 0
    var decision = PeopleScanRunPlan.Decision.STOP
    try {
        while (true) {
            decision = giveWay(plan, inUse, isStopped)
            if (decision != PeopleScanRunPlan.Decision.CONTINUE) break
            // Null: no granted host session; nothing asked for a next batch.
            val batch = runPeopleScanBatch(context, thermalAllowed = thermalAllowed, inUse = inUse,
                isStopped = isStopped)
            if (batch == null) {
                decision = PeopleScanRunPlan.Decision.STOP
                break
            }
            photos += batch.photosIndexed
            batches++
            // #43: one count per batch, so a run cut off by process death still
            // left a trace. Counts only: never a URI, ID, name or face.
            android.util.Log.i("ATLAS_FACE", "scan_batch photos=${batch.photosIndexed}")
            decision = plan.afterBatch(isStopped())
            if (decision != PeopleScanRunPlan.Decision.CONTINUE) break
            currentCoroutineContext().ensureActive()
        }
        return decision
    } finally {
        PeopleScanWorkScheduler.endRun(plan)
        logScanRate(photos, batches, SystemClock.elapsedRealtime() - startMs, decision)
    }
}

/** Suspends for as long as the user is using Atlas and [plan] has time. */
private suspend fun giveWay(
    plan: PeopleScanRunPlan, inUse: () -> Boolean, isStopped: () -> Boolean
): PeopleScanRunPlan.Decision {
    try {
        while (true) {
            val decision = plan.beforeBatch(isStopped())
            if (decision != PeopleScanRunPlan.Decision.CONTINUE || !inUse()) return decision
            PeopleWorkStage.now = PeopleWorkStage.GIVES_WAY
            delay(GIVE_WAY_POLL_MS)
        }
    } finally {
        PeopleWorkStage.now = PeopleWorkStage.IDLE
    }
}

private const val GIVE_WAY_POLL_MS = 500L

/**
 * #552: the real device's throughput, one line per worker run. Counts and
 * durations only: never a URI, ID, name or face.
 */
private fun logScanRate(
    photos: Int, batches: Int, elapsedMs: Long, end: PeopleScanRunPlan.Decision
) {
    if (photos == 0) return
    val rate = photos * 1000.0 / elapsedMs.coerceAtLeast(1)
    android.util.Log.i("ATLAS_FACE", "scan_rate photos=$photos batches=$batches ms=$elapsedMs " +
        "photos_per_s=${"%.2f".format(java.util.Locale.US, rate)} end=$end")
}

/**
 * One bounded batch for the installed host, or nothing when no host is
 * installed: faces (at most 8 photos or 2 s), then, when the user opted in to
 * the visual search index, the visual stage (at most 8 images or 2 s) under
 * the same charging, battery, storage, thermal, grant and epoch guards. Shared by [PeopleScanWorker] and the
 * API35 host test, which cannot run WorkManager's test harness (adding
 * work-testing is a protected Gradle change). Returns null when no host session
 * was granted, and a HELD result when the session refused to step.
 *
 * [inUse] is asked before every photo and video, like the other guards. Once it
 * is true nothing more is read, and the batch ends IN_USE without the grouping
 * that follows a scan.
 */
suspend fun runPeopleScanBatch(
    context: Context,
    /** Injectable for the API35 thermal test; production reads PowerManager. */
    thermalAllowed: () -> Boolean = { thermalAllowsScan(context.applicationContext) },
    manualForeground: Boolean = false,
    inUse: () -> Boolean = { false },
    isStopped: () -> Boolean
): FaceBatchResult? {
    val appContext = context.applicationContext
    val session = try {
        PeopleScanWorkRuntime.acquire(appContext)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecurityException) {
        null
    } catch (_: java.io.IOException) {
        null
    } ?: return null
    try {
        PeopleWorkStage.now = PeopleWorkStage.FACES
        if (!safeToStep(session, thermalAllowed(), isStopped(), manualForeground)) {
            // Refused at its start (thermal, power, pause, stale scope): the
            // host decides whether a delayed retry keeps the run alive.
            val held = FaceBatchResult(0, 0, 0, nl.atlas.gallery.featureface.FaceBatchStop.HELD)
            if (!isStopped()) session.afterBatch(held, null)
            return held
        }
        val jobContext = currentCoroutineContext()
        val budget = FaceBatchBudget(maxPhotos = 8, maxElapsedMs = 2_000)
        val faceStageStartMs = SystemClock.elapsedRealtime()
        val scan = FaceScanBatchPolicy(
            clockElapsedMs = { SystemClock.elapsedRealtime() },
            step = {
                jobContext.ensureActive()
                if (!safeToStep(session, thermalAllowed(), isStopped(), manualForeground)) {
                    FaceScanStepResult(FaceScanStep.HELD)
                } else if (inUse()) {
                    FaceScanStepResult(FaceScanStep.IN_USE)
                } else {
                    session.engine.scanOne(session.epoch)
                }
            }
        ).run(budget)
        jobContext.ensureActive()
        PerformanceSession.recordThroughput(
            "face_photos_min", scan.photosIndexed,
            SystemClock.elapsedRealtime() - faceStageStartMs
        )
        // Second stage: its own bounded step, rechecking every guard per item,
        // so a thermal or grant change mid-batch stops it before the next image.
        val guard = {
            jobContext.isActive && safeToStep(session, thermalAllowed(), isStopped(), manualForeground) &&
                !inUse()
        }
        // The step checks the guard before any work and reports a hold, so a
        // run whose faces are done still comes back for its visual queue.
        val visualStageStartMs = SystemClock.elapsedRealtime()
        PeopleWorkStage.now = PeopleWorkStage.VISUAL
        val visual: VisualScanResult? = if (inUse()) null else session.visualStage?.run(guard)
        jobContext.ensureActive()
        if (visual != null) PerformanceSession.recordThroughput(
            "visual_photos_min", visual.indexed,
            SystemClock.elapsedRealtime() - visualStageStartMs
        )
        // Maintenance starts only after the normal face queue drains. Foreground
        // Scan now can run unplugged; legacy-quality backfill must never do so.
        if (!manualForeground && scan.stop == nl.atlas.gallery.featureface.FaceBatchStop.NO_PENDING) {
            PeopleWorkStage.now = PeopleWorkStage.BACKFILL
            session.qualityBackfill?.run(guard)?.let(session::afterQualityBackfill)
        }
        jobContext.ensureActive()
        // Cluster publication and any next batch are the host's decision,
        // made against the same live session checks.
        val ended = if (inUse()) scan.copy(stop = FaceBatchStop.IN_USE) else scan
        session.afterBatch(ended, visual)
        return ended
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        return null
    } catch (_: SecurityException) {
        return null // treat permission loss as a stop, never retry media
    } catch (_: java.io.IOException) {
        return null // provider disappeared; no stale retry
    } finally {
        PeopleWorkStage.now = PeopleWorkStage.IDLE
        session.close()
    }
}

/**
 * SPEED-TEST-4 (#2156): which stage of the shared People batch runs in this
 * process right now, so a timed speed test step can say whether face finding
 * or the visual index competed with it. Fixed words only.
 */
internal object PeopleWorkStage {
    const val IDLE = "idle"
    const val FACES = "faces"
    const val VISUAL = "visual"
    const val BACKFILL = "quality backfill"
    /** The run waits because the user is using Atlas ([AtlasInUse]). */
    const val GIVES_WAY = "waiting while Atlas is used"
    @Volatile var now: String = IDLE
}

/**
 * #43: periodic, charging only. Re-arms the bounded scan chain of a kept
 * opt-in when process death ended it; does nothing otherwise.
 */
class PeopleScanRearmWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val armed = PeopleScanWorkRuntime.installed() ||
            nl.atlas.gallery.restorePeopleScanInBackground(applicationContext)
        if (armed) PeopleScanWorkScheduler.enqueueAfterVerifiedOptIn(applicationContext)
        Result.success()
    }
}
