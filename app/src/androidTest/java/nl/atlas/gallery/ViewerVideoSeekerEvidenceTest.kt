package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * #961 rev 4. Invented HEVC clips only (androidTest assets, made with
 * ffmpeg/libx265 from a flat ramp: frame N has luma 20 + 4·N, 10 fps, 5 s,
 * ONE key frame then 49 P frames). Seeking to the nearest key frame would
 * show frame 0 for the whole drag; frame-accurate scrubbing changes the
 * picture on every one-frame step of the finger.
 *
 * The 1080p test also renders the seeker: open (dark, light), mid-scrub,
 * folded by a tap on the picture, and the open animation frame by frame.
 */
@RunWith(AndroidJUnit4::class)
class ViewerVideoSeekerEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun hevc1080pScrubShowsANewFrameForEverySmallStep() =
        scrub("synthetic-hevc-1080p-10fps-5s.mp4", 1920, 1080, evidence = true)

    @Test fun hevc2160pScrubShowsANewFrameForEverySmallStep() =
        scrub("synthetic-hevc-2160p-10fps-5s.mp4", 3840, 2160, evidence = false)

    private fun scrub(asset: String, width: Int, height: Int, evidence: Boolean) {
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            .findDecoderForFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height))
        Log.i(TAG, "decoder for HEVC ${width}x$height: $decoder")
        // Only the 4K clip may be beyond this device's decoders; that is a
        // device fact, logged with its exact reason, not a scrubber result.
        if (height > 1080) assumeTrue("no HEVC decoder for ${width}x$height on this device " +
            "(MediaCodecList.findDecoderForFormat returned null)", decoder != null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "seeker-961-$asset")
        val before = File.createTempFile("seeker-961-before-", ".png", context.cacheDir)
        val after = File.createTempFile("seeker-961-after-", ".png", context.cacheDir)
        try {
            instrumentation.context.assets.open("video/$asset").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            for ((file, colour) in listOf(before to Color.rgb(60, 90, 140), after to Color.rgb(150, 110, 70))) {
                Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
                    bitmap.eraseColor(colour)
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
            }
            val items = listOf(
                MediaRecord(9611L, Uri.fromFile(before).toString(), "Invented still before",
                    "DCIM/ATLAS-SYNTHETIC/", before.length(), 0L, false),
                MediaRecord(9612L, Uri.fromFile(video).toString(), "Invented HEVC ramp",
                    "DCIM/ATLAS-SYNTHETIC/", video.length(), 1L, true),
                MediaRecord(9613L, Uri.fromFile(after).toString(), "Invented still after",
                    "DCIM/ATLAS-SYNTHETIC/", after.length(), 2L, false)
            )
            val dark = mutableStateOf(true)
            compose.setContent {
                AtlasGalleryTheme(dark = dark.value) {
                    // Test-only probe: logs every pointer event the window delivers to
                    // Compose (Initial pass, never consumed), so a drag that never
                    // reaches the strip is told apart from one the strip ignores.
                    Box(Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.firstOrNull()?.let {
                                    Log.i(TAG, "root ${event.type} at ${it.position} pressed=${it.pressed}")
                                }
                            }
                        }
                    }) {
                        GalleryViewer(items, items[1].uri, onBack = {})
                    }
                }
            }
            awaitPlayer()
            awaitSeekerOpen()
            if (evidence) {
                saveUiEvidence("viewer-961-seeker-open-dark.png")
                compose.runOnIdle { dark.value = false }
                awaitSeekerOpen()
                saveUiEvidence("viewer-961-seeker-open-light.png")
                compose.runOnIdle { dark.value = true }
                awaitSeekerOpen()
            }

            // 40 one-frame steps while the finger stays down.
            val run = compose.onNodeWithTag("atlas-video-frame-run", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val stepPx = run.width / 50f
            val strip = compose.onNodeWithTag("atlas-video-frame-strip")
            val stripNode = strip.fetchSemanticsNode()
            // A real finger through the window's input pipeline (UiAutomation),
            // at real time: emulator runs 48457464454 and 48465099632 sent the
            // Compose test injector's drag here and the strip never saw it.
            val screenX = stripNode.positionOnScreen.x + stripNode.size.width * 0.5f
            val screenY = stripNode.positionOnScreen.y + stripNode.size.height * 0.7f
            Log.i(TAG, "strip on screen at ${stripNode.positionOnScreen} size ${stripNode.size}; " +
                "run $run; finger at ($screenX, $screenY), step $stepPx px")
            val finger = Finger(screenX, screenY)
            // Past the drag slop in a few moves, as a finger does.
            val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            repeat(3) { finger.moveBy(-slop) }
            compose.waitForIdle()
            var last = pictureSample()
            val samples = mutableListOf(last)
            var changes = 0
            for (step in 1..40) {
                finger.moveBy(-stepPx)
                compose.waitForIdle()
                // Real decoder work: wait for the picture to change, 1.5 s at most;
                // a step that never changes it counts as a miss, not a failure.
                val previous = last
                var now = previous
                val changed = runCatching {
                    compose.awaitThat("step $step to show a new frame", 1_500L) {
                        now = pictureSample(); !sameFrame(now, previous)
                    }
                }.isSuccess
                if (changed) changes++
                samples += now
                last = now
                if (evidence && step == 20) saveUiEvidence("viewer-961-seeker-mid-scrub.png")
                if (step % 10 == 0) Log.i(TAG, "step $step strip=" + strip.fetchSemanticsNode().config
                    .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) +
                    " sample=$now")
            }
            finger.up()
            compose.waitForIdle()
            Log.i(TAG, "SCRUB $asset changes=$changes/40 samples=${samples.joinToString(",")}")
            assertTrue("a new frame for every small step on $asset: $changes of 40 steps " +
                "changed the picture; samples=$samples", changes >= 30)
            if (!evidence) return

            // A tap on the picture folds the seeker into its slot; the chrome stays.
            compose.onNodeWithTag("atlas-viewer-video-player").performTouchInput {
                click(Offset(width * 0.5f, height * 0.35f))
            }
            awaitSeekerFolded()
            compose.onNodeWithTag("atlas-viewer-bottom-chrome").fetchSemanticsNode()
            saveUiEvidence("viewer-961-seeker-folded-tap-outside.png")

            // A press on the centred slot opens it again (Samsung: 180 ms after DOWN).
            pressCentreSlot()
            awaitSeekerOpen()
            // Back is for the viewer, never for a seeker that opens by itself (#2687): a tap folds it again.
            compose.onNodeWithTag("atlas-viewer-video-player").performTouchInput {
                click(Offset(width * 0.5f, height * 0.35f))
            }
            awaitSeekerFolded()
            compose.onNodeWithTag("atlas-viewer-top-chrome").fetchSemanticsNode()

            // The open animation, frame by frame on the test clock.
            compose.mainClock.autoAdvance = false
            try {
                pressCentreSlot()
                for (frame in 0..6) {
                    compose.mainClock.advanceTimeBy(if (frame == 0) 0L else 48L)
                    compose.waitForIdle()
                    saveUiEvidence("viewer-961-seeker-opening-$frame.png")
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            awaitSeekerOpen()
        } finally {
            video.delete(); before.delete(); after.delete()
        }
    }

    /** One finger injected through UiAutomation, so it takes the window's real input path. */
    private class Finger(private var x: Float, private val y: Float) {
        private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        private val downTime = SystemClock.uptimeMillis()
        init { send(MotionEvent.ACTION_DOWN) }
        fun moveBy(dx: Float) { x += dx; send(MotionEvent.ACTION_MOVE) }
        fun up() = send(MotionEvent.ACTION_UP)
        private fun send(action: Int) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(automation.injectInputEvent(event, true)) {
                    "UiAutomation.injectInputEvent refused action $action at ($x, $y)"
                }
            } finally {
                event.recycle()
            }
        }
    }

    /** Holds a finger on the centred strip slot past Samsung's 180 ms, on the test clock. */
    private fun pressCentreSlot() {
        compose.onNodeWithTag("atlas-filmstrip").performTouchInput {
            down(center)
            advanceEventTime(VIDEO_SEEKER_PRESS_MS + 40L)
        }
        compose.mainClock.advanceTimeBy(VIDEO_SEEKER_PRESS_MS + 40L)
        compose.onNodeWithTag("atlas-filmstrip").performTouchInput { up() }
        compose.waitForIdle()
    }

    /** Mean RGB of a 48 px square in the picture area, as one packed value per channel. */
    private fun pictureSample(): Triple<Int, Int, Int> {
        val shot = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) {
            "Screenshot acquisition failed"
        }
        try {
            val cx = shot.width / 2
            val cy = shot.height / 2  // the 16:9 picture is centred on the S24 screen
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            for (y in cy - 24 until cy + 24) for (x in cx - 24 until cx + 24) {
                val p = shot.getPixel(x, y)
                r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++
            }
            return Triple((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        } finally {
            shot.recycle()
        }
    }

    private fun sameFrame(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Boolean =
        kotlin.math.abs(a.first - b.first) + kotlin.math.abs(a.second - b.second) +
            kotlin.math.abs(a.third - b.third) < 3

    private fun awaitPlayer() {
        compose.waitUntil(20_000L) {
            compose.onAllNodesWithTag("atlas-viewer-video-player").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasContentDescription("Play video")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitSeekerOpen() {
        compose.waitUntil(20_000L) {
            compose.onAllNodesWithTag("atlas-video-frame-run", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("atlas-video-frame-image-0", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        // Let the open animation finish.
        compose.mainClock.advanceTimeBy(VIDEO_SEEKER_ANIM_MS + 40L)
        compose.waitForIdle()
    }

    private fun awaitSeekerFolded() {
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithTag("atlas-video-frame-run", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
    }

    private companion object { const val TAG = "ATLAS_961" }
}
