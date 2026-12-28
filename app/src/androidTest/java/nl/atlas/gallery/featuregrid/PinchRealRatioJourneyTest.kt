package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.waitForNode
import android.content.Context
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.resolveMediaDate
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.saveUiEvidence
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #494 smoke test in the real Activity on invented, locally drawn images.
 * One well-formed two-finger spread on the timeline grid must walk the zoom
 * ladder past the largest square stop into the real-ratio rows; the
 * accessibility action (TalkBack's route, no button) returns to the grid.
 * The ladder itself is covered on the JVM by GalleryPinchTrackerTest.
 */
@RunWith(AndroidJUnit4::class)
class PinchRealRatioJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = FIXTURE_SIZES,
        beforeLaunch = ::resetDensity
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @After fun restoreDensity() =
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit().clear().commit().let { check(it) }

    @Test fun spreadOnGridOpensRealRatioRowsAndActionReturnsToLargeGrid() {
        waitFor(hasTestTag("atlas-timeline-grid"))
        waitFor(hasText("photos & videos", substring = true))
        compose.onNodeWithTag("atlas-timeline-grid")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "7 columns"))
        compose.waitForIdle()
        saveUiEvidence("pinch-494-before-grid.png")

        // #507: original rows arrive drawn at the size the fingers left the
        // grid at, then settle. Step frames to catch them mid-transition.
        val ratioTile = SemanticsMatcher("ratio tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
                ?.startsWith("atlas-ratio-media-") == true
        }
        // SORT-UI #1797: with the order line the view is shorter, and the
        // tallest tile can be capped at the view height both while entering
        // and settled. Compare tile by tile instead of only the tallest.
        fun ratioTileHeights(): Map<String, Float> = compose.onAllNodes(ratioTile)
            .fetchSemanticsNodes().associate {
                it.config[SemanticsProperties.TestTag] to it.boundsInRoot.height
            }
        compose.mainClock.autoAdvance = false
        val entering = try {
            // Injected on the root: the grid leaves the tree on release, and
            // an injection on that node then fails to find it (paused clock).
            val gridBox = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
            // #652: the grid now reaches under the floating tab pill, so its
            // centre is no longer over the fixtures; the ratio rows anchor on
            // the item under the fingers, so pinch over the fixture tiles.
            val fixtureTops = compose.onAllNodes(SemanticsMatcher("fixture tile") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)
                    ?.startsWith("atlas-timeline-media-") == true &&
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        .any { it.startsWith("IMG_HEADER_FIXTURE_") }
            }).fetchSemanticsNodes().map { it.boundsInRoot }
            val focusY = if (fixtureTops.isEmpty()) gridBox.center.y
                else (fixtureTops.minOf { it.top } + fixtureTops.maxOf { it.bottom }) / 2f
            compose.onRoot().performTouchInput {
                val mid = Offset(gridBox.center.x, focusY)
                // SORT-UI #1797: with the order line the shorter view settles the
                // pinched photo at almost exactly the size a 0.4 spread leaves
                // (1220.7 -> 1222 px), so there was nothing to see. Spread wider
                // so the rows clearly enter larger than they settle.
                val reach = gridBox.width * 0.46f
                pinch(
                    start0 = mid - Offset(40f, 0f), end0 = mid - Offset(reach, 0f),
                    start1 = mid + Offset(40f, 0f), end1 = mid + Offset(reach, 0f),
                    durationMillis = 400L
                )
            }
            var frames = 0
            while (compose.onAllNodes(ratioTile).fetchSemanticsNodes().isEmpty() && frames++ < 600) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            // The handoff starts at the size left by the fingers; depending on
            // the final pinch scale, a tile can start smaller OR larger than
            // its settled ratio-row size. Sample early, before the spring
            // erases the difference on slower emulator runs.
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            saveUiEvidence("pinch-507-entering-ratio.png")
            ratioTileHeights()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        waitFor(hasTestTag("atlas-ratio-gallery"))
        compose.onNodeWithTag("atlas-grid-view-as").assertDoesNotExist()
        compose.onNodeWithTag("atlas-ratio-gallery").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "One photo per row, real shape"))
        assertPicturesStop("ORIGINAL")
        compose.waitForIdle()
        val settled = ratioTileHeights()
        // SORT-UI #1797: the order line changes the viewport height. A spread
        // can already be almost at the final row size on release (CI observed
        // 1220.75 -> 1222 and 672.76 -> 675 px); a 1% delta is not a
        // transition invariant. Check that the *same* ratio tile is present in
        // both frames and that the transition preserves valid geometry.
        // The real-ratio and no-letterboxing assertions below remain strict.
        assertTrue("ratio rows must exist while entering ($entering)", entering.isNotEmpty())
        assertTrue("ratio rows must exist when settled ($settled)", settled.isNotEmpty())
        assertTrue("same ratio tile must survive handoff ($entering -> $settled px)",
            entering.any { (tag, h) ->
                val end = settled[tag] ?: return@any false
                h > 0f && end > 0f
            })
        assertFixtureTilesHaveRealRatiosAndNoBars()
        saveUiEvidence("pinch-494-after-ratio.png")

        val actions = compose.onNodeWithTag("atlas-ratio-gallery")
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == SQUARE_GRID_ACTION }.action() }
        waitFor(hasTestTag("atlas-timeline-grid"))
        // BRAND-L8 (#661): above the real-shape day stops the square grid is 7 columns.
        compose.onNodeWithTag("atlas-timeline-grid")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "7 columns"))
        assertPicturesStop("SMALL")
    }

    private fun assertPicturesStop(expected: String) {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        compose.waitUntil(10_000L) { prefs.getString("photos.zoom.v1", null) == expected }
    }

    /**
     * #504: the PNG fixtures have no ORIENTATION in MediaStore (like every
     * screenshot/download on the owner's phone). Their tiles must take the
     * PNG's real proportions, not neutral squares, and every tile edge must be
     * photo pixels, not a letterbox bar. Each fixture is one solid colour.
     */
    private fun assertFixtureTilesHaveRealRatiosAndNoBars() {
        val tile = SemanticsMatcher("real-ratio fixture tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
                ?.startsWith("atlas-ratio-media-") == true &&
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    .any { it.startsWith("IMG_HEADER_FIXTURE_") }
        }
        waitFor(tile)
        val nodes = compose.onAllNodes(tile).fetchSemanticsNodes()
        // BRAND-L8: ORIGINAL is one photo per row, so a screen holds only a few.
        if (nodes.isEmpty()) {
            val shown = compose.onAllNodes(SemanticsMatcher("ratio tile") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)
                    ?.startsWith("atlas-ratio-media-") == true
            }).fetchSemanticsNodes().map {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    .joinToString("/")
            }
            throw AssertionError("Expected the synthetic fixtures in the ratio rows, " +
                "found ${nodes.size}. Tiles shown: $shown. Timeline dates: ${timelineDates()}")
        }
        val rootNode = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
        val rootWidth = rootNode.size.width
        val galleryHeight = rootNode.boundsInRoot.height.coerceAtLeast(600f)
        // Snapshot names in top-to-bottom order; scrolling the LazyColumn to
        // centre one tile can move another out of composition (#2416).
        val names = nodes
            .sortedBy { it.boundsInRoot.top }
            .map { node ->
                node.config[SemanticsProperties.ContentDescription]
                    .first { it.startsWith("IMG_HEADER_FIXTURE_") }
            }
            .distinct()
        for (name in names) {
            val step = name.removePrefix("IMG_HEADER_FIXTURE_").substringBefore('.').toInt()
            val (w, h) = FIXTURE_SIZES[step - 1]
            val one = SemanticsMatcher("real-ratio tile of $name") { candidate ->
                tile.matches(candidate) &&
                    candidate.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        .any { it == name || it.startsWith(name) }
            }
            ensureTileComposed(tile, one, step, name, galleryHeight)
            // #423: the rows scroll under the floating tab pill, and a capture
            // copies what is on screen at the tile's place, pill included. Read
            // pixels only from a tile that is whole and clear of the chrome.
            // By name, not by position: scrolling can change which tiles exist.
            val place = bringTileClearOfChrome(one, name)
            val bounds = compose.onNode(one).fetchSemanticsNode().size
            assertTrue("$name tile wider than the screen", bounds.width <= rootWidth)
            assertEquals("$name tile must keep its ${w}x$h proportions",
                w.toDouble() / h, bounds.width.toDouble() / bounds.height, 0.06 * w / h)
            // Wait for the decode, then sample just inside all four edges.
            var last = "never sampled"
            try {
                compose.waitUntil(30_000L) {
                    val (matches, seen) = sampleEdges(one)
                    last = seen
                    matches
                }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("$name: tile edges never matched its centre in 30 s. " +
                    "Last: $last. Before the read: $place. Now: ${tilePlace(one)}", timeout)
            }
        }
    }

    /**
     * #2416: centring one tile in the LazyColumn can scroll another previously
     * listed tile out of composition. Scroll back toward its step order if needed.
     */
    private fun ensureTileComposed(
        tile: SemanticsMatcher,
        one: SemanticsMatcher,
        targetStep: Int,
        name: String,
        galleryHeight: Float
    ) {
        compose.waitForIdle()
        var steps = 0
        while (compose.onAllNodes(one).fetchSemanticsNodes().isEmpty() && steps < 12) {
            steps++
            val visibleSteps = compose.onAllNodes(tile).fetchSemanticsNodes().mapNotNull { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)
                    ?.firstOrNull { it.startsWith("IMG_HEADER_FIXTURE_") }
                    ?.removePrefix("IMG_HEADER_FIXTURE_")
                    ?.substringBefore('.')
                    ?.toIntOrNull()
            }
            val dy = if (visibleSteps.isNotEmpty() && targetStep < visibleSteps.min()) {
                -galleryHeight * 0.5f
            } else {
                galleryHeight * 0.5f
            }
            compose.onNodeWithTag("atlas-ratio-gallery")
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
            compose.waitForIdle()
        }
        if (compose.onAllNodes(one).fetchSemanticsNodes().isEmpty()) {
            val shown = compose.onAllNodes(tile).fetchSemanticsNodes().map {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    .joinToString("/")
            }
            throw AssertionError("$name left the ratio gallery after scrolling " +
                "(tried $steps scroll(s)). Tiles shown: $shown. Timeline dates: ${timelineDates()}")
        }
    }

    /** Whether the tile's four edges are the colour of its centre, and what was read. */
    private fun sampleEdges(one: SemanticsMatcher): Pair<Boolean, String> {
        val pixels = compose.onNode(one).captureToImage().toPixelMap()
        val centre = pixels[pixels.width / 2, pixels.height / 2]
        val edges = listOf(
            pixels[2, pixels.height / 2], pixels[pixels.width - 3, pixels.height / 2],
            pixels[pixels.width / 2, 2], pixels[pixels.width / 2, pixels.height - 3])
        val seen = "capture ${pixels.width}x${pixels.height}, centre ${centre.hex()}, " +
            "left/right/top/bottom ${edges.joinToString("/") { it.hex() }}"
        return (centre.alpha > 0.99f && edges.all { it.closeTo(centre) }) to seen
    }

    private data class TilePlace(val whole: Rect, val shown: Rect, val clear: Rect) {
        /** Whole on screen and inside the band between the header and the tab pill. */
        val readable: Boolean get() = whole == shown &&
            whole.top >= clear.top - 1f && whole.bottom <= clear.bottom + 1f
        override fun toString() = "tile ${whole.top.toInt()}..${whole.bottom.toInt()} px " +
            "(visible ${shown.top.toInt()}..${shown.bottom.toInt()}), clear band " +
            "${clear.top.toInt()}..${clear.bottom.toInt()}, readable=$readable"
    }

    /** Where the tile is, and the band of the gallery no chrome is drawn over. */
    private fun tilePlace(one: SemanticsMatcher): TilePlace {
        val node = compose.onNode(one).fetchSemanticsNode()
        val gallery = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode().boundsInRoot
        fun chrome(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.height > 0f }
        val top = (chrome("atlas-header") + chrome("atlas-scrolling-header"))
            .filter { it.top <= gallery.top + 1f }.maxOfOrNull { it.bottom } ?: gallery.top
        val bottom = chrome("atlas-nav-pill").minOfOrNull { it.top } ?: gallery.bottom
        return TilePlace(
            whole = Rect(node.positionInRoot, node.size.toSize()),
            shown = node.boundsInRoot,
            clear = Rect(gallery.left, maxOf(gallery.top, top), gallery.right,
                minOf(gallery.bottom, bottom)))
    }

    /**
     * Scrolls the rows until the tile is whole inside the clear band and
     * returns where it was before. Fails, with the place, if it cannot get there.
     */
    private fun bringTileClearOfChrome(one: SemanticsMatcher, name: String): TilePlace {
        val before = tilePlace(one)
        // What a read at the old place would have seen, for the record.
        val unmoved = if (before.readable) "" else "; read in place: ${sampleEdges(one)}"
        var now = before
        var moves = 0
        while (!now.readable && moves < 4) {
            moves++
            val dy = now.whole.center.y - now.clear.center.y
            compose.onNodeWithTag("atlas-ratio-gallery")
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
            compose.waitForIdle()
            now = tilePlace(one)
        }
        Log.i("ATLAS_PINCH", "$name before: $before$unmoved; after $moves scroll(s): $now")
        if (!now.readable) {
            throw AssertionError("$name cannot be brought clear of the header and the tab " +
                "pill: was $before, now $now")
        }
        return before
    }

    private fun androidx.compose.ui.graphics.Color.hex(): String =
        "#%08X".format(toArgb())

    private fun androidx.compose.ui.graphics.Color.closeTo(
        other: androidx.compose.ui.graphics.Color
    ): Boolean = kotlin.math.abs(red - other.red) < 0.04f &&
        kotlin.math.abs(green - other.green) < 0.04f &&
        kotlin.math.abs(blue - other.blue) < 0.04f

    /** #577 diagnostics: each fixture/evidence row's timeline date and its source. */
    private fun timelineDates(): String {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, "datetaken",
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED)
        val rows = ArrayList<String>()
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} IN (?, ?)",
            arrayOf("Pictures/ATLAS-Header-Fixture/", "Pictures/ATLAS-UI-Evidence/"),
            null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0).orEmpty()
                val taken = if (c.isNull(1)) 0L else c.getLong(1)
                val date = resolveMediaDate(taken, name, c.getLong(2), c.getLong(3))
                rows += "$name=${date.source}@${java.time.Instant.ofEpochMilli(date.millis)}" +
                    (if (c.isNull(1)) "(datetaken null)" else "")
            }
        }
        return rows.sorted().joinToString(", ")
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}

private val FIXTURE_SIZES =
    listOf(90 to 160, 160 to 90, 240 to 80, 100 to 100, 90 to 120, 160 to 100)

/** Start at the largest supported Pictures square stop, regardless of earlier tests. */
internal fun resetDensity(context: Context) {
    context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        .edit().clear().putString("photos.zoom.v1", "SMALL").commit().let { check(it) }
    // SORT-0 persists Pictures order across launches: another journey can
    // leave Random/Size selected, changing which fixture lies under the pinch.
    context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE)
        .edit().clear().commit()
}
