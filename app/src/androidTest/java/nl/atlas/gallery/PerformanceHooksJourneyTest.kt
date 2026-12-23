package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1018, #1020, owner report: Performance rows said "No data yet" after their
 * actions had been done. Each photo grid is dragged in the REAL MainActivity and must
 * add samples to the aggregates the Performance page reads; nothing here calls
 * a record function itself. A person's page is dragged in
 * [PersonPageSelectionJourney], which already builds a scanned person, and the day
 * page of Details in [ViewerDetailsFolderJourneyTest].
 *
 * 90 invented, locally drawn images in one folder: every grid can scroll.
 */
@RunWith(AndroidJUnit4::class)
class PerformanceHooksJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(90) { if (it % 3 == 0) 90 to 160 else 160 to 90 },
        folderOf = { FOLDER },
        // The first publication after this fresh start must reach A6 on its own.
        beforeLaunch = { freshPerformanceSamples() })
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun everyGridScrollAndThePublicationAreCounted() {
        compose.waitForNode(hasText("photos & videos", substring = true))
        compose.waitForNode(hasTestTag(TIMELINE))
        compose.awaitThat("an A6 sample for the first fresh publication", 30_000L) {
            PerformanceSession.aggregate.snapshot("action_a6_ms").count > 0
        }

        compose.assertGridDragIsCounted(TIMELINE, "Pictures by date")

        // Pictures without dates is a different grid with its own scroll state.
        compose.tap(hasTestTag("atlas-photos-view")) { compose.exists(hasTestTag("atlas-timeline-toggle")) }
        compose.tap(hasTestTag("atlas-timeline-toggle")) { compose.exists(hasTestTag(PLAIN)) }
        compose.tap(hasTestTag("one2-view-close")) { !compose.exists(hasTestTag("atlas-timeline-toggle")) }
        compose.assertGridDragIsCounted(PLAIN, "Pictures without dates")
        compose.tap(hasTestTag("atlas-photos-view")) { compose.exists(hasTestTag("atlas-timeline-toggle")) }
        compose.tap(hasTestTag("atlas-timeline-toggle")) { compose.exists(hasTestTag(TIMELINE)) }
        compose.tap(hasTestTag("one2-view-close")) { !compose.exists(hasTestTag("atlas-timeline-toggle")) }

        // The covers on Albums, then one album.
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        compose.waitForNode(card)
        compose.assertGridDragIsCounted("atlas-album-grid", "the Albums covers")
        val album = hasTestTag("atlas-header-title") and hasText(FOLDER)
        compose.tap(card) { compose.exists(album) }
        compose.waitForNode(hasTestTag(TIMELINE))
        compose.assertGridDragIsCounted(TIMELINE, "an album")

        // Search results.
        freshPerformanceSamples()
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(hasTestTag("atlas-search-field")) }
        compose.assertEntryIsCounted("action_a11_ms", "the Search tab")
        compose.typeText(hasTestTag("atlas-search-field"), FOLDER, KeyboardAfter.Hidden)
        compose.waitForNode(hasTestTag(PLAIN))
        compose.waitForNode(FIRST_RESULT)
        compose.assertGridDragIsCounted(PLAIN, "Search results")

        // Real-shape rows, reached the way a person does: one pinch.
        compose.tap(hasTestTag("atlas-nav-photos")) { compose.exists(hasTestTag(TIMELINE)) }
        compose.pinchToRealShapes()
        compose.assertGridDragIsCounted(REAL_SHAPE_ROWS, "real-shape rows")
    }

    private companion object {
        const val FOLDER = "ATLAS-Hooks-Fixture"
        const val PLAIN = "atlas-feature-grid"
        val FIRST_RESULT = SemanticsMatcher("a search result tile") { node ->
            node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null }
                ?.startsWith("atlas-grid-media-") == true
        }
    }
}

private const val TIMELINE = "atlas-timeline-grid"
internal const val REAL_SHAPE_ROWS = "atlas-ratio-gallery"

/** Spreads two fingers on the date grid until the real-shape rows show; the ladder may need more than one. */
internal fun ComposeTestRule.pinchToRealShapes() {
    for (attempt in 1..3) {
        // A pinch that worked can leave a moment with neither view in the tree (#614).
        awaitThat("the date grid or the real-shape rows", 30_000L) { exists(hasTestTag(REAL_SHAPE_ROWS)) || exists(hasTestTag(TIMELINE)) }
        if (exists(hasTestTag(REAL_SHAPE_ROWS))) break
        waitForIdle()
        onNodeWithTag(TIMELINE).performTouchInput {
            val reach = width * 0.4f
            pinch(start0 = center - Offset(40f, 0f), end0 = center - Offset(reach, 0f),
                start1 = center + Offset(40f, 0f), end1 = center + Offset(reach, 0f), durationMillis = 400L)
        }
        waitForIdle()
    }
    waitForNode(hasTestTag(REAL_SHAPE_ROWS), 30_000L)
}

/** #1020: the page just opened added one sample to [metric]. Call after [freshPerformanceSamples] and the tap. */
internal fun ComposeTestRule.assertEntryIsCounted(metric: String, what: String) {
    awaitThat("a $metric sample for opening $what", 10_000L) {
        PerformanceSession.aggregate.snapshot(metric).count > 0
    }
    assertEquals("$what is one entry", 1, PerformanceSession.aggregate.snapshot(metric).count)
}

/** An empty aggregate, as a new app version starts with: rings that are full cannot show a new sample. */
internal fun freshPerformanceSamples() =
    PerformanceSession.install(InstrumentationRegistry.getInstrumentation().targetContext)

/**
 * Drags the grid tagged [grid] with one finger and keeps the finger down. The
 * grid stays "scrolling" until it lifts, so the display's own frames in that
 * time must be counted: in the frame row (A2) and, on a person's photos only,
 * in the person row (A10).
 */
internal fun ComposeTestRule.assertGridDragIsCounted(grid: String, what: String, person: Boolean = false) {
    waitForIdle()
    freshPerformanceSamples()
    val node = onNodeWithTag(grid)
    node.performTouchInput {
        down(center)
        // Up and back, so a grid at either end still moves.
        repeat(8) { moveBy(Offset(0f, -viewConfiguration.touchSlop), delayMillis = 16L) }
        repeat(4) { moveBy(Offset(0f, viewConfiguration.touchSlop), delayMillis = 16L) }
    }
    fun count(metric: String) = PerformanceSession.aggregate.snapshot(metric).count
    try {
        awaitThat("frames of $what counted while a finger drags it", 10_000L) {
            count("grid_frame_ms") >= 5
        }
    } finally {
        node.performTouchInput { up() }
    }
    waitForIdle()
    assertEquals("$what: every counted frame is in the scroll row", count("grid_frame_ms"), count("action_a2_ms"))
    assertEquals("$what: the person row counts a person's photos only",
        if (person) count("grid_frame_ms") else 0, count("action_a10_ms"))
}
