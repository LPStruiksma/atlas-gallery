package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.pow

/**
 * PINCH-FLOW-1 (#1912) rendered proof with invented, locally drawn images
 * (never real photos): a pinch between Pictures' real-shape day stops is one
 * continuous two-layer crossfade (both stops drawn mid-pinch, no re-plan cut,
 * no "Arranging" page), and the pinched photo ends in the fingers' row
 * (brief rev 2 Done #2: vertical within one row, sideways to its own column).
 */
@RunWith(AndroidJUnit4::class)
class DayCrossFlowEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val ratios = floatArrayOf(1.5f, 0.75f, 1.0f, 0.56f, 1.33f, 1.78f, 0.8f, 2.4f)

    private fun fixtures(count: Int): List<MediaRecord> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "atlas-1912").apply { mkdirs() }
        val frame = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 8f }
        val files = (0 until 32).map { i ->
            val ratio = ratios[i % ratios.size]
            val w = if (ratio >= 1f) 240 else (240 * ratio).toInt()
            val h = if (ratio >= 1f) (240 / ratio).toInt() else 240
            val image = File(dir, "d-$i-${w}x$h.png")
            if (!image.exists()) {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).apply {
                    drawColor(Color.HSVToColor(floatArrayOf((i * 37f) % 360f, .5f, .75f)))
                    drawRect(4f, 4f, w - 4f, h - 4f, frame)
                }
                FileOutputStream(image).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            Triple(image, w, h)
        }
        return (0 until count).map { i ->
            val (file, w, h) = files[i % files.size]
            MediaRecord(i.toLong(), Uri.fromFile(file).buildUpon().fragment("$i").build().toString(),
                "Day $i", "DCIM/ATLAS-TEST/", 1_000L + i,
                1_700_000_000_000L - (i / 9) * 86_400_000L, isVideo = false,
                providerVersion = SYNTHETIC_PROVIDER_VERSION, generationModified = 1L,
                widthPixels = w, heightPixels = h)
        }
    }

    private var stop by mutableStateOf(GalleryZoomStop.LARGE)

    private fun show(items: List<MediaRecord>, dark: Boolean) {
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                // A real publication epoch, as the app provides: tiles are cached
                // and warmed under it (the default -1 turns warming off).
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1912L) {
                AtlasRatioGallery(
                    items = items,
                    aspectRatioOf = { it.displayAspectRatioOrNull() },
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                    state = rememberLazyListState(),
                    catalogueEpoch = 1912L,
                    onCompactGridRequested = {},
                    dayStop = stop,
                    onDayStopChange = { stop = it },
                    dateMillisOf = { it.takenAtMillis }
                )
                }
            }
        }
    }

    private val list get() = compose.onNodeWithTag("atlas-ratio-gallery")

    private fun awaitStopPlanned(expected: GalleryZoomStop) {
        compose.advanceVirtualTime(1_000L)
        compose.waitUntil(30_000L) {
            val node = compose.onAllNodes(SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, dayStopDescription(expected)))
                .fetchSemanticsNodes().firstOrNull() ?: return@waitUntil false
            // Planned, and the tiles a pinch would show are warm (Codex on #1914).
            val warm = node.config.getOrNull(CrossNeighboursWarmed) == true ||
                !nl.atlas.gallery.featuremedia.ThumbnailPipeline.enabled
            if (node.config.getOrNull(CrossNeighboursPlanned) == true && warm) true
            else { compose.advanceVirtualTime(200L); false }
        }
        compose.waitForIdle()
    }

    private fun crossLayerShown() = compose.onAllNodes(SemanticsMatcher.expectValue(
        SemanticsProperties.TestTag, "atlas-pinch-cross-layer"), useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()

    private fun arrangingShown() = compose.onAllNodes(SemanticsMatcher("arranging text") {
        it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text.startsWith("Arranging") } == true
    }).fetchSemanticsNodes().isNotEmpty()

    /** The day tile nearest [point] (root coordinates): its tag and bounds. */
    private fun tileNear(point: Offset): Pair<String, Rect> = compose.onAllNodes(SemanticsMatcher("tile") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-ratio-media-") == true
    }).fetchSemanticsNodes().map {
        it.config[SemanticsProperties.TestTag] to it.boundsInRoot
    }.minBy { (_, b) -> (b.center - point).getDistanceSquared() }

    private fun boundsOf(tag: String): Rect? = compose.onAllNodes(SemanticsMatcher.expectValue(
        SemanticsProperties.TestTag, tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    /**
     * Two fingers one above the other around [local], [from] px from it each.
     * The detector starts only past the touch slop (~46 px of span on the S24
     * profile), so spans are wide enough to pass it early (CI run 48854422365:
     * a 260 px pinch to half a stop never started).
     */
    private inner class Pinch(private val local: Offset, private val from: Float) {
        private var span = from
        init { list.performTouchInput { down(0, local - Offset(0f, from)); down(1, local + Offset(0f, from)) } }
        fun to(stops: Float, steps: Int = 8) {
            val target = from * 1.5f.pow(-stops)
            val start = span
            for (i in 1..steps) {
                val s = start + (target - start) * i / steps
                list.performTouchInput { moveTo(0, local - Offset(0f, s)); moveTo(1, local + Offset(0f, s)) }
            }
            span = target
            compose.waitForIdle()
        }
        fun release() { list.performTouchInput { up(0); up(1) }; compose.waitForIdle() }
    }

    @Test fun dayStopsFlowDark() = dayStopsFlow(dark = true)

    @Test fun dayStopsFlowLight() = dayStopsFlow(dark = false)

    private fun dayStopsFlow(dark: Boolean) = withAnimatorScale("1") {
        val theme = if (dark) "dark" else "light"
        stop = GalleryZoomStop.LARGE
        show(fixtures(900), dark)
        awaitStopPlanned(GalleryZoomStop.LARGE)
        list.performTouchInput { swipeUp() }
        compose.waitForIdle()
        val g = list.fetchSemanticsNode().boundsInRoot

        // ~3 → ~4 (pinch in), held at a quarter, half and three quarters.
        val (tag, start) = tileNear(Offset(g.left + g.width * .7f, g.top + g.height * .5f))
        val focus = start.center
        val inward = Pinch(focus - g.topLeft, 400f)
        inward.to(.25f); saveUiEvidence("pinchflow1912-$theme-3to4-25.png")
        inward.to(.5f); saveUiEvidence("pinchflow1912-$theme-3to4-50.png")
        assertTrue("both day stops are drawn mid-pinch", crossLayerShown())
        assertTrue("no Arranging page mid-pinch", !arrangingShown())
        inward.to(.75f); saveUiEvidence("pinchflow1912-$theme-3to4-75.png")
        inward.release()
        compose.waitUntil(10_000L) { stop == GalleryZoomStop.MEDIUM && !crossLayerShown() }
        compose.waitForIdle()
        saveUiEvidence("pinchflow1912-$theme-3to4-settled.png")
        val settled = checkNotNull(boundsOf(tag)) { "pinched photo $tag not shown after settle" }
        // Brief rev 2 Done #2: same photo, in the fingers' row.
        assertTrue("photo $settled not in the fingers' row at ${focus.y}",
            focus.y in settled.top - 1f..settled.bottom + 1f)
        assertTrue("no Arranging page after settle", !arrangingShown())

        // ~4 → ~3 (spread), released at 19 %: below the 0.2 rule it settles back.
        awaitStopPlanned(GalleryZoomStop.MEDIUM)
        val middle = Offset(g.width / 2f, g.height / 2f)
        val back = Pinch(middle, 650f)
        back.to(-.19f); saveUiEvidence("pinchflow1912-$theme-revert-19.png")
        assertTrue("the spread drew both day stops before its release", crossLayerShown())
        back.release()
        compose.waitUntil(10_000L) { !crossLayerShown() }
        assertEquals(GalleryZoomStop.MEDIUM, stop)
        val reverted = checkNotNull(boundsOf(tag))
        // Before the fingers pass the touch slop the list may still scroll a
        // few px (CI run 48862704868: 3 px); a revert must not move it further.
        assertEquals("revert keeps the photo put", settled.top, reverted.top, 6f)

        // ~4 → 1-up in one spread: passes ~3 on the way, both drawn each step.
        awaitStopPlanned(GalleryZoomStop.MEDIUM)
        val (farTag, farStart) = tileNear(g.topLeft + middle)
        val far = Pinch(farStart.center - g.topLeft, 300f)
        far.to(-.5f); saveUiEvidence("pinchflow1912-$theme-4to3-50.png")
        far.to(-1.5f, 12); saveUiEvidence("pinchflow1912-$theme-3to1-50.png")
        assertTrue("both day stops are drawn on the second step", crossLayerShown())
        far.to(-2f, 6)
        far.release()
        compose.waitUntil(10_000L) { stop == GalleryZoomStop.ORIGINAL && !crossLayerShown() }
        compose.waitForIdle()
        saveUiEvidence("pinchflow1912-$theme-1up-settled.png")
        val one = checkNotNull(boundsOf(farTag)) { "pinched photo $farTag not shown at 1-up" }
        assertTrue("1-up: photo $one not in the fingers' row at ${farStart.center.y}",
            farStart.center.y in one.top - 1f..one.bottom + 1f)
    }
}
