package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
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
        sizes = List(120) { 120 to 90 },
        folderOf = { "ATLAS-659-Months" },
        takenOf = { step, _ ->
            LocalDate.of(year, if (step <= 60) 1 else 7, 5)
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

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale = fontScale)).around(fixtures).around(compose)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun await(tag: String) = compose.waitUntil(20_000) { exists(tag) }
    private fun closed() = compose.waitUntil(20_000) { !exists("pictures-atlas-months") }

    @Test fun pullMonthJumpAndSphereAlternative() {
        await("atlas-timeline-grid")
        await("pictures-atlas-hint")
        val grid = compose.onNodeWithTag("atlas-timeline-grid")
        compose.waitForIdle()
        saveUiEvidence("l6-659-months-closed-$mode.png")

        val recorder = FastScrollRecorder(description = "ATLAS #659 Pictures atlas pull/reverse")
        recorder.capture()
        grid.performTouchInput {
            down(Offset(width * .45f, height * .23f))
            moveTo(Offset(width * .45f, height * .35f))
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
        grid.performTouchInput {
            down(Offset(width * .45f, height * .30f))
            moveTo(Offset(width * .45f, height * .22f))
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

        // Reopen by the approved pull and choose January. The target must
        // change the visible media, not merely close the atlas.
        grid.performTouchInput {
            down(Offset(width * .45f, height * .23f))
            moveTo(Offset(width * .45f, height * .74f))
            up()
        }
        await("pictures-atlas-month-1")
        compose.onNodeWithTag("pictures-atlas-month-1").performTouchInput { click() }
        closed()
        val january = SemanticsMatcher("January synthetic fixture is visible") { node ->
            node.config.getOrNull(SemanticsActions.OnClick)?.label
                ?.contains("IMG_${year}0105") == true
        }
        compose.waitUntil(20_000) { compose.onAllNodes(january).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        saveUiEvidence("l6-659-months-jump-$mode.png")

        // Show the existing sphere with a short real scroll, then tap it rather
        // than scrubbing. Back closes the overlay without a navigation pop.
        grid.performTouchInput {
            down(Offset(width * .45f, height * .35f))
            moveTo(Offset(width * .45f, height * .53f))
            up()
        }
        compose.onNodeWithTag("atlas-fast-scroll-thumb").performTouchInput { click() }
        await("pictures-atlas-month-12")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        closed()
        assertTrue(exists("atlas-timeline-grid"))
    }
}
