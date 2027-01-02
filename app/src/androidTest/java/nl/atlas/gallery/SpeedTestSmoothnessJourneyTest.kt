package nl.atlas.gallery

import android.content.ContentValues
import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitInputBuffer
import nl.atlas.gallery.testkit.closeTestClip
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * SPEED-TEST-4 (#2156): the v4 screens (People, a person page, Stories)
 * follow the five; each runs or says why not (a fresh emulator has no named
 * person). One synthetic video lets `video_first_frame` measure; the other v4
 * rows (refresh, Find similar, heap peak) must each be a number or a reason.
 *
 * Version 5 (#2689): Back from a photo, quick swipes and Backs, zoom, a video, the editor, the date
 * scrubber, Search, albums and the pages of Collections, each with how long the screen took to answer.
 *
 * The whole report is written to the UI-evidence folder
 * (`feel1-phone-speed-test.txt`) and logged on `ATLAS_SCALE`.
 * Synthetic, locally drawn MediaStore pictures only; removed after the test.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTestSmoothnessJourneyTest {
    // Enough tiles that a fling travels (the journey needs 40), mixed shapes for the ratio rows.
    // The one clip is always the newest item: the pinch journey leaves one item per row, so the viewer
    // journeys must pass it over to reach a photo (#2316). The scanner drops DATE_TAKEN on a PNG, so a
    // photo's name carries its date: otherwise the order depends on the second each file was made in.
    private val photos = SyntheticHeaderFixtures(
        sizes = List(90) { if (it % 3 == 0) 120 to 90 else if (it % 3 == 1) 90 to 120 else 100 to 100 },
        folderOf = { "ATLAS-Feel-1861" },
        nameOf = { step, taken ->
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date(taken))
            "IMG_${stamp}_FEEL_1861_$step.png"
        },
        takenOf = { step, now -> now - step * 60_000L }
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

    private val video = SyntheticVideo()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(freshPicturesPrefs)
        .around(photos).around(video).around(compose)

    @Test fun speedTestReportsFiveSmoothnessRows() = withAnimatorScale("1") {
        compose.runOnIdle { SpeedTestSession.resetForTest() }
        compose.awaitThat("Pictures shown") { compose.exists(hasTestTag("atlas-nav-photos")) }
        compose.awaitThat("Pictures header menu") { compose.exists(hasTestTag("atlas-header-more")) }
        compose.tap(hasTestTag("atlas-header-more"))
        // The overflow menu is a separate window.
        compose.awaitThat("overflow menu open") { compose.exists(hasTestTag("atlas-library-status")) }
        compose.tap(hasTestTag("atlas-library-status"))
        compose.awaitThat("Settings open") { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.openSettingsPages("atlas-settings-help", "atlas-settings-speed", "atlas-settings-speed-test")

        compose.awaitThat("speed test finished", 900_000L) {
            SpeedTestSession.state.value.let { it.report != null || it.failed != null }
        }
        val state = SpeedTestSession.state.value
        assertNull("speed test stopped: ${state.failed}", state.failed)
        val report = requireNotNull(state.report)
        Log.i("ATLAS_SCALE", "feel1-phone report\n$report")
        println("ATLAS_SCALE feel1-phone report\n$report")
        writeUiEvidenceFile("feel1-phone-speed-test.txt", report.toByteArray())

        val lines = report.lines()
        val firstSteps = lines.filter { " · " in it }.take(SpeedTestSteps.feelSteps.size)
        assertEquals(SpeedTestSteps.feelSteps, firstSteps.map { it.substringBefore(" · ") })
        fun row(id: String) = requireNotNull(lines.firstOrNull { it.startsWith("$id · ") }) { "no row for $id in:\n$report" }
        fun measured(row: String) = row.contains(" frames · ") && " janky " in row &&
            listOf("p50 ", "p90 ", "p99 ").all { it in row }
        // The original five, unchanged, and the open sheet (#142): each measured, with the display mode on its line.
        for (id in SpeedTestSteps.feelSteps.take(6)) {
            val r = row(id)
            assertTrue("$id did not run: $r\n$report", measured(r))
            assertTrue("$id has no display mode: $r", " mode " in r)
        }
        val fling = row(SpeedTestSteps.FEEL_GRID_FLING)
        assertTrue(fling, "startup work during the first fling: " in fling)
        assertTrue(fling, measured(fling.substringAfter("settled repeat: ", "")) ||
            fling.substringAfter("settled repeat unavailable: ", "").isNotBlank())
        // People and Stories open on any library; the person page needs a named person.
        for (id in listOf(SpeedTestSteps.FEEL_PEOPLE_TAB, SpeedTestSteps.FEEL_STORIES)) {
            val r = row(id)
            assertTrue("$id did not run: $r\n$report", measured(r))
        }
        row(SpeedTestSteps.FEEL_PERSON_PAGE).let { r ->
            assertTrue("person page neither ran nor said why: $r",
                measured(r) || Regex("skipped \\(no named people on the People page; People shown after \\d+ ms\\)")
                    .containsMatchIn(r))
        }
        // #2689: every step that uses the screen says how long the finger waited for it.
        for (id in SpeedTestSteps.feelSteps.drop(9)) {
            val r = row(id)
            assertTrue("$id did not run: $r\n$report", measured(r))
            assertTrue("$id has no answers: $r", "answer on screen: " in r)
        }
        assertTrue("no answers over all steps:\n$report", lines.any {
            it.startsWith("Waiting for the screen, all smoothness steps: ") && " moves: " in it && "slowest: " in it })
        // #2580: the run's last look is at its own memory, and the dump it takes for that is gone.
        val memory = report.substringAfter("What fills the Java heap after the run: ", "")
        assertTrue("the heap was not read:\n$report",
            Regex("^\\d+\\.\\d MB in \\d+ objects, the largest first\n").containsMatchIn(memory) && "a dump of " in memory)
        assertFalse(heapDumpFile(InstrumentationRegistry.getInstrumentation().targetContext).exists())
        assertTrue("first video frame not measured:\n$report", row(SpeedTestSteps.VIDEO_FIRST_FRAME).contains("median "))
        for (id in listOf(SpeedTestSteps.LIBRARY_REFRESH, SpeedTestSteps.FIND_SIMILAR)) {
            val r = row(id)
            assertTrue("$id neither measured nor skipped with a reason: $r",
                r.contains("median ") || Regex("skipped \\(.+\\)").containsMatchIn(r))
        }
        assertTrue("library refresh says which path it took: ${row(SpeedTestSteps.LIBRARY_REFRESH)}",
            row(SpeedTestSteps.LIBRARY_REFRESH).let { "generation delta" in it || "fallback" in it || "skipped (" in it })
        assertTrue("no heap peak breakdown:\n$report", lines.any { it.startsWith("Heap peak during this run: ") &&
            "thumbnails " in it && "inventory " in it })
        assertTrue("report header: $report", report.startsWith(SpeedTestReport.HEADER))
        assertTrue("Settings not reopened:\n$report", "Smoothness run: Settings reopened" in report)
        // The run hands the screen back on Settings, where the report and Copy are.
        compose.awaitThat("the Speed page again") { compose.exists(hasTestTag("atlas-settings-speed-screen")) }
        compose.onNodeWithTag("atlas-settings-speed-test-copy").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("feel1-phone-speed-test-done.png")
    }

    /** One 3 s synthetic H.264 clip in MediaStore for the test, removed after it. */
    private class SyntheticVideo : ExternalResource() {
        private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
        private var uri: Uri? = null

        override fun before() {
            val file = File.createTempFile("speed-2156-", ".mp4", context.cacheDir)
            try {
                encode(file)
                val resolver = context.contentResolver
                val inserted = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "VID_SPEED_2156.mp4")
                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-Speed-2156")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }))
                uri = inserted
                requireNotNull(resolver.openOutputStream(inserted)).use { out -> file.inputStream().use { it.copyTo(out) } }
                check(resolver.update(inserted, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null) == 1)
            } finally {
                file.delete()
            }
        }

        override fun after() {
            uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            uri = null
        }

        /** 30 frames at 10 fps, one flat colour (the HiddenItemsJourneyTest encoder contract). */
        private fun encode(file: File) {
            val frames = 30
            val fps = 10
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIDE, SIDE)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerStarted = false
            var encoderStarted = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            fun drain(ending: Boolean) {
                repeat(1_000) {
                    val output = encoder.dequeueOutputBuffer(info, 20_000L)
                    if (output == MediaCodec.INFO_TRY_AGAIN_LATER && !ending) return
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxerStarted)
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (output >= 0) {
                        val buffer = requireNotNull(encoder.getOutputBuffer(output))
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(output, false)
                        if (eos) return
                    }
                }
                error("Synthetic video encoder did not reach EOS")
            }
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                encoderStarted = true
                for (frame in 0..frames) {
                    val input = encoder.awaitInputBuffer("frame $frame") { drain(false) }
                    if (frame == frames) {
                        encoder.queueInputBuffer(input, 0, 0, frame.toLong() * 1_000_000L / fps,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        requireNotNull(encoder.getInputImage(input)).use(::fill)
                        encoder.queueInputBuffer(input, 0, SIDE * SIDE * 3 / 2, frame.toLong() * 1_000_000L / fps, 0)
                    }
                    drain(frame == frames)
                }
            } finally {
                closeTestClip(muxer, muxerStarted, encoder, encoderStarted)
            }
        }

        private fun fill(image: Image) {
            val value = byteArrayOf(170.toByte(), 128.toByte(), 40.toByte())
            image.planes.forEachIndexed { index, plane ->
                val side = if (index == 0) SIDE else SIDE / 2
                for (row in 0 until side) for (col in 0 until side) {
                    plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value[index])
                }
            }
        }

        companion object { const val SIDE = 64 }
    }
}
