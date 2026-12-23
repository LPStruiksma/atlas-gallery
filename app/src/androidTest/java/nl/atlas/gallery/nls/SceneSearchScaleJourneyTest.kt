package nl.atlas.gallery.nls

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.FaceScanConditions
import nl.atlas.gallery.featureface.FaceScanPhase
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NLS-4 (#249): the real scene search session over a large made-up library, in
 * English and Dutch, first and repeated, with and without the negation rerank.
 *
 * Asserted: every index row is read once per search, exactly the best 100 are
 * reranked, the right photo and video moment lead, and lost photo access stops
 * or clears a search. Times and memory go to logcat (`NLS4`) and are never
 * asserted: an emulator says nothing about a phone's speed.
 *
 * The suite runs [DEFAULT_ITEMS] items: about 12 s at the 36 microseconds per
 * row measured on the CI emulator, where 250,000 items took 149 s. The full
 * library is opt-in:
 * `-e nlsItems 250000 -e nlsRepeats 20`
 * (docs/visual-search/NLS_4_ON_DEVICE_MEASUREMENT.md).
 */
@RunWith(AndroidJUnit4::class)
class SceneSearchScaleJourneyTest {
    private companion object {
        const val DEFAULT_ITEMS = 20_000
        const val DEFAULT_REPEATS = 2
        const val BEST = 42_000L
        const val EN = "two people dancing together without hats"
        const val NL = "twee mensen die samen dansen zonder hoeden"
        fun key(item: Int) = (1_000_000 + item).toString()
        fun heap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        fun argument(name: String, default: Int) =
            InstrumentationRegistry.getArguments().getString(name)?.toInt() ?: default
    }

    /** One item in 25 is a video with two indexed moments, every other one a photo. */
    private class Library(val items: Int) {
        val photos = items - items / 25
        val rows = photos + 2 * (items - photos)
        /** The last item: the video whose second moment has to win. */
        val video = key(items - 1)
    }

    // Only the catalogue scales with media count. The source streams immutable vector fixtures.
    private class Fixture(val library: Library, val hybrid: Boolean) : SceneSearchPort, VisualVectorSource {
        var conditions = FaceScanConditions(optedIn = true, photosPermissionGranted = true,
            permissionSnapshotCurrent = true, batteryNotLow = true, storageNotLow = true,
            charging = false, pausedByUser = false, backgroundMaintenance = true)
        var revokeOnPage = false
        var rows = 0
        var maxHeap = 0L
        val lookups = mutableListOf<VisualMedia>()
        val countReads = mutableListOf<VisualMedia>()
        override fun observedCounts(media: VisualMedia): SceneObservedCounts {
            countReads += media
            return SceneObservedCounts()
        }

        override val modelVersion = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
        override fun liveScope() = if (conditions.photosPermissionGranted) "epoch" else null
        override fun scopeCurrent(scope: String) = liveScope() == scope
        override fun source(scope: String) = if (scopeCurrent(scope)) this else null
        override fun mediaKey(record: MediaRecord) = record.name
        override fun authorizedUri(scope: String, media: VisualMedia) =
            if (scopeCurrent(scope)) media.key else null
        override fun tokenizerReady() = true
        override val encoder = SceneTextEncoder { text, _ ->
            val axis = when (text) {
                EN, NL -> 0
                "hats", "hoeden" -> 1
                else -> error("Unexpected synthetic encoder input $text")
            }
            FloatArray(768).also { it[axis] = 1f }
        }

        private fun vector(x: Float, y: Float) = FloatArray(768).also {
            it[0] = x
            it[1] = y
            it[2] = sqrt(1f - x * x - y * y)
        }
        private val photo = vector(.8f, .5f)
        private val early = vector(.79f, .5f)
        private val late = vector(.799f, -.5f)
        private val background = vector(.6f, .5f)
        private fun embedding(media: VisualMedia) = when (media.key) {
            key(0) -> photo
            library.video -> if (media.frameMs == BEST) late else early
            else -> background
        }

        override fun lookup(media: VisualMedia): FloatArray? {
            lookups += media
            return if (hybrid) embedding(media) else null
        }

        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            check(after == last) { "Unexpected page cursor $after after $last at row $rows" }
            val page = List(minOf(limit, library.rows - rows)) {
                val row = rows++
                val moment = row - library.photos
                val item = if (moment < 0) row else library.photos + moment / 2
                val frame = if (moment < 0) null else if (moment % 2 == 0) 1000L else BEST
                val media = VisualMedia(key(item), "r", frame)
                val cursor = VisualVectorCursor("epoch", modelVersion, media.key, frame)
                last = cursor
                VisualIndexedVector(media, modelVersion, embedding(media), cursor)
            }
            maxHeap = maxOf(maxHeap, heap())
            if (revokeOnPage) conditions = conditions.copy(photosPermissionGranted = false)
            return page
        }

        private var last: VisualVectorCursor? = null
        fun reset() {
            last = null
            rows = 0
            maxHeap = heap()
            lookups.clear()
            countReads.clear()
        }
    }

    @Test fun revokedDuringReadStopsBeforeRerank() = runBlocking {
        val fixture = Fixture(Library(DEFAULT_ITEMS), hybrid = true).apply { revokeOnPage = true }
        val session = SceneSearchSession(fixture)
        session.search(EN, Locale.ENGLISH, emptyList())
        assertEquals(SceneSearchState.Stopped(EN, "REVOKED"), session.state.value)
        assertEquals(FaceScanPhase.PERMISSION_REQUIRED, fixture.conditions.holdReason())
        assertEquals(0, fixture.lookups.size)
        assertEquals(VisualQueryEngine.PAGE_SIZE, fixture.rows)
    }

    @Test fun pairedSearchAtScale() = runBlocking {
        val repeats = argument("nlsRepeats", DEFAULT_REPEATS)
        val library = Library(argument("nlsItems", DEFAULT_ITEMS))
        require(repeats > 0) { "nlsRepeats $repeats" }
        require(library.items >= 1_000) { "nlsItems ${library.items}: the best 100 need a larger library around them" }
        val records = List(library.items) { i ->
            val key = key(i)
            MediaRecord(i.toLong(), key, key, "", 1L, 1L, i >= library.photos, 60_000L)
        }
        for ((language, query) in listOf("en" to EN, "nl" to NL)) {
            val locale = Locale.forLanguageTag(language)
            for (hybrid in listOf(false, true)) {
                val cold = mutableListOf<Long>()
                val warm = mutableListOf<Long>()
                var maxHeap = 0L
                var maxPss = 0L
                repeat(repeats) { round ->
                    val fixture = Fixture(library, hybrid)
                    fixture.conditions = fixture.conditions.copy(charging = round % 2 == 1)
                    assertEquals(if (fixture.conditions.charging) null else FaceScanPhase.CHARGER_REQUIRED,
                        fixture.conditions.holdReason())
                    val session = SceneSearchSession(fixture)
                    for (samples in listOf(cold, warm)) {
                        fixture.reset()
                        val start = SystemClock.elapsedRealtimeNanos()
                        session.search(query, locale, records)
                        samples += SystemClock.elapsedRealtimeNanos() - start
                        maxHeap = maxOf(maxHeap, fixture.maxHeap, heap())
                        maxPss = maxOf(maxPss, Debug.getPss())
                        val result = session.state.value
                        if (result is SceneSearchState.Failed) throw result.cause
                        check(result is SceneSearchState.Results) { "Unexpected synthetic result $result" }
                        assertEquals(library.rows, result.scanned)
                        assertEquals(library.rows, fixture.rows)
                        assertEquals(100, fixture.lookups.size)
                        assertEquals(100, fixture.lookups.toSet().size)
                        assertEquals(fixture.lookups, fixture.countReads)
                        val video = library.video
                        assertEquals(if (hybrid) 1 else 0, result.tiles.indexOfFirst { it.record.uri == key(0) })
                        assertEquals(if (hybrid) 0 else 1, result.tiles.indexOfFirst { it.record.uri == video })
                        assertEquals(1, result.tiles.count { it.record.uri == video })
                        assertEquals(mapOf(video to BEST), result.startPositions)
                    }
                    fixture.conditions = fixture.conditions.copy(photosPermissionGranted = false)
                    assertEquals(false, session.revalidate())
                    assertEquals(SceneSearchState.Stopped(query, "REVOKED"), session.state.value)
                }
                for ((phase, samples) in listOf("cold" to cold, "warm" to warm)) {
                    samples.sort()
                    fun ms(p: Int) = samples[(samples.size * p - 1) / 100] / 1e6
                    Log.i("NLS4", "synthetic items=${library.items} rows=${library.rows} " +
                        "lang=$language hybrid=$hybrid phase=$phase n=$repeats " +
                        "p50Ms=${ms(50)} p95Ms=${ms(95)} pairedMaxHeapBytes=$maxHeap pairedMaxPssKiB=$maxPss")
                }
            }
        }
    }
}
