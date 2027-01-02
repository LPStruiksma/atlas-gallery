package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.waitForNode
import nl.atlas.gallery.redrawResumedWindows
import nl.atlas.gallery.openAlbumsSection
import nl.atlas.gallery.S24DisplayRule
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.displayAspectRatioOrNull
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.captureToImage
import nl.atlas.gallery.testkit.captureTimeoutViewport
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.uiEvidenceDisplayName
import nl.atlas.gallery.writeUiEvidenceFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.ceil
import java.io.ByteArrayOutputStream

/**
 * #527 acceptance on the owner's phone geometry. The emulator display is set
 * to 1080x2340 px at 450 dpi (Galaxy S24+ defaults) for the test, then reset.
 *
 * A synthetic album of solid-colour PNGs in every shape Lukas has (4:3, 3:4,
 * 16:9, 1:1, 3:2, 2:3, 9:16 and a very tall 0.35) is opened from Albums and
 * shown at original proportions in both timeline modes. Every tile must
 * keep its photo's ratio within 2%, contain only that photo's colour (no bar of
 * any colour on any edge), and every row except the last must span the width.
 */
@RunWith(AndroidJUnit4::class)
class OriginalProportionsAlbumJourneyTest {
    // #1839: the album inherits the Pictures order. RandomViewerScrubJourneyTest
    // left it on Random, so the rows came in another order than on a fresh start.
    private val fixtures = SyntheticHeaderFixtures(sizes = ALBUM_SIZES, beforeLaunch = ::resetDensity)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    @Test fun albumAtOriginalProportionsTimelineOn() {
        openFixtureAlbum()
        waitFor(hasTestTag("atlas-timeline-grid"))
        compose.waitForIdle()
        saveUiEvidence("ratio-527-album-square-grid.png")
        enterOriginalProportions()
        assertAlbumRowsHaveRealRatiosAndNoBars("ratio-527-album-original-timeline-on.png")
    }

    @Test fun albumAtOriginalProportionsTimelineOff() {
        openFixtureAlbum()
        // ONE-2 (#1210): the timeline switch lives in the View sheet.
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor(hasTestTag("atlas-timeline-toggle"))
        compose.onNodeWithTag("atlas-timeline-toggle").performClick()
        waitFor(hasTestTag("atlas-feature-grid"))
        compose.onNodeWithTag("one2-view-close").performClick()
        compose.waitForIdle()
        enterOriginalProportions()
        assertAlbumRowsHaveRealRatiosAndNoBars("ratio-527-album-original-timeline-off.png")
    }

    private fun openFixtureAlbum() {
        waitFor(hasTestTag("atlas-nav-albums"))
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and
            hasText("ATLAS-Header-Fixture", substring = true)
        waitFor(card)
        compose.onNode(card).performClick()
        waitFor(hasTestTag("atlas-header-title") and hasText("ATLAS-Header-Fixture"))
    }

    /** The TalkBack route; the pinch itself is covered by PinchRealRatioJourneyTest. */
    private fun enterOriginalProportions() {
        val withAction = SemanticsMatcher("offers $ORIGINAL_PROPORTIONS_ACTION") { node ->
            node.config.getOrNull(SemanticsActions.CustomActions)
                ?.any { it.label == ORIGINAL_PROPORTIONS_ACTION } == true
        }
        waitFor(withAction)
        val actions = compose.onNode(withAction).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == ORIGINAL_PROPORTIONS_ACTION }.action() }
        waitFor(hasTestTag("atlas-ratio-gallery"))
    }

    private fun assertAlbumRowsHaveRealRatiosAndNoBars(evidence: String) {
        val seen = mutableSetOf<Int>()
        waitFor(fixtureTile)
        compose.waitForIdle()
        checkVisibleTiles(compose, seen, requireAny = false)
        saveUiEvidence(evidence)
        // Anything below the fold: scroll each unchecked shape into view too.
        for (step in ALBUM_SIZES.indices.map { it + 1 }) {
            if (step in seen) continue
            compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(
                // "_1." not "_1": a bare prefix also matches 10, 11 and 12.
                hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true))
            compose.waitForIdle()
            alignTileTop(compose, step)
            checkVisibleTiles(compose, seen)
        }
        // #652: rows scroll under the floating tab pill. A last-row tile behind
        // it is inside the viewport, so performScrollToNode doesn't move it;
        // at the end of the list that row sits above the pill.
        if (!seen.containsAll(ALBUM_SIZES.indices.map { it + 1 })) {
            repeat(20) {
                val range = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                if (range == null || range.value() >= range.maxValue()) return@repeat
                compose.onNodeWithTag("atlas-ratio-gallery").performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
            checkVisibleTiles(compose, seen)
        }
        assertEquals("every fixture shape must have been checked",
            ALBUM_SIZES.indices.map { it + 1 }.toSet(), seen)
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}

/**
 * Rendered decoder fallback on a real on-device synthetic PNG. The fixture
 * remains a MediaStore URI, but the metadata supplied to AtlasRatioGallery
 * is deliberately zeroed before the layout sees it. This is equivalent to
 * a provider returning WIDTH/HEIGHT=0, without modifying MediaStore data or
 * changing production code solely for a test.
 */
@RunWith(AndroidJUnit4::class)
class OriginalProportionsUnknownMetadataTest {
    private val fixtures = SyntheticHeaderFixtures(sizes = ALBUM_SIZES)
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    @Test fun decodedPngReplacesUnknownSquareWithoutBars() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val projection: List<MediaRecord> = context.contentResolver.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Images.Media._ID,
                android.provider.MediaStore.Images.Media.DISPLAY_NAME),
            "${android.provider.MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("IMG_HEADER_FIXTURE_%"), null
        )!!.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(
                android.provider.MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(
                android.provider.MediaStore.Images.Media.DISPLAY_NAME)
            buildList<MediaRecord> {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol)
                    val step = name.removePrefix("IMG_HEADER_FIXTURE_")
                        .substringBefore('.').toIntOrNull()
                    if (step != null && step in 1..ALBUM_SIZES.size) {
                        val id = cursor.getLong(idCol)
                        val uri = android.content.ContentUris.withAppendedId(
                            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        add(MediaRecord(id, uri.toString(), name,
                            "Pictures/ATLAS-Header-Fixture/",
                            1L, 1_600_000_000_000L + step, false).copy(
                                widthPixels = 0, heightPixels = 0))
                    }
                }
            }.sortedBy { it.name }
        }
        assertEquals(ALBUM_SIZES.size, projection.size)
        // These are real decodable images, while the planning metadata is 0/0.
        assertTrue(projection.all { it.displayAspectRatioOrNull() == null })
        compose.setContent {
            // #645: app theme and insets, not a white stock-Material page.
            AtlasEvidenceHarness {
                AtlasRatioGallery(
                    items = projection,
                    aspectRatioOf = { it.displayAspectRatioOrNull() },
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                    state = rememberLazyListState()
                )
            }
        }
        val expected = ALBUM_SIZES[0].let { it.first.toDouble() / it.second }
        compose.waitUntil(60_000L) {
            val nodes = compose.onAllNodes(fixtureTile).fetchSemanticsNodes()
            nodes.any { node ->
                val label = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty().firstOrNull { it.startsWith("IMG_HEADER_FIXTURE_1.") }
                label != null && abs(node.size.width.toDouble() /
                    node.size.height - expected) <= expected * 0.02
            }
        }
        // Verify every synthetic image, not only the first, acquires its
        // decoded aspect ratio after beginning as an unknown square.
        val seen = mutableSetOf<Int>()
        for (step in ALBUM_SIZES.indices.map { it + 1 }) {
            // Decoded ratios re-plan the rows asynchronously, temporarily
            // remounting the LazyColumn. Wait for its semantics before scrolling.
            compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
            compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(
                hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true))
            compose.waitUntil(60_000L) {
                val target = compose.onAllNodes(fixtureTile).fetchSemanticsNodes()
                    .firstOrNull { node ->
                        node.config.getOrNull(SemanticsProperties.ContentDescription)
                            .orEmpty().any { it.startsWith("IMG_HEADER_FIXTURE_$step.") }
                    }
                val (w, h) = ALBUM_SIZES[step - 1]
                target != null && abs(target.size.width.toDouble() /
                    target.size.height - w.toDouble() / h) <=
                    (w.toDouble() / h) * 0.02
            }
            seen.add(step)
        }
        assertEquals(ALBUM_SIZES.size, seen.size)
        compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(
            hasContentDescription("IMG_HEADER_FIXTURE_1.", substring = true))
        compose.waitForIdle()
        checkVisibleTiles(compose, mutableSetOf())
        saveUiEvidence("ratio-527-album-original-missing-metadata.png")
    }
}

/**
 * A fixture tile that the list has placed. #1839: LazyColumn prepares the next
 * row in idle time; that row is in the semantics tree, measured but not placed,
 * and reports the list's top-left corner as its position. It looked like a whole
 * tile there while the screen correctly showed other rows.
 */
private val fixtureTile = SemanticsMatcher("synthetic real-ratio tile") { node ->
    node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsProperties.TestTag)
        ?.startsWith("atlas-ratio-media-") == true &&
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            .any { it.startsWith("IMG_HEADER_FIXTURE_") }
}

/**
 * For every fully visible fixture tile: ratio within 2% of the photo (unless
 * its row hit the height cap), and every sampled pixel, edge to edge, is the
 * photo's own colour. Rows other than the last fill the gallery width.
 */
private fun checkVisibleTiles(
    compose: ComposeTestRule,
    seen: MutableSet<Int>,
    requireAny: Boolean = true
) {
    val nodes = compose.onAllNodes(fixtureTile).fetchSemanticsNodes()
    val gallery = compose.onAllNodes(hasTestTag("atlas-ratio-gallery"))
        .fetchSemanticsNodes().single()
    // #652: rows scroll under the floating tab pill; a tile behind it is not
    // visible, so the visible area ends at the pill's top edge.
    val pillTop = compose.onAllNodes(hasTestTag("atlas-nav-pill")).fetchSemanticsNodes()
        .firstOrNull()?.boundsInRoot?.top
    val galleryBounds = gallery.boundsInRoot.let { b ->
        if (pillTop != null && pillTop < b.bottom) b.copy(bottom = pillTop) else b
    }.let { b -> b.copy(top = visibleTop(compose, b.top)) }
    val maxRowPx = gallery.layoutInfo.density.run { 240f * density }
    val gapPx = gallery.layoutInfo.density.run { RATIO_GAP_DP * density }
    // boundsInRoot is the clipped rectangle: a tile half scrolled off the top
    // of the list reports only its visible strip, and that strip lies "fully
    // inside" the gallery (EMULATOR_TESTS.md rule 9). Runs 46293777032 and
    // 46099621859 checked such strips (49 and 41 px of a tile at the list's top
    // edge) and timed out on them. Only a tile whose whole layout size is on
    // screen is checked here; a cut one is scrolled into view by the caller.
    val visible = nodes.filter { it.boundsInRoot.isFullyInside(galleryBounds) && it.isWholeOnScreen() }
    // BRAND-L8 (#661): a capped tall photo can leave no whole tile on the first look;
    // the caller aligns each unchecked shape and asserts every shape was seen.
    if (requireAny) assertTrue("no fully visible fixture tiles in $galleryBounds: " +
        nodes.joinToString { "${stepOf(it)} at ${it.boundsInRoot} of ${it.size}" }, visible.isNotEmpty())
    // Group by row (same top); all rows but the bottom-most must fill the width.
    // #1839: before the pixel checks, because a scroll there can detach these
    // nodes, and a detached node reports zero bounds.
    val rows = visible.groupBy { it.boundsInRoot.top.toInt() }.toSortedMap()
    val isLastRowOfAlbum = { top: Int -> top == rows.lastKey() }
    // #2028: rows by day keep to the page's margins; the older rows run from edge to edge.
    val margin = gallery.layoutInfo.density.run { DAY_INSET_DP * density }
        .takeIf { m -> visible.all { it.boundsInRoot.left >= galleryBounds.left + m - 1f } } ?: 0f
    for ((top, cells) in rows) {
        if (isLastRowOfAlbum(top)) continue
        val all = visible.filter { it.boundsInRoot.top.toInt() == top }
        // BRAND-L8 (#661): a capped ORIGINAL portrait is centred narrower on purpose.
        if (all.size == 1 && all.single().boundsInRoot.left > galleryBounds.left + margin + 1f) continue
        val used = all.sumOf { it.size.width } + gapPx * (all.size - 1)
        assertEquals("row at $top must span the width", galleryBounds.width - 2 * margin, used, 2f)
    }
    // BRAND-L8 (#661): one tall ORIGINAL photo can fill the viewport and sit
    // clipped at an edge; the per-shape loop aligns each one, and the caller
    // asserts every shape was checked.
    for ((step, size) in visible.map { stepOf(it) to it.size }) {
        val (w, h) = ALBUM_SIZES[step - 1]
        val real = w.toDouble() / h
        if (size.height < maxRowPx - 1) {
            assertEquals("IMG_HEADER_FIXTURE_$step tile ${size.width}x${size.height} " +
                "must keep its ${w}x$h ratio", real,
                size.width.toDouble() / size.height, real * 0.02)
        }
        val stableTile = fixtureTile and
            hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true)
        letTheScrollHandleGo(compose)
        var lastRedraw = android.os.SystemClock.uptimeMillis()
        var nudges = 0
        var captureError: AssertionError? = null
        try {
            // #1635: runs 48680104110, 48686849416 and 48734350755 timed out with
            // a window frame that disagreed with the laid-out rows: tile 7's
            // bounds showed fixtures 5 and 6, tile 1's showed fixture 11, and
            // 30 s of view invalidation never redrew it. Invalidation alone does
            // not re-record unchanged Compose layers, so after each 5 s slice
            // move the list 1 px and back: that changes the drawn content, forces
            // a new frame, and leaves the tile where it was. The one-colour
            // check itself is unchanged and still needs the real pixels.
            var settled = false
            while (!settled) {
                try {
                    compose.waitUntil(5_000L) {
                        // #1839: a tile that is out of the tree may come back. Keep
                        // waiting for it; the 30 s limit still fails one that does not.
                        val pixels = try {
                            compose.onNode(stableTile).captureToImage().toPixelMap()
                        } catch (error: AssertionError) {
                            // The first miss: record what is on screen instead.
                            if (captureError == null) logScreenWithoutTile(compose, step)
                            captureError = error
                            android.util.Log.w("ATLAS_RATIO_556",
                                "IMG_HEADER_FIXTURE_$step could not be captured", error)
                            return@waitUntil false
                        }
                        captureError = null
                        // #570: after "Failed to find ColorBuffer" an idle window keeps
                        // showing the pre-scroll frame; ask it to draw again and re-check.
                        // At most twice a second: a redraw on every poll floods the
                        // emulator GPU and stalled the launcher for later tests.
                        tileIsOneColour(pixels).also {
                            val now = android.os.SystemClock.uptimeMillis()
                            if (!it && now - lastRedraw >= 500L) {
                                lastRedraw = now
                                redrawResumedWindows()
                            }
                        }
                    }
                    settled = true
                } catch (slice: ComposeTimeoutException) {
                    if (nudges >= 5) throw slice
                    nudges++
                    // Keep the full record of every mixed frame, also when a
                    // later nudge recovers it: pixels, geometry and the timeout.
                    val record = try {
                        captureOneColourTimeout(compose, step, "nudge$nudges")
                    } catch (diagnosticError: Throwable) {
                        android.util.Log.e("ATLAS_RATIO_556", "diagnostic capture failed", diagnosticError)
                        "diagnostic capture failed: $diagnosticError"
                    }
                    android.util.Log.w("ATLAS_RATIO_556",
                        "IMG_HEADER_FIXTURE_$step frame still mixed before 1 px scroll nudge " +
                            "$nudges: $record", slice)
                    nudgeGalleryFrame(compose)
                    // #1839: if the nudge moved the tile out of the list, go back
                    // to it; the one-colour check stays unchanged.
                    if (compose.onAllNodes(stableTile).fetchSemanticsNodes().isEmpty()) {
                        android.util.Log.w("ATLAS_RATIO_556",
                            "IMG_HEADER_FIXTURE_$step not in the list after nudge $nudges; " +
                                "scrolling back to it")
                        logScreenWithoutTile(compose, step)
                        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(
                            hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true))
                        compose.waitForIdle()
                        alignTileTop(compose, step)
                    }
                    letTheScrollHandleGo(compose)
                }
            }
        } catch (timeout: ComposeTimeoutException) {
            // The job log shows only the exception message, so carry the
            // geometry and the first wrong pixel in it, not only in logcat.
            val detail = "scrollNudges=$nudges lastCaptureError=${captureError?.message} " + try {
                captureOneColourTimeout(compose, step)
            } catch (diagnosticError: Throwable) {
                timeout.addSuppressed(diagnosticError)
                android.util.Log.e("ATLAS_RATIO_556", "diagnostic capture failed", diagnosticError)
                "diagnostic capture failed: $diagnosticError"
            }
            captureError?.let(timeout::addSuppressed)
            throw AssertionError("IMG_HEADER_FIXTURE_$step is not one colour after 30 s: $detail", timeout)
        }
        seen += step
    }
}

/**
 * #1839: a tile has left the tree and may not return. Writes every semantics
 * node of every window to logcat, one line each so nothing is truncated.
 */
private fun logScreenWithoutTile(compose: ComposeTestRule, step: Int) {
    val tree = try {
        compose.onAllNodes(isRoot(), useUnmergedTree = true)
            .printToString(maxDepth = Int.MAX_VALUE)
    } catch (error: AssertionError) {
        android.util.Log.e("ATLAS_RATIO_556", "could not print the screen", error)
        return
    }
    tree.lineSequence().forEach {
        android.util.Log.w("ATLAS_RATIO_556", "IMG_HEADER_FIXTURE_$step gone, on screen: $it")
    }
}

/**
 * #1635: scroll the ratio gallery 1 px down and back so Compose records and
 * draws a new frame. Plain invalidation left a stale frame on screen for 30 s.
 */
private fun nudgeGalleryFrame(compose: ComposeTestRule) {
    val scrollBy = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
        .config.getOrNull(SemanticsActions.ScrollBy) ?: return redrawResumedWindows()
    compose.runOnIdle { scrollBy.action?.invoke(0f, 1f) }
    compose.waitForIdle()
    compose.runOnIdle { scrollBy.action?.invoke(0f, -1f) }
    compose.waitForIdle()
    redrawResumedWindows()
    compose.waitForIdle()
}

/**
 * After a scroll the handle for fast scrolling ("Dec") stands over the tile for 1.5 s of the TEST's clock, and
 * a wait moves that clock one frame (16 ms) per look. A look here takes a picture of the tile: on a slow
 * emulator 5 s held too few of them, the next nudge brought the handle back, and after 30 s it was still
 * there (run 51783142527, shard 1: tile 11).
 */
private fun letTheScrollHandleGo(compose: ComposeTestRule) {
    compose.mainClock.advanceTimeBy(2_000L)
    compose.waitForIdle()
    // The hide delay starts only once the grid has stopped scrolling, which can take a frame
    // after the first advance. "atlas-fast-scroll-hit-active" exists exactly while the handle
    // shows (the sphere itself stays laid out at alpha 0), so wait for it to go and assert it.
    val shown = hasTestTag("atlas-fast-scroll-hit-active")
    var extra = 0
    while (extra < 10 && compose.onAllNodes(shown, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
        compose.mainClock.advanceTimeBy(250L)
        compose.waitForIdle()
        extra++
    }
    compose.onAllNodes(shown, useUnmergedTree = true).assertCountEquals(0)
    // Let the 120 ms fade-out finish so the handle is no longer drawn over the tile.
    compose.mainClock.advanceTimeBy(500L)
    compose.waitForIdle()
}

/**
 * BRAND-L8 (#661): performScrollToNode only brings a tile partly into view; a
 * tall ORIGINAL photo may stay clipped at an edge. Scroll its top to the list top,
 * or to the title bar that lies over it. Twice: the list may not get there in one go.
 */
private fun alignTileTop(compose: ComposeTestRule, step: Int) = repeat(2) { alignTileTopOnce(compose, step) }

/**
 * #1439: the page's title bar lies over the top of the rows, as it does on the squares. The headline and
 * the order line under it never cover a photo: they stand above the first row and leave with it (#2353).
 */
private fun visibleTop(compose: ComposeTestRule, listTop: Float): Float =
    maxOf(listTop, compose.onAllNodes(hasTestTag("atlas-header"), useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.bottom ?: listTop)

private fun alignTileTopOnce(compose: ComposeTestRule, step: Int) {
    val node = compose.onAllNodes(fixtureTile and
        hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true))
        .fetchSemanticsNodes().firstOrNull() ?: return
    val gallery = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
    val listTop = gallery.boundsInRoot.top
    val b = node.boundsInRoot
    val h = node.size.height
    // boundsInRoot is clipped: a tile cut at the top has its real top above the list.
    val top = if (b.height < h - 1f && b.top <= listTop + 0.5f) b.bottom - h else b.top
    val delta = top - visibleTop(compose, listTop)
    if (abs(delta) <= 0.5f) return
    val scrollBy = gallery.config.getOrNull(SemanticsActions.ScrollBy) ?: return
    compose.runOnIdle { scrollBy.action?.invoke(0f, delta) }
    compose.waitForIdle()
    // #570: fixture 7 kept the pre-scroll frame on screen after this
    // semantics scroll whenever no redraw followed; draw the window once now.
    redrawResumedWindows()
    compose.waitForIdle()
}

/** #556: preserve the timed-out rendered pixels and their exact chrome/scroll geometry. */
private fun captureOneColourTimeout(
    compose: ComposeTestRule,
    step: Int,
    attempt: String = "timeout"
): String {
    val stableTile = fixtureTile and
        hasContentDescription("IMG_HEADER_FIXTURE_$step.", substring = true)
    val tile = compose.onNode(stableTile).fetchSemanticsNode()
    val gallery = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
    val pill = compose.onAllNodes(hasTestTag("atlas-nav-pill"), useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()
    val sticky = compose.onAllNodes(hasTestTag("atlas-scrolling-header"), useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()
    val axis = gallery.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
    val before = axis?.value()

    val tileCapture = compose.onNode(stableTile).captureTimeoutViewport()
    val galleryCapture = compose.onNodeWithTag("atlas-ratio-gallery").captureTimeoutViewport()
    saveCapture("ratio-556-$attempt-tile-$step.png", tileCapture.asAndroidBitmap())
    saveCapture("ratio-556-$attempt-gallery-$step.png", galleryCapture.asAndroidBitmap())

    // Advance one Compose frame to see whether a fling is still changing scroll offset.
    compose.mainClock.advanceTimeByFrame()
    val afterAxis = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
    val after = afterAxis?.value()
    val pixels = tileCapture.toPixelMap()
    val mismatch = firstOneColourMismatch(pixels)
    val detail = "$attempt tile=IMG_HEADER_FIXTURE_$step " +
        "tileBounds=${tile.boundsInRoot} tileSize=${tile.size} galleryBounds=${gallery.boundsInRoot} " +
        "pillBounds=${pill?.boundsInRoot ?: "absent"} pillTop=${pill?.boundsInRoot?.top ?: "absent"} " +
        "stickyDateHeaderBounds=${sticky?.boundsInRoot ?: "absent"} " +
        "scrollValue=$before scrollMax=${axis?.maxValue()} reverse=${axis?.reverseScrolling} " +
        "scrollAfterOneFrame=$after flingProgressing=${before != null && after != null && before != after} " +
        "pixelMismatch=${mismatch ?: "none found in captured tile"}"
    android.util.Log.e("ATLAS_RATIO_556", detail)
    return detail
}

private fun saveCapture(name: String, bitmap: android.graphics.Bitmap) {
    val encoded = ByteArrayOutputStream()
    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, encoded))
    writeUiEvidenceFile(uiEvidenceDisplayName(name), encoded.toByteArray())
}

/** Reports the first sample rejected by the unchanged [tileIsOneColour] tolerance. */
private fun firstOneColourMismatch(pixels: PixelMap): String? {
    val centre = pixels[pixels.width / 2, pixels.height / 2]
    fun same(c: Color) = centre.alpha >= 0.99f &&
        abs(c.red - centre.red) < 0.04f && abs(c.green - centre.green) < 0.04f &&
        abs(c.blue - centre.blue) < 0.04f
    val xs = (0 until pixels.width step 3) + (pixels.width - 1)
    val ys = (0 until pixels.height step 3) + (pixels.height - 1)
    for (x in xs) for (y in ys) {
        val sampled = pixels[x, y]
        if (!inRoundedCorner(pixels, x, y) && !same(sampled)) return "at=($x,$y) sampled=$sampled centre=$centre"
    }
    return null
}

/** The clipped bounds are as large as the laid-out tile: nothing is cut by a scroll edge. */
private fun SemanticsNode.isWholeOnScreen() =
    abs(boundsInRoot.width - size.width) <= 1f && abs(boundsInRoot.height - size.height) <= 1f

private fun Rect.isFullyInside(outer: Rect) =
    left >= outer.left - 0.5f && right <= outer.right + 0.5f &&
        top >= outer.top - 0.5f && bottom <= outer.bottom + 0.5f

private fun stepOf(node: SemanticsNode): Int =
    checkNotNull(node.config.getOrNull(SemanticsProperties.ContentDescription)) {
        "tile ${node.id} lost its description: the rows were re-planned mid-check"
    }.first { it.startsWith("IMG_HEADER_FIXTURE_") }
        .removePrefix("IMG_HEADER_FIXTURE_").substringBefore('.').toInt()

/** #2028: rows by day round a photo's corners; the page shows there, and only there. */
private fun inRoundedCorner(pixels: PixelMap, x: Int, y: Int): Boolean {
    val corner = ceil(DAY_CORNER_DP * InstrumentationRegistry.getInstrumentation().targetContext
        .resources.displayMetrics.density).toInt()
    return minOf(x, pixels.width - 1 - x) < corner && minOf(y, pixels.height - 1 - y) < corner
}

/** Every 3rd pixel, including the outermost rows and columns, matches the centre. */
private fun tileIsOneColour(pixels: PixelMap): Boolean {
    val centre = pixels[pixels.width / 2, pixels.height / 2]
    if (centre.alpha < 0.99f) return false
    fun same(c: Color) = abs(c.red - centre.red) < 0.04f &&
        abs(c.green - centre.green) < 0.04f && abs(c.blue - centre.blue) < 0.04f
    val xs = (0 until pixels.width step 3) + (pixels.width - 1)
    val ys = (0 until pixels.height step 3) + (pixels.height - 1)
    return xs.all { x -> ys.all { y -> inRoundedCorner(pixels, x, y) || same(pixels[x, y]) } }
}

/**
 * Solid-colour album in every shape on the owner's phone, newest first:
 * 4:3, 3:4, 16:9, 1:1, 3:2, 2:3, very tall 0.35, 9:16, then a second mix.
 */
private val ALBUM_SIZES = listOf(
    400 to 300, 300 to 400, 480 to 270, 300 to 300, 450 to 300, 300 to 450,
    105 to 300, 270 to 480, 400 to 300, 480 to 270, 300 to 400, 300 to 300
)
