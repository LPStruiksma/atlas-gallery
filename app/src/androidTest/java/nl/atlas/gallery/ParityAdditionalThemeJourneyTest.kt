package nl.atlas.gallery

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #24: real MainActivity, paired system-theme captures over disposable synthetic
 * media. Do not infer a captured row from a test name: the aggregate verifier
 * requires actual PNG bytes at the owner's 1080x2340 resolution.
 */
@RunWith(AndroidJUnit4::class)
class ParityAdditionalLightJourneyTest : ParityAdditionalThemeJourney(false)

@RunWith(AndroidJUnit4::class)
class ParityAdditionalDarkJourneyTest : ParityAdditionalThemeJourney(true)

abstract class ParityAdditionalThemeJourney(private val dark: Boolean) {
    private val mode = if (dark) "dark" else "light"
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(120) { 120 to 90 },
        folderOf = { step -> "ATLAS-Parity-Scroll-" + ((step - 1) / 5 + 1) },
        beforeLaunch = ::resetParityDensity)
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(ParityNightModeRule(dark)).around(fixtures).around(compose)

    @After fun restoreDensity() =
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit().clear().commit().let { check(it) }

    private fun assertPicturesStop(expected: String) {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        compose.waitUntil(10_000L) { prefs.getString("photos.zoom.v1", null) == expected }
    }

    @Test fun photosHeaderAwayPaired() {
        compose.waitForNode(hasText("photos & videos", substring = true))
        compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
        compose.waitUntil(60_000L) {
            compose.onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
                .config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 12f
        }
        val grid = compose.onNodeWithTag("atlas-ratio-gallery")
        repeat(3) { grid.performTouchInput { swipeUp() }; compose.waitForIdle() }
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithTag("atlas-header-subtitle").fetchSemanticsNodes().isEmpty()
        }
        // SORT-UI #1797: the order line folds away with the count line.
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("atlas-photos-sort").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("atlas-header-more").assertExists()
        compose.waitForIdle()
        saveUiEvidence("parity-24-header-away-$mode.png")
    }

    @Test fun photosCompactPinchPaired() {
        compose.waitForNode(hasText("photos & videos", substring = true))
        compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
        val grid = compose.onNodeWithTag("atlas-ratio-gallery")
        compose.waitUntil(60_000L) {
            grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                .maxValue() > 12f
        }
        grid.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Medium rows, real shape"))
        // One ladder stop: a 150 -> 100 px span is a 1/1.5 zoom factor, i.e.
        // progress 1.0 (GalleryZoomGesture). The former 150 -> 30 px pinch
        // (~4 stops) only reached 7 columns because SMALL used to be the last
        // stop; since #110 adds Month/Year it overshoots past 7 columns.
        val focus = grid.fetchSemanticsNode().boundsInRoot.center
        // The day gallery leaves composition on release; inject on the root.
        compose.onRoot().performTouchInput {
            pinch(
                start0 = focus - Offset(150f, 0f),
                end0 = focus - Offset(100f, 0f),
                start1 = focus + Offset(150f, 0f),
                end1 = focus + Offset(100f, 0f),
                durationMillis = 400L
            )
        }
        try {
            compose.waitUntil(30_000L) {
                compose.onAllNodesWithTag("atlas-timeline-grid").fetchSemanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.StateDescription) == "7 columns"
                }
            }
        } catch (failure: Throwable) {
            // Keep the original assertion/timeout and the full inner exception.
            // Report the observed destination and geometry before the outer S24
            // rule wraps the exception with post-teardown diagnostics.
            val diagnosticFailures = mutableListOf<Throwable>()
            val observed = runCatching {
                val gridNodes = compose.onAllNodesWithTag("atlas-timeline-grid")
                    .fetchSemanticsNodes()
                val states = gridNodes.map { node ->
                    "state=" + node.config.getOrNull(SemanticsProperties.StateDescription) +
                        " boundsInRoot=" + node.boundsInRoot
                }
                "observedGridNodes=${gridNodes.size} observed=$states"
            }.getOrElse { readFailure ->
                if (readFailure !== failure) diagnosticFailures.add(readFailure)
                "observed=unavailable:$readFailure"
            }
            val originalGrid = runCatching { grid.fetchSemanticsNode().boundsInRoot }
                .fold({ it.toString() }, { readFailure ->
                    if (readFailure !== failure) diagnosticFailures.add(readFailure)
                    "unavailable:$readFailure"
                })
            val diagnostic = "photosCompactPinchPaired expected=7 columns" +
                " $observed originalGrid=$originalGrid"
            throw AssertionError(diagnostic, failure).apply {
                diagnosticFailures.forEach(::addSuppressed)
            }
        }
        compose.onNodeWithTag("atlas-timeline-grid").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "7 columns"))
        assertPicturesStop("SMALL")
        saveUiEvidence("parity-24-pinch-compact-$mode.png")
    }
}

/** Restore the original emulator system night mode even when assertions fail. */
private class ParityNightModeRule(private val dark: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val before = shell("cmd uimode night").substringAfter(":").trim()
                shell("cmd uimode night " + if (dark) "yes" else "no")
                try {
                    base.evaluate()
                } finally {
                    if (before in setOf("yes", "no", "auto")) shell("cmd uimode night $before")
                }
            }
        }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd)
            .use { it.readBytes().decodeToString() }
    }
}

/** Seed the real-shape MEDIUM stop, independent of earlier explicit zoom choices. */
private fun resetParityDensity(context: Context) {
    check(context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
        .edit().clear().putString("photos.zoom.v1", "MEDIUM").commit()) { "Cannot reset timeline density for parity capture" }
}
