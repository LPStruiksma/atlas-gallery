package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * #1836: a nonempty Pictures page must never show an empty body in the middle of a
 * layout-changing pinch (original-ratio rows <-> square timeline). A background
 * thread takes real screenshots while the two pinches run and settle; each one
 * must have drawn something (photo tiles or rows, or the header's own pixels do
 * not count) between the header and the navigation pill. The first and last
 * samples of each pinch, and any blank sample, are published as evidence.
 */
@RunWith(AndroidJUnit4::class)
class PinchContinuityEvidenceTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = listOf(90 to 160, 160 to 90, 240 to 80, 100 to 100, 90 to 120, 160 to 100),
        beforeLaunch = { context ->
            check(context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
                .edit().clear().commit()) { "Cannot reset grid density" }
        })
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @After fun resetDensity() {
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private class Sample(val atMillis: Long, val blank: Boolean, val png: ByteArray?)

    /** True when the body band (below the header, above the nav pill) is one flat colour. */
    private fun bodyIsBlank(shot: Bitmap): Boolean {
        val top = (shot.height * 0.14f).toInt()
        val bottom = (shot.height * 0.80f).toInt()
        val reference = shot.getPixel(shot.width / 2, top + 4)
        var y = top
        while (y < bottom) {
            var x = 0
            while (x < shot.width) {
                if (shot.getPixel(x, y) != reference) return false
                x += 6
            }
            y += 6
        }
        return true
    }

    private fun sampling(block: () -> Unit): List<Sample> {
        val samples = CopyOnWriteArrayList<Sample>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val worker = thread(name = "pinch-continuity-sampler") {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            while (running.get()) {
                val shot = automation.takeScreenshot() ?: continue
                val blank = bodyIsBlank(shot)
                val png = if (blank || samples.isEmpty()) ByteArrayOutputStream().also {
                    shot.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray() else null
                samples += Sample(android.os.SystemClock.uptimeMillis(), blank, png)
                shot.recycle()
            }
        }
        try { block() } finally { running.set(false); worker.join(15_000L) }
        return samples
    }

    private fun report(name: String, samples: List<Sample>) {
        val blanks = samples.filter { it.blank }
        android.util.Log.i("ATLAS_PINCH", "#1836 $name samples=${samples.size} blank=${blanks.size}")
        samples.firstOrNull { it.png != null }?.png?.let { writeUiEvidenceFile("pinch-continuity-$name-first.png", it) }
        blanks.take(3).forEachIndexed { i, s ->
            s.png?.let { writeUiEvidenceFile("pinch-continuity-$name-blank-$i.png", it) } }
        assertTrue("$name: ${blanks.size} of ${samples.size} screenshots showed an empty Pictures body " +
            "during the pinch (#1836)", blanks.isEmpty())
        assertTrue("$name: the sampler took no screenshots", samples.isNotEmpty())
    }

    @Test fun pinchBetweenRowsAndTimelineNeverShowsAnEmptyBody() {
        compose.waitForNode(hasText("photos & videos", substring = true))
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.waitForIdle()
        val toRows = sampling {
            compose.onNodeWithTag("atlas-timeline-grid").performTouchInput {
                val reach = width * 0.4f
                pinch(center - Offset(40f, 0f), center - Offset(reach, 0f),
                    center + Offset(40f, 0f), center + Offset(reach, 0f), 400L)
            }
            compose.awaitThat("the original-ratio rows", 30_000L) {
                compose.onAllNodesWithTag("atlas-ratio-gallery").fetchSemanticsNodes().isNotEmpty()
            }
            Thread.sleep(1_200L)
        }
        report("timeline-to-rows", toRows)
        val toTimeline = sampling {
            compose.onNodeWithTag("atlas-ratio-gallery").performTouchInput {
                val reach = width * 0.4f
                pinch(center - Offset(reach, 0f), center - Offset(40f, 0f),
                    center + Offset(reach, 0f), center + Offset(40f, 0f), 400L)
            }
            compose.awaitThat("the square timeline", 30_000L) {
                compose.onAllNodesWithTag("atlas-timeline-grid").fetchSemanticsNodes().isNotEmpty()
            }
            Thread.sleep(1_200L)
        }
        report("rows-to-timeline", toTimeline)
    }
}
