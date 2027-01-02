package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** #2353: on the app's own pages the header leaves with what is under it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class HeaderLeavesInAppJvmTest : HeaderLeavesDriver(startStop = "SMALL") {
    @Test fun light() = pages("light")
    @Test fun darkAt200Percent() = pages("dark-font200", night = true, font = 2f)
    @Test fun aScanAndAPhotoLeaveItWhereItIs() = nothingMoves("atlas-timeline-grid")

    private fun pages(look: String, night: Boolean = false, font: Float = 1f) {
        pictures(night, font)
        leaves("pictures-$look", "atlas-timeline-grid", TILE)
        openCollection("albums", hasTestTag("atlas-album-grid"))
        val unsorted = hasTestTag("atlas-albums-unsorted")
        waitFor("the albums") { exists(unsorted and hasText("not in any album", substring = true)) }
        // At 200 per cent the folders start below the first screen: your own albums and Unsorted come first.
        leaves("albums-$look", "atlas-album-grid", hasTestTag("atlas-album-card") or unsorted or
            hasTestTag("atlas-list-album-card") or hasTestTag("atlas-albums-new-album-card"))
        back()
        openAlbum(HARBOUR)
        leaves("album-$look", "atlas-timeline-grid", TILE)
    }
}

/** #1439, #2353: Pictures as it opens on a first start, in rows per day. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class HeaderLeavesDayRowsJvmTest : HeaderLeavesDriver(startStop = null) {
    @Test fun light() = rows("light")
    @Test fun darkAt200Percent() = rows("dark-font200", night = true, font = 2f)
    @Test fun aScanAndAPhotoLeaveItWhereItIs() = nothingMoves("atlas-ratio-gallery")

    private fun rows(look: String, night: Boolean = false, font: Float = 1f) {
        pictures(night, font)
        leaves("rows-$look", "atlas-ratio-gallery", TILE)
    }
}

/** At no distance is there more room between a page's header and its photos than at the top of the page. */
internal abstract class HeaderLeavesDriver(startStop: String?) :
    SortedPagesDriver(HUNDREDTWENTY, startStop = startStop) {
    protected fun pictures(night: Boolean, font: Float) {
        look(night, font)
        waitFor("Pictures") { ids().isNotEmpty() }
        frames(40)
    }

    private fun places(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
            .map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    /** From the lowest thing the header still shows to the first photo that is not behind it. */
    private fun room(photos: SemanticsMatcher): Float {
        val shown = listOf("atlas-header", "atlas-header-rule", "pictures-atlas-hint")
            .flatMap { places(hasTestTag(it)) }.maxOf { it.bottom }
        return places(photos).filter { it.bottom > shown }.minOf { it.top } - shown
    }

    /** A little down the page: the headline is half gone, and the hint of the squares is still in view. */
    protected fun nothingMoves(gridTag: String) {
        pictures(night = false, font = 1f)
        val rest = room(TILE)
        scroll(gridTag, 60f * compose.density.density)
        frames(10)
        fun photos() = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
            .associate { it.config[SemanticsProperties.TestTag] to it.positionInRoot }
        val before = photos()
        val wrong = ArrayList<String>()
        fun look(moment: String) {
            frames(40)
            if (abs(room(TILE) - rest) > 2f) wrong += "$moment: ${room(TILE)} px under the header, $rest px at the top"
            if (photos() != before) wrong += "$moment: the photos have moved"
        }
        look("scrolled")
        val scan = CompletableDeferred<Unit>()
        PicturesScanTestSeam.hook = { scan.await() }
        try {
            compose.runOnUiThread { model.refresh() }
            waitFor("a scan") { model.busy.value }
            look("while a scan runs")
        } finally { PicturesScanTestSeam.hook = null; scan.complete(Unit) }
        waitFor("the end of the scan") { !model.busy.value }
        look("after the scan")
        // One that stands whole above the bar at the bottom: another would be scrolled into view.
        compose.onNode(tile(5), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the photo") { exists(hasTestTag("atlas-viewer")) }
        frames(40)
        back()
        waitFor("the page") { exists(hasTestTag(gridTag)) && !exists(hasTestTag("atlas-viewer")) }
        look("back from a photo")
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    protected fun leaves(name: String, gridTag: String, photos: SemanticsMatcher) {
        fun scrolled() = compose.onNodeWithTag(gridTag).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue("$name opens at its top", scrolled() == 0f)
        val rest = room(photos)
        val wrong = ArrayList<String>()
        val density = compose.density.density
        var at = 0f
        for (dp in listOf(0f, 1f, 60f, 200f, 60f, 0f)) {
            scroll(gridTag, (dp - at) * density)
            at = dp
            frames(10)
            val now = room(photos)
            if (now > rest + 2f) wrong += "$dp dp: $now px between the header and the photos, $rest px at the top"
            if (dp < 60f && abs(now - rest) > 2f) wrong += "$dp dp: $now px, $rest px at the top"
            frame("$name-${dp.toInt()}")
        }
        assertTrue("$name\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** While a grid scrolls the app asks for frame after frame (GridScrollFrameCounter): both clocks go by hand. */
    private fun scroll(gridTag: String, px: Float) {
        // Asked for first: with the frames paused, a look at the page would wait for a frame that never comes.
        val by = compose.onNodeWithTag(gridTag).fetchSemanticsNode().config[SemanticsActions.ScrollBy].action!!
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        try {
            compose.runOnUiThread { by(0f, px) }
            var frames = 0
            while (frames < 90 || GridFramePath.active) {
                assertTrue("still scrolling after $frames frames", frames++ < 2_000)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                compose.mainClock.advanceTimeBy(16)
            }
        } finally {
            // A frame that is still asked for blocks the main thread's queue: let it come first.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(64))
            ShadowChoreographer.setPaused(false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        val file = File(JVM_SCREENSHOT_DIR, "header-2353-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    private companion object {
        /** Forty-five in one album and the rest in fifteen more, so that every page can be scrolled. */
        val HUNDREDTWENTY = (1..120).map { n ->
            FakePicture("shore_%03d.png".format(n),
                "Pictures/${if (n <= 45) HARBOUR else "ATLAS-Shore-%02d".format((n - 46) / 5 + 1)}/",
                NOW - n * 7 * 3_600_000L,
                color = android.graphics.Color.HSVToColor(floatArrayOf(n * 3f, 0.55f, 0.45f + n / 240f)))
        }
    }
}
