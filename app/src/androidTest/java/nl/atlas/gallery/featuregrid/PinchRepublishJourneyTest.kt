package nl.atlas.gallery.featuregrid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.pow

/**
 * #1681: a pinch that starts before a catalogue republish still completes its
 * ladder step. On startup the catalogue republishes 7 to 11 times in about
 * 2 s; each republish is a new item list and publication epoch, which replans
 * and remounts the keyed grid. Before the fix the pinch detector lived on
 * (and was keyed with) that grid, so the gesture in flight was cancelled and
 * the grid stayed at its column count.
 *
 * Each test puts two fingers down, moves them past touch slop and well into
 * the next stop, republishes the catalogue while they are still down, then
 * finishes the gesture and requires exactly one ladder step (4 -> 7 columns).
 * Synthetic, locally drawn images only.
 */
@RunWith(AndroidJUnit4::class)
class PinchRepublishJourneyTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun columns(n: Int) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$n columns")

    private fun clearDensity() {
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun awaitColumns(n: Int, label: String) {
        compose.waitUntil(30_000L) {
            compose.onAllNodes(columns(n)).fetchSemanticsNodes().isNotEmpty()
        }
        Log.i(TAG, "$label: $n columns shown")
    }

    /** One catalogue publication: a fresh list object and a new epoch, as the scanner publishes. */
    private class Publication(val items: List<MediaRecord>, val epoch: Long)

    private var publication by mutableStateOf(Publication(emptyList(), 0L))
    private var republishes by mutableLongStateOf(0L)

    private fun republish() {
        compose.runOnIdle {
            val now = publication
            publication = Publication(now.items.toList(), now.epoch + 1)
            republishes++
        }
        compose.waitForIdle()
        Log.i(TAG, "republished mid-pinch: epoch ${publication.epoch}")
    }

    /**
     * Fingers either side of the grid centre (root coordinates, sent to the
     * root so the gesture survives the grid node being replaced).
     */
    private inner class Pinch(private val centre: Offset, private val from: Float) {
        private var span = from
        init {
            compose.onRoot().performTouchInput {
                down(0, centre - Offset(from, 0f))
                down(1, centre + Offset(from, 0f))
            }
        }
        fun to(stops: Float, steps: Int = 8) {
            val target = from * 1.5f.pow(-stops)
            val start = span
            for (i in 1..steps) {
                val s = start + (target - start) * i / steps
                compose.onRoot().performTouchInput {
                    moveTo(0, centre - Offset(s, 0f))
                    moveTo(1, centre + Offset(s, 0f))
                }
            }
            span = target
            compose.waitForIdle()
        }
        fun release() {
            compose.onRoot().performTouchInput { up(0); up(1) }
            compose.waitForIdle()
        }
    }

    private fun gridCentre(tag: String): Offset =
        compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center

    @Test fun timelinePinchSurvivesRepublish() {
        clearDensity()
        publication = Publication(fixtures(900), 11L)
        compose.setContent {
            CachedThumbnailEvidence(dark = true) {
                val p = publication
                AtlasTimelineGallery(
                    items = p.items,
                    sort = TimelineSort.NEWEST,
                    gridState = rememberLazyGridState(),
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                    viewKey = "pinch-republish-timeline",
                    catalogueEpoch = p.epoch
                )
            }
        }
        awaitColumns(4, "timeline start")
        val pinch = Pinch(gridCentre("atlas-timeline-grid"), 260f)
        pinch.to(.5f)
        republish()
        awaitColumns(4, "timeline replanned under the fingers")
        pinch.to(.9f)
        pinch.release()
        awaitColumns(7, "timeline after release")
        compose.onNodeWithTag("atlas-timeline-grid").assert(columns(7))
        Log.i(TAG, "timeline: one ladder step after $republishes mid-pinch republish")
    }

    /**
     * The detector now outlives each commit, so the next pinch must start from
     * the level the commit set, not the one shown when the last finger lifted
     * (first CI run of PR #1720: 4 -> 7, then a one-stop spread landed on 3).
     */
    @Test fun timelineBackToBackPinchesStepOneLevelEach() {
        clearDensity()
        publication = Publication(fixtures(900), 11L)
        compose.setContent {
            CachedThumbnailEvidence(dark = true) {
                val p = publication
                AtlasTimelineGallery(
                    items = p.items,
                    sort = TimelineSort.NEWEST,
                    gridState = rememberLazyGridState(),
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                    viewKey = "pinch-back-to-back-timeline",
                    catalogueEpoch = p.epoch
                )
            }
        }
        awaitColumns(4, "back-to-back start")
        val centre = gridCentre("atlas-timeline-grid")
        Pinch(centre, 260f).apply { to(1f); release() }
        compose.onNodeWithTag("atlas-timeline-grid").assert(columns(7))
        Pinch(centre, 200f).apply { to(-1f); release() }
        awaitColumns(4, "back-to-back after the spread")
        compose.onNodeWithTag("atlas-timeline-grid").assert(columns(4))
    }

    @Test fun plainGridPinchSurvivesRepublish() {
        clearDensity()
        publication = Publication(fixtures(600), 21L)
        compose.setContent {
            CachedThumbnailEvidence(dark = true) {
                val p = publication
                AtlasFeatureGrid(items = p.items, state = rememberLazyGridState(), busy = false,
                    onOpen = {}, modifier = Modifier.fillMaxSize(),
                    viewKey = "pinch-republish-plain", catalogueEpoch = p.epoch)
            }
        }
        awaitColumns(4, "plain grid start")
        val pinch = Pinch(gridCentre("atlas-feature-grid"), 260f)
        pinch.to(.5f)
        republish()
        awaitColumns(4, "plain grid remounted under the fingers")
        pinch.to(.9f)
        pinch.release()
        awaitColumns(7, "plain grid after release")
        compose.onNodeWithTag("atlas-feature-grid").assert(columns(7))
        Log.i(TAG, "plain grid: one ladder step after $republishes mid-pinch republish")
    }

    private fun fixtures(count: Int): List<MediaRecord> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "atlas-pinch-republish-1681").apply { mkdirs() }
        val files = (0 until 24).map { i ->
            File(dir, "republish-$i.png").also { image ->
                if (!image.exists()) {
                    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawColor(Color.HSVToColor(floatArrayOf((i * 37f) % 360f, .55f, .8f)))
                    FileOutputStream(image).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
            }
        }
        return (0 until count).map { i ->
            val uri = Uri.fromFile(files[i % files.size]).buildUpon().fragment("$i").build().toString()
            MediaRecord(i.toLong(), uri, "Republish $i", "DCIM/ATLAS-TEST/", 1_000L + i,
                1_700_000_000_000L - (i / 9) * 86_400_000L, false,
                providerVersion = SYNTHETIC_PROVIDER_VERSION, generationModified = 1L)
        }
    }

    private companion object {
        const val TAG = "ATLAS_PINCH_1681"
    }
}
