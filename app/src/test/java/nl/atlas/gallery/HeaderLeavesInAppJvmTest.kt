package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.Duration
import kotlin.math.abs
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

/**
 * #2353: on the app's own pages the header leaves with what is under it. At no distance is there
 * more room between the two than at the top of the page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class HeaderLeavesInAppJvmTest : SortedPagesDriver(HUNDREDTWENTY) {
    @Test fun light() = pages("light")
    @Test fun darkAt200Percent() = pages("dark-font200", night = true, font = 2f)

    private fun pages(look: String, night: Boolean = false, font: Float = 1f) {
        look(night, font)
        waitFor("Pictures") { ids().isNotEmpty() }
        frames(40)
        leaves("pictures-$look", "atlas-timeline-grid", TILE)
        openCollection("albums", hasTestTag("atlas-album-grid"))
        waitFor("the albums") { exists(hasTestTag("atlas-album-card")) }
        leaves("albums-$look", "atlas-album-grid", hasTestTag("atlas-album-card"))
        back()
        openAlbum(HARBOUR)
        leaves("album-$look", "atlas-timeline-grid", TILE)
    }

    private fun places(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
            .map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    /** From the lowest thing the header still shows to the first photo that is not behind it. */
    private fun room(photos: SemanticsMatcher): Float {
        val shown = (places(hasTestTag("atlas-header")) + places(hasTestTag("atlas-header-rule"))).maxOf { it.bottom }
        return places(photos).filter { it.bottom > shown }.minOf { it.top } - shown
    }

    private fun leaves(name: String, gridTag: String, photos: SemanticsMatcher) {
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
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        try {
            compose.onNodeWithTag(gridTag).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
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
