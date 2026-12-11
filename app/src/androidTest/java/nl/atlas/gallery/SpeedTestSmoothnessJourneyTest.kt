package nl.atlas.gallery

import android.content.Context
import android.util.Log
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.leaveAndReturn
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * FEEL-1-PHONE (#1861): Settings → Run speed test, on the running app, now
 * ends with the five FEEL-1 journeys (grid fling, grid pinch, viewer swipe,
 * details open/close, filmstrip scrub) driven on screen by the Speed test
 * itself, and the report carries one frame row per journey. This proves the
 * journeys run and produce rows; the hosted emulator renders in software, so
 * its jank numbers are not judged (FEEL-1 #1817).
 *
 * REAL-USE-1 (#1925), autodev#2276: the owner left the app during a speed
 * test and came back to nothing. The run is now left mid-way (Home, back from
 * the launcher) during a timed step and must still end with its report.
 *
 * The whole report is written to the UI-evidence folder
 * (`feel1-phone-speed-test.txt`) and logged on `ATLAS_SCALE`.
 * Synthetic, locally drawn MediaStore pictures only; removed after the test.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTestSmoothnessJourneyTest {
    private val fixtures = SyntheticHeaderFixtures(
        // Enough tiles that a fling travels (the journey needs 40), mixed shapes for the ratio rows.
        sizes = List(90) { if (it % 3 == 0) 120 to 90 else if (it % 3 == 1) 90 to 120 else 100 to 100 },
        folderOf = { "ATLAS-Feel-1861" },
        nameOf = { step, _ -> "IMG_FEEL_1861_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    // The pinch journey can change the saved Pictures density; the next test in the shard
    // would start there (as Feel1FrameBudgetTest found, #1817). Clear it and the sort around this test.
    private val freshPicturesPrefs = object : ExternalResource() {
        private fun clear() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            for (name in listOf("atlas_featuregrid_density", "atlas_media_sort")) {
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
        override fun before() = clear()
        override fun after() = clear()
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(freshPicturesPrefs)
        .around(fixtures).around(compose)

    @Test fun speedTestReportsFiveSmoothnessRows() = withAnimatorScale("1") {
        compose.runOnIdle { SpeedTestSession.resetForTest() }
        compose.awaitThat("Pictures shown") { compose.exists(hasTestTag("atlas-nav-photos")) }
        compose.awaitThat("Pictures header menu") { compose.exists(hasTestTag("atlas-header-more")) }
        compose.tap(hasTestTag("atlas-header-more"))
        // The overflow menu is a separate window.
        compose.awaitThat("overflow menu open") { compose.exists(hasTestTag("atlas-library-status")) }
        compose.tap(hasTestTag("atlas-library-status"))
        compose.awaitThat("Settings open") { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.onNodeWithTag("atlas-settings-speed-test").performScrollTo().performClick()

        // Leave during a timed step, before the on-screen smoothness journeys.
        compose.awaitThat("speed test running a timed step", 120_000L) {
            SpeedTestSession.state.value.let {
                it.report != null || it.failed != null ||
                    it.progress?.startsWith("Step ") == true && "Smoothness" !in it.progress
            }
        }
        SpeedTestSession.state.value.let {
            if (it.report != null || it.failed != null) throw AssertionError(
                "speed test ended before it could be left mid-run: ${it.failed ?: "report"}")
        }
        val leftAt = SpeedTestSession.state.value.progress
        val trace = compose.leaveAndReturn()
        Log.i("ATLAS_SCALE", "feel1-phone left at '$leftAt': $trace")
        SpeedTestSession.state.value.let {
            assertTrue("speed test lost after leaving at '$leftAt' and coming back ($trace): $it",
                it.running || it.report != null || it.failed != null)
        }

        compose.awaitThat("speed test finished", 420_000L) {
            SpeedTestSession.state.value.let { it.report != null || it.failed != null }
        }
        val state = SpeedTestSession.state.value
        assertNull("speed test stopped: ${state.failed}", state.failed)
        val report = requireNotNull(state.report)
        Log.i("ATLAS_SCALE", "feel1-phone report\n$report")
        println("ATLAS_SCALE feel1-phone report\n$report")
        writeUiEvidenceFile("feel1-phone-speed-test.txt", report.toByteArray())

        val lines = report.lines()
        for (id in SpeedTestSteps.feelSteps) {
            val row = lines.firstOrNull { it.startsWith("$id · ") }
            assertTrue("no row for $id in:\n$report", row != null)
            assertTrue("$id did not run: $row\n$report", row!!.contains(" frames · ") && " janky " in row)
            assertTrue("$id row has no p50/p90/p99: $row", listOf("p50 ", "p90 ", "p99 ").all { it in row })
        }
        assertTrue("report header: $report", report.startsWith(SpeedTestReport.HEADER))
        assertTrue("Settings not reopened:\n$report", "Smoothness run: Settings reopened" in report)
        // The run hands the screen back on Settings, where the report and Copy are.
        compose.awaitThat("Settings shown again") { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.onNodeWithTag("atlas-settings-speed-test-copy").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("feel1-phone-speed-test-done.png")
    }
}
