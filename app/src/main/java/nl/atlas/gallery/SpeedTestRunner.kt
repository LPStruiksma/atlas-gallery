package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Size
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.ForegroundActivity
import nl.atlas.gallery.featureidentity.profile.PeopleFacesRead
import nl.atlas.gallery.featureidentity.profile.PeopleReferenceSource
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.searchWithFacets
import kotlin.math.max

/**
 * BENCH-PHONE-0: "Run speed test" in Settings. Times the heavy operations behind
 * the screens (library read, search, thumbnails, full photos, People, the Swap
 * person photo lookup, face finding) directly on the real library, [rounds]
 * times each, read-only. It never writes to MediaStore, People or any store,
 * and the timed steps do not drive the UI: those numbers come from the
 * passive Performance rows, which the report appends.
 *
 * FEEL-1-PHONE (#1861): after the timed steps, [journeys] measures the five
 * FEEL-1 journeys on screen (grid fling, pinch, viewer swipe, details,
 * filmstrip) and adds one frame row per journey. The screen stays on during
 * the run, so those journeys still find Atlas on screen after a long People wait.
 */
private class PeopleScopeUnavailable : IllegalStateException("People photo lookup returned no current scope")

internal class SpeedTestRunner(
    private val context: Context,
    private val media: List<MediaRecord>,
    /**
     * The gallery grant as the app holds it NOW. Read at each step, never
     * captured once: a refresh scan that finishes during the run publishes a
     * new grant and People moves to it, so a grant kept from the start reads
     * as "no scope" for the rest of the run (owner speed test, 0.19.3).
     */
    private val currentGrant: () -> String?,
    private val people: PeopleDiscoveryHost,
    private val peopleWorkAttempts: Int? = null,
    private val rounds: Int = DEFAULT_ROUNDS,
    private val peopleReadyWaitMs: Long = PEOPLE_READY_WAIT_MS,
    private val journeys: FrameBudgetJourneys? = FrameBudgetJourneys { ForegroundActivity.current }
) {
    private val galleryGrant: String? get() = currentGrant()

    /** Progress: step number (1-based), step count, step label. */
    suspend fun run(
        onProgress: (Int, Int, String) -> Unit,
        /** Cancel is cooperative: the run stops between rounds and still returns the partial report. */
        stopRequested: () -> Boolean = { false }
    ): String = withContext(Dispatchers.IO) {
        this@SpeedTestRunner.stopRequested = stopRequested
        val started = SystemClock.elapsedRealtimeNanos()
        val photos = media.filter { !it.isVideo }
        val sample = spread(photos, 30)
        val steps = SpeedTestSteps.labels.entries.toList()
        val results = ArrayList<SpeedTestReport.Result>()
        val releaseScreen = journeys?.holdScreenOn()
        var smoothness: FrameBudgetJourneys.Run? = null
        try {
            for ((i, entry) in steps.withIndex()) {
                if (stopRequested()) break
                if (entry.key in SpeedTestSteps.feelSteps) continue
                withContext(Dispatchers.Main) { onProgress(i + 1, steps.size, entry.value) }
                results += step(entry.key, entry.value, photos, sample)
            }
            if (!stopRequested()) smoothness = feel(steps, onProgress, results)
        } finally {
            if (releaseScreen != null) withContext(NonCancellable + Dispatchers.Main) { releaseScreen() }
        }
        val cancelled = stopRequested()
        val total = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        val passive = runCatching {
            val p = PerformanceSession.aggregate
            PerformanceReport.overview(p) + PerformanceReport.actions(p).filter { it.hasData } +
                PerformanceReport.swap(p).filter { it.hasData }
        }.getOrDefault(emptyList())
        SpeedTestReport.format(contextLines(photos.size, media.size - photos.size, results) +
            listOfNotNull(smoothness?.let { "Smoothness run" to it.note }), results, cancelled, total, passive,
            diagnostics = smoothness?.noteFailure?.let { "Smoothness run record (reopening Settings stopped):\n$it" })
    }

    /** The five FEEL-1 journeys, one row each; returns how the run left the screen. */
    private suspend fun feel(
        steps: List<Map.Entry<String, String>>,
        onProgress: (Int, Int, String) -> Unit,
        results: MutableList<SpeedTestReport.Result>
    ): FrameBudgetJourneys.Run {
        val ids = SpeedTestSteps.feelSteps
        val label = SpeedTestSteps.labels
        val driver = journeys ?: run {
            ids.forEach { results += SpeedTestReport.Result(it, label.getValue(it), emptyList(),
                skipped = "smoothness journeys unavailable in this build") }
            return FrameBudgetJourneys.Run(emptyMap(), "not started")
        }
        val firstFeelIndex = steps.indexOfFirst { it.key in ids }.coerceAtLeast(0)
        val run = driver.run(
            ids = ids,
            mediaCount = media.size,
            stopRequested = stopRequested,
            onWaitingForForeground = { _ ->
                onProgress(
                    firstFeelIndex + 1,
                    steps.size,
                    "${SpeedTestSession.WAITING_FOR_FOREGROUND_PREFIX} for on-screen steps"
                )
            }
        ) { id ->
            val index = steps.indexOfFirst { it.key == id }
            onProgress(index + 1, steps.size, label.getValue(id) + " (hands off the screen)")
        }
        for (id in ids) {
            val o = run.outcomes[id] ?: continue
            results += SpeedTestReport.Result(id, label.getValue(id), emptyList(),
                skipped = o.skipped, failed = o.failed, frames = o.stats, note = o.note)
        }
        return run
    }

    private var stopRequested: () -> Boolean = { false }

    /** Per-item failures of the current step: counted, and the first one kept whole (class, message, trace). */
    private var missed = 0
    private var firstMiss: Throwable? = null

    private inline fun <T> attempt(block: () -> T?): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
        missed++
        if (firstMiss == null) firstMiss = e
        null
    }

    private suspend fun step(
        id: String, label: String, photos: List<MediaRecord>, sample: List<MediaRecord>
    ): SpeedTestReport.Result {
        if (id == SpeedTestSteps.PEOPLE_READY) return peopleReady(id, label, photos)
        val op: (() -> Int?)? = when (id) {
            SpeedTestSteps.LIBRARY -> ({ GalleryRepository(context).load().size })
            SpeedTestSteps.INCREMENTAL_RELOAD -> ({ GalleryRepository(context).load(previous = media).size })
            SpeedTestSteps.SEARCH -> yearOf(photos)?.let { year ->
                { searchWithFacets(media, emptyList(), LocalSearchFacets(text = year.toString())).size }
            }
            SpeedTestSteps.THUMBS -> if (sample.isEmpty()) null else ({
                sample.count { r ->
                    attempt { context.contentResolver.loadThumbnail(Uri.parse(r.uri), Size(384, 384), null) }
                        ?.also { it.recycle() } != null
                }
            })
            SpeedTestSteps.FULL_PHOTO -> if (sample.isEmpty()) null else ({
                sample.take(3).count { r -> attempt { decode(r, 0) }?.also { it.recycle() } != null }
            })
            SpeedTestSteps.PEOPLE_STATUS -> ({ people.status(galleryGrant); null })
            SpeedTestSteps.PEOPLE_REBUILD -> peopleEpoch()?.let { (reads, epoch) ->
                { reads.facts(epoch)?.let { it.confirmed.size + it.autoAdded.size } ?: error("People not readable") }
            }
            SpeedTestSteps.PERSON_OPEN -> topPerson()?.let { person ->
                { people.personAlbumUris(galleryGrant, person)?.size ?: error("People not readable") }
            }
            SpeedTestSteps.PHOTO_PEOPLE -> if (sample.isEmpty() || !people.serves(galleryGrant)) null else ({
                sample.take(20).count { r ->
                    val found = people.photoPeople(galleryGrant, r)
                        ?: throw PeopleScopeUnavailable()
                    found.isNotEmpty()
                }
            })
            SpeedTestSteps.SWAP_REFS -> {
                val reads = galleryGrant?.let { people.identityPeopleReads(it) }
                val person = topPerson()
                if (reads == null || person == null) null else ({
                    when (val read = PeopleReferenceSource(reads).faces(person.value)) {
                        is PeopleFacesRead.Faces -> read.faces.size
                        PeopleFacesRead.Unavailable -> error("People not readable")
                    }
                })
            }
            SpeedTestSteps.FACE_FIND -> if (sample.isEmpty()) null else ({
                val d = detector ?: OnnxFaceDetector.fromAssets(context.assets).also { detector = it }
                var faces = 0
                for (r in sample.take(3)) {
                    val bitmap = attempt { decode(r, 1280) } ?: continue
                    try { faces += d.detectFaces(bitmap).size } finally { bitmap.recycle() }
                }
                faces
            })
            else -> null
        }
        if (op == null) return SpeedTestReport.Result(id, label, emptyList(), skipped = skipReason(id, photos))
        missed = 0
        firstMiss = null
        try {
            return measure(id, label, op)
        } finally {
            // The face model holds a native ONNX session: release it after its step, however the step ends.
            detector?.close()
            detector = null
        }
    }

    private var detector: OnnxFaceDetector? = null

    /**
     * How long the current People catalogue takes to become readable. A run
     * started soon after Atlas opens (or while a restage runs) would otherwise
     * skip every People step; this waits, up to [peopleReadyWaitMs], and
     * reports the wait itself as the number. Not opted in: skipped at once.
     */
    private suspend fun peopleReady(id: String, label: String,
                                    photos: List<MediaRecord>): SpeedTestReport.Result {
        val t0 = SystemClock.elapsedRealtimeNanos()
        fun waitedMs() = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        while (!people.serves(galleryGrant)) {
            if (!people.hasSavedScanOptIn() || galleryGrant == null) {
                return SpeedTestReport.Result(id, label, emptyList(), skipped = skipReason(id, photos))
            }
            if (stopRequested() || waitedMs() >= peopleReadyWaitMs) {
                val why = if (stopRequested()) "stopped while waiting" else
                    "not ready after ${peopleReadyWaitMs / 1000} s"
                return SpeedTestReport.Result(id, label, emptyList(),
                    skipped = skipReason(id, photos, why))
            }
            delay(PEOPLE_READY_POLL_MS)
        }
        return SpeedTestReport.Result(id, label, listOf(waitedMs()))
    }

    private fun measure(id: String, label: String, op: () -> Int?): SpeedTestReport.Result {
        val times = ArrayList<Double>()
        var items: Int? = null
        var failed: String? = null
        val n = if (id == SpeedTestSteps.LIBRARY || id == SpeedTestSteps.INCREMENTAL_RELOAD || id == SpeedTestSteps.PEOPLE_REBUILD) max(1, rounds - 2) else rounds
        for (round in 0 until n) {
            if (stopRequested()) break
            val t0 = SystemClock.elapsedRealtimeNanos()
            try {
                items = op()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                // Whole record: class, message and trace.
                failed = e.stackTraceToString()
                break
            }
            times += (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        }
        val skipped = if (id == SpeedTestSteps.PHOTO_PEOPLE &&
            failed?.lineSequence()?.firstOrNull()?.contains(PeopleScopeUnavailable::class.java.simpleName) == true)
            skipReason(id, media.filter { !it.isVideo }) else null
        return SpeedTestReport.Result(id, label, if (skipped == null) times else emptyList(),
            if (skipped == null) items else null, skipped = skipped, failed = failed,
            missed = missed, firstMiss = firstMiss?.stackTraceToString())
    }

    /** Throws on an unreadable photo, so [attempt] keeps the reason. */
    private fun decode(r: MediaRecord, longEdge: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(r.uri))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            if (longEdge > 0 && max(w, h) > longEdge) {
                val s = longEdge.toDouble() / max(w, h)
                d.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
            }
        }

    private fun peopleEpoch() = galleryGrant?.let { grant ->
        val reads = people.identityPeopleReads(grant) ?: return@let null
        reads.activeEpoch()?.let { reads to it }
    }

    private fun topPerson() = people.liveHomePeople(people.displayEpoch(galleryGrant))
        ?.people?.maxByOrNull { it.value.mediaCount }?.key

    private fun skipReason(id: String, photos: List<MediaRecord>, why: String? = null): String = when {
        photos.isEmpty() && id !in setOf(SpeedTestSteps.LIBRARY, SpeedTestSteps.INCREMENTAL_RELOAD,
            SpeedTestSteps.PEOPLE_STATUS,
            SpeedTestSteps.PEOPLE_READY) -> "no photos available"
        id in SpeedTestSteps.peopleSteps -> SpeedTestReport.peopleSkipReason(
            reason = if (galleryGrant == null) "photo access not ready" else why ?: when (id) {
                SpeedTestSteps.PEOPLE_READY -> if (people.hasSavedScanOptIn()) "People scope unavailable"
                    else "People is off"
                SpeedTestSteps.PERSON_OPEN, SpeedTestSteps.SWAP_REFS -> "no named people or unreadable People scope"
                else -> "People scope unavailable"
            },
            phase = people.status(galleryGrant).ui.phase.name,
            optedIn = people.hasSavedScanOptIn(),
            scopePresent = people.serves(galleryGrant),
            backgroundAttempts = peopleWorkAttempts,
            lastStep = people.lastPeopleStep()?.let {
                SpeedTestReport.peopleStep(it.step, it.state, it.atMs, System.currentTimeMillis(), it.durationMs)
            }
        )
        galleryGrant == null -> "photo access not ready"
        id == SpeedTestSteps.SEARCH -> "no dated photos"
        else -> "operation unavailable"
    }

    private fun contextLines(photos: Int, videos: Int,
                             results: List<SpeedTestReport.Result>): List<Pair<String, String>> {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        return listOf(
            "App" to version,
            "Device" to "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            "Library" to "$photos photos, $videos videos",
            "Published vs full scan" to SpeedTestReport.inventoryComparison(
                photos + videos, results.firstOrNull { it.id == SpeedTestSteps.LIBRARY }?.items),
            "Rounds" to rounds.toString()
        )
    }

    companion object {
        const val DEFAULT_ROUNDS = 5
        /** A full 271k restage took 256 s on the owner's phone (0.19.3); wait a little longer. */
        const val PEOPLE_READY_WAIT_MS = 300_000L
        const val PEOPLE_READY_POLL_MS = 500L

        /** [n] photos spread evenly over the list (newest to oldest), so cache warmth does not favour one end. */
        fun <T> spread(list: List<T>, n: Int): List<T> {
            if (list.size <= n) return list
            val step = list.size.toDouble() / n
            return List(n) { list[(it * step).toInt()] }
        }

        /** The calendar year with the most photos. */
        fun yearOf(photos: List<MediaRecord>): Int? {
            val cal = Calendar.getInstance()
            return photos.asSequence().filter { it.takenAtMillis > 0 }
                .groupingBy { cal.timeInMillis = it.takenAtMillis; cal.get(Calendar.YEAR) }
                .eachCount().maxByOrNull { it.value }?.key
        }
    }
}
