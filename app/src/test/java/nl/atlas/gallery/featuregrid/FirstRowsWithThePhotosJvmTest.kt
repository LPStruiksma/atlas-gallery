package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
 * #603: the photos of the first screens are there in the pass that brings the library. Their rows
 * used to come from another thread, a whole drawn frame later. Invented records only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class FirstRowsWithThePhotosJvmTest {
    @get:Rule val compose = createComposeRule()

    private val otherThreads = CountDownLatch(1)

    @After fun letGo() = otherThreads.countDown()

    /** Any thread but the one that draws waits for its photos until [otherThreads] is open. */
    private inner class Photos(override val size: Int) : AbstractList<MediaRecord>() {
        private val all = List(size) { i ->
            MediaRecord(i.toLong(), "content://atlas.test/603/$i", "First $i", "DCIM/ATLAS-TEST/", 1_000L + i,
                1_700_000_000_000L - (i / 9) * 86_400_000L, isVideo = false, widthPixels = 1500, heightPixels = 1000)
        }
        override fun get(index: Int): MediaRecord {
            if (Looper.myLooper() != Looper.getMainLooper())
                check(otherThreads.await(30, TimeUnit.SECONDS)) { "never let go" }
            return all[index]
        }
    }

    private val library: List<MediaRecord> = Photos(3_000)
    private var items by mutableStateOf<List<MediaRecord>>(emptyList())
    private var epoch by mutableStateOf(1L)
    private var stop by mutableStateOf(GalleryZoomStop.MEDIUM)
    private val state = LazyListState()
    private var laidOut = 0

    private fun show() = compose.setContent {
        MaterialTheme {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                AtlasRatioGallery(items = items, aspectRatioOf = { 1.5f }, onOpen = {},
                    modifier = Modifier.fillMaxSize(), state = state, onLayoutReady = { laidOut = it.mediaCount },
                    catalogueEpoch = epoch, dayStop = stop, dateMillisOf = { it.takenAtMillis },
                    allowFirstViewportPrefix = true)
            }
        }
    }

    private fun photo(index: Int) = compose.onNodeWithTag("atlas-ratio-media-$index-photo")
    private fun shown(index: Int) = compose.onAllNodesWithTag("atlas-ratio-media-$index-photo")
        .fetchSemanticsNodes().isNotEmpty()
    private fun firstWidth() = photo(0).fetchSemanticsNode().boundsInRoot.width

    @Test fun thePhotosNeedNoOtherThread() {
        show()
        photo(0).assertDoesNotExist()
        compose.runOnIdle { items = library; epoch = 2L }
        compose.waitUntil(10_000L) { shown(0) && shown(5) }
        assertTrue("only the first screens so far: $laidOut", laidOut in 6 until library.size)
        val width = firstWidth()
        otherThreads.countDown()
        compose.waitUntil(20_000L) { laidOut == library.size }
        assertEquals("they stay as they are", width, firstWidth())
    }

    @Test fun anotherZoomStopRightAwayGetsItsOwnRows() {
        items = library
        show()
        compose.waitUntil(10_000L) { shown(0) }
        val medium = firstWidth()
        compose.runOnIdle { stop = GalleryZoomStop.ORIGINAL }
        otherThreads.countDown()
        compose.waitUntil(20_000L) { laidOut == library.size && firstWidth() > medium }
        compose.runOnIdle { stop = GalleryZoomStop.MEDIUM }
        compose.waitUntil(20_000L) { firstWidth() == medium }
    }

    @Test fun aLibraryOfAFewPhotosIsCompleteAtOnce() {
        items = Photos(4)
        show()
        compose.waitUntil(10_000L) { shown(3) && laidOut == 4 }
    }
}
