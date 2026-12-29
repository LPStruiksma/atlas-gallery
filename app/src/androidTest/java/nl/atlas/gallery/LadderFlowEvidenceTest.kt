package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuregrid.CrossNeighboursPlanned
import nl.atlas.gallery.featuregrid.CrossNeighboursWarmed
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import kotlin.math.hypot
import kotlin.math.pow

/**
 * PINCH-FLOW-1 part 2 (#1912), rendered proof with synthetic pictures in the real app: a pinch
 * from Pictures' real-shape rows runs on into the squares, and back, as one movement. Held at a
 * quarter, half and three quarters both ways, on a photo in the right-hand column.
 */
@RunWith(AndroidJUnit4::class)
class LadderFlowEvidenceTest {
    private val shapes = listOf(150 to 100, 75 to 100, 100 to 100, 56 to 100, 133 to 100, 178 to 100, 80 to 100)
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(140) { shapes[it % shapes.size] },
        folderOf = { "ATLAS-Ladder-1912" },
        takenOf = { step, now -> now - (step / 14) * 86_400_000L - step * 1_000L },
        beforeLaunch = { context ->
            check(context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
                .edit().clear().putString("photos.zoom.v1", "MEDIUM").commit()) { "Cannot save the start stop" }
        })
    private val config = ConfigurationRule()
    private val look = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                config.night("Dark" in description.methodName)
                config.animatorScale(1f)
                base.evaluate()
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(config).around(look)
        .around(fixtures).around(compose)

    @Test fun rowsToSquaresAndBackLight() = flow("light")
    @Test fun rowsToSquaresAndBackDark() = flow("dark")

    private fun flow(theme: String) {
        awaitStop("Medium rows, real shape")
        compose.onNodeWithTag(ROWS).performScrollToIndex(12)
        awaitStop("Medium rows, real shape")
        val header = bounds(HEADER)
        val photo = tileNear(Offset(screen().right, screen().height * .55f))

        pinch(photo, "pinchladder1912-$theme-rows-to-7", 400f, -1f)
        val small = landed(photo, "7 columns", SQUARES)
        assertEquals("the header stays as it was", header, bounds(HEADER))
        saveUiEvidence("pinchladder1912-$theme-7-settled.png")

        awaitStop("7 columns")
        pinch(photo, "pinchladder1912-$theme-7-to-rows", 300f, 1f)
        val rows = landed(photo, "Medium rows, real shape", ROWS)
        assertTrue("the photo grew back: $small to $rows", rows.height > small.height)
        saveUiEvidence("pinchladder1912-$theme-rows-settled.png")

        // One movement over three stops of both kinds; its plans are made on the way.
        awaitStop("Medium rows, real shape")
        val at = tile(photo).center
        focusY = at.y
        fingers(at, 420f, down = true)
        for (step in 1..24) fingers(at, 420f * STOP.pow(-2.6f * step / 24))
        compose.awaitThat("the year's squares under the fingers") { compose.exists(LAYER, true) }
        saveUiEvidence("pinchladder1912-$theme-rows-to-28-late.png")
        lift()
        // 140 photos fill only a part of the year's screen: they rest below the header.
        landed(photo, "28 columns", SQUARES, atFingers = false)
        saveUiEvidence("pinchladder1912-$theme-28-settled.png")
    }

    /** One step ([direction] < 0: smaller photos), held three times on the way. */
    private fun pinch(photo: String, name: String, from: Float, direction: Float) {
        val at = tile(photo).center
        focusY = at.y
        fingers(at, from, down = true)
        for (step in 1..18) {
            fingers(at, from * STOP.pow(direction * step / 20f))
            if (step % 5 == 0) {
                compose.waitForIdle()
                assertTrue("both stops are drawn at ${step * 5} %", compose.exists(LAYER, true))
                saveUiEvidence("$name-${step * 5}.png")
            }
        }
        lift()
    }

    private var focusY = 0f

    /** The other screen shows the same photo at the fingers, with no empty screen on the way. */
    private fun landed(photo: String, stop: String, tag: String, atFingers: Boolean = true): Rect {
        compose.awaitThat("the stop $stop with the pinched photo", 30_000L) {
            assertTrue("photos all the way", compose.exists(TILE, true) || compose.exists(LAYER, true))
            stop(stop) && !compose.exists(LAYER, true) && tiles(tag).any { it.first == photo }
        }
        compose.waitForIdle()
        val rest = tiles(tag).first { it.first == photo }.second
        if (atFingers)
            assertTrue("the photo $rest is not at the fingers ($focusY)", focusY in rest.top - 1f..rest.bottom + 1f)
        assertTrue("the photo $rest is not on the screen", rest.left >= -1f && rest.right <= screen().right + 1f)
        return rest
    }

    private fun awaitStop(description: String) {
        val ready = SemanticsMatcher("$description, with the stops beside it planned and warm") {
            it.config.getOrNull(SemanticsProperties.StateDescription) == description &&
                it.config.getOrNull(CrossNeighboursPlanned) == true &&
                (it.config.getOrNull(CrossNeighboursWarmed) == true ||
                    !nl.atlas.gallery.featuremedia.ThumbnailPipeline.enabled)
        }
        compose.awaitThat(ready.description, 60_000L) { compose.exists(ready) }
        compose.waitForIdle()
    }

    private fun fingers(centre: Offset, spread: Float, down: Boolean = false) = root().performTouchInput {
        val a = centre - Offset(0f, spread)
        val b = centre + Offset(0f, spread)
        if (down) { down(0, a); down(1, b) } else { updatePointerTo(0, a); updatePointerTo(1, b); move() }
    }

    private fun lift() = root().performTouchInput { up(0); up(1) }

    private fun root() = compose.onAllNodes(isRoot()).onFirst()
    private fun screen(): Rect = root().fetchSemanticsNode().boundsInRoot
    private fun stop(text: String) =
        compose.exists(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** Media id and whole place of every photo of the screen [tag]. */
    private fun tiles(tag: String): List<Pair<String, Rect>> =
        compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
            val name = node.config[SemanticsProperties.TestTag]
            if (!name.startsWith(PREFIX.getValue(tag))) return@mapNotNull null
            name.removePrefix(PREFIX.getValue(tag)).substringBefore('-') to Rect(node.positionInRoot,
                androidx.compose.ui.geometry.Size(node.size.width.toFloat(), node.size.height.toFloat()))
        }
    private fun allTiles() = PREFIX.keys.flatMap(::tiles)
    private fun tile(photo: String): Rect = allTiles().first { it.first == photo }.second
    private fun tileNear(point: Offset): String =
        allTiles().minBy { (_, r) -> hypot(r.center.x - point.x, r.center.y - point.y) }.first

    private companion object {
        const val STOP = 1.5f
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        const val HEADER = "atlas-scrolling-header"
        val PREFIX = mapOf(ROWS to "atlas-ratio-media-", SQUARES to "atlas-timeline-media-")
        val LAYER = hasTestTag("atlas-pinch-cross-layer")
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().let { tag -> PREFIX.values.any(tag::startsWith) }
        }
    }
}
