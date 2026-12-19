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

@RunWith(AndroidJUnit4::class)
class SceneSearchScaleJourneyTest {
    private companion object {
        const val PHOTOS = 240_000
        const val ITEMS = 250_000
        const val ROWS = PHOTOS + 2 * (ITEMS - PHOTOS)
        const val BEST = 42_000L
        const val EN = "two people dancing together without hats"
        const val NL = "twee mensen die samen dansen zonder hoeden"
        fun key(item: Int) = (1_000_000 + item).toString()
        fun heap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    // Only the catalogue scales with media count. The source streams immutable vector fixtures.
    private class Fixture(val hybrid: Boolean) : SceneSearchPort, VisualVectorSource {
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
            key(ITEMS - 1) -> if (media.frameMs == BEST) late else early
            else -> background
        }

        override fun lookup(media: VisualMedia): FloatArray? {
            lookups += media
            return if (hybrid) embedding(media) else null
        }

        override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
            check(after == last) { "Unexpected page cursor $after after $last at row $rows" }
            val page = List(minOf(limit, ROWS - rows)) {
                val row = rows++
                val item = if (row < PHOTOS) row else PHOTOS + (row - PHOTOS) / 2
                val frame = if (row < PHOTOS) null else if (row % 2 == 0) 1000L else BEST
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
        val fixture = Fixture(true).apply { revokeOnPage = true }
        val session = SceneSearchSession(fixture)
        session.search(EN, Locale.ENGLISH, emptyList())
        assertEquals(SceneSearchState.Stopped(EN, "REVOKED"), session.state.value)
        assertEquals(FaceScanPhase.PERMISSION_REQUIRED, fixture.conditions.holdReason())
        assertEquals(0, fixture.lookups.size)
        assertEquals(VisualQueryEngine.PAGE_SIZE, fixture.rows)
    }

    @Test fun pairedSearchAtScale() = runBlocking {
        val repeats = InstrumentationRegistry.getArguments().getString("nlsRepeats")?.toInt() ?: 2
        require(repeats > 0)
        val library = List(ITEMS) { i ->
            val key = key(i)
            MediaRecord(i.toLong(), key, key, "", 1L, 1L, i >= PHOTOS, 60_000L)
        }
        for ((language, query) in listOf("en" to EN, "nl" to NL)) {
            val locale = Locale.forLanguageTag(language)
            for (hybrid in listOf(false, true)) {
                val cold = mutableListOf<Long>()
                val warm = mutableListOf<Long>()
                var maxHeap = 0L
                var maxPss = 0L
                repeat(repeats) { round ->
                    val fixture = Fixture(hybrid)
                    fixture.conditions = fixture.conditions.copy(charging = round % 2 == 1)
                    assertEquals(if (fixture.conditions.charging) null else FaceScanPhase.CHARGER_REQUIRED,
                        fixture.conditions.holdReason())
                    val session = SceneSearchSession(fixture)
                    for (samples in listOf(cold, warm)) {
                        fixture.reset()
                        val start = SystemClock.elapsedRealtimeNanos()
                        session.search(query, locale, library)
                        samples += SystemClock.elapsedRealtimeNanos() - start
                        maxHeap = maxOf(maxHeap, fixture.maxHeap, heap())
                        maxPss = maxOf(maxPss, Debug.getPss().toLong())
                        val result = session.state.value
                        if (result is SceneSearchState.Failed) throw result.cause
                        check(result is SceneSearchState.Results) { "Unexpected synthetic result $result" }
                        assertEquals(ROWS, result.scanned)
                        assertEquals(ROWS, fixture.rows)
                        assertEquals(100, fixture.lookups.size)
                        assertEquals(100, fixture.lookups.toSet().size)
                        assertEquals(fixture.lookups, fixture.countReads)
                        val video = key(ITEMS - 1)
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
                    Log.i("NLS4", "synthetic lang=$language hybrid=$hybrid phase=$phase n=$repeats " +
                        "p50Ms=${ms(50)} p95Ms=${ms(95)} pairedMaxHeapBytes=$maxHeap pairedMaxPssKiB=$maxPss")
                }
            }
        }
    }
}
