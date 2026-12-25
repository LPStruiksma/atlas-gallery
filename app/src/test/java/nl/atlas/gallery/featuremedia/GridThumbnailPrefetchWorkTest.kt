package nl.atlas.gallery.featuremedia

import android.graphics.ImageDecoder
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** PERF-FLING-3 (#2158): main-thread work of warming thumbnails ahead of a scroll. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class GridThumbnailPrefetchWorkTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = org.junit.rules.TemporaryFolder()

    private fun photo(id: Long) = MediaRecord(
        id = id, uri = "content://media/external/images/media/$id", name = "Synthetic_$id.jpg",
        relativePath = "Pictures/ATLAS-TEST/", sizeBytes = 1024L,
        takenAtMillis = 1_760_000_000_000L - id * 1_000L, isVideo = false,
        modifiedAtSeconds = 1_760_000_000L, providerVersion = "synth-v1", generationModified = 42L,
        widthPixels = 800, heightPixels = 600)

    @After fun reset() {
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
    }

    /**
     * Photos nobody can read (the provider has none of these ids) are the worst
     * case: no load ever ends in memory, so every repeat look shows.
     */
    @Test fun eachPhotoAheadIsLookedAtOncePerWindow() {
        MicroThumbnails.install(ApplicationProvider.getApplicationContext())
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        assertTrue(MicroThumbnails.active)
        val items = (1L..2_000L).map(::photo)
        val state = LazyGridState()
        val asked = java.util.concurrent.ConcurrentHashMap<Int, Int>() // asked on a worker thread (#2323)
        compose.setContent {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides 3L) {
                LazyVerticalGrid(GridCells.Fixed(COLUMNS), state = state, modifier = Modifier.fillMaxSize()) {
                    items(2_000) { Box(Modifier.aspectRatio(1f)) }
                }
                GridThumbnailPrefetch(state, COLUMNS, 150, layoutKey = 1) {
                    asked.merge(it, 1, Int::plus)
                    items[it]
                }
            }
        }
        val window = ThumbnailPrefetchPlan.IDLE_ROWS_AHEAD * COLUMNS
        awaitLoads(asked) { asked.size == window && asked.values.all { it == 2 } }
        assertStaysAt(asked, 2 * window)

        // One row further: only the row that entered the window is new.
        asked.clear()
        val row = state.layoutInfo.visibleItemsInfo.first().size.height
        compose.runOnIdle { state.dispatchRawDelta(row.toFloat()) }
        compose.waitForIdle()
        val last = compose.runOnIdle { state.layoutInfo.visibleItemsInfo.last().index }
        val entered = (last + 1 + window - COLUMNS..last + window).toSet()
        awaitLoads(asked) { entered.all(asked::containsKey) }
        assertTrue("Rows already looked at were looked at again: $asked",
            asked.filterKeys { it > last && it !in entered }.isEmpty())
        // Those 7, plus micro and sharp for the row that is now behind.
        assertStaysAt(asked, 3 * COLUMNS)
    }

    /**
     * #2323: rows come on screen while their thumbnails are made or wait their turn. Those loads go on:
     * the tiles need these very thumbnails. Loads for rows that left are still cancelled.
     */
    @Test fun aLoadAheadGoesOnWhenItsRowComesOnScreen() {
        MicroThumbnailMakeTest.PictureProvider.picture = tmp.newFile("picture.png").apply {
            outputStream().use { android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        MicroThumbnailMakeTest.PictureProvider.onOpen = {}
        org.robolectric.Robolectric.setupContentProvider(MicroThumbnailMakeTest.PictureProvider::class.java, "media")
        // Robolectric's decoder aborts the process ("Class not found: java/nio/…") when two threads are the first
        // to use it. The two workers below would be, whenever no earlier test decoded: use it here once, alone.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            android.net.Uri.parse("content://media/external/images/media/1")))
        val go = CountDownLatch(1)
        val opened = java.util.concurrent.atomic.AtomicInteger()
        MicroThumbnailMakeTest.PictureProvider.onOpen = {
            opened.incrementAndGet()
            check(go.await(30, TimeUnit.SECONDS))
        }
        MicroThumbnails.install(ApplicationProvider.getApplicationContext())
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val items = (5_001L..7_000L).map(::photo)
        val state = LazyGridState()
        compose.setContent {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides EPOCH) {
                LazyVerticalGrid(GridCells.Fixed(COLUMNS), state = state, modifier = Modifier.fillMaxSize()) {
                    items(2_000) { Box(Modifier.aspectRatio(1f)) }
                }
                GridThumbnailPrefetch(state, COLUMNS, 150, layoutKey = 2) { items[it] }
            }
        }
        awaitLoads(emptyMap()) { opened.get() == 2 } // two at a time are made, the rest waits
        val first = compose.runOnIdle { state.layoutInfo.visibleItemsInfo.last().index } + 1
        val row = compose.runOnIdle { state.layoutInfo.visibleItemsInfo.first().size.height }
        compose.runOnIdle { state.dispatchRawDelta(2f * row) }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(state.layoutInfo.visibleItemsInfo.last().index >= first + 2 * COLUMNS - 1) }
        CountDownLatch(1).await(300, TimeUnit.MILLISECONDS) // the new window has reached the worker
        go.countDown()
        fun made(slot: Int) = MicroThumbnails.cached(microThumbnailMemoryKey(items[slot], EPOCH)!!) != null
        awaitLoads(emptyMap()) { (first until first + 12).all(::made) }
    }

    /** Loads end on worker threads and continue on the test's main thread, which only runs when idled. */
    private fun awaitLoads(looks: Map<Int, Int>, done: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!compose.runOnIdle(done)) {
            check(System.nanoTime() < until) { "Loads ahead never finished: $looks" }
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
            compose.waitForIdle()
        }
    }

    /** Loads keep ending in the background: give repeats 400 ms to show. */
    private fun assertStaysAt(asked: Map<Int, Int>, looks: Int) {
        CountDownLatch(1).await(400, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
        assertEquals("Photos ahead were looked at again: $asked", looks, asked.values.sum())
    }

    private companion object {
        const val COLUMNS = 7
        const val EPOCH = 3L
    }
}
