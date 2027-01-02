package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollToIndex
import nl.atlas.gallery.featuregrid.dayHeadingLabel
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuregrid.PRECISION_FOCUS_TAG
import nl.atlas.gallery.featuregrid.PRECISION_PILL_TAG
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #556 Samsung selection mode in the real Activity, on sixteen invented PNGs
 * (two days of eight, newest in the grid) inserted by this test and deleted afterwards: long-press
 * one tile, long-press-drag across six, a date header's check circle, then
 * Share. The chooser launch is intercepted, so no share target ever opens.
 * Screenshots go to the emulator-only UI-evidence folder (UI_EVIDENCE_DEVICE_DIR).
 */
@RunWith(AndroidJUnit4::class)
class SelectionModeJourneyTest {
    private val fixtures = SelectionFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    // #645: evidence at the owner's S24+ size (1080x2340).
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    @Test fun longPressDragAcrossSixHeaderCheckThenShare() {
        val ids = fixtures.ids
        // SMALL groups by month. Day-header behavior has its own MEDIUM journey below.
        waitFor(hasTestTag("atlas-nav-photos"))
        waitFor(hasTestTag("atlas-timeline-media-${ids[11]}"))
        compose.waitForIdle()

        // 1. Long-press one tile: selection with exactly that tile, tab bar swapped for actions.
        compose.onNodeWithTag("atlas-timeline-media-${ids[2]}").performTouchInput { longClick() }
        waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag("atlas-timeline-media-${ids[2]}").assertIsSelected()
        compose.onNodeWithTag("atlas-selection-bottom-bar").assertExists()
        compose.onNodeWithTag("atlas-nav-photos").assertDoesNotExist()
        compose.waitForIdle()
        saveUiEvidence("selection-556-single.png")

        // Tapping it again leaves Samsung's empty selection mode open.
        compose.tap(hasTestTag("atlas-timeline-media-${ids[2]}"))
        waitFor(hasTestTag("atlas-selection-count") and hasText("Select items"))

        // 2. Long-press the third tile and drag through the eighth (next row): six tiles.
        val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        fun centre(id: Long): Offset =
            compose.onNodeWithTag("atlas-timeline-media-$id").fetchSemanticsNode()
                .boundsInRoot.center - grid.topLeft
        val from = centre(ids[2])
        val to = centre(ids[7])
        assertTrue("Drag must cross a row", to.y > from.y)
        compose.onNodeWithTag("atlas-timeline-grid").performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            val steps = 12
            for (i in 1..steps) {
                moveTo(from + (to - from) * (i / steps.toFloat()))
                advanceEventTime(16L)
            }
            up()
        }
        waitFor(hasTestTag("atlas-selection-count") and hasText("6 selected"))
        // A LazyVerticalGrid only emits semantics for the visible rows. The
        // count proves six selections, but inspect each real tile after
        // bringing it into view to prove the RIGHT six were selected.
        fun assertTileSelected(id: Long, selected: Boolean) {
            val tag = "atlas-timeline-media-$id"
            compose.onNodeWithTag("atlas-timeline-grid")
                .performScrollToNode(hasTestTag(tag))
            if (selected) compose.onNodeWithTag(tag).assertIsSelected()
            else compose.onNodeWithTag(tag).assertIsNotSelected()
        }
        (2..7).forEach { assertTileSelected(ids[it], selected = true) }
        assertTileSelected(ids[1], selected = false)
        assertTileSelected(ids[8], selected = false)
        compose.waitForIdle()
        saveUiEvidence("selection-556-drag-range.png")

        // 4. Share hands Android's chooser exactly the six selected items.
        var shared: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                shared = intent
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            // The selection bar replaced the tab bar; tap() waits for it to stand still.
            compose.tap(hasTestTag("atlas-selection-share"))
            compose.waitUntil(30_000L) { shared != null }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        val send = requireNotNull(shared).let {
            @Suppress("DEPRECATION") it.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        }
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send?.action)
        @Suppress("DEPRECATION")
        val streams = send!!.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        // The app shares the scanned URIs (external_primary volume) while the
        // fixtures were inserted via "external": compare MediaStore ids.
        assertEquals((2..7).map { ids[it] }.toSet(),
            streams.map { ContentUris.parseId(it) }.toSet())

        // Back leaves selection; the tab bar returns.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-selection-bottom-bar").assertDoesNotExist()
    }

    /** MEDIUM has real day headings; SMALL intentionally has month headings. */
    @Test fun dayRowsSelectExactDayGroups() {
        val ids = fixtures.ids
        val container = "atlas-ratio-gallery"
        fun tile(id: Long) = hasTestTag("atlas-ratio-media-$id-photo")
        waitFor(hasTestTag("atlas-timeline-media-${ids[3]}"))
        check(runGridAction("atlas-timeline-grid", LARGER_TILES_ACTION))
        waitFor(hasTestTag(container) and SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Medium rows, real shape"))
        fun heading(day: java.time.LocalDate): SemanticsMatcher {
            val label = dayHeadingLabel(day.toEpochDay(), java.time.LocalDate.now(), java.util.Locale.getDefault())
            return hasTestTag("atlas-day-heading") and hasContentDescription(label, substring = true)
        }
        val first = heading(fixtures.firstDay)
        val second = heading(fixtures.firstDay.minusDays(1))
        fun show(matcher: SemanticsMatcher) {
            compose.onNodeWithTag(container).performScrollToNode(matcher)
            waitFor(matcher)
            compose.waitForIdle()
        }
        fun assertDaySelection(expected: Set<Int>) {
            waitFor(hasTestTag("atlas-selection-count") and hasText("${expected.size} selected"))
            ids.forEachIndexed { index, id ->
                show(tile(id))
                if (index in expected) compose.onNode(tile(id)).assertIsSelected()
                else compose.onNode(tile(id)).assertIsNotSelected()
            }
        }
        fun assertHeadingAction(matcher: SemanticsMatcher, action: String) {
            show(matcher)
            compose.onNode(matcher and SemanticsMatcher("day heading action $action") { node ->
                node.config.getOrNull(SemanticsActions.OnClick)?.label?.startsWith("$action ") == true
            }).assertExists()
        }
        show(tile(ids[2]))
        compose.onNode(tile(ids[2])).performTouchInput { longClick() }
        waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        for (i in 3..7) {
            show(tile(ids[i]))
            compose.tap(tile(ids[i]))
        }
        assertDaySelection((2..7).toSet())
        assertHeadingAction(first, "Select")
        compose.tap(first)
        assertDaySelection((0..7).toSet())
        assertHeadingAction(first, "Deselect")
        assertHeadingAction(second, "Select")
        compose.tap(second)
        assertDaySelection((0..15).toSet())
        assertHeadingAction(second, "Deselect")
        saveUiEvidence("selection-556-header-group.png")
        compose.tap(second)
        assertDaySelection((0..7).toSet())
        assertHeadingAction(second, "Select")
    }

    /**
     * Lukas 2026-11-22: the grid flashed blank on long-press and the drag
     * selected only one photo. The first tile's selection swaps the tab bar
     * for the action bar; the drag is split around an idle frame so that swap
     * (and any grid rebuild it causes) happens while the finger is still down.
     */
    @Test fun dragKeepsSelectingAfterTheSelectionBarsSwapIn() {
        val ids = fixtures.ids
        waitFor(hasTestTag("atlas-nav-photos"))
        waitFor(hasTestTag("atlas-timeline-media-${ids[11]}"))
        compose.waitForIdle()
        val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        fun centre(id: Long): Offset =
            compose.onNodeWithTag("atlas-timeline-media-$id").fetchSemanticsNode()
                .boundsInRoot.center - grid.topLeft
        val from = centre(ids[2])
        val to = centre(ids[7])
        assertTrue("Drag must cross a row", to.y > from.y)
        compose.onNodeWithTag("atlas-timeline-grid").performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            moveBy(Offset(1f, 0f))
        }
        // Finger still down: selection mode is on screen, the grid is not blank.
        waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag("atlas-selection-bottom-bar").assertExists()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-timeline-media-${ids[1]}").assertExists()
        compose.onNodeWithTag("atlas-timeline-media-${ids[2]}").assertIsSelected()
        saveUiEvidence("selection-959-drag-held.png")
        compose.onNodeWithTag("pictures-atlas-months").assertDoesNotExist()
        compose.onNodeWithTag("atlas-timeline-grid").performTouchInput {
            val start = from + Offset(1f, 0f)
            val steps = 12
            for (i in 1..steps) {
                moveTo(start + (to - start) * (i / steps.toFloat()))
                advanceEventTime(16L)
            }
            up()
        }
        waitFor(hasTestTag("atlas-selection-count") and hasText("6 selected"))
        compose.waitForIdle()
        saveUiEvidence("selection-959-drag-range.png")
        compose.onNodeWithTag("pictures-atlas-months").assertDoesNotExist()
        fun assertTile(id: Long, selected: Boolean) {
            val tag = "atlas-timeline-media-$id"
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag(tag))
            if (selected) compose.onNodeWithTag(tag).assertIsSelected()
            else compose.onNodeWithTag(tag).assertIsNotSelected()
        }
        (2..7).forEach { assertTile(ids[it], selected = true) }
        assertTile(ids[1], selected = false)
        assertTile(ids[8], selected = false)
    }

    /** Lukas 2026-11-22: at the original-proportions level a long press selected nothing. */
    @Test fun originalProportionsLongPressAndDragSelect() {
        val ids = fixtures.ids
        waitFor(hasTestTag("atlas-nav-photos"))
        waitFor(hasTestTag("atlas-timeline-media-${ids[11]}"))
        // The TalkBack route into original rows; the pinch has its own journey.
        val withAction = SemanticsMatcher("offers $ORIGINAL_PROPORTIONS_ACTION") { node ->
            node.config.getOrNull(SemanticsActions.CustomActions)
                ?.any { it.label == ORIGINAL_PROPORTIONS_ACTION } == true
        }
        waitFor(withAction)
        val actions = compose.onNode(withAction).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == ORIGINAL_PROPORTIONS_ACTION }.action() }
        fun tile(id: Long) = "atlas-ratio-media-$id-photo"
        // ORIGINAL opens centred on the timeline's focal photo, so ids[0] may be off screen.
        waitFor(hasTestTag("atlas-ratio-gallery"))
        compose.waitForIdle()
        // BRAND-L8 (#661): ORIGINAL shows one photo per row. The drag below needs
        // four photos on screen, so it runs one day stop down, on LARGE rows
        // (three of these square fixtures per row between the page's margins, #2028).
        check(runGridAction("atlas-ratio-gallery", SMALLER_TILES_ACTION))
        awaitLargeDayRows(::tile, ids)

        // 1. A plain long press selects that photo; the bars swap like on the square grid.
        compose.onNodeWithTag(tile(ids[1])).performTouchInput { longClick() }
        waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag(tile(ids[1])).assertIsSelected()
        compose.onNodeWithTag("atlas-selection-bottom-bar").assertExists()
        compose.onNodeWithTag("atlas-nav-photos").assertDoesNotExist()
        compose.waitForIdle()
        saveUiEvidence("selection-959-original-single.png")
        // A tap toggles instead of opening the viewer.
        compose.tap(hasTestTag(tile(ids[1])))
        waitFor(hasTestTag("atlas-selection-count") and hasText("Select items"))

        // 2. Long-press the first photo and drag to the fourth, split around an idle frame.
        val list = compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode().boundsInRoot
        fun centre(id: Long): Offset =
            compose.onNodeWithTag(tile(id)).fetchSemanticsNode().boundsInRoot.center - list.topLeft
        val from = centre(ids[0])
        val to = centre(ids[3])
        compose.onNodeWithTag("atlas-ratio-gallery").performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            moveBy(Offset(1f, 0f))
        }
        waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-ratio-gallery").performTouchInput {
            val start = from + Offset(1f, 0f)
            val steps = 12
            for (i in 1..steps) {
                moveTo(start + (to - start) * (i / steps.toFloat()))
                advanceEventTime(16L)
            }
            up()
        }
        waitFor(hasTestTag("atlas-selection-count") and hasText("4 selected"))
        compose.waitForIdle()
        saveUiEvidence("selection-959-original-drag-range.png")
        fun assertTile(id: Long, selected: Boolean) {
            compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(hasTestTag(tile(id)))
            if (selected) compose.onNodeWithTag(tile(id)).assertIsSelected()
            else compose.onNodeWithTag(tile(id)).assertIsNotSelected()
        }
        (0..3).forEach { assertTile(ids[it], selected = true) }
        assertTile(ids[4], selected = false)

        // Back leaves selection and keeps the original rows.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-ratio-gallery").assertExists()
    }

    /**
     * Lukas 2026-11-22: long-press selected only at the original-proportions
     * level. Every Photos layout and zoom level must start selection with a
     * still long press and extend it with a drag: the timeline squares (7,
     * 12 and 28 columns), the real-shape day rows (BRAND-L8: MEDIUM and LARGE),
     * and the plain grid (timeline off) at its three levels.
     */
    @Test fun longPressAndDragSelectInEveryGridModeAndZoomLevel() {
        val ids = fixtures.ids
        waitFor(hasTestTag("atlas-nav-photos"))
        waitFor(hasTestTag("atlas-timeline-media-${ids[11]}"))
        compose.waitForIdle()
        fun timelineTile(id: Long) = "atlas-timeline-media-$id"

        // Timeline squares: SMALL (7 columns), then 12 and 28 (BRAND-L8:
        // a step up from 7 columns reaches the real-shape day rows, not squares).
        val levels = listOf("timeline-7", "timeline-12", "timeline-28")
        levels.forEachIndexed { i, level ->
            assertSelects(level, "atlas-timeline-grid", ::timelineTile)
            if (i < levels.lastIndex) {
                check(runGridAction("atlas-timeline-grid", SMALLER_TILES_ACTION)) {
                    "$level offers no $SMALLER_TILES_ACTION"
                }
            }
        }
        repeat(2) { check(runGridAction("atlas-timeline-grid", LARGER_TILES_ACTION)) }
        waitFor(hasTestTag(timelineTile(ids[3])))

        // Real-shape day rows, entered from 7 columns: MEDIUM, then LARGE.
        fun ratioTile(id: Long) = "atlas-ratio-media-$id-photo"
        check(runGridAction("atlas-timeline-grid", LARGER_TILES_ACTION))
        waitFor(hasTestTag("atlas-ratio-gallery") and SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Medium rows, real shape"))
        waitFor(hasTestTag(ratioTile(ids[3])))
        assertSelects("day-medium", "atlas-ratio-gallery", ::ratioTile)
        check(runGridAction("atlas-ratio-gallery", LARGER_TILES_ACTION))
        awaitLargeDayRows(::ratioTile, ids)
        assertSelects("day-large", "atlas-ratio-gallery", ::ratioTile)

        // Plain grid (timeline off) at Large, Medium and Small. ONE-2 (#1210): in
        // the View sheet, Small leaves the day rows for the timeline and the
        // "Show dates" switch then turns the timeline off.
        compose.tap(hasTestTag("atlas-photos-view"))
        waitFor(hasTestTag("atlas-view-small"))
        compose.tap(hasTestTag("atlas-view-small"))
        waitFor(hasTestTag("atlas-timeline-grid"))
        waitFor(hasTestTag("atlas-timeline-toggle"))
        compose.tap(hasTestTag("atlas-timeline-toggle"))
        waitFor(hasTestTag("atlas-feature-grid"))
        compose.tap(hasTestTag("one2-view-close"))
        compose.waitForIdle()
        for (columns in listOf(3, 4, 7)) {
            compose.tap(hasTestTag("atlas-grid-density-$columns"))
            compose.waitForIdle()
            assertSelects("plain-$columns", "atlas-feature-grid") { "atlas-grid-media-$it-photo" }
        }
        // Return the plain grid to its default; the fixture restores prior preferences.
        compose.tap(hasTestTag("atlas-grid-density-4"))
        compose.waitForIdle()
    }

    /** BRAND-L8: LARGE day rows are planned once three squares fill the first row (MEDIUM has more, ORIGINAL one). */
    private fun awaitLargeDayRows(tile: (Long) -> String, ids: List<Long>) {
        waitFor(hasTestTag("atlas-ratio-gallery") and SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, "Large rows, real shape"))
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToNode(hasTestTag(tile(ids[0])))
        compose.waitUntil(30_000L) {
            val tops = (0..3).map { i ->
                compose.onAllNodes(hasTestTag(tile(ids[i]))).fetchSemanticsNodes()
                    .firstOrNull()?.boundsInRoot?.top
            }
            val row = tops[0]
            row != null && tops.subList(1, 3).all { it != null && kotlin.math.abs(it - row) < 1f } &&
                tops[3].let { it != null && it > row + 1f }
        }
        compose.waitForIdle()
    }

    /** Runs a TalkBack custom action on [tag]; false when the node does not offer it. */
    private fun runGridAction(tag: String, label: String): Boolean {
        waitFor(hasTestTag(tag))
        compose.waitForIdle()
        val action = compose.onNodeWithTag(tag).fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == label }
            ?: return false
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
        return true
    }

    /**
     * In [mode]: a still long press on the second photo selects exactly it;
     * then a long press on the first photo dragged, without lifting, to the
     * fourth selects all four. Back leaves selection after each.
     */
    private fun assertSelects(mode: String, container: String, tile: (Long) -> String) {
        val ids = fixtures.ids
        // Another size keeps the photo in the middle of the screen: with large squares the first
        // rows are above it. Go back to them before looking for a photo there.
        if (mode.startsWith("plain-")) {
            waitFor(hasTestTag(container))
            compose.waitForIdle()
            compose.onNodeWithTag(container).performScrollToIndex(0)
        }
        waitFor(hasTestTag(tile(ids[3])))
        compose.waitForIdle()
        try {
            compose.onNodeWithTag(tile(ids[1])).assertIsDisplayed()
            // 1. Hold still, then lift: exactly that photo, bars swapped.
            compose.onNodeWithTag(tile(ids[1])).performTouchInput { longClick() }
            waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
            compose.onNodeWithTag(tile(ids[1])).assertIsSelected()
            compose.onNodeWithTag("atlas-selection-bottom-bar").assertExists()
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            waitFor(hasTestTag("atlas-nav-photos"))
            compose.waitForIdle()

            // 2. Hold the first photo, then drag to the fourth without lifting.
            // SORT-UI #1797: read the container where it is now. The bars
            // swapping in move it (more with the order line in the header),
            // and touch input is relative to its current position.
            fun box() = compose.onNodeWithTag(container).fetchSemanticsNode().boundsInRoot
            fun centre(id: Long): Offset =
                compose.onNodeWithTag(tile(id)).fetchSemanticsNode().boundsInRoot.center - box().topLeft
            val startBox = box()
            val from = centre(ids[0])
            compose.onNodeWithTag(container).performTouchInput {
                down(from)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
                moveBy(Offset(1f, 0f))
            }
            waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
            compose.waitForIdle()
            // Read the target after the bars swapped, as the user sees it. The
            // finger has not moved on screen, so the hold point shifts by the
            // container's move.
            val held = from + Offset(1f, 0f) - (box().topLeft - startBox.topLeft)
            val to = centre(ids[3])
            compose.onNodeWithTag(container).performTouchInput {
                val steps = 12
                for (i in 1..steps) {
                    moveTo(held + (to - held) * (i / steps.toFloat()))
                    advanceEventTime(16L)
                }
                up()
            }
            waitFor(hasTestTag("atlas-selection-count") and hasText("4 selected"))
            compose.waitForIdle()
            saveUiEvidence("selection-modes-$mode.png")
            // Count alone cannot identify a wrong four-item range.
            for (index in 0..4) {
                val tag = tile(ids[index])
                compose.onNodeWithTag(container).performScrollToNode(hasTestTag(tag))
                if (index < 4) compose.onNodeWithTag(tag).assertIsSelected()
                else compose.onNodeWithTag(tag).assertIsNotSelected()
            }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            waitFor(hasTestTag("atlas-nav-photos"))
            compose.waitForIdle()
        } catch (e: Throwable) {
            throw AssertionError("Selection failed in $mode", e)
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}

/**
 * #1441 "Select precisely" in the real Activity, on the same sixteen invented squares: from the overviews of
 * 12 and 28 columns to seven columns with a photo pointed out and nothing selected, a tap that selects, and
 * both ways back (the button, system Back) to the same places with the selection as it is then.
 * PrecisionSelectionJvmTest holds the scrolled overviews, rotation and a library that changes meanwhile.
 */
abstract class PrecisionSelectionEvidence(dark: Boolean, fontScale: Float, private val look: String) {
    private val fixtures = SelectionFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(DisplayPrefsRule(dark, fontScale))
        .around(S24DisplayRule()).around(fixtures).around(compose)

    private val pill = hasTestTag(PRECISION_PILL_TAG)
    private fun tile(i: Int) = hasTestTag("atlas-timeline-media-${fixtures.ids[i]}")
    private fun count(n: Int) = hasTestTag("atlas-selection-count") and hasText("$n selected")

    @Test fun bothOverviewsLeadToSevenColumnsAndBack() {
        compose.waitForNode(tile(15))
        compose.waitForIdle()
        compose.onNode(pill).assertDoesNotExist()

        smaller()
        val month = enter("precision-1441-month")
        // A tap selects, also the first; the photo that is pointed out was not selected by itself.
        compose.onNode(tile(6)).performTouchInput { click() }
        compose.waitForNode(count(1))
        compose.onNode(tile(6)).assertIsSelected()
        compose.onNode(tile(13)).performTouchInput { click() }
        compose.waitForNode(count(2))
        shoot("precision-1441-month-selected")
        compose.onNode(pill and hasText("12 columns")).performClick()
        returned(month)
        compose.waitForNode(count(2))
        compose.onNode(tile(13)).assertIsSelected()
        shoot("precision-1441-month-back")

        // Back takes the selection along too, with what changed in the seven columns.
        enter("precision-1441-month-prior")
        compose.waitForNode(count(2))
        compose.onNode(tile(6)).performTouchInput { click() }
        compose.waitForNode(count(1))
        back()
        returned(month)
        compose.waitForNode(count(1))
        compose.onNode(tile(6)).assertIsNotSelected()
        back()
        compose.waitForNode(hasTestTag("atlas-nav-photos"))

        smaller()
        val year = enter("precision-1441-year")
        back()
        returned(year)
        compose.onNode(hasTestTag("atlas-selection-count")).assertDoesNotExist()
    }

    /** From an overview to the seven columns; where the photos of the overview were. */
    private fun enter(name: String): List<Offset> {
        compose.waitForNode(pill and hasText("Select precisely"))
        shoot(name)
        val before = places()
        compose.onNode(pill).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForNode(pill and hasText(" columns", substring = true))
        compose.awaitThat("seven columns") { state().startsWith("7 ") }
        compose.onNode(pill).assertHeightIsAtLeast(48.dp)
        compose.onAllNodes(hasTestTag(PRECISION_FOCUS_TAG), useUnmergedTree = true).assertCountEquals(1)
        shoot("$name-focus")
        return before
    }

    private fun returned(before: List<Offset>) {
        compose.waitForNode(pill and hasText("Select precisely"))
        compose.awaitScreenStill("the overview again")
        before.zip(places()).forEachIndexed { i, (was, now) ->
            assertEquals("photo $i is back at its place", 0f, (now - was).getDistance(), 1.5f)
        }
    }

    private fun places() = fixtures.ids.indices.map {
        compose.onNode(tile(it)).fetchSemanticsNode().boundsInRoot.center
    }

    private fun state() = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.StateDescription).orEmpty()

    private fun smaller() {
        val action = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == SMALLER_TILES_ACTION }
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun shoot(name: String) {
        compose.awaitScreenStill("$name-$look")
        saveUiEvidence("$name-$look.png")
    }
}

@RunWith(AndroidJUnit4::class)
class PrecisionSelectionEvidenceTest : PrecisionSelectionEvidence(dark = false, fontScale = 1f, look = "light")

@RunWith(AndroidJUnit4::class)
class PrecisionSelectionDark200EvidenceTest : PrecisionSelectionEvidence(dark = true, fontScale = 2f, look = "dark-200")

/** Sixteen invented, locally drawn squares: eight on [firstDay], eight the day before. Newest first. */
private class SelectionFixtures : TestRule {
    val uris = mutableListOf<Uri>()
    val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }
    val firstDay: java.time.LocalDate = java.time.LocalDate.now().plusDays(2)

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val target = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it)
                }
                // The app persists Pictures sorting between emulator journeys.
                // This selection contract requires chronological day groups.
                target.getSharedPreferences("atlas_media_sort", android.content.Context.MODE_PRIVATE)
                    .edit().clear().commit()
                val density = target.getSharedPreferences("atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
                val previousZoom = density.getString("photos.zoom.v1", null)
                val previousLegacy = if (density.contains("photos")) density.getInt("photos", 4) else null
                val previousAtlasUsed = if (density.contains("pictures_atlas_used"))
                    density.getBoolean("pictures_atlas_used", false) else null
                // #1439 at the seven-column SMALL stop: main's first-use "Pull down for
                // your atlas" hint (#1705) sits above the grid until selection disables
                // the atlas, so the grid jumps up under a held drag finger. Mark the
                // atlas as used so the drag geometry is the grid's own.
                check(density.edit().putString("photos.zoom.v1", "SMALL")
                    .putBoolean("pictures_atlas_used", true).commit())
                clearGalleryInventoryCacheForTest(target)
                try {
                    insertAll(target)
                    base.evaluate()
                } finally {
                    uris.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                    val edit = density.edit()
                    if (previousZoom == null) edit.remove("photos.zoom.v1") else edit.putString("photos.zoom.v1", previousZoom)
                    if (previousLegacy == null) edit.remove("photos") else edit.putInt("photos", previousLegacy)
                    if (previousAtlasUsed == null) edit.remove("pictures_atlas_used")
                    else edit.putBoolean("pictures_atlas_used", previousAtlasUsed)
                    check(edit.commit())
                }
            }
        }

    private fun insertAll(context: android.content.Context) {
        val nameStamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        val noon = firstDay.atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(16) { i ->
            val day = i / 8
            val taken = noon - day * 86_400_000L - (i % 8) * 60_000L
            val values = ContentValues().apply {
                // Camera-style name: if MediaStore's scan drops the app-set
                // DATE_TAKEN of a PNG, the gallery's filename hint gives the same time.
                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_" + nameStamp.format(
                    java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault())) +
                    "_select$i.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-Selection-Fixture/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
                "Could not create synthetic selection fixture $i"
            }
            uris += uri
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(40 + 12 * i, 120 + 6 * i, 210 - 12 * i))
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
        check(Build.VERSION.SDK_INT >= 29)
    }
}
