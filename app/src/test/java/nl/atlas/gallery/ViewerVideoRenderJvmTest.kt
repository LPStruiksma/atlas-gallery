package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * VIDEO-1 (#580): every state of docs/design/video-580-target/boards at its three
 * sizes, at 100 % and 200 % text, in app/build/outputs/roborazzi/video-580-*.png,
 * with the boards' long video (1:23:45). Sheets also in the dark theme. The picture
 * is the poster: a JVM has no decoder.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
internal class ViewerVideoRenderJvmTest : ViewerVideoStage() {
    private fun inside(tag: String) = bounds(tag).let { box ->
        val screen = bounds("atlas-viewer")
        assertTrue("$tag $box in $screen", box.left >= screen.left - 1 && box.right <= screen.right + 1 &&
            box.top >= screen.top - 1 && box.bottom <= screen.bottom + 1)
        box
    }
    private fun apart(a: Rect, b: Rect, what: String) = assertFalse("$what: $a and $b", a.overlaps(b))

    private fun states(name: String) {
        fake = FakeViewerPlayer(5_025_000L)
        frames(2)
        show(at = 2_010_000L)
        after(800)
        rule.waitUntil(20_000) { !there("atlas-video-frame-strip") || there(LAST_FRAME) }
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; after(300)
            val f = "font${(scale * 100).toInt()}"
            shot("$name-playing-$f")

            hold(); after(300)
            val fast = inside("atlas-video-mark-2x")
            val screen = bounds("atlas-viewer")
            assertEquals("centred", screen.center.x, fast.center.x, 2f)
            assertTrue("40 dp high: ${fast.height / dp}", fast.height >= 40 * dp - 1)
            shot("$name-hold-2x-$f")
            touch { up() }; after(500)

            for ((side, x) in listOf("back" to .2f, "forward" to .8f)) {
                doubleTap(x); after(150)
                val mark = inside("atlas-video-mark-$side")
                for (tag in listOf("atlas-viewer-action-slab", "atlas-video-controls", "atlas-back"))
                    apart(mark, bounds(tag), "$name $f $side mark and $tag")
                assertTrue("$mark", mark.width >= 64 * dp - 1)
                shot("$name-seek-$side-$f")
                after(900)
            }

            for (dark in listOf(false, true)) {
                phoneDark = dark
                val theme = if (dark) "dark" else "light"
                more()
                inside("atlas-video-speed")
                shot("$name-more-$f-$theme")
                rule.onNodeWithTag("atlas-video-speed").performClick(); after(200)
                val last = inside("atlas-video-speed-4")
                val sheet = bounds("atlas-viewer-more-menu")
                assertTrue("all nine in view: $last", last.bottom <= sheet.bottom - 24 * dp + 1)
                for ((slow, quick) in listOf("0.25" to "0.5", "0.5" to "0.75"))
                    apart(bounds("atlas-video-speed-$slow"), bounds("atlas-video-speed-$quick"), "$slow and $quick")
                shot("$name-speed-sheet-$f-$theme")
                back(); after(300)
            }
            phoneDark = false
        }
    }

    @Test fun portrait() = states("portrait")

    @Test @Config(qualifiers = S24_LANDSCAPE) fun landscape() { states("landscape"); framesInBar("landscape") }

    @Test @Config(qualifiers = NARROW_LANDSCAPE) fun narrow() { states("narrow"); framesInBar("narrow") }

    /** The strip in the seek bar's place, with the finger still down. */
    private fun framesInBar(name: String) {
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; after(300)
            // Where the strip has a place of its own the seek bar only seeks.
            if (there("atlas-filmstrip") || there("atlas-video-frame-strip")) continue
            val f = "font${(scale * 100).toInt()}"
            // On the thumb: 33:30 of 1:23:45, as on the boards.
            touch("atlas-video-seek") { down(Offset(8 * dp + (width - 16 * dp) * .4f, centerY)) }
            after(VIDEO_SEEKER_PRESS_MS + 500)
            // The tiles are read on a worker of their own, first to last.
            rule.waitUntil(20_000) { there(LAST_FRAME) }
            shot("$name-frame-strip-$f")
            val strip = inside("atlas-video-frame-strip")
            for (tag in listOf("atlas-video-time", "atlas-video-play-pause", "atlas-viewer-action-slab"))
                apart(strip, bounds(tag), "$name $f frames and $tag")
            touch { up() }; after(300)
            back()
            assertFalse(there("atlas-video-frame-strip"))
        }
    }

    /** Without the controls the marks stand where the boards draw them, and nothing else covers the video. */
    @Test fun portraitHidden() {
        fake = FakeViewerPlayer(5_025_000L)
        frames(2)
        show(at = 2_010_000L)
        fold(); tap(.5f); after(900)
        shot("portrait-hidden-font100")
        doubleTap(.8f); after(150)
        val mark = inside("atlas-video-mark-forward")
        val screen = bounds("atlas-viewer")
        assertEquals("half way down", screen.center.y, mark.center.y, 2f)
        // The middle of the right-hand zone: 35 % of the width between the swipe edges.
        val edge = 29.87f * dp
        assertEquals((screen.right - edge) - (screen.width - 2 * edge) * .175f, mark.center.x, 3f)
        shot("portrait-hidden-seek-forward-font100")
    }

    private companion object { const val LAST_FRAME = "atlas-video-frame-image-24" }
}
