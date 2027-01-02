package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class PicturesAtlasMonthLightJourneyTest : PicturesAtlasMonthJourney(false, 1f)

@RunWith(AndroidJUnit4::class)
class PicturesAtlasMonthLargeFontJourneyTest : PicturesAtlasMonthJourney(true, 2f)

/** Partial #659 runtime evidence, actual MainActivity and synthetic dates.
 * Place metadata, ratio/plain layouts and the full accessibility matrix are
 * intentionally not claimed by this month-only slice. */
abstract class PicturesAtlasMonthJourney(dark: Boolean, fontScale: Float) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val mode = if (dark) "dark-font200" else "light"
    private val year = LocalDate.now().year
    private val fixtures = SyntheticHeaderFixtures(
        // 180 newer July tiles (26 rows at seven columns) separate January
        // from the initial S24+ viewport in both font modes.
        sizes = List(240) { 120 to 90 },
        folderOf = { "ATLAS-659-Months" },
        takenOf = { step, _ ->
            // Step 60 is the unique newest January photo, hence the month target.
            LocalDate.of(year, if (step <= 60) 1 else 7, if (step == 60) 6 else 5)
                .atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + step * 1_000L
        },
        nameOf = { step, taken ->
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                .format(java.util.Date(taken))
            "IMG_${stamp}_L659_$step.png"
        },
        beforeLaunch = { context ->
            context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE).edit()
                .putString("pictures.key", MediaSortKey.DATE_CREATED.name)
                .putString("pictures.direction", SortDirection.DESCENDING.name).commit()
            context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit()
                .putInt("photos", 7).remove("pictures_atlas_used").commit()
        }
    )

    // The real Activity persists zoom and first-use state. Restore precisely
    // the keys this journey owns, after Activity teardown, even on failure.
    // In particular, seven columns must not leak into SelectionModeJourneyTest.
    private val restoreAtlasPrefs = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val density = context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
                val sort = context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE)
                val columns = density.all["photos"] as? Int
                val used = density.all["pictures_atlas_used"] as? Boolean
                val key = sort.getString("pictures.key", null)
                val direction = sort.getString("pictures.direction", null)
                try {
                    base.evaluate()
                } finally {
                    check(density.edit().apply {
                        if (columns == null) remove("photos") else putInt("photos", columns)
                        if (used == null) remove("pictures_atlas_used") else putBoolean("pictures_atlas_used", used)
                    }.commit()) { "Could not restore Pictures density/atlas hint preferences" }
                    check(sort.edit().apply {
                        if (key == null) remove("pictures.key") else putString("pictures.key", key)
                        if (direction == null) remove("pictures.direction") else putString("pictures.direction", direction)
                    }.commit()) { "Could not restore Pictures sort preferences" }
                }
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale = fontScale)).around(restoreAtlasPrefs)
        .around(fixtures).around(compose)

    private fun exists(tag: String) = compose.exists(hasTestTag(tag))
    private fun await(tag: String) = compose.awaitThat("$tag to appear", 20_000) { exists(tag) }
    private fun closed() = compose.awaitThat("Pictures atlas to close", 20_000) {
        !exists("pictures-atlas-months")
    }

    private val januaryTarget = SemanticsMatcher("newest January fixture (L659_60)") { node ->
        node.config.getOrNull(SemanticsActions.OnClick)?.label
            ?.endsWith("_L659_60.png") == true
    }
    private val julyTile = SemanticsMatcher("July synthetic tile") { node ->
        node.config.getOrNull(SemanticsActions.OnClick)?.label
            ?.contains("IMG_${year}0705") == true
    }
    private val timelineTile = SemanticsMatcher("timeline media tile") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)
            ?.startsWith("atlas-timeline-media-") == true
    }

    // Lazy composition alone is not visibility. Require nonempty measured
    // bounds intersecting the actual grid viewport. A row that the grid only
    // prepares is measured too and reports the grid's own corner as its place,
    // so it would be the first tile of all: only what is placed counts (#2648).
    private fun visibleBounds(matcher: SemanticsMatcher): List<Rect> {
        val viewport = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        return compose.onAllNodes(matcher).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }
            .map { it.boundsInRoot.intersect(viewport) }
            .filter { it.width > 1f && it.height > 1f }
    }

    /**
     * EDITORIAL-0 (#2027): the Editorial headline block makes the header taller, and its
     * order-line buttons take touches. A pull starts on grid content below the header
     * (as a person's thumb does), measured in the grid's own coordinates.
     */
    private fun belowHeader(fraction: Float): Float {
        val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        val header = compose.onNodeWithTag("atlas-scrolling-header").fetchSemanticsNode().boundsInRoot
        val clear = header.bottom - grid.top + with(compose.density) { 24.dp.toPx() }
        return maxOf(grid.height * fraction, clear)
    }

    private data class GridAnchor(val tag: String, val bounds: Rect)

    private fun gridAnchor(): GridAnchor {
        val viewport = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode().boundsInRoot
        return compose.onAllNodes(timelineTile).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }
            .map { node -> GridAnchor(node.config[SemanticsProperties.TestTag],
                node.boundsInRoot.intersect(viewport)) }
            .filter { it.bounds.width > 1f && it.bounds.height > 1f }
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .firstOrNull() ?: error("No measured timeline media in viewport $viewport")
    }

    private fun assertSameAnchor(expected: GridAnchor, moment: String) {
        val actual = gridAnchor()
        assertEquals("$moment: first visible media", expected.tag, actual.tag)
        assertEquals("$moment: first visible media y", expected.bounds.top, actual.bounds.top, 1f)
        assertEquals("$moment: first visible media bottom", expected.bounds.bottom, actual.bounds.bottom, 1f)
    }

    @Test fun pullMonthJumpAndSphereAlternative() {
        await("atlas-timeline-grid")
        await("pictures-atlas-hint")
        val grid = compose.onNodeWithTag("atlas-timeline-grid")
        compose.awaitThat("July fixtures visible in the initial grid", 20_000) {
            visibleBounds(julyTile).isNotEmpty()
        }
        compose.waitForIdle()
        saveUiEvidence("l6-659-months-closed-$mode.png")

        val recorder = FastScrollRecorder(description = "ATLAS #659 Pictures atlas pull/reverse")
        recorder.capture()
        val pullStart = belowHeader(.23f)
        grid.performTouchInput {
            down(Offset(width * .45f, pullStart))
            moveTo(Offset(width * .45f, pullStart + height * .12f))
        }
        await("pictures-atlas-months")
        compose.waitForIdle()
        saveUiEvidence("l6-659-months-mid-$mode.png")
        recorder.capture()
        grid.performTouchInput {
            moveTo(Offset(width * .45f, height * .74f))
            up()
        }
        await("pictures-atlas-month-12")
        compose.waitForIdle()
        val minimum = with(compose.density) { 48.dp.toPx() } - 1f
        val targets = (1..12).map { month ->
            compose.onNodeWithTag("pictures-atlas-month-$month")
                .fetchSemanticsNode().boundsInRoot
        }
        targets.forEach { rect ->
            assertTrue("month target $rect must be at least 48 dp", rect.width >= minimum && rect.height >= minimum)
        }
        for (row in targets.chunked(6)) row.zipWithNext().forEach { (left, right) ->
            assertTrue("overlapping month targets $left and $right", left.right <= right.left + 1f)
        }
        assertTrue("two rows must not overlap", targets.take(6).maxOf { it.bottom } <=
            targets.drop(6).minOf { it.top } + 1f)
        compose.onNodeWithTag("pictures-atlas-month-1").assertIsEnabled()
        compose.onNodeWithTag("pictures-atlas-month-7").assertIsEnabled()
        compose.onNodeWithTag("pictures-atlas-month-2").assertIsNotEnabled()
        saveUiEvidence("l6-659-months-open-$mode.png")
        recorder.capture()

        // Reverse the same panel using physical coordinates in the unchanged grid.
        val reverseStart = belowHeader(.30f)
        grid.performTouchInput {
            down(Offset(width * .45f, reverseStart))
            moveTo(Offset(width * .45f, reverseStart - height * .08f))
        }
        compose.waitForIdle()
        recorder.capture()
        grid.performTouchInput {
            moveTo(Offset(width * .45f, height * .03f))
            up()
        }
        closed()
        recorder.capture()
        assertTrue("real capture times: ${recorder.timestamps}",
            recorder.timestamps.zipWithNext().all { (a, b) -> b > a })
        recorder.save("l6-659-months-motion-$mode")
        assertFalse("first-use hint remains gone", exists("pictures-atlas-hint"))

        // Reopen by the approved pull and choose January. A close-only
        // implementation cannot pass: prove the exact target is offscreen
        // before opening and still offscreen immediately before the tap.
        assertTrue("July must be visible before the month jump", visibleBounds(julyTile).isNotEmpty())
        assertTrue("January target must start offscreen", visibleBounds(januaryTarget).isEmpty())
        val beforeJump = gridAnchor()
        val reopenStart = belowHeader(.23f)
        grid.performTouchInput {
            down(Offset(width * .45f, reopenStart))
            moveTo(Offset(width * .45f, height * .74f))
            up()
        }
        await("pictures-atlas-month-1")
        assertTrue("January target still offscreen before tap", visibleBounds(januaryTarget).isEmpty())
        // The month action itself immediately translates the closing panel
        // offscreen on UP. The ordinary tap helper samples after UP and can
        // mistake that successful close for movement while held. Check the
        // actual target before DOWN and again while held, then release once
        // and require both effects. No semantics click or retry.
        val january = compose.onNodeWithTag("pictures-atlas-month-1")
        january.assertIsEnabled().assertFullyVisible()
        val targetBefore = january.fetchSemanticsNode().boundsInRoot
        compose.waitForIdle()
        assertEquals("January target stable before DOWN", targetBefore,
            january.fetchSemanticsNode().boundsInRoot)
        january.performTouchInput { down(center) }
        try {
            assertEquals("January target moved while pointer held at ${targetBefore.center}",
                targetBefore, january.fetchSemanticsNode().boundsInRoot)
        } finally {
            january.performTouchInput { up() }
        }
        compose.awaitThat("physical January tap at ${targetBefore.center} closes the panel and reveals L659_60", 20_000) {
            !exists("pictures-atlas-months") && visibleBounds(januaryTarget).isNotEmpty()
        }
        compose.waitForIdle()
        val afterJump = gridAnchor()
        assertNotEquals("month jump changes measured first visible media: $beforeJump -> $afterJump",
            beforeJump.tag, afterJump.tag)
        assertTrue("exact January target is visible after jump", visibleBounds(januaryTarget).isNotEmpty())
        saveUiEvidence("l6-659-months-jump-$mode.png")

        // A physical scroll towards July must actually mount the sphere's
        // hit handler. The sphere node itself exists even at alpha zero.
        // Split the gesture around a frame with the finger still down, so
        // isScrollInProgress can be observed before UP on the held clock.
        val autoAdvance = compose.mainClock.autoAdvance
        compose.mainClock.autoAdvance = false
        try {
            val hitActive = hasTestTag("atlas-fast-scroll-hit-active")
            grid.performTouchInput {
                down(Offset(width * .45f, height * .35f))
                advanceEventTime(300L)
                moveTo(Offset(width * .45f, height * .47f))
            }
            try {
                compose.mainClock.advanceTimeBy(250L)
                compose.waitForIdle()
                assertTrue("held physical scroll must install the fast-scroll hit handler",
                    compose.exists(hitActive, useUnmergedTree = true))
                grid.performTouchInput {
                    advanceEventTime(600L)
                    moveTo(Offset(width * .45f, height * .53f))
                    advanceEventTime(300L)
                }
            } finally {
                grid.performTouchInput { up() }
            }
            compose.mainClock.advanceTimeBy(250L)
            compose.waitForIdle()
            assertTrue("fast-scroll hit handler must remain installed before the sphere tap",
                compose.exists(hitActive, useUnmergedTree = true))
            val beforeSphere = gridAnchor()
            assertFalse("scroll must not open the atlas", exists("pictures-atlas-months"))
            // Keep the sphere hit handler alive until the checked physical tap
            // has delivered UP. Only then resume frames: the open callback changes
            // state, but the month panel cannot be composed on the held clock.
            // Hold a real DOWN beyond the 1,500 ms hide timeout while frames
            // progress. The sphere must not disappear or cancel the pending tap.
            val sphere = compose.onNodeWithTag("atlas-fast-scroll-sphere", useUnmergedTree = true)
            sphere.performTouchInput { down(center) }
            try {
                compose.mainClock.advanceTimeBy(1_750L)
                compose.waitForIdle()
                assertTrue("sphere hit handler must survive a pointer held beyond the hide timeout",
                    compose.exists(hitActive, useUnmergedTree = true))
            } finally {
                sphere.performTouchInput { up() }
            }
            compose.mainClock.autoAdvance = true
            compose.awaitThat("physical sphere tap opens the rendered month atlas", 10_000) {
                exists("pictures-atlas-month-12")
            }
            compose.waitForIdle()
            assertSameAnchor(beforeSphere, "sphere tap opens without scrubbing")
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            closed()
            assertTrue(exists("atlas-timeline-grid"))
            assertSameAnchor(beforeSphere, "Back closes without changing grid anchor")
        } finally {
            compose.mainClock.autoAdvance = autoAdvance
        }
    }
}
