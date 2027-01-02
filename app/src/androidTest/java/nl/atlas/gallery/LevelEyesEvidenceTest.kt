package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlin.math.atan2
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.DrawnHead
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #2344, end to end in the real MainActivity on the S24+ display: a Story of photos that were indexed before
 * their eyes were kept, then the background scan with the bundled face finder, then the same Story with the
 * heads upright and the eyes at one height. What is on the screen is measured with that same face finder.
 *
 * Every year of Mila is another kind of photo: [KINDS]. The heads are drawn, no real person is involved.
 */
@RunWith(AndroidJUnit4::class)
class LevelEyesLightEvidenceTest : LevelEyesEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class LevelEyesDarkEvidenceTest : LevelEyesEvidence(dark = true)

private val KINDS = linkedMapOf(
    2013 to DrawnHead(240f, 250f, 200f, 0f),
    2015 to DrawnHead(200f, 230f, 180f, 22f),
    2017 to DrawnHead(280f, 260f, 170f, -18f),
    2019 to DrawnHead(230f, 250f, 190f, 7f, DrawnHead.Look.PROFILE),
    2021 to DrawnHead(250f, 240f, 190f, 12f, DrawnHead.Look.NO_EYES),
    // At the edge of the photo.
    2023 to DrawnHead(62f, 200f, 150f, 14f),
    2025 to DrawnHead(240f, 245f, 260f, 5f)
)

abstract class LevelEyesEvidence(dark: Boolean) : PersonYearsSetup(dark, "2344-level-eyes", years = KINDS.keys.toList()) {
    private val detector by lazy {
        OnnxFaceDetector.fromAssets(InstrumentationRegistry.getInstrumentation().targetContext.assets, scoreThreshold = 0.5f)
    }

    @After fun close() = detector.close()

    @Test fun theEyesAreLevelOnceTheyAreKnown() {
        seedPeople()
        openPerson("Mila", PERSON)
        compose.waitForNode(hasTestTag("atlas-person-years"), WAIT_MS, useUnmergedTree = true)
        evidence("page-before")
        openStory()
        val before = KINDS.keys.associateWith { year ->
            show(year)
            if (year in SHOWN_BEFORE) evidence("${SHOWN_BEFORE.getValue(year)}-before")
            eyes()
        }
        assertTrue("a tilted head is shown as it was taken: $before", abs(before.getValue(2015)!!.tilt) > 12 && abs(before.getValue(2017)!!.tilt) > 10)
        back()

        // A Story of seven years shows two photos of each.
        lookAtEyes("Mila", 2 * KINDS.size)
        back()
        openPerson("Mila", PERSON)
        compose.waitForNode(hasTestTag("atlas-person-years"), WAIT_MS, useUnmergedTree = true)
        evidence("page")
        openStory()
        val after = KINDS.mapValues { (year, _) -> show(year); evidence(SHOWN.getValue(year)); eyes() }
        // A face at the edge of its photo has no room to be turned in and stays whole, as it was taken.
        val known = after.filterKeys { KINDS.getValue(it).look == DrawnHead.Look.FRONT && it != 2023 }
            .mapValues { it.value ?: error("no face in $it") }
        known.forEach { (year, eyes) -> assertEquals("$year is level: $after", 0f, eyes.tilt, 5f) }
        val heights = known.values.map { it.height }
        assertTrue("the eyes are at one height: $after", heights.max() - heights.min() < 0.04f)
    }

    /** The eyes on the screen: degrees off level, and their height in the picture's widths. */
    private data class Eyes(val tilt: Float, val height: Float)

    private fun eyes(): Eyes? {
        compose.awaitScreenStill(LOG)
        val box = compose.onNodeWithTag("atlas-story-tap-stage", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val side = box.width.toInt()
        // The square around the middle of the frame, in which the face is.
        val shot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val top = (box.top + box.height * 0.42f - side / 2f).toInt().coerceIn(0, shot.height - side)
        val cut = Bitmap.createBitmap(shot, box.left.toInt(), top, side, side).copy(Bitmap.Config.ARGB_8888, false)
        shot.recycle()
        val near = Bitmap.createBitmap(YuNetModel.INPUT_SIZE, YuNetModel.INPUT_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val look = detector.eyesOf(UnknownFaceBox(0.25f, 0.25f, 0.75f, 0.75f), cut, near) { true }
            val at = (look as? FaceEyesLook.Found)?.eyes ?: return null
            return Eyes(Math.toDegrees(atan2(at.leftY - at.rightY, at.leftX - at.rightX).toDouble()).toFloat(), (at.rightY + at.leftY) / 2)
        } finally {
            near.recycle()
            cut.recycle()
        }
    }

    private fun openStory() {
        compose.tap(hasTestTag("atlas-person-years"))
        compose.waitForNode(hasTestTag("atlas-story-years-strip"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-story-pause"))
    }

    private fun show(year: Int) {
        compose.awaitInList("atlas-story-years-strip", hasTestTag("atlas-story-year-$year"), WAIT_MS)
        compose.tap(hasTestTag("atlas-story-year-$year"))
        compose.awaitThat("a photo of $year", WAIT_MS) {
            compose.exists(hasContentDescription("Mila, $year, photo", substring = true), useUnmergedTree = true)
        }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitScreenStill(LOG)
    }

    // ---- Photos ---------------------------------------------------------------

    /** Photo [i]: four of each year, a few pixels apart; after those the other person's. */
    private fun drawn(i: Int): DrawnHead {
        val head = KINDS.values.elementAtOrNull(i / 4) ?: DrawnHead(240f, 260f, 200f, 0f)
        return head.copy(x = head.x + i % 4 * 4, y = head.y + i % 4 * 6, hue = i * 37f % 360f)
    }

    override fun head(i: Int): Bitmap = drawn(i).photo(480, 640)
    override fun box(i: Int): IndexedFaceBox = drawn(i).box(480, 640).let { IndexedFaceBox(it.left, it.top, it.right, it.bottom) }
    override fun read(i: Int): Bitmap = head(i)
    override fun locator() = FaceEmbeddingPipeline(YuNetModel.DETECTOR_VERSION, SFaceModel.EMBEDDER_VERSION,
        eyesOnly = { frame, box, canContinue ->
            val near = Bitmap.createBitmap(YuNetModel.INPUT_SIZE, YuNetModel.INPUT_SIZE, Bitmap.Config.ARGB_8888)
            try { detector.eyesOf(box, (frame as AndroidBitmapFaceFrame).bitmap, near, canContinue) } finally { near.recycle() }
        }) { error("the test answers the scan itself") }

    private companion object {
        val SHOWN = mapOf(2013 to "upright", 2015 to "right", 2017 to "left", 2019 to "profile", 2021 to "no-eyes", 2023 to "edge", 2025 to "close")
        val SHOWN_BEFORE = mapOf(2015 to "right", 2017 to "left", 2023 to "edge")
    }
}
