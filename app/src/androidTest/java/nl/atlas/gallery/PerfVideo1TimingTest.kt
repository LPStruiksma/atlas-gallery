package nl.atlas.gallery

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.stopAndRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * PERF-VIDEO-1 (#1223): synthetic emulator timing and lifecycle proof for
 * viewer-lifetime lazy ExoPlayer reuse and gesture-scoped seek-preview
 * MediaMetadataRetriever reuse.
 */
@RunWith(AndroidJUnit4::class)
class PerfVideo1TimingTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun tenVideoLandingsReuseOnePlayerUnder5msComposition() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = List(10) { i ->
            File.createTempFile("perf-video-1-land-$i-", ".mp4", context.cacheDir)
        }
        try {
            encodeSyntheticH264Video(files[0], frameCount = 48)
            for (i in 1 until files.size) {
                files[0].copyTo(files[i], overwrite = true)
            }
            val items = files.mapIndexed { i, file ->
                MediaRecord(
                    id = 9100L + i,
                    uri = Uri.fromFile(file).toString(),
                    name = "synthetic-perf-video-$i.mp4",
                    relativePath = "DCIM/ATLAS-SYNTHETIC/",
                    sizeBytes = file.length(),
                    takenAtMillis = 1_700_000_000_000L + i * 1_000L,
                    isVideo = true
                )
            }
            val probe = ViewerVideoTimingProbe()
            compose.setContent {
                AtlasGalleryTheme(dark = true) {
                    CompositionLocalProvider(LocalViewerVideoTimingProbe provides probe) {
                        GalleryViewer(items, items[0].uri, onBack = {})
                    }
                }
            }
            compose.waitUntil(25_000L) { probe.snapshotLandings().size >= 1 }
            compose.waitForIdle()
            for (i in 1 until items.size) {
                val before = probe.snapshotLandings().size
                compose.waitUntil(10_000L) {
                    compose.onAllNodesWithTag("atlas-thumbnail-$i").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("atlas-thumbnail-$i").performSemanticsAction(
                    androidx.compose.ui.semantics.SemanticsActions.OnClick
                )
                compose.waitUntil(25_000L) { probe.snapshotLandings().size > before }
                compose.waitForIdle()
            }
            val landings = probe.snapshotLandings()
            assertEquals(10, landings.size)
            val comp = landings.map { it.compositionMs }
            val build = landings.map { it.playerBuildMs }
            val viewCreate = landings.map { it.playerViewCreateMs }
            val swap = landings.map { it.attachSwapMs }
            val firstFrame = landings.map { it.mountToFirstFrameMs }
            val summary = String.format(
                Locale.US,
                "PERF-VIDEO-1 AFTER landings=10 playerCreateCount=%d playerReleaseCount=%d " +
                    "composeMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f] " +
                    "playerBuildMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f] " +
                    "playerViewMs[min=%.2f p50=%.2f max=%.2f] " +
                    "attachSwapMs[min=%.2f p50=%.2f max=%.2f] " +
                    "mountToFirstFrameMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f]",
                probe.playerCreateCount.get(),
                probe.playerReleaseCount.get(),
                comp.min(), percentile(comp, 0.50), percentile(comp, 0.95), comp.max(), comp.average(),
                build.min(), percentile(build, 0.50), percentile(build, 0.95), build.max(), build.average(),
                viewCreate.min(), percentile(viewCreate, 0.50), viewCreate.max(),
                swap.min(), percentile(swap, 0.50), swap.max(),
                firstFrame.min(), percentile(firstFrame, 0.50), percentile(firstFrame, 0.95), firstFrame.max(), firstFrame.average()
            )
            logLine(summary)
            landings.forEach { s ->
                logLine(String.format(
                    Locale.US,
                    "PERF-VIDEO-1 AFTER landing[%d] composeMs=%.2f buildMs=%.2f viewMs=%.2f swapMs=%.2f firstFrameMs=%.2f created=%s",
                    s.index, s.compositionMs, s.playerBuildMs, s.playerViewCreateMs, s.attachSwapMs, s.mountToFirstFrameMs, s.createdPlayer
                ))
            }
            assertEquals("Viewer must create exactly one ExoPlayer across 10 video landings", 1, probe.playerCreateCount.get())
            assertEquals("Only the first landing should build the player", 1, landings.count { it.createdPlayer })
            assertTrue(
                "Median composition time for a video landing must be < 5 ms (got p50=${percentile(comp, 0.50)} ms, raw=$comp)",
                percentile(comp, 0.50) < 5.0
            )
            assertTrue(
                "Mean composition time across warm video landings (1..9) must stay < 5 ms (got mean=${comp.drop(1).average()} ms, raw=${comp.drop(1)})",
                comp.drop(1).average() < 5.0
            )
        } finally {
            files.forEach { it.delete() }
        }
    }

    @Test fun twentyScrubPositionsReuseOneRetrieverPerGesture() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("perf-video-1-scrub-", ".mp4", context.cacheDir)
        try {
            encodeSyntheticH264Video(video, frameCount = 120)
            val record = MediaRecord(
                id = 9200L,
                uri = Uri.fromFile(video).toString(),
                name = "synthetic-perf-scrub.mp4",
                relativePath = "DCIM/ATLAS-SYNTHETIC/",
                sizeBytes = video.length(),
                takenAtMillis = 1_700_000_000_000L,
                isVideo = true
            )
            val probe = ViewerVideoTimingProbe()
            compose.setContent {
                AtlasGalleryTheme(dark = true) {
                    CompositionLocalProvider(LocalViewerVideoTimingProbe provides probe) {
                        // VIDEO-V2 (#961): the full viewer scrubs through its
                        // frame strip; the seek bar and its per-gesture
                        // retriever remain on the standalone VideoPage.
                        VideoPage(record.uri)
                    }
                }
            }
            compose.waitUntil(25_000L) {
                compose.onAllNodesWithTag("atlas-video-seek").fetchSemanticsNodes().isNotEmpty() &&
                    runCatching {
                        compose.onNodeWithTag("atlas-video-seek").assertIsEnabled()
                    }.isSuccess
            }
            val scrubFractions = listOf(
                0.28f, 0.34f, 0.40f, 0.46f, 0.52f, 0.58f, 0.64f, 0.70f, 0.76f, 0.82f,
                0.88f, 0.92f, 0.85f, 0.78f, 0.68f, 0.56f, 0.44f, 0.32f, 0.22f, 0.14f
            )
            val seek = compose.onNodeWithTag("atlas-video-seek")
            try {
                for ((step, fraction) in scrubFractions.withIndex()) {
                    val before = probe.snapshotSeekSamples().size
                    seek.performTouchInput {
                        if (step == 0) {
                            // Initial horizontal delta clearly exceeds Material3 Slider touchSlop.
                            down(Offset(width * 0.08f, height * 0.5f))
                        }
                        moveTo(Offset(width * fraction, height * 0.5f))
                    }
                    compose.waitUntil(15_000L) { probe.snapshotSeekSamples().size > before }
                }
            } finally {
                seek.performTouchInput { up() }
            }
            compose.waitUntil(10_000L) {
                probe.retrieverReleaseCount.get() >= 1
            }
            val samples = probe.snapshotSeekSamples()
            assertEquals(20, samples.size)
            assertTrue("All 20 scrub positions decoded a preview bitmap", samples.all { it.gotFrame })
            val open = samples.map { it.openMs }
            val fetch = samples.map { it.fetchMs }
            val total = samples.map { it.totalMs }
            val summary = String.format(
                Locale.US,
                "PERF-VIDEO-1 AFTER scrub=20 retrieverOpenCount=%d retrieverReleaseCount=%d staleDrops=%d " +
                    "openMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f] " +
                    "fetchMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f] " +
                    "totalMs[min=%.2f p50=%.2f p95=%.2f max=%.2f mean=%.2f sum=%.2f]",
                probe.retrieverOpenCount.get(),
                probe.retrieverReleaseCount.get(),
                probe.staleFrameDropCount.get(),
                open.min(), percentile(open, 0.50), percentile(open, 0.95), open.max(), open.average(),
                fetch.min(), percentile(fetch, 0.50), percentile(fetch, 0.95), fetch.max(), fetch.average(),
                total.min(), percentile(total, 0.50), percentile(total, 0.95), total.max(), total.average(), total.sum()
            )
            logLine(summary)
            samples.forEach { s ->
                logLine(String.format(
                    Locale.US,
                    "PERF-VIDEO-1 AFTER scrub[%d] targetMs=%d openMs=%.2f fetchMs=%.2f totalMs=%.2f opened=%s frame=%s",
                    s.step, s.targetMs, s.openMs, s.fetchMs, s.totalMs, s.openedRetriever, s.gotFrame
                ))
            }
            assertEquals("One MediaMetadataRetriever opened per seek gesture", 1, probe.retrieverOpenCount.get())
            assertEquals("Retriever released once when gesture ends", 1, probe.retrieverReleaseCount.get())
            assertEquals("Zero retriever cleanup failures on valid gesture", 0, probe.retrieverCleanupFailureCount.get())
            assertEquals("Only the initial step pays retriever open cost", 1, samples.count { it.openedRetriever })
        } finally {
            video.delete()
        }
    }

    @Test fun backgroundStopReleasesPlayerAndPageChangeMidSeekReleasesRetriever() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val videoA = File.createTempFile("perf-video-1-bg-a-", ".mp4", context.cacheDir)
        val videoB = File.createTempFile("perf-video-1-bg-b-", ".mp4", context.cacheDir)
        try {
            encodeSyntheticH264Video(videoA, frameCount = 96)
            videoA.copyTo(videoB, overwrite = true)
            val items = listOf(
                MediaRecord(9300L, Uri.fromFile(videoA).toString(), "synthetic-bg-a.mp4",
                    "DCIM/ATLAS-SYNTHETIC/", videoA.length(), 1_700_000_000_000L, true),
                MediaRecord(9301L, Uri.fromFile(videoB).toString(), "synthetic-bg-b.mp4",
                    "DCIM/ATLAS-SYNTHETIC/", videoB.length(), 1_700_000_001_000L, true)
            )
            val probe = ViewerVideoTimingProbe()
            compose.setContent {
                AtlasGalleryTheme(dark = true) {
                    CompositionLocalProvider(LocalViewerVideoTimingProbe provides probe) {
                        GalleryViewer(items, items[0].uri, onBack = {})
                    }
                }
            }
            compose.waitUntil(25_000L) {
                probe.snapshotLandings().size >= 1 &&
                    compose.onAllNodesWithTag("atlas-video-frame-strip").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, probe.playerCreateCount.get())
            assertEquals(0, probe.playerReleaseCount.get())

            // Background (ON_STOP) must release the viewer's player and never auto-resume on return.
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.waitUntil(10_000L) { probe.playerReleaseCount.get() >= 1 }
            assertEquals(1, probe.playerReleaseCount.get())

            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.awaitWindowSettled()
            compose.waitUntil(25_000L) {
                probe.playerCreateCount.get() >= 2 &&
                    compose.onAllNodesWithTag("atlas-video-frame-strip").fetchSemanticsNodes().isNotEmpty()
            }
            compose.awaitThat("video stays paused after returning from background") {
                compose.exists(hasContentDescription("Play video"))
            }

            // VIDEO-V2 (#961): start a frame-strip drag on video A, then switch
            // to video B without lifting the finger (mid-scrub page change).
            val strip = compose.onNodeWithTag("atlas-video-frame-strip")
            strip.performTouchInput {
                down(Offset(width * 0.5f, height * 0.6f))
                moveTo(Offset(width * 0.35f, height * 0.6f))
                moveTo(Offset(width * 0.25f, height * 0.6f))
            }
            compose.onNodeWithTag("atlas-thumbnail-1").performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.OnClick
            )
            compose.waitUntil(25_000L) {
                compose.onAllNodesWithTag("atlas-video-frame-strip").fetchSemanticsNodes().isNotEmpty() &&
                    compose.exists(hasContentDescription("Play video"))
            }
            compose.awaitThat("video B is not left playing or scrubbing by A's gesture") {
                compose.exists(hasContentDescription("Play video"))
            }
            // Still reusing the single foreground player across video A -> video B!
            assertEquals(2, probe.playerCreateCount.get())
        } finally {
            videoA.delete()
            videoB.delete()
        }
    }

    @Test fun corruptMediaSeekSessionReleasesPartialRetrieverAndRetainsDiagnostics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val corrupt = File.createTempFile("perf-video-1-corrupt-", ".mp4", context.cacheDir)
        val valid = File.createTempFile("perf-video-1-closefail-", ".mp4", context.cacheDir)
        try {
            corrupt.writeBytes("not-a-valid-mp4-container".toByteArray())
            ViewerSeekPreviewDiagnostics.clear()
            val probe = ViewerVideoTimingProbe()
            var partialCloseCalls = 0
            val corruptUri = Uri.fromFile(corrupt).toString()
            val corruptSession = createAndroidSeekPreviewSession(
                context = context,
                uri = corruptUri,
                gestureId = 101L,
                timingProbe = probe,
                close = { retriever ->
                    partialCloseCalls++
                    retriever.release()
                }
            )
            val openOutcome = corruptSession.ensureOpen()
            assertFalse("Corrupt synthetic file must fail open", openOutcome.openedNow)
            assertNotNull("Original MediaMetadataRetriever exception must be preserved", openOutcome.error)
            assertEquals(
                "Allocated MediaMetadataRetriever must be released when setDataSource fails",
                ViewerSeekPreviewSession.PartialCleanupStatus.RELEASED,
                openOutcome.partialCleanupStatus
            )
            assertEquals(1, partialCloseCalls)
            assertEquals(
                "closeSession must not double-release or report false-success release",
                ViewerSeekPreviewSession.CloseStatus.NO_HANDLE,
                corruptSession.closeSession().status
            )
            assertEquals(1, partialCloseCalls)
            assertEquals(0, probe.retrieverReleaseCount.get())
            val openFailure = probe.snapshotSeekFailures().single()
            assertEquals(ViewerSeekPreviewFailureStage.OPEN, openFailure.stage)
            assertTrue(openFailure.stackTrace.contains("setDataSource"))
            assertFalse("Media file name must be omitted from diagnostic", openFailure.stackTrace.contains(corrupt.name))
            assertTrue(ViewerSeekPreviewDiagnostics.snapshot().any { it.gestureId == 101L && it.stage == ViewerSeekPreviewFailureStage.OPEN })

            // Verify cleanup failure is distinguished from successful release on real MediaMetadataRetriever.
            val fixture = InstrumentationRegistry.getInstrumentation().context.assets
                .open("perf_video_1/close-failure-24frames.mp4").use { it.readBytes() }
            val fixtureDigest = MessageDigest.getInstance("SHA-256").digest(fixture)
                .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
            // Original red/blue color cards (128x96, 12 fps, 24 frames). FFmpeg 7.1.6:
            // lavfi `color=red:s=128x96:r=12:d=1[r];color=blue:s=128x96:r=12:d=1[b];[r][b]concat=n=2:v=1:a=0`
            // -frames:v 24 -an -c:v libx264 -profile:v baseline -pix_fmt yuv420p -preset veryfast
            // -tune zerolatency -g 12 -keyint_min 12 -sc_threshold 0 -threads 1 -fflags +bitexact
            // -flags:v +bitexact -movflags +empty_moov+frag_keyframe+default_base_moof -f mp4 pipe:1
            assertEquals(
                "Keep the original synthetic 250ms retriever fixture",
                "766319da3d0a3a41fd8475804d5b8dba58921b45fbe103acd814d66bee687394",
                fixtureDigest
            )
            valid.writeBytes(fixture)
            val closeFailSession = createAndroidSeekPreviewSession(
                context = context,
                uri = Uri.fromFile(valid).toString(),
                gestureId = 102L,
                timingProbe = probe,
                close = { retriever ->
                    retriever.release()
                    throw RuntimeException("simulated native release failure")
                }
            )
            assertTrue(closeFailSession.ensureOpen().openedNow)
            assertNotNull(closeFailSession.fetchFrame(250L).frame)
            val closeOutcome = closeFailSession.closeSession()
            assertEquals(ViewerSeekPreviewSession.CloseStatus.FAILED, closeOutcome.status)
            assertFalse(closeOutcome.released)
            assertTrue(closeOutcome.failed)
            val closeFailure = probe.snapshotSeekFailures().last()
            assertEquals(ViewerSeekPreviewFailureStage.CLOSE, closeFailure.stage)
            assertTrue(closeFailure.errorMessage!!.contains("simulated native release failure"))
            assertTrue(ViewerSeekPreviewDiagnostics.snapshot().any { it.gestureId == 102L && it.stage == ViewerSeekPreviewFailureStage.CLOSE })
        } finally {
            corrupt.delete()
            valid.delete()
        }
    }

    @Test fun fixtureFrameAndEosInputStallsHaveBoundedRetries() {
        for ((phase, frame) in listOf("frame input" to 3, "EOS input" to 24)) {
            var now = 0L
            val polls = mutableListOf<Long>()
            val budget = EncoderFixtureBudget(240_000_000L) { now }
            val failure = runCatching {
                awaitFixtureInput(budget, phase, frame, { timeoutUs ->
                    polls += timeoutUs
                    now += timeoutUs * 1_000L
                    MediaCodec.INFO_TRY_AGAIN_LATER
                }, {
                    now += 10_000_000L // Output drain spends the same budget.
                })
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message.orEmpty().contains("phase=$phase, frame=$frame, lastCodecStatus=-1"))
            assertEquals(listOf(100_000L, 100_000L, 20_000L), polls)
            assertEquals(240_000_000L, now)
        }
    }

    @Test fun fixtureUnexpectedInputStatusFailsBeforeDrainOrRetry() {
        for ((phase, frame) in listOf("frame input" to 3, "EOS input" to 24)) {
            val budget = EncoderFixtureBudget(100_000_000L) { 0L }
            val failure = runCatching {
                awaitFixtureInput(budget, phase, frame, { -42 }) {
                    error("Unexpected input status triggered a drain")
                }
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message.orEmpty().contains("phase=$phase, frame=$frame, lastCodecStatus=-42"))
        }
    }

    @Test fun fixtureFrameAndEosProgressUseTheSameMonotonicBudget() {
        var now = 0L
        val budget = EncoderFixtureBudget(180_000_000L) { now }
        val slots = ArrayDeque(listOf(MediaCodec.INFO_TRY_AGAIN_LATER, 2, 4))
        val timeouts = mutableListOf<Long>()
        val dequeue: (Long) -> Int = { timeoutUs ->
            timeouts += timeoutUs
            now += 25_000_000L
            slots.removeFirst()
        }
        assertEquals(2, awaitFixtureInput(budget, "frame input", 0, dequeue) {
            assertEquals(20_000L, budget.waitUs("drain output", 0, 20_000L, null))
            now += 35_000_000L
        })
        assertEquals(4, awaitFixtureInput(budget, "EOS input", 24, dequeue) {
            error("EOS input was available and should not drain")
        })
        assertTrue(slots.isEmpty())
        assertEquals(listOf(100_000L, 100_000L, 95_000L), timeouts)
        assertEquals(110_000_000L, now)
    }

    private fun logLine(line: String) {
        Log.i("ATLAS_SCALE", line)
        Log.i("ATLAS_TESTKIT", line)
    }

    private fun percentile(values: List<Double>, p: Double): Double {
        val sorted = values.sorted()
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    // One deadline for fixture setup, input retries, and output drains, not one fresh limit per retry.
    // It bounds the polling logic, not the execution of a native codec call that never returns.
    private class EncoderFixtureBudget(
        private val limitNanos: Long,
        private val nanoTime: () -> Long = System::nanoTime
    ) {
        private val startedAt = nanoTime()

        fun waitUs(phase: String, frame: Int, capUs: Long, lastStatus: Int?): Long =
            minOf(capUs, (remainingNanos(phase, frame, lastStatus) / 1_000L).coerceAtLeast(1L))

        fun check(phase: String, frame: Int, lastStatus: Int?) {
            remainingNanos(phase, frame, lastStatus)
        }

        private fun remainingNanos(phase: String, frame: Int, lastStatus: Int?): Long {
            val elapsed = nanoTime() - startedAt
            val left = limitNanos - elapsed
            kotlin.check(left > 0) {
                "Synthetic AVC fixture budget exhausted: phase=$phase, frame=$frame, " +
                    "lastCodecStatus=$lastStatus, elapsedNs=$elapsed, limitNs=$limitNanos"
            }
            return left
        }
    }

    private fun awaitFixtureInput(
        budget: EncoderFixtureBudget,
        phase: String,
        frame: Int,
        dequeue: (Long) -> Int,
        onUnavailable: () -> Unit
    ): Int {
        var lastStatus: Int? = null
        while (true) {
            val slot = dequeue(budget.waitUs(phase, frame, 100_000L, lastStatus))
            budget.check(phase, frame, slot)
            if (slot >= 0) return slot
            check(slot == MediaCodec.INFO_TRY_AGAIN_LATER) {
                "Unexpected AVC input status: phase=$phase, frame=$frame, lastCodecStatus=$slot"
            }
            lastStatus = slot
            onUnavailable()
        }
    }

    private fun encodeSyntheticH264Video(file: File, frameCount: Int) {
        val width = 128
        val height = 96
        val fps = 12
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

        val budget = EncoderFixtureBudget(30_000_000_000L)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var createdMuxer: MediaMuxer? = null
        var encoderStarted = false
        var muxerStarted = false
        var primaryFailure: Throwable? = null
        try {
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                .also { createdMuxer = it }
            var track = -1
            val info = MediaCodec.BufferInfo()

            fun drain(expectEnd: Boolean, frame: Int) {
                val phase = if (expectEnd) "drain EOS" else "drain output"
                var lastStatus: Int? = null
                repeat(500) {
                    val index = encoder.dequeueOutputBuffer(info, budget.waitUs(phase, frame, 20_000L, lastStatus))
                    lastStatus = index
                    budget.check(phase, frame, index)
                    when (index) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> if (!expectEnd) return
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted)
                            track = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        else -> if (index >= 0) {
                            val encoded = requireNotNull(encoder.getOutputBuffer(index))
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0) {
                                check(muxerStarted && track >= 0)
                                encoded.position(info.offset)
                                encoded.limit(info.offset + info.size)
                                muxer.writeSampleData(track, encoded, info)
                            }
                            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            encoder.releaseOutputBuffer(index, false)
                            budget.check(phase, frame, index)
                            if (end) return
                        }
                    }
                }
                error("Synthetic video encoder did not reach EOS: phase=$phase, frame=$frame, lastCodecStatus=$lastStatus")
            }

            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            encoderStarted = true
            for (frame in 0 until frameCount) {
                val slot = awaitFixtureInput(budget, "frame input", frame, encoder::dequeueInputBuffer) {
                    drain(false, frame)
                }
                requireNotNull(encoder.getInputImage(slot)).use {
                    fillColour(it, (frame / fps) % 2 == 0)
                }
                encoder.queueInputBuffer(slot, 0, width * height * 3 / 2,
                    frame.toLong() * 1_000_000L / fps, 0)
                drain(false, frame)
            }
            val eos = awaitFixtureInput(budget, "EOS input", frameCount, encoder::dequeueInputBuffer) {
                drain(false, frameCount)
            }
            encoder.queueInputBuffer(eos, 0, 0, frameCount.toLong() * 1_000_000L / fps,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true, frameCount)
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            var retainedFailure = primaryFailure
            fun cleanUp(action: () -> Unit) {
                try {
                    action()
                } catch (failure: Throwable) {
                    val first = retainedFailure
                    if (first == null) retainedFailure = failure
                    else if (first !== failure) first.addSuppressed(failure)
                }
            }
            val muxer = createdMuxer
            if (muxer != null) {
                if (muxerStarted) cleanUp { muxer.stop() }
                cleanUp { muxer.release() }
            }
            cleanUp { encoder.stopAndRelease(encoderStarted) }
            if (primaryFailure == null) retainedFailure?.let { throw it }
        }
    }

    private fun fillColour(image: Image, red: Boolean) {
        val values = if (red) listOf(76, 85, 255) else listOf(29, 255, 107)
        image.planes.forEachIndexed { index, plane ->
            val columns = if (index == 0) image.width else image.width / 2
            val rows = if (index == 0) image.height else image.height / 2
            for (row in 0 until rows) for (column in 0 until columns) {
                plane.buffer.put(row * plane.rowStride + column * plane.pixelStride,
                    values[index].toByte())
            }
        }
    }
}
