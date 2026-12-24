package nl.atlas.gallery

import androidx.compose.ui.geometry.Rect
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Details sheet geometry and motion rules (GalleryViewer's one details surface). */
class ViewerDetailsMotionTest {
    // The owner's S24+ viewport: 1080 x 2340 px, 384 x 832 dp, gesture navigation insets.
    private val density = 2.8125f
    private val width = 1080f
    private val height = 2340f
    private val portrait = metrics(width, height, top = 47.8f)
    private val panel = height - viewerSheetFrame(portrait, 2f / 3f).sheet.top
    private val fling = 1_100f * density

    private fun metrics(w: Float, h: Float, left: Float = 0f, top: Float, bottom: Float = 24.2f) =
        ViewerSheetMetrics(w, h, left = left * density, top = top * density, bottom = bottom * density,
            topRow = 64f * density, gap = 12f * density, sideMin = 300f * density, sideMax = 360f * density)

    @Test fun surfaceEdgeStaysUnderTheFinger() {
        assertEquals(0f, viewerDetailsDragProgress(0f, 0f, panel), 0f)
        assertEquals(.5f, viewerDetailsDragProgress(0f, -panel / 2f, panel), 1e-4f)
        // Grabbed mid-flight at 0.7 and pulled down by a quarter panel.
        assertEquals(.45f, viewerDetailsDragProgress(.7f, panel / 4f, panel), 1e-4f)
        assertEquals(1f, viewerDetailsDragProgress(.9f, -panel, panel), 0f)
        assertEquals(0f, viewerDetailsDragProgress(.1f, panel, panel), 0f)
    }

    @Test fun degenerateInputsNeverJump() {
        assertEquals(.3f, viewerDetailsDragProgress(.3f, Float.NaN, panel), 0f)
        assertEquals(.3f, viewerDetailsDragProgress(.3f, -100f, 0f), 0f)
        assertEquals(Rect.Zero, viewerSheetFrame(portrait.copy(height = 0f), 1f).sheet)
        assertEquals(Rect.Zero, viewerSheetFrame(portrait.copy(width = Float.NaN), 1f).sheet)
    }

    @Test fun releaseIsVelocityAware() {
        // Slow release: position decides.
        assertFalse(viewerDetailsSettleOpen(false, .3f, 0f, panel, fling))
        assertTrue(viewerDetailsSettleOpen(false, .6f, 0f, panel, fling))
        // A short quick swipe opens; the same distance released slowly does not.
        assertTrue(viewerDetailsSettleOpen(false, .2f, 2_500f, panel, fling))
        assertFalse(viewerDetailsSettleOpen(false, .2f, 300f, panel, fling))
        // Flicks win outright in either direction.
        assertTrue(viewerDetailsSettleOpen(false, .05f, fling, panel, fling))
        assertFalse(viewerDetailsSettleOpen(true, .95f, -fling, panel, fling))
        // A downward toss from open closes before reaching half way.
        assertFalse(viewerDetailsSettleOpen(true, .75f, -2_500f, panel, fling))
    }

    /** #142: 40 % of the way turns either state; the space between keeps what was there. */
    @Test fun aSlowDragOfTwoFifthsChangesTheState() {
        assertFalse(viewerDetailsSettleOpen(true, .59f, 0f, panel, fling))
        assertTrue(viewerDetailsSettleOpen(true, .61f, 0f, panel, fling))
        assertTrue(viewerDetailsSettleOpen(false, .41f, 0f, panel, fling))
        assertFalse(viewerDetailsSettleOpen(false, .39f, 0f, panel, fling))
        // The photo above the sheet dragged up by 30 % of the screen hides it.
        assertFalse(viewerDetailsSettleOpen(true, viewerDetailsDragProgress(1f, height * .3f, panel), 0f, panel, fling))
    }

    @Test fun shortTestDragSpringsBack() {
        // ViewerFingerFollowTest: 6 % of the height at ~1750 px/s must fall back.
        val p = viewerDetailsDragProgress(0f, -height * .06f, panel)
        assertFalse(viewerDetailsSettleOpen(false, p, 1_750f, panel, fling))
    }

    @Test fun sheetFollowsTheApprovedBoards() {
        // boards/portrait-gesture--sheet: a 3:2 photo 111.8 to 367.8 dp, the sheet from 379.8 dp.
        val under = viewerSheetFrame(portrait, 2f / 3f)
        assertEquals(111.8f, under.photo.top / density, .1f)
        assertEquals(367.8f, under.photo.bottom / density, .1f)
        assertEquals(379.8f, under.sheet.top / density, .1f)
        assertEquals(Rect(0f, under.sheet.top, width, height), under.sheet)
        // boards/landscape-gesture--sheet: beside the photo, 349 dp wide, under the status bar.
        val beside = viewerSheetFrame(metrics(height, width, left = 44.4f, top = 24.2f), 2f / 3f)
        assertEquals(349.4f, beside.sheet.width / density, .1f)
        assertEquals(height, beside.sheet.right, 0f)
        assertEquals(24.2f, beside.sheet.top / density, .1f)
        assertEquals(beside.sheet.left - 12f * density, beside.photo.right, .1f)
        assertTrue(beside.photo.left / density >= 44.3f)
    }

    @Test fun neitherAPanoramaNorATallPhotoTakesTheWholeScreen() {
        val panorama = viewerSheetFrame(portrait, .2f).sheet.top / height
        val tall = viewerSheetFrame(portrait, 2f).sheet.top / height
        val unknown = viewerSheetFrame(portrait, 0f).sheet.top / height
        assertEquals(VIEWER_SHEET_TOP_MIN, panorama, 1e-4f)
        assertEquals(VIEWER_SHEET_TOP_MAX, tall, 1e-4f)
        assertEquals(VIEWER_SHEET_TOP_MAX, unknown, 1e-4f)
    }

    /** The photo is never under the sheet or the top row, wherever the drag is. */
    @Test fun photoStaysWholeAboveOrBesideTheSheet() {
        val landscape = metrics(height, width, left = 44.4f, top = 24.2f)
        for (m in listOf(portrait, landscape)) for (aspect in listOf(0f, .2f, .5625f, .75f, 1f, 1.5f, 2.2f)) {
            val frame = viewerSheetFrame(m, aspect)
            val shape = if (aspect > 0f) aspect else m.height / m.width
            val fullWidth = min(m.width, m.height / shape)
            for (p in listOf(0f, .25f, .5f, .75f, 1f)) {
                val pose = viewerDetailsPhotoTransform(p, m.width, m.height, frame.photo, aspect)
                assertTrue(pose.scale in .1f..1f)
                val bottom = m.height / 2f + pose.y + fullWidth * shape * pose.scale / 2f
                if (!m.beside) assertTrue("aspect $aspect p $p",
                    bottom <= m.height - (m.height - frame.sheet.top) * p + 1f)
                if (p == 1f) {
                    val left = m.width / 2f + pose.x - fullWidth * pose.scale / 2f
                    val top = m.height / 2f + pose.y - fullWidth * shape * pose.scale / 2f
                    assertTrue("aspect $aspect", left >= frame.photo.left - 1f && top >= frame.photo.top - 1f &&
                        bottom <= frame.photo.bottom + 1f &&
                        left + fullWidth * pose.scale <= frame.photo.right + 1f)
                }
            }
        }
    }

    @Test fun aLandscapePhotoGlidesWithoutShrinking() {
        val frame = viewerSheetFrame(portrait, 2f / 3f)
        val pose = viewerDetailsPhotoTransform(1f, width, height, frame.photo, 2f / 3f)
        assertEquals(1f, pose.scale, 1e-3f)
        assertEquals(frame.photo.center.y, height / 2f + pose.y, .5f)
        assertEquals(ViewerPinchExitPose(), viewerDetailsPhotoTransform(0f, width, height, frame.photo, 2f / 3f))
    }

    /** Closing from above the sheet hands the grid the photo's drawn place, not the full-screen one. */
    @Test fun aGestureComposesWithTheSheetsOwnPlace() {
        val sheet = ViewerPinchExitPose(.5f, 10f, -200f)
        assertEquals(sheet, ViewerPinchExitPose().around(sheet))
        assertEquals(sheet, sheet.around(ViewerPinchExitPose()))
        // A drag moves the already placed photo; a pinch happens inside its smaller frame.
        assertEquals(ViewerPinchExitPose(.4f, 8f, -60f), ViewerPinchExitPose(.8f, 0f, 100f).around(sheet))
        assertEquals(ViewerPinchExitPose(.4f, 20f, -190f), sheet.around(ViewerPinchExitPose(.8f, 20f, 20f)))
    }

    @Test fun rowsFadeInWhileRising() {
        assertEquals(0f, viewerDetailsContentAlpha(0f), 0f)
        assertEquals(0f, viewerDetailsContentAlpha(.2f), 0f)
        assertTrue(viewerDetailsContentAlpha(.5f) in .4f..0.6f)
        assertEquals(1f, viewerDetailsContentAlpha(.75f), 0f)
        assertEquals(1f, viewerDetailsContentAlpha(1f), 0f)
    }
}
