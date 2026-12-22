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
import nl.atlas.gallery.featuresearch.visual.AppFindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import kotlin.math.max

private class PeopleScopeUnavailable(reason: String) : IllegalStateException(reason)

/**
 * The foreground gestures run first, while Settings is still on screen.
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
    ): String = withContext(Dispatchers.IO) {
        this@SpeedTestRunner.stopRequested = stopRequested
        diagnosticFailures.clear()
        val started = SystemClock.elapsedRealtimeNanos()
        val conditionsAtStart = conditions()
        val steps = SpeedTestSteps.labels.entries.toList()
        val results = ArrayList<SpeedTestReport.Result>()
        var peak = heapSample()
        val smoothness = if (stopRequested()) null else feel(steps, onProgress, results)
        val photos = media.filter { !it.isVideo }
        val sample = spread(photos, 30)
        peak = peak.higher(heapSample())
        for ((i, entry) in steps.withIndex()) {
            if (stopRequested()) break
            if (entry.key in SpeedTestSteps.feelSteps) continue
            if (entry.key in SpeedTestSteps.screenSteps) continue
            withContext(Dispatchers.Main) { onProgress(i + 1, steps.size, entry.value) }
            results += step(entry.key, entry.value, photos, sample)
            peak = peak.higher(heapSample())
        }
        val cancelled = stopRequested()
        val total = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        val passive = runCatching {
            val p = PerformanceSession.aggregate
            PerformanceReport.overview(p).map { row ->
                if (row.hasData || !row.tag.endsWith("cold_start_ms")) row
                else row.copy(value = COLD_START_HOW)
            } + appRefreshRow() + PerformanceReport.actions(p).filter { it.hasData } +
                PerformanceReport.swap(p).filter { it.hasData } +
                PerformanceReport.scene(p).filter { it.hasData } +
                PerformanceReport.gridScroll(p).filter { it.hasData }
        }.onFailure {
            diagnosticFailures += "Performance rows unavailable:\n${it.stackTraceToString()}"
        }
            .getOrDefault(emptyList())
        SpeedTestReport.format(contextLines(photos.size, media.size - photos.size, results) +
            listOf("Speed test heap peak" to peak.describe(), "Conditions at start" to conditionsAtStart, "Conditions at end" to conditions()) +
            listOfNotNull(smoothness?.let { "Smoothness run" to it.note }), results, cancelled, total, passive,
            diagnostics = (listOfNotNull(smoothness?.noteFailure?.let {
                "Smoothness run record (reopening Settings stopped):\n$it"
            }) + diagnosticFailures).joinToString("\n\n").ifEmpty { null })
    }

    /** The foreground journeys, one row each; returns how the run left the screen. */
    private suspend fun feel(
        steps: List<Map.Entry<String, String>>,
        onProgress: (Int, Int, String) -> Unit,
        results: MutableList<SpeedTestReport.Result>
    ): FrameBudgetJourneys.Run {
        val ids = SpeedTestSteps.journeys
        val label = SpeedTestSteps.labels
        val driver = journeys ?: run {
            ids.forEach { results += SpeedTestReport.Result(it, label.getValue(it), emptyList(),
                skipped = "smoothness journeys unavailable in this build") }
            return FrameBudgetJourneys.Run(emptyMap(), "not started")
        }
        val firstFeelIndex = steps.indexOfFirst { it.key in ids }.coerceAtLeast(0)
        val conditions = mutableMapOf<String, String>()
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
            conditions[id] = withContext(Dispatchers.IO) { background() }
            val index = steps.indexOfFirst { it.key == id }
            onProgress(index + 1, steps.size, label.getValue(id) + " (hands off the screen)")
        }
        for (id in ids) {
            val o = run.outcomes[id] ?: continue
            results += SpeedTestReport.Result(id, label.getValue(id), emptyList(),
                skipped = o.skipped, failed = o.failed, frames = o.stats,
                note = listOfNotNull(o.note, conditions[id]).joinToString("; ").ifEmpty { null })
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
        roundNotes.clear()
        val result = runStep(id, label, photos, sample)
        endRound()
        return result.copy(note = (listOfNotNull(result.note) + roundNotes).joinToString("; ").ifEmpty { null })
    }

    private suspend fun runStep(
        id: String, label: String, photos: List<MediaRecord>, sample: List<MediaRecord>
    ): SpeedTestReport.Result {
        if (id == SpeedTestSteps.REFRESH || id == SpeedTestSteps.SIMILAR || id == SpeedTestSteps.VIDEO) {
            return try {
                beginRound()
                probe(id, label, sample.firstOrNull())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                val input = when (id) {
                    SpeedTestSteps.VIDEO -> media.firstOrNull { it.isVideo }
                    SpeedTestSteps.SIMILAR -> sample.firstOrNull()
                    else -> null
                }
                SpeedTestReport.Result(id, label, emptyList(), failed = probeFailure(e, input))
            }
        }
        if (id == SpeedTestSteps.SCENE_COLD || id == SpeedTestSteps.SCENE_WARM) return sceneSearch(id, label)
        if (id == SpeedTestSteps.PEOPLE_READY) return try {
            beginRound()
            peopleReady(id, label, photos)
        } catch (failure: android.database.SQLException) {
            SpeedTestReport.Result(id, label, emptyList(), failed = failure.stackTraceToString())
        }
        val op: (() -> Int?)? = when (id) {
            SpeedTestSteps.LIBRARY -> ({ GalleryRepository(context).load().size })
            SpeedTestSteps.INCREMENTAL_RELOAD -> ({
                refreshBase = null
                val grant = readGalleryMediaGrant(context)
                val scan = GalleryRepository(context).loadWithCheckpoint(previous = media)
                refreshBase = if (grant == readGalleryMediaGrant(context)) grant to scan else null
                scan.items.size
            })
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
                beforeRound = ::beginRound, afterRound = ::endRound,
                op = op)
            return result.copy(missed = missed, firstMiss = firstMiss?.stackTraceToString())
        } finally {
            // The face model holds a native ONNX session: release it after its step, however the step ends.
            detector?.close()
            detector = null
        }
    }

    private val diagnosticFailures = mutableListOf<String>()
    private val roundNotes = mutableListOf<String>()
    private var roundStart: String? = null

    private fun beginRound() {
        roundStart = background()
    }

    private fun endRound() {
        val start = roundStart ?: return
        roundStart = null
        roundNotes += SpeedTestReport.roundNote(roundNotes.size + 1, start, background())
    }

    private var refreshBase: Pair<GalleryMediaGrant, GalleryMediaScan>? = null

    internal suspend fun probe(id: String, label: String, photo: MediaRecord?): SpeedTestReport.Result {
        fun missing(reason: String) = SpeedTestReport.Result(id, label, emptyList(), skipped = reason)
        fun elapsed(start: Long) = listOf((System.nanoTime() - start) / 1e6)
        if (id == SpeedTestSteps.REFRESH) {
            val (grant, scan) = refreshBase ?: return missing("no stable scan checkpoint")
            refreshBase = null
            refreshUnavailable(grant, readGalleryMediaGrant(context), Build.VERSION.SDK_INT)?.let { return missing(it) }
            val repo = GalleryRepository(context)
            val start = System.nanoTime()
            val (items, fallback) = benchmarkRefresh(grant, { readGalleryMediaGrant(context) },
                delta = { repo.loadIncremental(scan.items, scan.checkpoint, emptyList()).items.size },
                full = { repo.load(previous = scan.items).size })
            return SpeedTestReport.Result(id, label, elapsed(start), items,
                note = if (fallback == null) "generation delta" else "full scan fallback (see Problems)",
                fallback = fallback)
        }
        if (id == SpeedTestSteps.VIDEO) {
            val video = media.firstOrNull { it.isVideo } ?: return missing("no videos available")
            if (galleryGrant == null) return missing("video access not ready")
            val ms = speedVideoFrame(context, video.uri, stopRequested)
                ?: return missing(if (stopRequested()) "stopped" else "no rendered frame within 30 s")
            return SpeedTestReport.Result(id, label, listOf(ms))
        }
        require(id == SpeedTestSteps.SIMILAR)
        if (photo == null) return missing("no photos available")
        if (galleryGrant == null) return missing("photo access not ready")
        val port = AppFindSimilarPort(context, people.faceSearchPort(currentGrant)) { people.visualSearchSource(it) }
        val session = FindSimilarSession(port, records = { uris ->
            media.filter { it.uri in uris }.associateBy { it.uri }
        })
        try {
            val start = System.nanoTime()
            session.search(FindSimilarReference(photo))
            val times = elapsed(start)
            return when (val state = session.state.value) {
                is FindSimilarState.Results -> SpeedTestReport.Result(id, label, times, state.hits.size)
                is FindSimilarState.NotSearchable -> missing(state.problem.name)
                FindSimilarState.Revoked -> missing("scope revoked")
                FindSimilarState.VersionMismatch -> missing("visual model version mismatch")
                FindSimilarState.Failed -> SpeedTestReport.Result(id, label, emptyList(), failed = "FindSimilarState.Failed")
                FindSimilarState.Idle -> missing("Find Similar idle")
                FindSimilarState.Searching -> missing("Find Similar still searching")
            }
        } finally {
            session.clear()
        }
    }

    private fun heapSample(): HeapSample {
        val thumbnails = coil3.SingletonImageLoader.get(context).memoryCache?.size
        val cached = people.liveHomePeople(people.displayEpoch(galleryGrant))?.people?.size
        val store = context.getDatabasePath("atlas_visual_index.db").takeIf { it.isFile }?.length()
        return HeapSample(PerformanceSession.sampleHeap(false), media.size, thumbnails, cached, store)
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
        var items: Int? = null
        repeat(if (cold) 1 else rounds) {
            if (stopRequested()) return@repeat
            if (grant != galleryGrant) return SpeedTestReport.Result(id, label, times, items,
                skipped = "photo access changed")
            beginRound()
            if (cold) OfflineSceneTextEncoder.releaseWarm()
            val t0 = SystemClock.elapsedRealtimeNanos()
            session.search(SCENE_QUERY, java.util.Locale.ENGLISH, media)
            val elapsed = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            endRound()
            when (val state = session.state.value) {
                is SceneSearchState.Results -> { times += elapsed; items = state.tiles.size }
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
        return SpeedTestReport.Result(id, label, times, items)
    }

    private var sceneSession: SceneSearchSession? = null

    /** Background work that can compete with a step, as fixed WorkManager state names. */
    private fun background(): String {
        val people = peopleWorkDiagnostic(context)?.state ?: "no samples (worker unavailable)"
        return "people $people, ${PerformanceSession.visualWork()}, " + conditions()
    }

    /** Charging, battery, thermal status and power save, as numbers and fixed words. */
    private fun conditions(): String = runCatching {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val battery = context.getSystemService(android.os.BatteryManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus?.toString() else null
        val charging = when (battery?.isCharging) {
            true -> "charging"
            false -> "not charging"
            null -> "charging unavailable"
        }
        "battery ${battery?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: "?"}%" +
            ", $charging" +
            ", thermal ${thermal ?: "unavailable"}" +
            ", power save ${if (power?.isPowerSaveMode == true) "on" else "off"}"
    }.getOrElse {
        diagnosticFailures += "Power conditions unavailable:\n${it.stackTraceToString()}"
        "no samples (power conditions unavailable)"
    }

    /** The app's own library scans in this process (refreshes included), from the diagnostics ring. */
    private fun appRefreshRow(): PerformanceReport.Row {
        val scans = AtlasDiagnosticsRing.scans().filter { it.outcome == "SUCCESS" }
        if (scans.isEmpty()) return PerformanceReport.Row("atlas-perf-app-scan", "App library scans this session",
            "no samples (no successful scan recorded)", false)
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
        internal fun refreshUnavailable(grant: GalleryMediaGrant, current: GalleryMediaGrant, sdk: Int): String? =
            when {
                grant != current -> "media grant changed since scan"
                !galleryDeltaEligible(grant) -> "full photo and video grant required"
                sdk < 30 -> "provider generations require Android 11"
                else -> null
            }

        /** Provider/decoder exceptions may echo the sampled item's private values. */
        internal fun probeFailure(error: Throwable, input: MediaRecord?): String {
            val record = error.stackTraceToString()
            if (input == null) return record
            return listOf(input.uri, input.relativePath + input.name, input.name, input.relativePath)
                .filter { it.isNotBlank() }.fold(record) { text, value -> text.replace(value, "[private media]") }
        }

        const val DEFAULT_ROUNDS = 5
        /** A fixed English scene query; never the owner's own search text. */
        const val SCENE_QUERY = "a person standing outside"
        const val COLD_START_HOW = "No samples (no eligible cold draw). Force-stop Atlas, " +
            "open it from the launcher, wait for your photos, then run the speed test again."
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
    beforeRound: () -> Unit = {},
    afterRound: () -> Unit = {},
    op: () -> Int?
): SpeedTestReport.Result {
    val times = ArrayList<Double>()
    var items: Int? = null
    var retried: String? = null
    var failed: String? = null
    var skipped: String? = null
    while (times.size < rounds && !stopRequested()) {
        try {
            beforeRound()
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
            afterRound()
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
        retried = retried)
}
