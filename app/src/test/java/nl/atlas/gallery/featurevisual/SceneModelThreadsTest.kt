package nl.atlas.gallery.featurevisual

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #2613: the scene model finds out by itself how many threads make it fast. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SceneModelThreadsTest {
    private var place = SceneModelThreads.Place("0-3", onScreen = false)
    /** Milliseconds a photo takes here with so many threads. */
    private var speed = mapOf(2 to 400L, 3 to 290L, 4 to 230L)
    private val threads = SceneModelThreads { place }

    /** [photos] photos; how many of them went with each number of threads. */
    private fun learn(photos: Int): Map<Int, Int> = List(photos) {
        threads.next().also { threads.ran(it, speed.getValue(it) * 1_000_000) }
    }.groupingBy { it }.eachCount()

    @Test fun aFewPhotosWithEachNumberAndThenTheFastest() {
        assertEquals(mapOf(2 to 16, 3 to 16, 4 to 16), learn(48))
        assertEquals("cores 0-3: 2 threads 400 ms, 3 threads 290 ms, 4 threads 230 ms, kept 4", threads.words())
        assertEquals(mapOf(4 to 1_000), learn(1_000))
        // Something else runs beside it now.
        speed = mapOf(2 to 400L, 3 to 380L, 4 to 800L)
        assertEquals(mapOf(2 to 16, 3 to 16, 4 to 16), learn(48))
        assertEquals("three are not worth one more core for 5 %", mapOf(2 to 10), learn(10))
        assertEquals("cores 0-3: 2 threads 400 ms, 3 threads 380 ms, 4 threads 800 ms, kept 2", threads.words())
    }

    @Test fun eachSetOfCoresHasItsOwnAnswer() {
        learn(48)
        place = SceneModelThreads.Place("0-9", onScreen = true)
        assertEquals("on the screen nothing is tried", mapOf(2 to 100), learn(100))
        assertEquals("cores 0-9 with Atlas on the screen: 2 threads 400 ms, kept 2", threads.words())
        place = SceneModelThreads.Place("0-3", onScreen = false)
        assertEquals("what was found stays", mapOf(4 to 10), learn(10))
        place = SceneModelThreads.Place("0-1", onScreen = false)
        assertEquals(mapOf(2 to 40), learn(40))
        place = SceneModelThreads.Place("0,2-3", onScreen = false)
        assertEquals(mapOf(2 to 16, 3 to 24), learn(40))
        place = SceneModelThreads.Place("not known (java.io.IOException)", onScreen = false)
        assertEquals(mapOf(2 to 40), learn(40))
    }

    /** One photo that takes long says nothing about the number of threads. */
    @Test fun aSlowPhotoDoesNotDecide() {
        repeat(48) { n ->
            val with = threads.next()
            threads.ran(with, (if (n % 5 == 0) 5_000L else speed.getValue(with)) * 1_000_000)
        }
        assertEquals(4, threads.next())
    }

    @Test fun thisProcessKnowsItsCores() {
        val here = SceneModelThreads.Place.now()
        assertTrue(here.toString(), here.count >= 1)
    }

    private val log = ArrayList<String>()
    private var opens: (Int) -> Unit = {}

    private fun embedder() = TunedImageEmbedder(threads) { count, ran ->
        opens(count)
        log += "open $count"
        object : ImageEmbedder {
            override val modelVersion = "synthetic-visual-v1"
            override val dimension = 1
            override fun embed(bitmap: Bitmap): FloatArray {
                ran(speed.getValue(count) * 1_000_000)
                return floatArrayOf(count.toFloat())
            }
            override fun close() { log += "close $count" }
        }
    }

    private val photo = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

    @Test fun neverTwoModelsInMemory() {
        val embedder = embedder()
        assertEquals("synthetic-visual-v1", embedder.modelVersion)
        // Two photos after each opening warm it up and do not count.
        val used = List(60) { embedder.embed(photo).single().toInt() }
        assertEquals(mapOf(2 to 18, 3 to 18, 4 to 24), used.groupingBy { it }.eachCount())
        embedder.close()
        assertEquals(listOf("open 2", "close 2", "open 3", "close 3", "open 4", "close 4"), log)
        assertThrows(IllegalStateException::class.java) { embedder.embed(photo) }
        assertEquals("a closed one opens nothing", 6, log.size)
    }

    @Test fun aModelThatDoesNotOpenAgainHoldsTheStepAndIsTriedAgain() {
        val embedder = embedder()
        repeat(18) { embedder.embed(photo) }
        opens = { throw java.io.IOException("synthetic") }
        val refused = assertThrows(IllegalStateException::class.java) { embedder.embed(photo) }
        assertEquals("synthetic", refused.cause?.message)
        opens = {}
        assertEquals(3f, embedder.embed(photo).single())
        assertEquals(listOf("open 2", "close 2", "open 3"), log)
        assertNull(threads.words())
    }
}
