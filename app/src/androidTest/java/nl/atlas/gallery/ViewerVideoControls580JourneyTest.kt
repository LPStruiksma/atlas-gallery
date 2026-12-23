package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.leaveAndReturn
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * VIDEO-1 (#580) in the real [MainActivity] with Media3's own player: hold for 2x,
 * ten seconds back and on, zoom, the speed under More, the frames under the seek
 * bar, and every way out of a hold. Two invented clips of 40 s, made here and
 * deleted afterwards. The rules themselves are proven on the JVM
 * (ViewerVideoGesturesTest, ViewerVideoControlsJvmTest); this shows the player,
 * the surface and the activity following them.
 */
@RunWith(AndroidJUnit4::class)
class ViewerVideoControls580JourneyTest {
    private val clips = TwoClips()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(VideoAutoplayRule(on = true)).around(clips).around(compose)

    @After fun unfreezeRotation() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
    }

    private val surface = hasTestTag("atlas-video-surface") and hasContentDescription("Video viewer: ", substring = true)
    private val longPress = ViewConfiguration.getLongPressTimeout().toLong()
    private val doubleTap = ViewConfiguration.getDoubleTapTimeout().toLong()

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag("atlas-viewer").performTouchInput(block)
        compose.waitForIdle()
    }
    private fun TouchInjectionScope.at(x: Float) = Offset(width * x, height * .42f)
    private fun hold() { touch { down(at(.5f)) }; compose.advanceVirtualTime(longPress + 50) }
    private fun twice(x: Float) = touch { repeat(2) { down(at(x)); advanceEventTime(40); up(); advanceEventTime(80) } }
    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    /** Where the video is, in ms, from the strip or from the seek bar. */
    private fun position(): Long? = listOf("atlas-video-frame-strip", "atlas-video-seek").firstNotNullOfOrNull { tag ->
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .firstOrNull()?.config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current?.toLong()
    }
    private fun awaitPosition(): Long {
        compose.awaitThat("the video's own position is on screen") { position() != null }
        return checkNotNull(position())
    }
    private fun playing() = compose.exists(hasContentDescription("Pause video"))
    private fun paused() = compose.exists(hasContentDescription("Play video"))
    private fun mark(tag: String) = compose.exists(hasTestTag(tag), useUnmergedTree = true)

    private fun openFirstClip() {
        compose.awaitThat("both clips on the timeline", timeoutMs = 60_000L) {
            clips.ids.all { compose.exists(hasTestTag("atlas-timeline-media-$it")) }
        }
        val vm = androidx.lifecycle.ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        var epoch = vm.publishedInventory.value.epoch
        var since = SystemClock.uptimeMillis()
        compose.awaitThat("the catalogue stops republishing", timeoutMs = 60_000L) {
            val now = vm.publishedInventory.value.epoch
            if (now != epoch) { epoch = now; since = SystemClock.uptimeMillis() }
            !vm.busy.value && SystemClock.uptimeMillis() - since >= 1_500L
        }
        compose.tap(hasTestTag("atlas-timeline-media-${clips.ids[0]}"))
        awaitPlaying()
    }
    private fun awaitPlaying() = compose.awaitThat("the clip plays", timeoutMs = 60_000L) {
        compose.exists(hasTestTag("atlas-viewer-video-player")) && playing() && (position() ?: 0L) > 200L
    }

    /**
     * How many seconds of video pass in a second while [during] lasts. The controls
     * that tell the time are away during a hold, so it is read before and after.
     */
    private fun pace(what: String, seconds: Int = 4, start: () -> Unit = {}, during: () -> Unit = {}, stop: () -> Unit = {}): Float {
        val from = awaitPosition()
        val began = SystemClock.elapsedRealtime()
        start()
        compose.awaitThat("$what for $seconds s", timeoutMs = 30_000L) {
            during(); SystemClock.elapsedRealtime() - began >= seconds * 1_000L }
        stop()
        val ended = SystemClock.elapsedRealtime()
        // The first time read after it, less what played since.
        val to = awaitPosition()
        val read = SystemClock.elapsedRealtime()
        val pace = (to - from - (read - ended)).toFloat() / (ended - began)
        Log.i("ATLAS_580", "$what: $from to $to ms in ${ended - began} ms, read ${read - ended} ms later, pace $pace")
        return pace
    }

    @Test fun holdPlaysTwiceAsFastAndEveryWayOutEndsIt() {
        openFirstClip()
        compose.advanceVirtualTime(600)
        saveUiEvidence("viewer-580-playing.png")
        val plain = pace("playing", seconds = 3)
        val fast = pace("held", start = ::hold, stop = { touch { up() } })
        assertTrue("held $fast against $plain while just playing", fast > plain * 1.5f)
        assertTrue("goes on at the ordinary speed", pace("after the hold", seconds = 3) < plain * 1.4f)

        hold()
        compose.awaitThat("the 2x mark, without the controls") {
            mark("atlas-video-mark-2x") && !compose.exists(hasTestTag("atlas-viewer-bottom-chrome")) }
        saveUiEvidence("viewer-580-hold-2x.png")
        // Home while the finger is still down: paused, and never fast again.
        compose.leaveAndReturn()
        compose.awaitThat("the clip is back, paused", timeoutMs = 30_000L) { paused() }
        assertTrue(!mark("atlas-video-mark-2x"))
        touch { cancel() }
        compose.tap(hasContentDescription("Play video"))
        awaitPlaying()

        // The next clip comes while the finger is down: it plays at its own speed.
        hold()
        compose.awaitThat("2x again") { mark("atlas-video-mark-2x") }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.PageRight))
            .performSemanticsAction(SemanticsActions.PageRight) { it() }
        compose.awaitThat("the second clip", timeoutMs = 30_000L) {
            compose.exists(hasContentDescription("Video viewer: ${clips.name(1)}")) }
        awaitPlaying()
        assertTrue("no mark on the second clip", !mark("atlas-video-mark-2x"))
        assertTrue("the second clip at its own speed", pace("second clip", seconds = 3) < 1.4f)
        touch { up() }
    }

    @Test fun doubleTapsMoveTenSecondsAndZoom() {
        openFirstClip()
        compose.tap(hasContentDescription("Pause video"))
        compose.awaitThat("paused") { paused() }
        compose.advanceVirtualTime(400)
        val start = awaitPosition()
        twice(.8f)
        compose.awaitThat("+10 s") { mark("atlas-video-mark-forward") }
        saveUiEvidence("viewer-580-seek-forward.png")
        compose.awaitThat("ten seconds on from $start: ${position()}") {
            position()?.let { it in start + 9_000L..start + 11_000L } == true }
        compose.awaitThat("the mark leaves by itself") { !mark("atlas-video-mark-forward") }
        twice(.2f)
        compose.awaitThat("−10 s") { mark("atlas-video-mark-back") }
        saveUiEvidence("viewer-580-seek-back.png")
        compose.awaitThat("back at $start: ${position()}") {
            position()?.let { it in start - 1_000L..start + 1_000L } == true }
        assertTrue("still paused", paused())
        compose.advanceVirtualTime(1_000)

        twice(.5f)
        compose.awaitThat("zoomed in") { videoAction("Zoom out") != null }
        saveUiEvidence("viewer-580-zoomed.png")
        twice(.5f)
        compose.awaitThat("and out") { videoAction("Zoom in") != null }
    }

    @Test fun aSpeedIsChosenUnderMoreAndSurvivesARotation() {
        openFirstClip()
        fun more() {
            compose.tap(hasTestTag("atlas-viewer-more"))
            compose.awaitThat("More, with the speed first") {
                compose.exists(hasTestTag("atlas-video-speed") and hasStateDescription("1 times, normal speed")) }
            compose.advanceVirtualTime(600)
        }
        // No play button and no time stand beside the sheet: how far the clip got tells whether it went on.
        val beside = pace("beside the sheet", seconds = 3, start = { more(); saveUiEvidence("viewer-580-more.png") }, stop = {
            back()
            compose.awaitThat("the sheet has gone") { !compose.exists(hasTestTag("atlas-viewer-more-menu")) }
        })
        assertTrue("the video goes on beside the sheet: $beside", beside > .5f)
        more()
        compose.tap(hasTestTag("atlas-video-speed"))
        compose.awaitThat("the nine speeds") { compose.exists(hasTestTag("atlas-video-speed-4")) }
        saveUiEvidence("viewer-580-speeds.png")
        compose.tap(hasTestTag("atlas-video-speed-2"))
        compose.awaitThat("the sheet has gone and the clip plays") {
            !compose.exists(hasTestTag("atlas-viewer-more-menu")) && playing() }
        assertTrue("twice as fast", pace("at 2x", seconds = 3) > 1.5f)

        rotateToLandscape()
        awaitPlaying()
        saveUiEvidence("viewer-580-landscape-playing.png")
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.awaitThat("the speed is still 2x") {
            compose.exists(hasTestTag("atlas-video-speed") and hasStateDescription("2 times")) }
        compose.advanceVirtualTime(600)
        saveUiEvidence("viewer-580-landscape-more.png")
        back()
        compose.awaitThat("Back closes the sheet, not the viewer") {
            !compose.exists(hasTestTag("atlas-viewer-more-menu")) && playing() }
        hold()
        compose.awaitThat("2x mark") { mark("atlas-video-mark-2x") }
        saveUiEvidence("viewer-580-landscape-hold-2x.png")
        touch { up() }
        compose.advanceVirtualTime(doubleTap + 100)
        assertEquals("one clip all along", 1, compose.onAllNodes(surface).fetchSemanticsNodes().size)
    }

    private fun videoAction(label: String) = compose.onAllNodes(surface).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == label }

    private fun rotateToLandscape() {
        val before = System.identityHashCode(compose.activity)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
        compose.awaitThat("a new activity in landscape", timeoutMs = 30_000L) {
            var now = before
            compose.activityRule.scenario.onActivity { now = System.identityHashCode(it) }
            now != before && compose.onAllNodes(isRoot()).fetchSemanticsNodes(atLeastOneRootRequired = false)
                .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }?.boundsInRoot
                ?.let { it.width > it.height } == true
        }
        compose.awaitWindowSettled()
    }

    /** Two 40 s clips at the top of the timeline: a bright bar crosses a ground that slowly changes. */
    private class TwoClips : TestRule {
        private val run = java.util.UUID.randomUUID().toString().take(8)
        private val uris = mutableListOf<Uri>()
        private lateinit var context: Context
        val ids get() = uris.map(ContentUris::parseId)
        fun name(i: Int) = "ATLAS_580_${run}_$i.mp4"

        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
                clearGalleryInventoryCacheForTest(context)
                val file = File.createTempFile("viewer-580-", ".mp4", context.cacheDir)
                try {
                    encode(file)
                    // Newest first: a few days ahead of anything else, one minute apart.
                    val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    repeat(2) { insert(file, it, noon - it * 60_000L) }
                    base.evaluate()
                } finally {
                    file.delete()
                    uris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                }
            }
        }

        private fun insert(file: File, i: Int, taken: Long) {
            val resolver = context.contentResolver
            val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name(i))
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-SYNTHETIC-$run/")
                put(MediaStore.Video.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "MediaStore refused ${name(i)}" }.also { uris += it }
            requireNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
            check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Video.Media.DATE_TAKEN, taken)
            }, null, null) == 1) { "${name(i)} stayed pending" }
        }

        private fun encode(file: File) {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var started = false
            fun drain(ending: Boolean) {
                repeat(2_000) {
                    val index = encoder.dequeueOutputBuffer(info, 20_000L)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!ending) return }
                    else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                    } else if (index >= 0) {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0) {
                            check(track >= 0) { "a frame came before the format" }
                            muxer.writeSampleData(track, requireNotNull(encoder.getOutputBuffer(index)), info)
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
                error("the synthetic clip never reached its end")
            }
            fun input(): Int {
                var index = encoder.dequeueInputBuffer(100_000L)
                while (index < 0) { drain(false); index = encoder.dequeueInputBuffer(100_000L) }
                return index
            }
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start(); started = true
                for (frame in 0 until FRAMES) {
                    val index = input()
                    requireNotNull(encoder.getInputImage(index)).use { draw(it, frame) }
                    encoder.queueInputBuffer(index, 0, WIDTH * HEIGHT * 3 / 2, frame * 1_000_000L / FPS, 0)
                    drain(false)
                }
                encoder.queueInputBuffer(input(), 0, 0, FRAMES * 1_000_000L / FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            } finally {
                if (track >= 0) muxer.stop()
                muxer.release()
                if (started) encoder.stop()
                encoder.release()
            }
        }

        private fun draw(image: Image, frame: Int) {
            val bar = WIDTH * (frame % (FPS * 5)) / (FPS * 5)
            image.planes.forEachIndexed { plane, at ->
                val shrink = if (plane == 0) 1 else 2
                val ground = when (plane) { 0 -> 70; 1 -> 110 + 50 * frame / FRAMES; else -> 150 - 60 * frame / FRAMES }
                for (row in 0 until HEIGHT / shrink) for (col in 0 until WIDTH / shrink) {
                    val lit = col * shrink in bar until bar + WIDTH / 12
                    at.buffer.put(row * at.rowStride + col * at.pixelStride, (if (plane == 0 && lit) 220 else ground).toByte())
                }
            }
        }

        private companion object { const val WIDTH = 176; const val HEIGHT = 320; const val FPS = 10; const val FRAMES = 400 }
    }
}
