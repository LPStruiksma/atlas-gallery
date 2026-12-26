package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuremedia.video.VideoScrubMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DESIGN-8 (#142): the landscape video transport beside the action slab, on a
 * bright picture, at the widths the viewer gives it at 832 and 640 dp. The seek
 * bar keeps a useful length at 200 % text, and a press, a drag and TalkBack all
 * go through the same scrub bridge as the portrait frame strip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_LANDSCAPE)
class ViewerVideoTransportJvmTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val duration = 5_025_000L // 1:23:45, the boards' long video
    private val calls = mutableListOf<String>()
    private var at = 0L
    private val video = MediaRecord(1L, "content://synthetic/video/1", "V.mp4", "DCIM/", 1L, 1L, isVideo = true)
    private val bridge = ViewerVideoScrubBridge(onNextFrame = { it() })
    private var fontScale by mutableStateOf(1f)
    private var transport by mutableStateOf(496.dp)
    /** Null: the transport alone. Else the height the strip and the transport may take together. */
    private var room by mutableStateOf<Dp?>(null)
    private val dp get() = rule.activity.resources.displayMetrics.density

    private fun show(position: Long = duration * 2 / 5) {
        at = position
        bridge.attach("content://synthetic/video/1", object : ViewerVideoScrubBridge.Controller {
            override fun currentPositionMs() = at
            override fun beginScrub() { calls += "begin" }
            override fun scrubTo(positionMs: Long) { at = positionMs; calls += "scrub" }
            override fun endScrub(positionMs: Long) { at = positionMs; calls += "end" }
            override fun togglePlay() { calls += "toggle" }
        })
        bridge.durationMs = duration
        val frame = BitmapFactory.decodeFile("../docs/design/trash-1-preflight/photos/s-fjord.jpg")
        VideoScrubMath.frameCount(duration).let { count -> bridge.frameCache[video.uri] = List(count) { i ->
            Bitmap.createBitmap(frame, i * (frame.width - 500) / count, 0, 500, 600).asImageBitmap() } }
        bridge.positionMs = position
        val bright = BitmapFactory.decodeFile("../docs/design/trash-1-preflight/photos/s-coast.jpg").asImageBitmap()
        val bar = ViewerActionBar(List(4) { ViewerMoreRow("action-$it", "Share", Icons.Outlined.Share) {} },
            hasMore = true, moreOpen = false, FocusRequester(), {}, {})
        rule.setContent {
            AtlasGalleryTheme(dark = true) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.fillMaxSize().background(Color.White)) {
                        Image(bright, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Row(Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            verticalAlignment = Alignment.Bottom) {
                            ViewerTransportColumn(transport, room ?: 0.dp, stripHeight = 64.dp, strip = {
                                Box(Modifier.height(64.dp)) {
                                    ViewerVideoFrameStrip(listOf(video), 0, bridge, remember { Animatable(1f) }, {},
                                        Modifier.fillMaxSize(), foldable = false)
                                }
                            }) { ViewerVideoTransport(bridge, enabled = true) }
                            Spacer(Modifier.width(8.dp))
                            ViewerActionSlab(bar, named = false, equalCells = false)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode().boundsInRoot

    private fun shot(name: String) {
        rule.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "viewer-142-transport-$name.png")
        rule.onNode(isRoot()).captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.length() > 0)
    }

    private fun position(value: Long) = rule.runOnIdle { at = value; bridge.positionMs = value }

    @Test fun theSeekBarKeepsAUsefulLengthAtEveryTextSize() {
        show()
        for ((name, width) in listOf("832" to 496.dp, "640" to 304.dp)) for (scale in listOf(1f, 2f)) {
            transport = width; fontScale = scale
            shot("$name-font${(scale * 100).toInt()}-middle")
            val seek = bounds("atlas-video-seek")
            println("ATLAS_142 seek track at $name dp, font $scale: ${seek.width / dp} dp")
            assertTrue("$name dp font $scale: seek ${seek.width / dp} dp", seek.width >= 200 * dp)
            assertTrue("48 dp target: ${seek.height / dp}", seek.height >= 48 * dp - 1)
            val controls = bounds("atlas-video-controls")
            for (tag in listOf("atlas-video-play-pause", "atlas-video-seek", "atlas-video-time", "atlas-video-duration")) {
                val box = bounds(tag)
                assertTrue("$tag $box inside $controls", box.left >= controls.left - 1 && box.right <= controls.right + 1 &&
                    box.top >= controls.top - 1 && box.bottom <= controls.bottom + 1)
            }
            // The image centre (the middle fifth) stays free, 200 % text included.
            assertTrue("controls $controls", controls.top > 384 * .6f * dp)
        }
        transport = 496.dp; fontScale = 2f
        position(0L); shot("832-font200-start")
        position(duration); shot("832-font200-end")
    }

    /** Three-button navigation takes 48 dp of the width: a long time at 200 % text still fits beside the bar. */
    @Test fun theFrameStripStandsAboveTheTransportWhereTheCentreStaysFree() {
        show()
        transport = 448.dp
        // 384 dp high, nothing below: 40 % less the band's 8 dp and 4 dp of air.
        for (scale in listOf(1f, 2f)) {
            room = (384 * .4f).dp - 12.dp; fontScale = scale
            shot("832-buttons-strip-font${(scale * 100).toInt()}")
            assertEquals(12f, (bounds("atlas-video-controls").top - bounds("atlas-video-frame-strip").bottom) / dp, .5f)
            assertTrue(bounds("atlas-video-frame-strip").top > 384 * .6f * dp)
            assertTrue("${bounds("atlas-video-seek").width / dp}", bounds("atlas-video-seek").width >= 180 * dp)
        }
        // The 24 dp gesture bar pushes it into the centre: the seek bar scrubs alone.
        room = (384 * .4f).dp - 36.dp; rule.waitForIdle()
        rule.onAllNodesWithTag("atlas-video-frame-strip").assertCountEquals(0)
        assertTrue(bounds("atlas-video-controls").height >= 48 * dp)
    }

    /** One position: the strip follows a finger on the seek bar, and the seek bar one on the strip. */
    @Test fun theStripAndTheSeekBarMoveTogether() {
        room = 200.dp
        show(position = 0L)
        fun runLeft() = rule.onNodeWithTag("atlas-video-frame-run", useUnmergedTree = true)
            .fetchSemanticsNode().positionInRoot.x
        val start = runLeft()
        rule.onNodeWithTag("atlas-video-seek").performTouchInput {
            down(center); moveTo(Offset(width * .75f, centerY)) }
        rule.mainClock.advanceTimeBy(400); rule.waitForIdle()
        assertTrue(bridge.scrubbing)
        val seeked = runLeft()
        assertTrue("the run moved from $start to $seeked", seeked < start - 100 * dp)
        rule.onNodeWithTag("atlas-video-seek").performTouchInput { up() }
        rule.waitForIdle()
        val before = bridge.positionMs
        rule.onNodeWithTag("atlas-video-frame-strip").performTouchInput {
            swipe(center, center + Offset(60 * dp, 0f), 600) }
        rule.waitForIdle()
        assertTrue("$before then ${bridge.positionMs}", bridge.positionMs < before)
        assertTrue(!bridge.scrubbing)
    }

    @Test fun aPressADragAndTalkBackUseTheScrubBridge() {
        show(position = 0L)
        rule.onNodeWithTag("atlas-video-play-pause").performClick()
        assertEquals(listOf("toggle"), calls.toList())
        calls.clear()

        rule.onNodeWithTag("atlas-video-seek").performTouchInput {
            down(Offset(centerX, centerY)); moveTo(Offset(width * .75f, centerY)) }
        rule.waitForIdle()
        assertEquals("begin", calls.first())
        assertTrue("$calls", "scrub" in calls && "end" !in calls)
        assertTrue(bridge.scrubbing)
        rule.onNodeWithTag("atlas-video-seek").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals("end", calls.last())
        assertEquals(1, calls.count { it == "end" })
        assertTrue("$at", at in duration * 7 / 10..duration * 8 / 10)
        assertTrue(!bridge.scrubbing)

        calls.clear()
        rule.onNodeWithTag("atlas-video-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(1e9f) }
        rule.waitForIdle()
        assertEquals(duration, at)
        assertEquals("end", calls.last())
        assertEquals("1:23:45 of 1:23:45", rule.onNodeWithTag("atlas-video-seek").fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription])
    }

    /** A gesture that is taken away must not leave the player scrubbing. */
    @Test fun aCancelledDragEndsTheScrub() {
        show(position = 0L)
        rule.onNodeWithTag("atlas-video-seek").performTouchInput {
            down(center); moveBy(Offset(60f, 0f)); cancel() }
        rule.waitForIdle()
        assertTrue(!bridge.scrubbing)
        assertEquals(1, calls.count { it == "end" })
    }
}
