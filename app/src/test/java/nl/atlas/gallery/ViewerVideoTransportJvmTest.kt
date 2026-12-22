package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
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
    private val bridge = ViewerVideoScrubBridge(onNextFrame = { it() })
    private var fontScale by mutableStateOf(1f)
    private var transport by mutableStateOf(496.dp)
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
                            ViewerVideoTransport(bridge, enabled = true, modifier = Modifier.width(transport))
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
