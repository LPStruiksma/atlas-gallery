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
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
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
 * and it does not drive the UI: those numbers come from the passive
 * Performance rows, which the report appends.
 */
private class PeopleScopeUnavailable : IllegalStateException("People photo lookup returned no current scope")

internal class SpeedTestRunner(
    private val context: Context,
    private val media: List<MediaRecord>,
    private val galleryGrant: String?,
    private val people: PeopleDiscoveryHost,
    private val peopleWorkAttempts: Int? = null,
    private val rounds: Int = DEFAULT_ROUNDS
) {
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
        for ((i, entry) in steps.withIndex()) {
            if (stopRequested()) break
            withContext(Dispatchers.Main) { onProgress(i + 1, steps.size, entry.value) }
            results += step(entry.key, entry.value, photos, sample)
        }
        val cancelled = stopRequested()
        val total = (SystemClock.elapsedRealtimeNanos() - started) / 1e6
        val passive = runCatching {
            val p = PerformanceSession.aggregate
            PerformanceReport.overview(p) + PerformanceReport.actions(p).filter { it.hasData } +
                PerformanceReport.swap(p).filter { it.hasData }
        }.getOrDefault(emptyList())
        SpeedTestReport.format(contextLines(photos.size, media.size - photos.size, results), results,
            cancelled, total, passive)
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

    private fun skipReason(id: String, photos: List<MediaRecord>): String = when {
        photos.isEmpty() && id !in setOf(SpeedTestSteps.LIBRARY, SpeedTestSteps.INCREMENTAL_RELOAD, SpeedTestSteps.PEOPLE_STATUS) -> "no photos available"
        id in SpeedTestSteps.peopleSteps -> SpeedTestReport.peopleSkipReason(
            reason = if (galleryGrant == null) "photo access not ready" else when (id) {
                SpeedTestSteps.PERSON_OPEN, SpeedTestSteps.SWAP_REFS -> "no named people or unreadable People scope"
                else -> "People scope unavailable"
            },
            phase = people.status(galleryGrant).ui.phase.name,
            optedIn = people.hasSavedScanOptIn(),
            scopePresent = people.serves(galleryGrant),
            backgroundAttempts = peopleWorkAttempts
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
