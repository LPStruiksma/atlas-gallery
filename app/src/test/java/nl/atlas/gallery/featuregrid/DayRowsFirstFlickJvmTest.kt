package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.robolectric.annotation.GraphicsMode

/**
 * #1641: Pictures opens with the first screens' rows while the whole library is still being laid
 * out. A finger that is already scrolling or selecting when the rest arrives goes on. Invented
 * records only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class DayRowsFirstFlickJvmTest {
    @get:Rule val compose = createComposeRule()

    private val theRest = CountDownLatch(1)

    @After fun letGo() = theRest.countDown()

    /** Photos after the first screens are only there once [theRest] is open. */
    private val items = Library(perDay = 9) { 1500 }

    private inner class Library(perDay: Int, width: (Int) -> Int) : AbstractList<MediaRecord>() {
        private val all = List(PHOTOS) { i ->
            MediaRecord(i.toLong(), "content://atlas.test/1641/$i", "Flick $i", "DCIM/ATLAS-TEST/", 1_000L + i,
                1_700_000_000_000L - (i / perDay) * 86_400_000L, isVideo = false, widthPixels = width(i), heightPixels = 1000)
        }
        override val size get() = PHOTOS
        override fun get(index: Int): MediaRecord {
            if (index > 1_000) check(theRest.await(30, TimeUnit.SECONDS)) { "the rest never came" }
            return all[index]
        }
    }

    @Test fun theWholeLibraryArrivingDoesNotStopTheScroll() {
        val state = LazyListState()
        var rows = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1641L) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { 1.5f }, onOpen = {},
                        modifier = Modifier.fillMaxSize(), state = state, onLayoutReady = { rows = it.rows.size },
                        catalogueEpoch = 1641L, onCompactGridRequested = {}, dayStop = GalleryZoomStop.MEDIUM,
                        onDayStopChange = {}, dateMillisOf = { it.takenAtMillis }, allowFirstViewportPrefix = true)
                }
            }
        }
        compose.waitUntil(20_000L) { rows > 0 }
        val first = rows
        val list = compose.onNodeWithTag("atlas-ratio-gallery")
        fun drag(steps: Int) {
            repeat(steps) { list.performTouchInput { moveBy(0, Offset(0f, -40f)) } }
            compose.waitForIdle()
        }
        fun scrolled() = compose.runOnIdle { state.firstVisibleItemIndex * 10_000 + state.firstVisibleItemScrollOffset }
        list.performTouchInput { down(0, Offset(width / 2f, height * .9f)) }
        drag(10)
        val before = scrolled()
        assertTrue("the first rows scroll", before > 0)
        assertEquals("only the first rows so far", first, rows)
        theRest.countDown()
        compose.waitUntil(20_000L) { rows > first }
        assertEquals("the photos stay where they are", before, scrolled())
        drag(10)
        assertTrue("the same finger goes on scrolling: $before, now ${scrolled()}", scrolled() > before)
        list.performTouchInput { up(0) }
    }

    @Test fun aSelectionDragGoesOnWhenTheWholeLibraryArrives() =
        dragAcrossTheArrival(items, press = 0, early = 2, late = 5, earlySelection = setOf(0, 1, 2), lateSelection = (0..5).toSet())

    /** #2028: photo 5 opens its big day large, above photo 0. */
    @Test fun aPressOnTheLargePhotoSelectsThatPhotoBeforeAndAfterTheWholeLibraryArrives() =
        dragAcrossTheArrival(Library(perDay = 30) { if (it == 5) 1500 else 750 }, press = 5, early = 0, late = 2,
            earlySelection = setOf(5, 0), lateSelection = setOf(5, 0, 1, 2))

    private fun dragAcrossTheArrival(
        items: List<MediaRecord>, press: Int, early: Int, late: Int, earlySelection: Set<Int>, lateSelection: Set<Int>
    ) {
        fun uris(ids: Set<Int>) = ids.map { items[it].uri }.toSet()
        var rows = 0
        var selected by mutableStateOf<Set<String>?>(null)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1641L) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { it.widthPixels / 1000f }, onOpen = {},
                        modifier = Modifier.fillMaxSize(), onLayoutReady = { rows = it.rows.size },
                        catalogueEpoch = 1641L, dayStop = GalleryZoomStop.MEDIUM,
                        dateMillisOf = { it.takenAtMillis }, allowFirstViewportPrefix = true,
                        selectedMediaUris = selected, onSelectionChange = { selected = it })
                }
            }
        }
        compose.waitUntil(20_000L) { rows > 0 }
        val first = rows
        val list = compose.onNodeWithTag("atlas-ratio-gallery")
        fun slideTo(id: Int) {
            val to = compose.onNodeWithTag("atlas-ratio-media-$id-photo").fetchSemanticsNode().boundsInRoot.center
            val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
            repeat(4) { list.performTouchInput { moveTo(0, to - origin + Offset(it.toFloat(), 0f)) } }
            compose.waitForIdle()
        }
        val from = compose.onNodeWithTag("atlas-ratio-media-$press-photo").fetchSemanticsNode().boundsInRoot.center
        list.performTouchInput { down(0, from) }
        compose.mainClock.advanceTimeBy(700L)
        compose.waitForIdle()
        assertEquals("the photo under the finger", uris(setOf(press)), selected)
        slideTo(early)
        assertEquals("only the first rows so far", first, rows)
        assertEquals(uris(earlySelection), selected)
        theRest.countDown()
        compose.waitUntil(20_000L) { rows > first }
        slideTo(late)
        assertEquals("the same finger goes on selecting", uris(lateSelection), selected)
        list.performTouchInput { up(0) }
    }

    private companion object { const val PHOTOS = 3_000 }
}
