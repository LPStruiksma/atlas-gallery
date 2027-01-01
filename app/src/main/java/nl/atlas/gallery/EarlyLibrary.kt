package nl.atlas.gallery

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationStartInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureintents.ExternalIntentReader
import nl.atlas.gallery.featuregrid.readFirstCopies
import nl.atlas.gallery.featureperf.StartStep
import nl.atlas.gallery.featureperf.startSteps
import nl.atlas.gallery.featurepersistence.HiddenMediaStore

/** What a start shows first: the library [kept] from the last visit, what is [hidden] of it, and its first lists. */
internal class KeptLibrary(
    val hidden: Set<String>?,
    val kept: GalleryInventoryCacheCodec.Snapshot?,
    val opening: OpeningLists?
)

/** Reads it from [file]. What cannot be read is null: the scan that follows every start brings the photos then. */
internal suspend fun Context.readKeptLibrary(file: GalleryInventoryCacheFile): KeptLibrary = withContext(Dispatchers.IO) {
    startupTrace?.mark(StartupPhase.IO)
    val hidden = try {
        HiddenMediaStore(applicationContext).use { it.readOrNull() }
    } catch (_: Exception) { null }
    val reader = currentCoroutineContext()
    try {
        val kept = startupStage("decode", { it?.items?.size ?: -1 }) { file.read { reader.ensureActive() } }
        startupTrace?.mark(StartupPhase.READ)
        if (kept != null) startSteps.reached(StartStep.LIBRARY)
        // The screen is being made meanwhile; what it is going to ask for first is ready then.
        val opening = if (kept == null || hidden == null) null else
            openingPictures(kept.items, hidden) { reader.ensureActive() }
        opening?.let { readFirstCopies(it.photos) }
        KeptLibrary(hidden, kept, opening)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.e("ATLAS_SCAN", "cache read failed", failure)
        KeptLibrary(hidden, null, null)
    }
}

/**
 * #603: the kept library, read from the moment Android starts Atlas. It used to be asked for by the
 * first screen, so it came when that screen had been made and drawn without photos, and all of that
 * was done once more with them. Now Main and the reader work side by side.
 *
 * Whether it may be shown is decided where it always was, in [GalleryViewModel], by what Android allows then.
 */
internal class EarlyLibrary private constructor(private val reading: Deferred<KeptLibrary?>) {
    @Volatile private var expiry: Job? = null

    /**
     * Main waits here for what is nearly there, at most [patienceMs]: less than a first screen without
     * photos takes, and nobody is waiting for that one.
     */
    fun waitShortly(patienceMs: Long = PATIENCE_MS): Boolean {
        val done = CountDownLatch(1)
        reading.invokeOnCompletion { done.countDown() }
        return startupStage("early_wait", { if (it) 1 else 0 }) { done.await(patienceMs, TimeUnit.MILLISECONDS) }
    }

    /** Null: it was not read, because this start did not look like one that shows the library. */
    suspend fun libraryOrNull(): KeptLibrary? = try { reading.await() } finally { reading.cancel() }

    companion object {
        private val early = AtomicReference<EarlyLibrary?>(null)

        /** Called once, when Android starts the process. */
        fun start(app: Application) = start(CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
            if (app.startsOnTheLibrary()) app.readKeptLibrary(GalleryInventoryCacheFile(app.keptLibraryFile())) else null
        }

        /** What nobody asks for within [unclaimedMs] is let go: it is 50 MB for a library of 270,000 photos. */
        internal fun start(
            scope: CoroutineScope, unclaimedMs: Long = UNCLAIMED_MS, read: suspend () -> KeptLibrary?
        ) {
            val started = EarlyLibrary(scope.async { read() })
            early.set(started)
            started.expiry = scope.launch {
                delay(unclaimedMs)
                if (early.compareAndSet(started, null)) started.reading.cancel()
            }
        }

        /** For the first who asks, once: after that the library on disk may be another one. */
        fun take(): EarlyLibrary? = early.getAndSet(null)?.also { it.expiry?.cancel() }
    }
}

private const val PATIENCE_MS = 100L
private const val UNCLAIMED_MS = 5_000L

/** The file [GalleryViewModel] keeps its library in. */
internal fun Context.keptLibraryFile() = File(noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE)

/** Before Android 15 nobody tells why the process was started; then, and when in doubt, it is for the library. */
private fun Context.startsOnTheLibrary(): Boolean =
    Build.VERSION.SDK_INT < 35 || runCatching { Android15.startsOnTheLibrary(this) }.getOrDefault(true)

@RequiresApi(35)
private object Android15 {
    fun startsOnTheLibrary(context: Context): Boolean {
        val start = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessStartReasons(1).firstOrNull()?.takeIf { it.pid == Process.myPid() }
        return start == null || showsTheLibrary(start.reason, start.intent)
    }
}

/** Not for the work Android does in the background, nor for one photo that another app opens in Atlas. */
@RequiresApi(35)
internal fun showsTheLibrary(reason: Int, intent: Intent?): Boolean = when (reason) {
    ApplicationStartInfo.START_REASON_ALARM, ApplicationStartInfo.START_REASON_BACKUP,
    ApplicationStartInfo.START_REASON_BOOT_COMPLETE, ApplicationStartInfo.START_REASON_BROADCAST,
    ApplicationStartInfo.START_REASON_CONTENT_PROVIDER, ApplicationStartInfo.START_REASON_JOB,
    ApplicationStartInfo.START_REASON_PUSH, ApplicationStartInfo.START_REASON_SERVICE -> false
    else -> !ExternalIntentReader.entry(intent).opensExternalViewer()
}
