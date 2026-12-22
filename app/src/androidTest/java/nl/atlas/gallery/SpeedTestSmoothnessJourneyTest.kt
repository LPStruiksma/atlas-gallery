package nl.atlas.gallery

import android.content.Context
import android.content.ContentValues
import android.provider.MediaStore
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
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * FEEL-1-PHONE (#1861): Settings → Run speed test, on the running app, now
 * starts with the five FEEL-1 journeys (grid fling, grid pinch, viewer swipe,
 * details open/close, filmstrip scrub) driven on screen by the Speed test
 * itself, and the report carries one frame row per journey. This proves the
 * journeys run and produce rows; the hosted emulator renders in software, so
 * its jank numbers are not judged (FEEL-1 #1817).
 *
 * The whole report is written to the UI-evidence folder
 * (`feel1-phone-speed-test.txt`) and logged on `ATLAS_SCALE`.
 * Synthetic MediaStore pictures, a fictional imported profile and a generated clip.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTestSmoothnessJourneyTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private var video: android.net.Uri? = null
    private var seeded = false
    private val fixtures = SyntheticHeaderFixtures(
        // Enough tiles that a fling travels (the journey needs 40), mixed shapes for the ratio rows.
        sizes = List(90) { if (it % 3 == 0) 120 to 90 else if (it % 3 == 1) 90 to 120 else 100 to 100 },
        folderOf = { "ATLAS-Feel-1861" },
        nameOf = { step, _ -> "IMG_FEEL_1861_$step.png" },
        beforeLaunch = { context ->
            val csv = buildString {
                appendLine("person_id,person_name,image_path,face_id,confidence")
                for (i in 1..90) appendLine("915215600,Synthetic Speed," +
                    "/storage/emulated/0/Pictures/ATLAS-Feel-1861/IMG_FEEL_1861_$i.png,${915215600 + i},1.0")
            }
            PeopleRepository(context).use {
                val count = it.mergeFromV4Export(csv)
                seeded = count > 0
                assertEquals(90, count)
            }
            val resolver = context.contentResolver
            val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "SPEED_2156.mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.DATE_TAKEN, 946684800000L)
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }))
            video = uri
            InstrumentationRegistry.getInstrumentation().context.assets
                .open("perf_video_1/close-failure-24frames.mp4").use { input ->
                    requireNotNull(resolver.openOutputStream(uri)).use { input.copyTo(it) }
                }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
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
        override fun after() {
            video?.let { target.contentResolver.delete(it, null, null) }
            if (seeded) PeopleRepository(target).use {
                it.writableDatabase.delete("assignments",
                    "person_id=? AND person_name=? AND face_id BETWEEN ? AND ?",
                    arrayOf("915215600", "Synthetic Speed", "915215601", "915215690"))
            }
            clear()
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(freshPicturesPrefs)
        .around(fixtures).around(compose)

    @Test fun missingProbeInputsProduceReasonsWithoutTimings() = kotlinx.coroutines.runBlocking {
        val runner = SpeedTestRunner(target, emptyList(), { null }, PeopleDiscoveryHost.forApp(target))
        for ((id, reason) in mapOf(SpeedTestSteps.SIMILAR to "no photos available",
            SpeedTestSteps.VIDEO to "no videos available", SpeedTestSteps.REFRESH to "no stable scan checkpoint")) {
            val result = runner.probe(id, SpeedTestSteps.labels.getValue(id), null)
            assertEquals(reason, result.skipped)
            assertTrue(result.roundsMs.isEmpty())
            assertNull(result.failed)
        }
    }

    @Test fun speedTestReportsAllSmoothnessRows() = withAnimatorScale("1") {
        compose.runOnIdle { SpeedTestSession.resetForTest() }
        compose.awaitThat("Pictures shown") { compose.exists(hasTestTag("atlas-nav-photos")) }
        compose.awaitThat("Pictures header menu") { compose.exists(hasTestTag("atlas-header-more")) }
        compose.tap(hasTestTag("atlas-header-more"))
        // The overflow menu is a separate window.
        compose.awaitThat("overflow menu open") { compose.exists(hasTestTag("atlas-library-status")) }
        compose.tap(hasTestTag("atlas-library-status"))
        compose.awaitThat("Settings open") { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.onNodeWithTag("atlas-settings-speed-test").performScrollTo().performClick()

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
        val firstSteps = lines.filter { " · " in it }.take(SpeedTestSteps.journeys.size)
        assertEquals(SpeedTestSteps.journeys, firstSteps.map { it.substringBefore(" · ") })
        for (id in SpeedTestSteps.journeys) {
            val row = lines.firstOrNull { it.startsWith("$id · ") }
            assertTrue("no row for $id in:\n$report", row != null)
            assertTrue("$id did not run: $row\n$report", row!!.contains(" frames · ") && " janky " in row)
            assertTrue(row, "display mode " in row && "janky Trace:" in row && "deadline" in row)
            assertTrue("$id row has no p50/p90/p99: $row", listOf("p50 ", "p90 ", "p99 ").all { it in row })
        }
        val refresh = lines.single { it.startsWith("library_refresh ·") }
        assertTrue(refresh, "generation delta" in refresh && "median" in refresh)
        val frame = lines.single { it.startsWith("video_first_frame ·") }
        assertTrue(frame, "median" in frame)
        val similar = lines.single { it.startsWith("find_similar ·") }
        assertTrue(similar, "no samples" in similar && "INDEX_OFF" in similar)
        assertTrue("private fixture in report", listOf("Synthetic Speed", "IMG_FEEL_", "SPEED_2156.mp4",
            SpeedTestRunner.SCENE_QUERY, "content://").none { it in report })
        assertTrue("report header: $report", report.startsWith(SpeedTestReport.HEADER))
        assertTrue("Settings not reopened:\n$report", "Smoothness run: Settings reopened" in report)
        // The run hands the screen back on Settings, where the report and Copy are.
        compose.awaitThat("Settings shown again") { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.onNodeWithTag("atlas-settings-speed-test-copy").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("feel1-phone-speed-test-done.png")
    }
}
