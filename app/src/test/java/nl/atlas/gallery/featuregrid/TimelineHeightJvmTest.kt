package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.GridTileRecompositionProbe
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.LocalGridTileRecompositionProbe
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #2722: the keyboard takes height from the timeline, a little more with every frame while it comes up. Where the
 * photos stand follows from the width, so they stay as they are and where they are; every new height used to lay
 * the whole library out again, with an empty page until that was done. Invented records only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-port")
class TimelineHeightJvmTest {
    @get:Rule val compose = createComposeRule()

    private val photos = List(600) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/height/$i", "Height $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_790_000_000_000L - i * 3_600_000L, isVideo = false, providerVersion = "synthetic-height",
            generationModified = 1L, widthPixels = 1500, heightPixels = 1000)
    }

    /** While closed, planning (off the main thread) waits at its first photo, like a huge library. */
    @Volatile private var gate = CountDownLatch(0)
    private val items = object : AbstractList<MediaRecord>() {
        override val size get() = photos.size
        override fun get(index: Int): MediaRecord {
            if (Looper.myLooper() != Looper.getMainLooper())
                check(gate.await(20, TimeUnit.SECONDS)) { "the test never let planning finish" }
            return photos[index]
        }
    }
    private val state = LazyGridState()
    private var box by mutableStateOf(DpSize(360.dp, 640.dp))
    private var drawn = 0

    private fun show() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 2722L,
                    LocalGridTileRecompositionProbe provides GridTileRecompositionProbe { drawn++ }) {
                    Box(Modifier.size(box)) {
                        AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST, gridState = state, onOpen = {},
                            modifier = Modifier.fillMaxSize(), viewKey = "height-jvm", catalogueEpoch = 2722L,
                            entryDensity = GridDensity.MEDIUM)
                    }
                }
            }
        }
        await()
    }

    private fun await() {
        compose.waitUntil(20_000L) { compose.onAllNodesWithTag("atlas-timeline-grid").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }
    private fun columns() = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode()
        .config[SemanticsProperties.StateDescription]
    /** Slot, place and size of what stands on screen at any of the heights used here. */
    private fun top() = state.layoutInfo.visibleItemsInfo.filter { it.offset.y < 150 }.map { Triple(it.index, it.offset, it.size) }

    @Test fun anotherHeightLeavesEveryPhotoWhereItIs() {
        show()
        compose.runOnIdle { state.requestScrollToItem(200, 20) }
        compose.waitForIdle()
        val before = top()
        assertTrue("some photos: $before", before.size > 4)
        assertTrue("drawing is counted", drawn > 0)
        gate = CountDownLatch(1) // Nothing can be laid out again from here on.
        try {
            drawn = 0
            val lowest = 170
            for (height in listOf(600, 480, 330, 240, lowest, 300, 520, 640)) {
                box = DpSize(360.dp, height.dp)
                compose.waitForIdle()
                compose.onNodeWithTag("atlas-timeline-grid").assertExists("an empty page at $height dp")
                assertEquals("$height dp", "${GridDensity.MEDIUM.columns} columns", columns())
                assertEquals("$height dp", before, top())
                // On the way back up the rows underneath come back.
                if (height == lowest) assertEquals("photos drawn anew while the keyboard comes up", 0, drawn)
            }
        } finally { gate.countDown() }
    }

    /** In a window that is wide a photo keeps about the size it has upright: more of them side by side. */
    @Test @Config(qualifiers = "w780dp-h360dp-land")
    fun aWideWindowStillShowsMoreSideBySide() {
        box = DpSize(780.dp, 360.dp)
        show()
        val gap = 3
        assertEquals("${landscapeGridColumns(780, 360, GridDensity.MEDIUM.columns, gap)} columns", columns())
        assertTrue(columns().substringBefore(' ').toInt() > GridDensity.MEDIUM.columns)
        box = DpSize(780.dp, 250.dp)
        compose.waitForIdle()
        await()
        assertEquals("${landscapeGridColumns(780, 250, GridDensity.MEDIUM.columns, gap)} columns", columns())
    }
}
