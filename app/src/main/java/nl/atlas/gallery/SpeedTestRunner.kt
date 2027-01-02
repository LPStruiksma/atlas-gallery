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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.work.PeopleWorkStage
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuresearch.visual.AppFindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.ForegroundActivity
import nl.atlas.gallery.featureidentity.profile.PeopleFacesRead
import nl.atlas.gallery.featureidentity.profile.PeopleReferenceSource
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.searchWithFacets
import nl.atlas.gallery.featuresearch.scene.AppSceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import kotlin.math.max

private class PeopleScopeUnavailable(reason: String) : IllegalStateException(reason)

/**
 * The five foreground gestures run first, while Settings is still on screen.
 * Timed reads then run on IO. Never reconstruct a full face index to time a read:
 * diagnostics already record the duration of a real background publication.
 */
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
    ): String = AtlasInUse.during { withContext(Dispatchers.IO) { timed(onProgress, stopRequested) } }

    /** Each step is something the user would be waiting for, so background work gives way as it does then. */
    private suspend fun timed(onProgress: (Int, Int, String) -> Unit, stopRequested: () -> Boolean): String {
        this.stopRequested = stopRequested
        val started = SystemClock.elapsedRealtimeNanos()
        val conditionsAtStart = conditions()
        val steps = SpeedTestSteps.labels.entries.toList()
        val results = ArrayList<SpeedTestReport.Result>()
        val smoothness = if (stopRequested()) null else feel(steps, onProgress, results)
        val photos = media.filter { !it.isVideo }
        val sample = spread(photos, 30)
        val looks = LongStepLooks()
        PerformanceSession.sampleHeap(recordAction = false)
        samplePeak(smoothness?.let { "smoothness journeys" } ?: "start")
        for ((i, entry) in steps.withIndex()) {
            if (stopRequested()) break
            if (entry.key in SpeedTestSteps.feelSteps) continue
            withContext(Dispatchers.Main) { onProgress(i + 1, steps.size, entry.value) }
            val before = background()
            // The step runs first; background() after it is read when it ends.
            results += looks.during(entry.value) { step(entry.key, entry.value, photos, sample) }.withBackground(before, background())
            PerformanceSession.sampleHeap(recordAction = false)
            samplePeak(entry.key)
        }
        val cancelled = stopRequested()
        val total = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        // Android holds every thread still while it writes the dump, so this comes after all that is timed.
        val heap = if (cancelled) null else {
            withContext(Dispatchers.Main) { onProgress(steps.size, steps.size, "What fills the memory (Atlas stands still for a moment)") }
            heapContents()
        }
        val passive = runCatching {
            val p = PerformanceSession.aggregate
            PerformanceReport.overview(p).map { row ->
                if (row.hasData || !row.tag.endsWith("cold_start_ms")) row
                else row.copy(value = COLD_START_HOW)
            } + PerformanceReport.start(p).filter { it.hasData } + listOfNotNull(appRefreshRow()) + PerformanceReport.actions(p).filter { it.hasData } +
                PerformanceReport.swap(p).filter { it.hasData } +
                PerformanceReport.scene(p).filter { it.hasData } +
                PerformanceReport.gridScroll(p).filter { it.hasData } +
                listOfNotNull(heapPeakRow(), WaitsInUse.log(context)?.summary()?.let {
                    PerformanceReport.Row("atlas-perf-waits", "Waiting in normal use", it, true)
                })
        }.onFailure { android.util.Log.w("ATLAS_PERF", "Performance rows unavailable", it) }
            .getOrDefault(emptyList())
        return SpeedTestReport.format(contextLines(photos.size, media.size - photos.size, results) +
            listOf("Conditions at start" to conditionsAtStart, "Conditions at end" to conditions()) +
            listOfNotNull(smoothness?.let { "Smoothness run" to it.note }), results, cancelled, total, passive,
            diagnostics = listOfNotNull(
                smoothness?.noteFailure?.let { "Smoothness run record (reopening Settings stopped):\n$it" }, looks.text(), heap
            ).joinToString("\n\n").ifEmpty { null })
    }

    /** The smoothness journeys, one row each; returns how the run left the screen. */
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
                skipped = o.skipped, failed = o.failed, frames = o.stats, note = o.note, answers = o.answers)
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
        if (id == SpeedTestSteps.SCENE_COLD || id == SpeedTestSteps.SCENE_WARM) return sceneSearch(id, label)
        if (id == SpeedTestSteps.LIBRARY_REFRESH) return libraryRefresh(id, label)
        if (id == SpeedTestSteps.FIND_SIMILAR) return findSimilar(id, label, photos)
        if (id == SpeedTestSteps.VIDEO_FIRST_FRAME) return videoFirstFrame(id, label)
        if (id == SpeedTestSteps.PEOPLE_READY) return try {
            peopleReady(id, label, photos)
        } catch (failure: android.database.SQLException) {
            SpeedTestReport.Result(id, label, emptyList(), failed = failure.stackTraceToString())
        }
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
            SpeedTestSteps.PEOPLE_MEMBERSHIP -> ({
                people.publishedPeopleCounts(galleryGrant)?.namedFaces
                    ?: throw PeopleScopeUnavailable("No readable People publication")
            })
            SpeedTestSteps.PERSON_OPEN -> ({
                val grant = galleryGrant
                val person = topPerson(grant)
                people.personAlbumUris(grant, person)?.size
                    ?: throw PeopleScopeUnavailable("Person album no longer readable")
            })
            SpeedTestSteps.PHOTO_PEOPLE -> if (sample.isEmpty() || !people.serves(galleryGrant)) null else ({
                val grant = galleryGrant
                sample.take(20).count { r ->
                    val found = people.photoPeople(grant, r)
                        ?: throw PeopleScopeUnavailable("People photo lookup returned no current scope")
                    found.isNotEmpty()
                }
            })
            SpeedTestSteps.SWAP_REFS -> ({
                val grant = galleryGrant
                val person = topPerson(grant)
                val reads = grant?.let { people.identityPeopleReads(it) }
                    ?: throw PeopleScopeUnavailable("People reference scope unavailable")
                when (val read = PeopleReferenceSource(reads).faces(person.value)) {
                    is PeopleFacesRead.Faces -> read.faces.size
                    PeopleFacesRead.Unavailable -> throw PeopleScopeUnavailable("People references no longer readable")
                }
            })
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
            val library = id == SpeedTestSteps.LIBRARY || id == SpeedTestSteps.INCREMENTAL_RELOAD
            val result = measureSpeedRounds(id, label, if (library) max(1, rounds - 2) else rounds,
                stopRequested, SystemClock::elapsedRealtimeNanos,
                libraryGrant = if (library) ({ readGalleryMediaGrant(context) }) else null,
                scopeReason = { why -> skipReason(id, photos, why) },
                roundContext = ::roundContext,
                op = op)
            return result.copy(missed = missed, firstMiss = firstMiss?.stackTraceToString())
        } finally {
            // The face model holds a native ONNX session: release it after its step, however the step ends.
            detector?.close()
            detector = null
        }
    }

    private var detector: OnnxFaceDetector? = null

    /**
     * SPEED-TEST-4 (#2156): the real scene search (same session, port and
     * engine as the Search tab) on a fixed built-in query over the whole
     * library. The first step releases the warm text model so it times a first
     * query; the second times the queries that follow. Phase times land in the
     * passive "Scene search: …" rows.
     */
    private suspend fun sceneSearch(id: String, label: String): SpeedTestReport.Result {
        val grant = galleryGrant ?: return SpeedTestReport.Result(id, label, emptyList(),
            skipped = "photo access not ready")
        val session = sceneSession ?: SceneSearchSession(AppSceneSearchPort(context,
            people.faceSearchPort(currentGrant), GemmaTokenizerSetup(context)) { people.visualSearchSource(it) })
            .also { sceneSession = it }
        val cold = id == SpeedTestSteps.SCENE_COLD
        val times = ArrayList<Double>()
        val contexts = ArrayList<String>()
        var items: Int? = null
        val copies = nl.atlas.gallery.featurevisual.store.VisualCodeSnapshots.stats
        repeat(if (cold) 1 else rounds) {
            if (stopRequested() || grant != galleryGrant) return@repeat
            if (cold) OfflineSceneTextEncoder.releaseWarm()
            val t0 = SystemClock.elapsedRealtimeNanos()
            session.search(SCENE_QUERY, java.util.Locale.ENGLISH, media)
            val elapsed = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            when (val state = session.state.value) {
                is SceneSearchState.Results -> { times += elapsed; items = state.tiles.size; contexts += roundContext() }
                is SceneSearchState.Unavailable -> return SpeedTestReport.Result(id, label, times,
                    skipped = "scene search unavailable: ${state.problem.name}")
                is SceneSearchState.Failed -> return SpeedTestReport.Result(id, label, times,
                    failed = state.cause.stackTraceToString())
                is SceneSearchState.Stopped -> return SpeedTestReport.Result(id, label, times,
                    failed = "scene search stopped: ${state.reason}")
                is SceneSearchState.Rejected -> return SpeedTestReport.Result(id, label, times,
                    failed = "scene query rejected: ${state.reason}")
                else -> return SpeedTestReport.Result(id, label, times,
                    failed = "scene search ended in ${state::class.simpleName}")
            }
        }
        session.clear()
        // In 0.65.0 that copy took 44.6 s of the first search, and the numbers did not say where it came from.
        return SpeedTestReport.Result(id, label, times, items, roundContexts = contexts,
            note = nl.atlas.gallery.featurevisual.store.VisualCodeSnapshots.stats.since(copies).takeIf { cold })
    }

    private var sceneSession: SceneSearchSession? = null

    /**
     * The app's own refresh: [GalleryRepository.loadIncremental], the
     * generation delta a MediaStore change notification runs, from a
     * checkpoint read before the rounds, over the inventory the app shows. The
     * provider's grant and generation checks stay inside it. When the delta is
     * refused the app runs the full scan, so the round times that fallback and
     * says so; below Android 11 there is no delta at all.
     */
    private suspend fun libraryRefresh(id: String, label: String): SpeedTestReport.Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return SpeedTestReport.Result(id, label, emptyList(),
            skipped = "unavailable: the generation delta needs Android 11 or later")
        if (galleryGrant == null) return SpeedTestReport.Result(id, label, emptyList(), skipped = "photo access not ready")
        if (media.isEmpty()) return SpeedTestReport.Result(id, label, emptyList(),
            skipped = "unavailable: no published library to refresh")
        val repo = GalleryRepository(context)
        val checkpoint = try {
            repo.currentCheckpoint()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return SpeedTestReport.Result(id, label, emptyList(), failed = e.stackTraceToString())
        }
        val delta = LibraryRefreshRounds()
        val result = measureSpeedRounds(id, label, max(1, rounds - 2), stopRequested,
            SystemClock::elapsedRealtimeNanos,
            libraryGrant = { readGalleryMediaGrant(context) },
            scopeReason = { it },
            roundContext = ::roundContext) {
            delta.round(
                delta = { repo.loadIncremental(media, checkpoint, emptyList()).items.size },
                fullScan = { repo.loadWithCheckpoint(previous = media).items.size })
        }
        return delta.annotate(result)
    }

    /**
     * Find similar to one photo, through the same session and port the
     * viewer's "Find similar" opens, on the photo in the middle of the
     * library. The first round also loads the image model.
     */
    private suspend fun findSimilar(id: String, label: String, photos: List<MediaRecord>): SpeedTestReport.Result {
        if (galleryGrant == null) return SpeedTestReport.Result(id, label, emptyList(), skipped = "photo access not ready")
        val reference = photos.getOrNull(photos.size / 2)
            ?: return SpeedTestReport.Result(id, label, emptyList(), skipped = "no photos available")
        val port = AppFindSimilarPort(context, people.faceSearchPort(currentGrant)) { people.visualSearchSource(it) }
        val session = FindSimilarSession(port, records = { uris ->
            media.filter { it.uri in uris }.associateBy { it.uri }
        })
        val times = ArrayList<Double>()
        val contexts = ArrayList<String>()
        var items: Int? = null
        try {
            repeat(rounds) {
                if (stopRequested()) return@repeat
                val t0 = SystemClock.elapsedRealtimeNanos()
                session.search(FindSimilarReference(reference))
                val elapsed = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
                findSimilarOutcome(session.state.value)?.let { (skip, fail) ->
                    return when {
                        fail != null -> SpeedTestReport.Result(id, label, times, items, failed = fail,
                            roundContexts = contexts)
                        times.isEmpty() -> SpeedTestReport.Result(id, label, times, skipped = skip)
                        else -> SpeedTestReport.Result(id, label, times, items,
                            failed = "stopped after ${times.size} rounds: $skip", roundContexts = contexts)
                    }
                }
                times += elapsed
                items = (session.state.value as FindSimilarState.Results).hits.size
                contexts += roundContext()
            }
        } finally {
            session.clear()
            port.release()
        }
        val note = if (times.size > 1) "round 1 ${SpeedTestReport.ms(times.first())} (loads the image model)" else null
        return SpeedTestReport.Result(id, label, times, items, note = note, roundContexts = contexts)
    }

    /**
     * One sampled video (the middle one) opened the way the viewer opens it
     * (ExoPlayer, media item, prepare), paused, onto an offscreen surface,
     * timed to the decoder's first rendered frame.
     */
    private suspend fun videoFirstFrame(id: String, label: String): SpeedTestReport.Result {
        if (galleryGrant == null) return SpeedTestReport.Result(id, label, emptyList(), skipped = "photo access not ready")
        val videos = media.filter { it.isVideo }
        val video = videos.getOrNull(videos.size / 2)
            ?: return SpeedTestReport.Result(id, label, emptyList(), skipped = "no videos available")
        val times = ArrayList<Double>()
        val ready = ArrayList<Double>()
        val contexts = ArrayList<String>()
        repeat(minOf(rounds, VIDEO_ROUNDS)) {
            if (stopRequested()) return@repeat
            val attempt: VideoFirstFrame.Times? = try {
                withContext(Dispatchers.Main) {
                    kotlinx.coroutines.withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) { VideoFirstFrame.open(context, video.uri) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return SpeedTestReport.Result(id, label, times, failed = e.stackTraceToString(), roundContexts = contexts)
            }
            val once = attempt ?: return SpeedTestReport.Result(id, label, times,
                failed = "no first frame within ${FIRST_FRAME_TIMEOUT_MS / 1000} s (round ${times.size + 1})",
                roundContexts = contexts)
            times += once.firstFrameMs
            once.readyMs?.let { ready += it }
            contexts += roundContext()
        }
        val note = SpeedTestReport.stats(ready)?.let { "player ready after median ${SpeedTestReport.ms(it.median)}" }
        return SpeedTestReport.Result(id, label, times, items = 1,
            note = listOfNotNull(note, "offscreen surface, audio muted").joinToString("; "), roundContexts = contexts)
    }

    /** Context per round: background work (with the shared worker's stage), thermal status and charging. */
    private fun roundContext(): String = "${background()}, ${thermalAndCharging()}"

    private fun thermalAndCharging(): String = runCatching {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val battery = context.getSystemService(android.os.BatteryManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus?.toString() else null
        "thermal ${thermal ?: "unavailable"}, ${if (battery?.isCharging == true) "charging" else "not charging"}"
    }.getOrElse { "conditions unavailable (${it::class.java.simpleName}: ${it.message})" }

    /** The run's highest Java heap sample, with the stores read at that same moment. */
    private var peak: SpeedTestReport.HeapPeak? = null

    private fun samplePeak(step: String) {
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        if (used <= (peak?.usedBytes ?: -1L)) return
        peak = SpeedTestReport.HeapPeak(step, used, runtime.maxMemory(),
            runCatching { android.os.Debug.getNativeHeapAllocatedSize() }.getOrNull(), heapParts(), held())
    }

    /**
     * #2349: a full scan leaves whole libraries of garbage behind, which counts as used until the
     * next collection. Between two steps, so no timing holds the collection.
     */
    private fun held(): Long {
        val runtime = Runtime.getRuntime()
        runtime.gc()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    /**
     * #2580: what fills the Java heap once every step is done, by class and by the field that holds it.
     * The dump is as private as the heap itself: it stays in Atlas's own cache, and is gone when it is read.
     */
    private fun heapContents(): String {
        val dump = heapDumpFile(context)
        val heading = "What fills the Java heap after the run"
        return try {
            val room = context.cacheDir.usableSpace
            val needed = 2 * held()
            if (room < needed) return "$heading: not read, $room bytes free of the $needed it needs"
            val began = SystemClock.elapsedRealtime()
            android.os.Debug.dumpHprofData(dump.path)
            val written = SystemClock.elapsedRealtime()
            val contents = HeapContents.read(dump) {
                if (stopRequested()) throw java.util.concurrent.CancellationException("stopped while reading the heap")
            }
            "$heading: ${contents.report()}\n(a dump of ${dump.length()} bytes, written in " +
                "${written - began} ms, read in ${SystemClock.elapsedRealtime() - written} ms)"
        } catch (e: Exception) {
            "$heading: no answer\n${e.stackTraceToString()}"
        } catch (e: OutOfMemoryError) {
            "$heading: no answer\n${e.stackTraceToString()}"
        } finally {
            dump.delete()
        }
    }

    private fun heapParts(): List<SpeedTestReport.HeapPart> = listOf(
        // Bitmap pixels live in native memory since Android 8, so this can exceed the Java heap.
        part("thumbnails in memory", "measured: image cache and micro thumbnails, pixels in native memory") {
            val coil = coil3.SingletonImageLoader.get(context).memoryCache?.size
            val micro = MicroThumbnails.memory.sizeBytes() + MicroThumbnails.tiny.sizeBytes()
            if (coil == null) null else coil + micro
        },
        part("inventory", "estimate: ${media.size} rows from their fields and name lengths") {
            HeapEstimate.inventoryBytes(media)
        },
        part("People review", "estimate: ${people.reviewFacesHeld()} faces kept for person pages") {
            people.reviewFacesHeld() * HeapEstimate.REVIEW_FACE_BYTES
        },
        // #2322 slice 2: the resident copy is file-mapped, so its pages are not Java heap.
        nl.atlas.gallery.featurevisual.store.VisualCodeSnapshots.stats.let { visual ->
            SpeedTestReport.HeapPart("visual store", null,
                "not on the Java heap: resident copy of ${visual.rows} rows mapped from a file " +
                    "(${visual.mappedBytes} bytes, built ${visual.builds}x, last build ${visual.lastBuildMs ?: "none"} ms, " +
                    "made ahead ${visual.ahead}x, last ${visual.lastAheadMs ?: "none"} ms, " +
                    "opened again ${visual.reopened}x, renewed ${visual.renewals}x, last renewal ${visual.lastRenewalMs ?: "none"} ms, " +
                    "${visual.lastChangedKeys} changed keys read again" +
                    (visual.lastFailure?.let { ", last failure: $it" } ?: "") + ")")
        }
    )

    private inline fun part(label: String, how: String, bytes: () -> Long?): SpeedTestReport.HeapPart = try {
        bytes()?.let { SpeedTestReport.HeapPart(label, it, how) }
            ?: SpeedTestReport.HeapPart(label, null, "unavailable in this process")
    } catch (e: Exception) {
        SpeedTestReport.HeapPart(label, null, "unavailable: ${e::class.java.simpleName}: ${e.message}")
    }

    private fun heapPeakRow(): PerformanceReport.Row = peak?.let {
        PerformanceReport.Row("atlas-perf-heap-peak-parts", "Heap peak during this run", SpeedTestReport.heapPeak(it), true)
    } ?: PerformanceReport.Row("atlas-perf-heap-peak-parts", "Heap peak during this run",
        "no samples (the run stopped before its first step)", true)

    /** Background work that can compete with a step, as fixed WorkManager state names. */
    private fun background(): String {
        val people = peopleWorkDiagnostic(context)?.state ?: "unavailable"
        return "people $people (${PeopleWorkStage.now})"
    }

    /** Charging, battery, thermal status and power save, as numbers and fixed words. */
    private fun conditions(): String = runCatching {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val battery = context.getSystemService(android.os.BatteryManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus?.toString() else null
        "battery ${battery?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: "?"}%" +
            ", ${if (battery?.isCharging == true) "charging" else "not charging"}" +
            ", thermal ${thermal ?: "unavailable"}" +
            ", power save ${if (power?.isPowerSaveMode == true) "on" else "off"}"
    }.getOrElse { "unavailable (${it::class.java.simpleName}: ${it.message})" }

    /** The app's own library scans in this process (refreshes included), from the diagnostics ring. */
    private fun appRefreshRow(): PerformanceReport.Row? {
        val scans = AtlasDiagnosticsRing.scans().filter { it.outcome == "SUCCESS" }
        if (scans.isEmpty()) return null
        val sorted = scans.map { it.durationMs.toDouble() }.sorted()
        val reused = scans.mapNotNull { it.reused }.maxOrNull()
        return PerformanceReport.Row("atlas-perf-app-scan", "App library scans this session",
            "median ${SpeedTestReport.ms(sorted[sorted.size / 2])} (min ${SpeedTestReport.ms(sorted.first())}, " +
                "max ${SpeedTestReport.ms(sorted.last())}) · ${PerformanceReport.samples(scans.size)}" +
                (reused?.let { " · up to $it rows reused" } ?: ""), true)
    }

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
        while (!people.publicationReadable(galleryGrant)) {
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

    private fun topPerson(grant: String?): PersonKey {
        val home = people.benchmarkHome(grant)
            ?: throw PeopleScopeUnavailable("People home unavailable")
        return home.people.maxByOrNull { it.value.mediaCount }?.key
            ?: throw PeopleScopeUnavailable("No named people in the current home")
    }

    private fun skipReason(id: String, photos: List<MediaRecord>, why: String? = null): String = when {
        photos.isEmpty() && id !in setOf(SpeedTestSteps.LIBRARY, SpeedTestSteps.INCREMENTAL_RELOAD,
            SpeedTestSteps.PEOPLE_STATUS,
            SpeedTestSteps.PEOPLE_READY) -> "no photos available"
        id in SpeedTestSteps.peopleSteps -> SpeedTestReport.peopleSkipReason(
            reason = if (galleryGrant == null) "photo access not ready" else why ?: when (id) {
                SpeedTestSteps.PEOPLE_READY -> if (people.hasSavedScanOptIn()) "People scope unavailable"
                    else "People is off"
                else -> "People scope unavailable"
            },
            phase = people.status(galleryGrant).ui.phase.name,
            optedIn = people.hasSavedScanOptIn(),
            scopePresent = people.serves(galleryGrant),
            backgroundAttempts = peopleWorkDiagnostic(context)?.attempts,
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
        /** A fixed English scene query; never the owner's own search text. */
        const val SCENE_QUERY = "a person standing outside"
        const val COLD_START_HOW = "No data yet. To record it: force stop Atlas (long-press its icon, " +
            "App info, Force stop), open it from the home screen, wait for your photos, then run the speed test again."
        const val VIDEO_ROUNDS = 3
        const val FIRST_FRAME_TIMEOUT_MS = 15_000L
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

/**
 * A changing provider invalidates a round, never the successful rounds before it.
 * Use the gallery's single settle/retry policy per library step. The wait and
 * discarded attempt count towards total test time only. Never accept a mixed scan.
 */
internal suspend fun measureSpeedRounds(
    id: String, label: String, rounds: Int,
    stopRequested: () -> Boolean,
    nowNs: () -> Long,
    libraryGrant: (() -> GalleryMediaGrant)? = null,
    wait: (suspend (Long) -> Unit)? = null,
    scopeReason: (String) -> String = { it },
    /** SPEED-TEST-4 (#2156): read after each successful round, kept in round order. */
    roundContext: (() -> String)? = null,
    op: () -> Int?
): SpeedTestReport.Result {
    val times = ArrayList<Double>()
    val contexts = ArrayList<String>()
    var items: Int? = null
    var retried: String? = null
    var failed: String? = null
    var skipped: String? = null
    while (times.size < rounds && !stopRequested()) {
        try {
            val grant = libraryGrant?.invoke()
            val started = nowNs()
            try {
                items = op()
            } catch (changed: GalleryProviderSnapshotChanged) {
                if (grant == null || retried != null || stopRequested()) throw changed
                val eligible = shouldRetryFailedGalleryScan(changed, latestRequest = true,
                    accessExplicitlyRevoked = false, grantAtScanStart = grant,
                    grantAtFailure = libraryGrant(), oneRetryStillAvailable = true)
                if (!eligible || !awaitGallerySnapshotRetrySettle(wait) {
                        !stopRequested() && libraryGrant() == grant
                    }) throw changed
                retried = changed.stackTraceToString()
                continue
            }
            times += (nowNs() - started) / 1e6
            roundContext?.let { contexts += it() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
            failed = e.stackTraceToString()
            if (e is PeopleScopeUnavailable && times.isEmpty()) skipped = scopeReason(e.message.orEmpty())
            break
        }
    }
    return SpeedTestReport.Result(id, label, times, items, skipped = skipped, failed = failed,
        retried = retried, roundContexts = contexts)
}
