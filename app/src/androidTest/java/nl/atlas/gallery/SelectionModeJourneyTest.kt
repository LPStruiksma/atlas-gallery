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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #556 Samsung selection mode in the real Activity, on twelve invented PNGs
 * (two days of six, newest in the grid) inserted by this test and deleted afterwards: long-press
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
        .around(fixtures).around(l6TraceRule { it == "longPressAndDragSelectInEveryGridModeAndZoomLevel" }).around(compose)

    @Test fun longPressDragAcrossSixHeaderCheckThenShare() {
        val ids = fixtures.ids
        // Header tags carry the day bucket key. The fixtures are dated in the
        // next two days so they stay on top of Newest first, above any other
        // emulator image (UI-evidence screenshots land on today).
        val dayOne = "atlas-timeline-header-header:DAY:${fixtures.firstDay}"
        val dayTwo = "atlas-timeline-header-header:DAY:${fixtures.firstDay.minusDays(1)}"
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

        // 2. Long-press the first tile and, without lifting, drag to the sixth (next row).
        val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        fun centre(id: Long): Offset =
            compose.onNodeWithTag("atlas-timeline-media-$id").fetchSemanticsNode()
                .boundsInRoot.center - grid.topLeft
        val from = centre(ids[0])
        val to = centre(ids[5])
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
        (0..5).forEach { assertTileSelected(ids[it], selected = true) }
        assertTileSelected(ids[6], selected = false)
        // T6: a whole day's selected state belongs to the header itself.
        // Scroll before each check: headers can also leave the lazy tree.
        waitForHeader(dayOne)
        compose.onNodeWithTag(dayOne).assertIsSelected()
        waitForHeader(dayTwo)
        compose.onNodeWithTag(dayTwo).assertIsNotSelected()
        compose.waitForIdle()
        saveUiEvidence("selection-556-drag-range.png")

        // 3. The second day's header circle selects its whole group.
        compose.tap(hasTestTag(dayTwo))
        waitFor(hasTestTag("atlas-selection-count") and hasText("12 selected"))
        compose.onNodeWithTag(dayTwo).assertIsSelected()
        compose.waitForIdle()
        saveUiEvidence("selection-556-header-group.png")
        // ...and a second tap clears it again.
        compose.tap(hasTestTag(dayTwo))
        waitFor(hasTestTag("atlas-selection-count") and hasText("6 selected"))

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
        assertEquals((0..5).map { ids[it] }.toSet(),
            streams.map { ContentUris.parseId(it) }.toSet())

        // Back leaves selection; the tab bar returns.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-selection-bottom-bar").assertDoesNotExist()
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
        val from = centre(ids[0])
        val to = centre(ids[5])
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
        compose.onNodeWithTag("atlas-timeline-media-${ids[0]}").assertIsSelected()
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
        (0..5).forEach { assertTile(ids[it], selected = true) }
        assertTile(ids[6], selected = false)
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
        // (four of these square fixtures per row).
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
     * still long press and extend it with a drag: the timeline squares (4, 7,
     * 12 and 28 columns), the real-shape day rows (BRAND-L8: MEDIUM and LARGE),
     * and the plain grid (timeline off) at its three levels.
     */
    @Test fun longPressAndDragSelectInEveryGridModeAndZoomLevel() {
        val ids = fixtures.ids
        waitFor(hasTestTag("atlas-nav-photos"))
        waitFor(hasTestTag("atlas-timeline-media-${ids[11]}"))
        compose.waitForIdle()
        fun timelineTile(id: Long) = "atlas-timeline-media-$id"

        // Timeline squares: the remembered 4 columns, then 7, 12 and 28 (BRAND-L8:
        // a step up from 7 columns reaches the real-shape day rows, not squares).
        val levels = listOf("timeline-4", "timeline-7", "timeline-12", "timeline-28")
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

        // Plain grid (timeline off) at Large, Medium and Small. From original
        // rows the toggle returns to the timeline; a second one turns it off.
        fun toggleTimeline() {
            compose.tap(hasTestTag("atlas-header-more"))
            waitFor(hasTestTag("atlas-timeline-toggle"))
            compose.tap(hasTestTag("atlas-timeline-toggle"))
            compose.waitForIdle()
        }
        toggleTimeline()
        waitFor(hasTestTag("atlas-timeline-grid"))
        toggleTimeline()
        waitFor(hasTestTag("atlas-feature-grid"))
        for (columns in listOf(3, 4, 7)) {
            compose.tap(hasTestTag("atlas-grid-density-$columns"))
            compose.waitForIdle()
            assertSelects("plain-$columns", "atlas-feature-grid") { "atlas-grid-media-$it-photo" }
        }
        // The plain grid remembers its level (shared with the timeline): leave it at the default.
        compose.tap(hasTestTag("atlas-grid-density-4"))
        compose.waitForIdle()
    }

    /** BRAND-L8: LARGE day rows are planned once the first four squares share a row. */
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
            tops.all { it != null && kotlin.math.abs(it - tops[0]!!) < 1f }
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
        waitFor(hasTestTag(tile(ids[3])))
        compose.waitForIdle()
        fun traceSelection(moment: String) {
            val grid = compose.onNodeWithTag(container).fetchSemanticsNode().boundsInRoot
            val tiles = ids.map { id -> id to compose.onAllNodes(hasTestTag(tile(id))).fetchSemanticsNodes().map { node -> "${node.boundsInRoot} selected=${node.config.getOrNull(SemanticsProperties.Selected)}" } }
            nl.atlas.gallery.featuregrid.L6GestureTrace.note { "$mode $moment clock=${compose.mainClock.currentTime} density=${compose.density.density} grid=$grid tiles=$tiles" }
        }
        try {
            traceSelection("before still hold")
            // 1. Hold still, then lift: exactly that photo, bars swapped.
            compose.onNodeWithTag(tile(ids[1])).performTouchInput { longClick() }
            waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
            compose.onNodeWithTag(tile(ids[1])).assertIsSelected()
            compose.onNodeWithTag("atlas-selection-bottom-bar").assertExists()
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            waitFor(hasTestTag("atlas-nav-photos"))
            compose.waitForIdle()

            traceSelection("after Back/reset")
            // 2. Hold the first photo, then drag to the fourth without lifting.
            val box = compose.onNodeWithTag(container).fetchSemanticsNode().boundsInRoot
            fun centre(id: Long): Offset =
                compose.onNodeWithTag(tile(id)).fetchSemanticsNode().boundsInRoot.center - box.topLeft
            val from = centre(ids[0])
            compose.onNodeWithTag(container).performTouchInput {
                nl.atlas.gallery.featuregrid.L6GestureTrace.note { "$mode injected down local=$from root=${box.topLeft + from} expected=${ids[0]} timeout=${viewConfiguration.longPressTimeoutMillis}" }
                down(from)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
                nl.atlas.gallery.featuregrid.L6GestureTrace.note { "$mode injected after timeout move local=${from + Offset(1f, 0f)} root=${box.topLeft + from + Offset(1f, 0f)}" }
                moveBy(Offset(1f, 0f))
            }
            waitFor(hasTestTag("atlas-selection-count") and hasText("1 selected"))
            compose.waitForIdle()
            traceSelection("after 1px held move before planned drag")
            // Read the target after the bars swapped, as the user sees it.
            val held = from + Offset(1f, 0f)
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
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            waitFor(hasTestTag("atlas-nav-photos"))
            compose.waitForIdle()
        } catch (e: Throwable) {
            try { traceSelection("failure") } catch (observation: Throwable) { e.addSuppressed(observation) }
            throw AssertionError("Selection failed in $mode", e)
        }
    }

    /** Fails with the header tags actually on screen, so a date mismatch is visible in CI. */
    private fun waitForHeader(tag: String) {
        try {
            compose.onNodeWithTag("atlas-timeline-grid")
                .performScrollToNode(hasTestTag(tag))
            waitFor(hasTestTag(tag))
        } catch (e: Throwable) {
            val shown = compose.onAllNodes(SemanticsMatcher("timeline header") { node ->
                node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null }
                    ?.startsWith("atlas-timeline-header-") == true
            }).fetchSemanticsNodes().map {
                it.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]
            }
            throw AssertionError("No $tag; headers shown: $shown", e)
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}

/** Twelve invented, locally drawn squares: six on [firstDay], six the day before. Newest first. */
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
                // The first three journeys use four-column day headers and
                // the all-level journey explicitly starts at timeline-4.
                // Do not inherit a prior Pictures journey's seven-column month
                // grouping (or a previous test's terminal zoom).
                check(target.getSharedPreferences("atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
                    .edit().putInt("photos", 4).commit()) { "Could not set selection fixture to four columns" }
                clearGalleryInventoryCacheForTest(target)
                try {
                    insertAll(target)
                    base.evaluate()
                } finally {
                    uris.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                }
            }
        }

    private fun insertAll(context: android.content.Context) {
        val nameStamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        val noon = firstDay.atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(12) { i ->
            val day = i / 6
            val taken = noon - day * 86_400_000L - (i % 6) * 60_000L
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
            bitmap.eraseColor(Color.rgb(40 + 15 * i, 120 + 6 * i, 210 - 12 * i))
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
