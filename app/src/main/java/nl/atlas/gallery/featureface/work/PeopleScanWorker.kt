package nl.atlas.gallery.featureface.work

import android.content.Context
import android.os.Build
import android.os.PowerManager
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
        when (runPeopleScanRun(applicationContext,
            stopCode = { if (Build.VERSION.SDK_INT >= 31) stopReason else null }) { isStopped }) {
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
internal suspend fun runPeopleScanRun(
    context: Context,
    plan: PeopleScanRunPlan = PeopleScanRunPlan(clockMs = { SystemClock.elapsedRealtime() }),
    thermalAllowed: () -> Boolean = { thermalAllowsScan(context.applicationContext) },
    inUse: () -> Boolean = { AtlasInUse.now() },
    log: ScanRunLog = ScanRunLog.of(context),
    /** Why Android stopped the worker; asked only once [isStopped] says it did. */
    stopCode: () -> Int? = { null },
    isStopped: () -> Boolean
): PeopleScanRunPlan.Decision {
    val power = { ScanPower.now(context.applicationContext) }
    log.begin(power())
    PeopleScanWorkScheduler.beginRun(plan)
    var ended = ScanEnd.FAILED
    var error: Throwable? = null
    val startMs = SystemClock.elapsedRealtime()
    var photos = 0
    var batches = 0
    var decision = PeopleScanRunPlan.Decision.STOP
    try {
        while (true) {
            decision = giveWay(plan, inUse, isStopped)
            if (decision != PeopleScanRunPlan.Decision.CONTINUE) {
                ended = endOf(decision, power())
                break
            }
            // Null: no granted host session; nothing asked for a next batch.
            val batch = runPeopleScanBatch(context, thermalAllowed = thermalAllowed, inUse = inUse,
                isStopped = isStopped)
            if (batch == null) {
                decision = PeopleScanRunPlan.Decision.STOP
                ended = ScanEnd.NO_SESSION
                break
            }
            log.batch(power)
            photos += batch.photosIndexed
            batches++
            // #43: one count per batch, so a run cut off by process death still
            // left a trace. Counts only: never a URI, ID, name or face.
            android.util.Log.i("ATLAS_FACE", "scan_batch photos=${batch.photosIndexed}")
            decision = plan.afterBatch(isStopped())
            if (decision != PeopleScanRunPlan.Decision.CONTINUE) {
                ended = endOf(decision, power())
                break
            }
            currentCoroutineContext().ensureActive()
        }
        return decision
    } catch (e: Throwable) {
        error = e
        throw e
    } finally {
        PeopleScanWorkScheduler.endRun(plan)
        // A stop by Android arrives as a cancellation: nothing above says so.
        if (isStopped()) log.end(ScanEnd.STOPPED, power(), "code ${stopCode()}")
        else log.end(ended, power(), error?.javaClass?.name)
        logScanRate(photos, batches, SystemClock.elapsedRealtime() - startMs, decision)
    }
}

/** Suspends for as long as the user is using Atlas and [plan] has time. */
private suspend fun giveWay(
    plan: PeopleScanRunPlan, inUse: () -> Boolean, isStopped: () -> Boolean
): PeopleScanRunPlan.Decision {
    val startMs = SystemClock.elapsedRealtime()
    var waited = false
    try {
        while (true) {
            val decision = plan.beforeBatch(isStopped())
            if (decision != PeopleScanRunPlan.Decision.CONTINUE || !inUse()) return decision
            PeopleWorkStage.now = PeopleWorkStage.GIVES_WAY
            waited = true
            delay(GIVE_WAY_POLL_MS)
        }
    } finally {
        if (waited) ScanTally.add(ScanWork.WAITS, SystemClock.elapsedRealtime() - startMs, 1)
        PeopleWorkStage.now = PeopleWorkStage.IDLE
    }
}

private const val GIVE_WAY_POLL_MS = 500L

/** #2610: what a hold was for, by what the phone says right after it. */
private fun endOf(decision: PeopleScanRunPlan.Decision, power: ScanPower): ScanEnd = when (decision) {
    PeopleScanRunPlan.Decision.ENQUEUE_NOW -> ScanEnd.TIME_USED
    PeopleScanRunPlan.Decision.ENQUEUE_LATER -> when {
        power.heat >= PowerManager.THERMAL_STATUS_MODERATE -> ScanEnd.HEAT
        !power.plugged -> ScanEnd.UNPLUGGED
        else -> ScanEnd.HELD
    }
    PeopleScanRunPlan.Decision.STOP, PeopleScanRunPlan.Decision.CONTINUE -> ScanEnd.NOTHING_LEFT
}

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
        ScanTally.add(ScanWork.FACES, SystemClock.elapsedRealtime() - faceStageStartMs, scan.photosIndexed)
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
        if (visual != null) ScanTally.add(ScanWork.SCENES,
            SystemClock.elapsedRealtime() - visualStageStartMs, visual.indexed + visual.skipped)
        // Maintenance starts only after the normal face queue drains. Foreground
        // Scan now can run unplugged; legacy-quality backfill must never do so.
        if (!manualForeground && scan.stop == nl.atlas.gallery.featureface.FaceBatchStop.NO_PENDING) {
            PeopleWorkStage.now = PeopleWorkStage.BACKFILL
            val startMs = SystemClock.elapsedRealtime()
            val covers = session.qualityBackfill?.run(guard)
            if (covers != null) {
                session.afterQualityBackfill(covers)
                ScanTally.add(ScanWork.COVERS, SystemClock.elapsedRealtime() - startMs,
                    if (covers.attemptedMediaKey == null) 0 else 1)
            }
            val eyes = session.storyEyes
            if (eyes != null && covers?.attemptedMediaKey == null && covers?.held != true) {
                PeopleWorkStage.now = PeopleWorkStage.STORY_EYES
                val eyesStartMs = SystemClock.elapsedRealtime()
                val looked = eyes.run(guard)
                ScanTally.add(ScanWork.EYES, SystemClock.elapsedRealtime() - eyesStartMs, looked)
            }
        }
        jobContext.ensureActive()
        // Cluster publication and any next batch are the host's decision,
        // made against the same live session checks.
        PeopleWorkStage.now = PeopleWorkStage.GROUPS
        val groupsStartMs = SystemClock.elapsedRealtime()
        val ended = if (inUse()) scan.copy(stop = FaceBatchStop.IN_USE) else scan
        session.afterBatch(ended, visual)
        ScanTally.add(ScanWork.GROUPS, SystemClock.elapsedRealtime() - groupsStartMs, 0)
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
    const val STORY_EYES = "eyes for Stories"
    /** The run waits because the user is using Atlas ([AtlasInUse]). */
    const val GIVES_WAY = "waiting while Atlas is used"
    const val GROUPS = "people groups"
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
