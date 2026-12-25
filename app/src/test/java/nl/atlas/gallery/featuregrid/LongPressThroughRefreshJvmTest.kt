package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #2250: a photo held with a finger while the library publishes a new list (a
 * favourite, a download, a sync) must still be selected. Every grid is built
 * again for a new list, and the half-second wait for a long press used to be
 * thrown away with the old grid. Invented records only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LongPressThroughRefreshJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun photo(i: Int) = MediaRecord(i.toLong(), "content://atlas.test/press/$i", "Press $i",
        "DCIM/ATLAS-TEST/", 1_000L - i, Instant.parse("2026-12-21T12:00:00Z").toEpochMilli() - i * 1_000L,
        isVideo = false, providerVersion = "synthetic-press", generationModified = 1L,
        widthPixels = 1000, heightPixels = 1000)

    /** While closed, planning (off the main thread) waits at a photo, like a huge library. */
    @Volatile private var gate = CountDownLatch(0)
    private inner class Photos(private val list: List<MediaRecord>) : AbstractList<MediaRecord>() {
        override val size get() = list.size
        override fun get(index: Int): MediaRecord {
            if (Looper.myLooper() != Looper.getMainLooper())
                check(gate.await(20, TimeUnit.SECONDS)) { "the test never let planning finish" }
            return list[index]
        }
    }
    private class Publication(val items: List<MediaRecord>, val epoch: Long)

    private var publication by mutableStateOf(Publication(Photos((1..12).map(::photo)), 1L))
    private var selected by mutableStateOf<Set<String>?>(null)
    private var opened: String? = null

    private fun publish(ids: IntRange) {
        publication = Publication(Photos(ids.map(::photo)), publication.epoch + 1)
        // The clock is held by hand here: hand the change to the next test frame.
        Snapshot.sendApplyNotifications()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
    }

    private fun show(grid: @Composable (Publication) -> Unit) = compose.setContent {
        MaterialTheme {
            val now = publication
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides now.epoch) {
                Box(Modifier.size(360.dp, 640.dp)) { grid(now) }
            }
        }
    }

    private fun showTimeline() = show { now ->
        AtlasTimelineGallery(items = now.items, sort = TimelineSort.NEWEST, gridState = rememberLazyGridState(),
            onOpen = { opened = it.uri }, modifier = Modifier.fillMaxSize(), viewKey = "press-jvm",
            catalogueEpoch = now.epoch, selectedMediaUris = selected, onSelectionChange = { selected = it },
            entryDensity = GridDensity.MEDIUM)
    }

    private fun showPlainGrid() = show { now ->
        AtlasFeatureGrid(items = now.items, state = rememberLazyGridState(), busy = false,
            onOpen = { opened = it.uri }, modifier = Modifier.fillMaxSize(), viewKey = "press-jvm",
            catalogueEpoch = now.epoch, entryDensity = GridDensity.MEDIUM,
            selectedMediaUris = selected, onSelectionChange = { selected = it })
    }

    private fun showOriginalRows() = show { now ->
        AtlasRatioGallery(items = now.items, aspectRatioOf = { 1f }, onOpen = { opened = it.uri },
            modifier = Modifier.fillMaxSize(), catalogueEpoch = now.epoch,
            selectedMediaUris = selected, onSelectionChange = { selected = it })
    }

    /** Pictures' start page: real shapes under day headings, below the page's own header. */
    private fun showDayRows() = show { now ->
        AtlasRatioGallery(items = now.items, aspectRatioOf = { 1f }, onOpen = { opened = it.uri },
            modifier = Modifier.fillMaxSize(), catalogueEpoch = now.epoch,
            dayStop = GalleryZoomStop.MEDIUM, dateMillisOf = { it.takenAtMillis }, allowFirstViewportPrefix = true,
            header = { Box(Modifier.fillMaxWidth().height(120.dp)) },
            selectedMediaUris = selected, onSelectionChange = { selected = it })
    }

    private fun shown(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun centre(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center

    /** Holds photo 1, then drags to photo 6 and back to photo 5. */
    private fun dragOverPhotos(tag: (id: Int) -> String) {
        compose.waitUntil(20_000L) { shown(tag(6)) }
        compose.waitForIdle()
        val (from, far, end) = listOf(1, 6, 5).map { centre(tag(it)) }
        compose.onRoot().performTouchInput { down(from) }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        assertPressedPhotoSelected()
        for (to in listOf(far, end)) {
            val steps = 6
            val start = if (to == far) from else far
            for (i in 1..steps) {
                compose.onRoot().performTouchInput { moveTo(start + (to - start) * (i / steps.toFloat())) }
                // Every step selects more, so the page is composed again under the drag.
                compose.waitForIdle()
            }
        }
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals((1..5).map { photo(it).uri }.toSet(), selected)
        assertNull("the release also opened a photo", opened)
    }

    /** Presses photo 1 for 600 ms; [meanwhile] runs a fifth of a second into the press. */
    private fun hold(tag: (id: Int) -> String, meanwhile: () -> Unit) {
        compose.waitUntil(20_000L) { shown(tag(1)) }
        compose.waitForIdle()
        val at = centre(tag(1))
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(at) }
        compose.mainClock.advanceTimeBy(200L)
        assertNull("selected before the long press", selected)
        meanwhile()
        compose.mainClock.advanceTimeBy(400L)
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNull("the release also opened a photo", opened)
    }

    /** Publishes a newer photo in front, so another photo slides under the finger. */
    private fun aNewPhotoArrives(tag: (id: Int) -> String) {
        publish(0..12)
        // Planning runs on a real worker thread; give it real time, few test frames.
        var frames = 0
        while (!shown(tag(0)) && frames++ < 8) {
            Thread.sleep(50L)
            compose.mainClock.advanceTimeByFrame()
        }
        assertTrue("the new list never came up", shown(tag(0)))
        assertNull("selected before the long press", selected)
    }

    private fun assertPressedPhotoSelected() =
        assertEquals("the held photo", setOf(photo(1).uri), selected)

    private val timelineTag = { id: Int -> "atlas-timeline-media-$id" }
    private val plainTag = { id: Int -> "atlas-grid-media-$id-photo" }
    private val rowsTag = { id: Int -> "atlas-ratio-media-$id-photo" }

    @Test fun timelineKeepsALongPressThroughANewList() {
        showTimeline()
        hold(timelineTag) { aNewPhotoArrives(timelineTag) }
        assertPressedPhotoSelected()
    }

    @Test fun timelineSelectsWhileTheNewListIsStillBeingPlanned() {
        showTimeline()
        // The first list is planned with the gate open; only the next one has to wait.
        compose.waitUntil(20_000L) { shown(timelineTag(1)) }
        gate = CountDownLatch(1)
        try {
            hold(timelineTag) {
                publish(0..12)
                assertTrue("the old grid is still there", !shown("atlas-timeline-grid"))
            }
            assertPressedPhotoSelected()
        } finally { gate.countDown() }
    }

    @Test fun plainGridKeepsALongPressThroughANewList() {
        showPlainGrid()
        hold(plainTag) { aNewPhotoArrives(plainTag) }
        assertPressedPhotoSelected()
    }

    @Test fun originalRowsKeepALongPressThroughANewList() {
        showOriginalRows()
        hold(rowsTag) { aNewPhotoArrives(rowsTag) }
        assertPressedPhotoSelected()
    }

    @Test fun dayRowsKeepALongPressThroughANewList() {
        showDayRows()
        hold(rowsTag) { aNewPhotoArrives(rowsTag) }
        assertPressedPhotoSelected()
    }

    @Test fun aHeldPhotoThatLeavesTheLibraryIsNotSelected() {
        showTimeline()
        hold(timelineTag) {
            publish(2..12)
            var frames = 0
            while (!shown(timelineTag(2)) && frames++ < 8) {
                Thread.sleep(50L)
                compose.mainClock.advanceTimeByFrame()
            }
            assertTrue("the new list never came up", shown(timelineTag(2)) && !shown(timelineTag(1)))
        }
        assertNull("a photo that is gone was selected", selected)
    }

    @Test fun aLongPressWithoutARefreshStillSelects() {
        showTimeline()
        hold(timelineTag) { }
        assertPressedPhotoSelected()
    }

    @Test fun aDragOverTheTimelineSelectsTheRange() { showTimeline(); dragOverPhotos(timelineTag) }

    @Test fun aDragOverThePlainGridSelectsTheRange() { showPlainGrid(); dragOverPhotos(plainTag) }

    @Test fun aDragOverOriginalRowsSelectsTheRange() { showOriginalRows(); dragOverPhotos(rowsTag) }

    @Test fun aDragOverTheDayRowsSelectsTheRange() { showDayRows(); dragOverPhotos(rowsTag) }
}
