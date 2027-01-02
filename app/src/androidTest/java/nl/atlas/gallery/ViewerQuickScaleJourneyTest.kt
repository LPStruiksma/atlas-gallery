package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * ZOOM-1 (#588): one-finger quick zoom through the real viewer and Compose's
 * real pointer dispatch. Double-tap, keep the second touch down, drag
 * vertically: up zooms in around the second touch, down zooms out, release
 * keeps the level. The same drag never closes the viewer, opens Details,
 * toggles the chrome or pages. Galaxy S24+ size, one synthetic grid photo
 * with the screen's aspect ratio (no edge clamp for an inner pivot).
 */
@RunWith(AndroidJUnit4::class)
class ViewerQuickScaleJourneyTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    private val hasPose = SemanticsMatcher.keyIsDefined(ViewerZoomPoseKey)
    private var closed = 0

    @Test fun holdAndDragUpZoomsInAroundTheSecondTouchAndKeepsTheLevel() {
        open(dark = false, evidence = true)
        val touch = touchPoint()
        quickScale(touch, dyPx = -DOUBLING_PX)
        val zoomed = pose()
        Log.i(TAG, "up $DOUBLING_PX px past claim at $touch: $zoomed")
        assertEquals("one doubling per 240 dp", 2f, zoomed.scale, .06f)
        assertPivot(zoomed, touch)
        assertUntouchedViewer()
        rule.waitForIdle()
        assertEquals("release must keep the level", zoomed, pose())
        saveUiEvidence("588-viewer-quick-zoom-in-light.png") { rule.waitForIdle() }

        // Down zooms out again, around the new second touch.
        quickScale(touch, dyPx = DOUBLING_PX)
        assertEquals(1f, pose().scale, .06f)
        assertUntouchedViewer()
    }

    @Test fun gradualSecondContactAtMagnificationKeepsPivotAndChrome() {
        open(dark = false)
        quickScale(touchPoint(), dyPx = -DOUBLING_PX)
        val before = pose()
        val touch = touchPoint() + Offset(-35f, 60f)
        // Do not hit the 1x clamp: check the focal point in the magnified
        // image, not just the final scale of an already clamped pose.
        quickScale(touch, dyPx = DOUBLING_PX / 2f, gradual = true)
        val after = pose()
        assertEquals(before.scale / kotlin.math.sqrt(2f), after.scale, .06f)
        val size = rule.onNode(hasPose).fetchSemanticsNode().size
        val centre = Offset(size.width / 2f, size.height / 2f)
        val source = (touch - centre - Offset(before.translationX, before.translationY)) / before.scale
        val projected = centre + source * after.scale + Offset(after.translationX, after.translationY)
        assertTrue("magnified second-touch pixel drifted to $projected from $touch",
            abs(projected.x - touch.x) <= 8f && abs(projected.y - touch.y) <= 8f)
        assertUntouchedViewer()
        rule.waitForIdle()
        assertEquals("release keeps the complete pose", after, pose())
    }

    @Test fun gradualHorizontalRejectionReturnsFullTravelToPan() {
        open(dark = false)
        val touch = touchPoint()
        quickScale(touch, dyPx = -DOUBLING_PX)
        val before = pose()
        rule.onNode(hasPose).performTouchInput {
            down(touch)
            advanceEventTime(50)
            up()
            advanceEventTime(170)
            down(touch)
            moveBy(Offset(5f, 0f))
            moveBy(Offset(5f, 0f))
            moveBy(Offset(20f, 0f))
            moveBy(Offset(40f, 0f))
            up()
        }
        rule.waitForIdle()
        val after = pose()
        assertEquals(before.scale, after.scale, .001f)
        assertEquals("rejection restores pending pan travel", before.translationX + 70f,
            after.translationX, 2f)
        assertEquals(before.translationY, after.translationY, 2f)
    }

    @Test fun gradualReleasedSecondTapStillDoubleTapsAtMagnification() {
        open(dark = false)
        val touch = touchPoint()
        quickScale(touch, dyPx = -DOUBLING_PX)
        rule.onNode(hasPose).performTouchInput {
            down(touch)
            advanceEventTime(50)
            up()
            advanceEventTime(170)
            down(touch)
            moveBy(Offset(0f, 5f))
            moveBy(Offset(0f, 5f))
            up()
        }
        rule.waitForIdle()
        assertEquals(ViewerZoomPosition(), pose())
        assertUntouchedViewer()
    }

    @Test fun darkThemeQuickZoomDrawsNothingNew() {
        open(dark = true, evidence = true)
        quickScale(touchPoint(), dyPx = -DOUBLING_PX)
        assertEquals(2f, pose().scale, .06f)
        assertUntouchedViewer()
        saveUiEvidence("588-viewer-quick-zoom-in-dark.png") { rule.waitForIdle() }
    }

    @Test fun holdAndDragDownAtFitNeverClosesPagesOrOpensDetails() {
        open(dark = false)
        // The same downward drag without a double-tap closes the viewer (VIEW:V22);
        // after a double-tap it belongs to quick zoom, already at its 1x limit.
        quickScale(touchPoint(), dyPx = 900f)
        assertEquals(ViewerZoomPosition(), pose())
        assertUntouchedViewer()
        // Upward too: never Details.
        quickScale(touchPoint(), dyPx = -60f)
        assertTrue(pose().scale > 1f)
        assertUntouchedViewer()
    }

    @Test fun plainDownSwipeStillClosesTheViewer() {
        open(dark = false)
        rule.onNode(hasPose).performTouchInput { swipeDown() }
        rule.waitUntil(5_000) { closed == 1 }
    }

    @Test fun zoomInAndZoomOutAccessibilityActions() {
        open(dark = false)
        fun act(label: String) {
            val actions = rule.onNode(hasPose).fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
            rule.runOnIdle { assertTrue(actions.first { it.label == label }.action()) }
            rule.waitForIdle()
        }
        act("Zoom in")
        assertEquals(2f, pose().scale, .001f)
        act("Zoom out")
        assertEquals(ViewerZoomPosition(), pose())
        assertUntouchedViewer()
    }

    /**
     * Tap, then within the double-tap window touch down again at [at], cross
     * slop with a vertical 30 px step (the claim), then drag [dyPx] more.
     */
    private fun quickScale(at: Offset, dyPx: Float, gradual: Boolean = false) {
        val claimStep = if (dyPx < 0f) -30f else 30f
        val steps = 25
        rule.onNode(hasPose).performTouchInput {
            down(at)
            advanceEventTime(50)
            up()
            advanceEventTime(170)
            down(at)
            if (gradual) {
                val direction = if (dyPx < 0f) -1f else 1f
                moveBy(Offset(0f, direction * 5f))
                moveBy(Offset(0f, direction * 5f))
                moveBy(Offset(0f, direction * 20f))
            } else {
                moveBy(Offset(0f, claimStep))
            }
            repeat(steps) { moveBy(Offset(0f, dyPx / steps)) }
            up()
        }
        rule.waitForIdle()
    }

    private fun assertUntouchedViewer() {
        assertEquals("quick zoom closed the viewer", 0, closed)
        assertTrue("quick zoom opened Details",
            rule.onAllNodesWithTag("atlas-viewer-details").fetchSemanticsNodes().isEmpty())
        assertTrue("quick zoom toggled the chrome",
            rule.onAllNodesWithTag("atlas-photo-counter").fetchSemanticsNodes().isNotEmpty())
        val counter = rule.onAllNodesWithTag("atlas-photo-counter").fetchSemanticsNodes().first()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")
        assertEquals("quick zoom paged", "1 of 2", counter)
    }

    private fun open(dark: Boolean, evidence: Boolean = false) {
        val photos = listOf(syntheticPhoto(1L), syntheticPhoto(2L))
        rule.setContent {
            AtlasGalleryTheme(dark = dark) {
                AtlasDarkRoute {
                    CompositionLocalProvider(LocalViewerZoomPoseProbe provides true) {
                        GalleryViewer(photos, photos[0].uri, onBack = { closed++ })
                    }
                }
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodes(SemanticsMatcher.expectValue(ViewerPhotoDecodedKey, true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        assertEquals(ViewerZoomPosition(), pose())
        if (evidence) saveUiEvidence("588-viewer-fit-${if (dark) "dark" else "light"}.png") {
            rule.waitForIdle()
        }
    }

    /** Off-centre, so a wrong pivot shows as drift; clear of the chrome. */
    private fun touchPoint(): Offset {
        val size = rule.onNode(hasPose).fetchSemanticsNode().size
        return Offset(size.width * .62f, size.height * .44f)
    }

    private fun assertPivot(p: ViewerZoomPosition, touch: Offset) {
        val size = rule.onNode(hasPose).fetchSemanticsNode().size
        val x = size.width / 2f + (touch.x - size.width / 2f) * p.scale + p.translationX
        val y = size.height / 2f + (touch.y - size.height / 2f) * p.scale + p.translationY
        assertTrue("second-touch pixel drifted to ($x, $y) at $p",
            abs(x - touch.x) <= 8f && abs(y - touch.y) <= 8f)
    }

    private fun pose(): ViewerZoomPosition =
        rule.onNode(hasPose).fetchSemanticsNode().config[ViewerZoomPoseKey]

    /** A synthetic 540x1170 grid with a centre mark, so zoom is visible in a render. */
    private fun syntheticPhoto(id: Long): MediaRecord {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "atlas-zoom1-synthetic").apply { mkdirs() }
        val file = File(dir, "zoom1-$id-1080x2340.png")
        val bitmap = Bitmap.createBitmap(540, 1_170, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (id == 1L) Color.rgb(38, 72, 140) else Color.rgb(120, 60, 40))
        val line = Paint().apply { color = Color.rgb(230, 230, 230); strokeWidth = 2f }
        for (x in 0..540 step 45) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), 1_170f, line)
        for (y in 0..1_170 step 45) canvas.drawLine(0f, y.toFloat(), 540f, y.toFloat(), line)
        val mark = Paint().apply { color = Color.rgb(240, 190, 60) }
        canvas.drawCircle(335f, 515f, 18f, mark) // near the off-centre touch point
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return MediaRecord(id, Uri.fromFile(file).toString(), "Synthetic ZOOM-1 photo $id",
            "DCIM/SYNTHETIC/", file.length(), id, false)
    }

    /** 240 dp: 675 px at the S24+ profile's 2.8125 px/dp. */
    private val DOUBLING_PX: Float get() = rule.density.density * ViewerQuickScale.DP_PER_DOUBLING

    private companion object {
        const val TAG = "ATLAS_ZOOM1"
    }
}
