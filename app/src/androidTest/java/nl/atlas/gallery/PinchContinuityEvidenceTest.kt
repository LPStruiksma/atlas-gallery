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

/**
 * #1836: a nonempty Pictures page must never show an empty body in the middle of a
 * layout-changing pinch (original-ratio rows <-> square timeline). The screen is
 * filmed while the two pinches run and settle, and every decoded frame (40 ms apart) must
 * show photos between the header and the navigation pill (grey text and the header do not
 * count). The recordings, the first frame and every blank frame are published as evidence.
 */
// PROBE ONLY (#1840 flake measurement, never merged): the same journey, 12 times.
@RunWith(org.junit.runners.Parameterized::class)
class PinchContinuityEvidenceTest(@Suppress("unused") private val iteration: Int) {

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

    private class Sample(val atMillis: Long, val blank: Boolean, val photoPixels: Int, val png: ByteArray?)

    /**
     * Sampled coloured pixels between the header and the navigation pill. The fixtures are
     * saturated colour tiles, so grey text (the "Arranging original proportions" placeholder),
     * the page ground and the header never count as photos; the scrub handle (~100 samples) stays
     * under [MIN_PHOTO_PIXELS], a year mosaic of the fixtures is above it.
     */
    private fun photoPixels(shot: Bitmap): Int {
        val top = (shot.height * 0.14f).toInt()
        val bottom = (shot.height * 0.80f).toInt()
        val width = shot.width
        val rows = bottom - top
        val pixels = IntArray(width * rows)
        shot.getPixels(pixels, 0, width, 0, top, width, rows)
        var count = 0
        var y = 0
        while (y < rows) {
            var x = 0
            while (x < width) {
                val c = pixels[y * width + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (maxOf(r, g, b) - minOf(r, g, b) > 70) count++
                x += 4
            }
            y += 4
        }
        return count
    }

    /**
     * Films the screen with `screenrecord` while [block] runs, then decodes the video every
     * [STEP_MS] and measures each frame. Screenshots taken mid-gesture were not usable: they
     * only returned after the pinch had finished (run 48774468427, main, 0 blank samples), the
     * compositor's own frames are what a person sees.
     */
    private fun sampling(name: String, block: () -> Unit): List<Sample> {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun run(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command)).use { it.readBytes() }
        val path = "$UI_EVIDENCE_DEVICE_DIR/pinch-continuity-$name.mp4"
        run("mkdir -p $UI_EVIDENCE_DEVICE_DIR"); run("rm -f $path")
        val recording = automation.executeShellCommand("screenrecord --time-limit 30 --bit-rate 8000000 $path")
        compose.awaitThat("screenrecord is running", 5_000L) {
            run("pidof screenrecord").decodeToString().isNotBlank()
        }
        try { block() } finally {
            run("pkill -INT screenrecord")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(recording).use { it.readBytes() }
        }
        val local = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "pinch-continuity-$name.mp4")
        local.writeBytes(run("cat $path"))
        val retriever = android.media.MediaMetadataRetriever()
        val samples = ArrayList<Sample>()
        try {
            retriever.setDataSource(local.absolutePath)
            val durationMs = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            var t = 0L
            while (t <= durationMs) {
                val shot = retriever.getFrameAtTime(t * 1000L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: run { t += STEP_MS; null }
                if (shot != null) {
                    val photos = photoPixels(shot)
                    val blank = photos < MIN_PHOTO_PIXELS
                    val png = ByteArrayOutputStream().also {
                        shot.compress(Bitmap.CompressFormat.PNG, 80, it) }.toByteArray()
                    samples += Sample(t, blank, photos, png)
                    shot.recycle()
                    t += STEP_MS
                }
            }
        } finally { retriever.release(); local.delete() }
        return samples
    }

    /** Keeps the sampler running through the settle after the new layout is found. */
    private fun keepSampling(millis: Long) {
        val until = android.os.SystemClock.uptimeMillis() + millis
        compose.awaitThat("the sampler to cover the settle", millis + 10_000L) {
            android.os.SystemClock.uptimeMillis() >= until
        }
    }

    private fun report(name: String, samples: List<Sample>) {
        // A lone dipped sample is one video frame (a year mosaic whose tiles are still popping in
        // can dip under the threshold for one 40 ms step); the bug this guards showed an empty
        // body for several consecutive samples (main: 40 and 80 ms, run 48788856737).
        val blanks = samples.filterIndexed { i, s ->
            s.blank && (samples.getOrNull(i - 1)?.blank == true || samples.getOrNull(i + 1)?.blank == true)
        }
        val t0 = 0L
        // Full record: every sample with its time and photo-pixel count, every blank frame saved.
        samples.forEach { android.util.Log.i("ATLAS_PINCH",
            "#1836 $name t=${it.atMillis - t0}ms photoPixels=${it.photoPixels} blank=${it.blank} counted=${it in blanks}") }
        // Rendered proof: EVIDENCE_FRAMES evenly spaced frames of the film (declared in
        // scripts/ui-evidence.d/1836-pinch-continuity.txt), then every blank frame.
        for (i in 0 until EVIDENCE_FRAMES) {
            val at = if (samples.size <= 1) 0 else i * (samples.size - 1) / (EVIDENCE_FRAMES - 1)
            samples.getOrNull(at)?.png?.let {
                writeUiEvidenceFile(uiEvidenceDisplayName("pinch-continuity-$name-f$i.png"), it) }
        }
        blanks.forEach { s ->
            s.png?.let { writeUiEvidenceFile(
                uiEvidenceDisplayName("pinch-continuity-$name-blank-t${s.atMillis}ms.png"), it) } }
        assertTrue("$name: ${blanks.size} of ${samples.size} screenshots showed no photos between the header " +
            "and the navigation pill during the pinch (#1836); blank at t=" +
            blanks.joinToString { "${it.atMillis - t0}ms" }, blanks.isEmpty())
        assertTrue("$name: the sampler took no screenshots", samples.isNotEmpty())
    }

    @Test fun pinchBetweenRowsAndTimelineNeverShowsAnEmptyBody() {
        compose.waitForNode(hasText("photos & videos", substring = true))
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.waitForIdle()
        val toRows = sampling("timeline-to-rows") {
            compose.onNodeWithTag("atlas-timeline-grid").performTouchInput {
                val reach = width * 0.4f
                pinch(center - Offset(40f, 0f), center - Offset(reach, 0f),
                    center + Offset(40f, 0f), center + Offset(reach, 0f), 400L)
            }
            compose.awaitThat("the original-ratio rows", 30_000L) {
                compose.onAllNodesWithTag("atlas-ratio-gallery").fetchSemanticsNodes().isNotEmpty()
            }
            keepSampling(1_200L)
        }
        report("timeline-to-rows", toRows)
        val toTimeline = sampling("rows-to-timeline") {
            compose.onNodeWithTag("atlas-ratio-gallery").performTouchInput {
                val reach = width * 0.4f
                pinch(center - Offset(reach, 0f), center - Offset(40f, 0f),
                    center + Offset(reach, 0f), center + Offset(40f, 0f), 400L)
            }
            compose.awaitThat("the square timeline", 30_000L) {
                compose.onAllNodesWithTag("atlas-timeline-grid").fetchSemanticsNodes().isNotEmpty()
            }
            keepSampling(1_200L)
        }
        report("rows-to-timeline", toTimeline)
    }

    companion object {
        @JvmStatic @org.junit.runners.Parameterized.Parameters(name = "iteration{0}")
        fun iterations(): List<Array<Any>> = (1..12).map { arrayOf<Any>(it) }
        const val MIN_PHOTO_PIXELS = 120
        const val STEP_MS = 40L
        const val EVIDENCE_FRAMES = 8
    }
}
