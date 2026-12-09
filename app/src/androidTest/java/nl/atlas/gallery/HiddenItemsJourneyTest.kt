package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import java.io.File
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
 * HIDE-1 (#585) at S24+ size, on three generated PNGs and one generated MP4.
 * Selection More → Hide removes a photo and video from Photos, the files never
 * move, a fresh Activity launch still excludes both, Albums → Hidden lists both,
 * and multi-Unhide plus viewer Hide/Undo restore them across a second relaunch.
 * Screenshots go to the emulator-only UI-evidence folder, one set per theme.
 */
abstract class HiddenItemsJourney(private val dark: Boolean) {
    private val fixtures = HideFixtures()
    private val compose = createEmptyComposeRule()
    private val theme = if (dark) "dark" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark)).around(fixtures).around(compose)

    @Test fun hideFromSelectionAndViewerThenFindAndUnhideInHidden() {
        val ids = fixtures.ids
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitWindowSettled()
            awaitNode(hasTestTag("atlas-nav-photos"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[3]}"))
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-timeline-grid")
                .performScrollToNode(hasTestTag("atlas-timeline-media-${ids[0]}"))

            // 1. Select two items, More → Hide.
            compose.onNodeWithTag("atlas-timeline-media-${ids[0]}").performTouchInput { longClick() }
            awaitNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
            compose.tap(hasTestTag("atlas-timeline-media-${ids[1]}"))
            awaitNode(hasTestTag("atlas-selection-count") and hasText("2 selected"))
            compose.tap(hasTestTag("atlas-selection-more"))
            awaitNode(hasTestTag("atlas-selection-hide"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-selection-more-$theme.png")
            compose.tap(hasTestTag("atlas-selection-hide"))

            // Both leave Photos at once; the other two stay; no file moved or was deleted.
            compose.awaitThat("hidden items leave Photos") {
                compose.onAllNodes(hasTestTag("atlas-timeline-media-${ids[0]}")).fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodes(hasTestTag("atlas-timeline-media-${ids[1]}")).fetchSemanticsNodes().isEmpty()
            }
            awaitNode(hasTestTag("atlas-hidden-result-undo"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[2]}"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-after-hide-$theme.png")
            fixtures.assertUnchanged()
            // Check the identities, not just the number of stored keys.
            assertEquals(ids.take(2).toSet(), storedIds())
        }

        // Destroy the first Activity and launch a new one (not just rotation).
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitWindowSettled()
            awaitNode(hasTestTag("atlas-nav-photos"))
            compose.tap(hasTestTag("atlas-nav-photos"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[2]}"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[3]}"))
            compose.onAllNodesWithTag("atlas-timeline-media-${ids[0]}").assertCountEquals(0)
            compose.onAllNodesWithTag("atlas-timeline-media-${ids[1]}").assertCountEquals(0)
            assertEquals(ids.take(2).toSet(), storedIds())
            compose.waitForIdle()
            saveUiEvidence("hidden-585-relaunch-hidden-$theme.png")

            // 2. Albums → the Hidden row (label and count, no covers) lists exactly the two.
            compose.tap(hasTestTag("atlas-nav-albums"))
            awaitNode(hasTestTag("atlas-collections-list"))
            awaitNode(hasTestTag("atlas-albums-hidden-row"), scrollIn = "atlas-collections-list")
            awaitNode(hasTestTag("atlas-albums-hidden-row"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-collections-row-$theme.png")
            compose.tap(hasTestTag("atlas-albums-hidden-row"))
            awaitNode(hasTestTag("atlas-hidden-grid"))
            compose.awaitThat("two hidden tiles") {
                compose.onAllNodes(hasTestTag("atlas-hidden-tile")).fetchSemanticsNodes().size == 2
            }
            val hiddenPhoto = hasTestTag("atlas-hidden-tile") and hasContentDescription("Hidden photo")
            val hiddenVideo = hasTestTag("atlas-hidden-tile") and hasContentDescription("Hidden video")
            awaitNode(hiddenPhoto)
            awaitNode(hiddenVideo)
            compose.waitForIdle()
            saveUiEvidence("hidden-585-filled-$theme.png")

            // 3. Long-press a tile, Unhide: the collection empties, Photos shows them again.
            compose.onNode(hiddenPhoto).performTouchInput { longClick() }
            awaitNode(hasTestTag("atlas-hidden-unhide"))
            compose.tap(hiddenVideo)
            compose.tap(hasTestTag("atlas-hidden-unhide"))
            awaitNode(hasTestTag("atlas-hidden-empty"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-empty-$theme.png")
            compose.tap(hasTestTag("atlas-hidden-back"))
            compose.tap(hasTestTag("atlas-nav-photos"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
            awaitNode(hasTestTag("atlas-timeline-media-${ids[1]}"))
            assertEquals(emptySet<Long>(), storedIds())

            // 4. Viewer More → Hide hides the open item and moves on to a neighbour.
            compose.onNodeWithTag("atlas-timeline-grid")
                .performScrollToNode(hasTestTag("atlas-timeline-media-${ids[2]}"))
            compose.tap(hasTestTag("atlas-timeline-media-${ids[2]}"))
            awaitNode(hasTestTag("atlas-viewer-more"))
            compose.tap(hasTestTag("atlas-viewer-more"))
            awaitNode(hasTestTag("atlas-viewer-hide"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-viewer-more-$theme.png")
            compose.tap(hasTestTag("atlas-viewer-hide"))
            compose.awaitThat("viewer item is hidden") {
                storedIds() == setOf(ids[2])
            }
            // The result and its Undo are visible in the full-screen viewer itself.
            awaitNode(hasTestTag("atlas-hidden-result-undo"))
            compose.waitForIdle()
            saveUiEvidence("hidden-585-viewer-undo-$theme.png")
            // 5. Undo is real: tapping it restores the item durably and in Photos.
            compose.tap(hasTestTag("atlas-hidden-result-undo"))
            compose.awaitThat("Undo restored the viewer item") {
                storedIds() == emptySet<Long>()
            }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitNode(hasTestTag("atlas-timeline-grid"))
            compose.awaitThat("undone item is back in Photos") {
                compose.exists(hasTestTag("atlas-timeline-media-${ids[2]}"))
            }
            compose.onAllNodesWithTag("atlas-timeline-media-${ids[3]}").assertCountEquals(1)
            fixtures.assertUnchanged()
        }

        // A second fresh launch also proves that Unhide and Undo persist.
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitWindowSettled()
            awaitNode(hasTestTag("atlas-nav-photos"))
            compose.tap(hasTestTag("atlas-nav-photos"))
            ids.forEach { awaitNode(hasTestTag("atlas-timeline-media-$it")) }
            assertEquals(emptySet<Long>(), storedIds())
            fixtures.assertUnchanged()
            compose.waitForIdle()
            saveUiEvidence("hidden-585-relaunch-restored-$theme.png")
        }
        val listing = shellOut("ls /data/local/tmp/atlas-ui-evidence")
        assertTrue("no hidden-585-$theme evidence on device: $listing",
            listing.lines().count { it.contains("hidden-585-") && it.contains(theme) && it.trim().endsWith(".png") } == 9)
    }

    private fun storedIds(): Set<Long>? = HiddenMediaStore(fixtures.context).use { store ->
        store.readOrNull()?.map { it.substringAfterLast('/').toLong() }?.toSet()
    }

    private fun shellOut(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
    }

    private fun awaitNode(matcher: SemanticsMatcher) =
        compose.awaitThat("a node matching $matcher") { compose.exists(matcher) }

    /** The Hidden row sits after the categories in a lazy list: scroll it in, then wait. */
    private fun awaitNode(matcher: SemanticsMatcher, scrollIn: String) {
        compose.awaitThat("$matcher reachable in $scrollIn") {
            runCatching { compose.onNodeWithTag(scrollIn).performScrollToNode(matcher) }.isSuccess
        }
        awaitNode(matcher)
    }

    private companion object {
        const val FIXTURE_PATH = "Pictures/ATLAS-Hide-Fixture/"
        const val VIDEO_PATH = "Movies/ATLAS-Hide-Fixture/"
        const val SIDE = 240
    }

    /** Three photos and one video dated three days ahead; only dedicated test rows are removed. */
    private class HideFixtures : TestRule {
        private val uris = mutableListOf<Uri>()
        val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }
        lateinit var context: Context

        override fun apply(base: Statement, description: Description): Statement =
            object : Statement() {
                override fun evaluate() {
                    val instrumentation = InstrumentationRegistry.getInstrumentation()
                    context = instrumentation.targetContext
                    listOf(Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO).forEach {
                        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                    }
                    clearGalleryInventoryCacheForTest(context)
                    reset()
                    try {
                        insertAll()
                        base.evaluate()
                    } finally {
                        reset()
                    }
                }
            }

        private fun reset() {
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(FIXTURE_PATH))
            }
            runCatching {
                context.contentResolver.delete(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(VIDEO_PATH))
            }
            context.deleteDatabase("atlas_hidden_media.db")
        }

        private fun namesIn(collection: Uri, path: String): List<String> = buildList {
            context.contentResolver.query(collection,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                arrayOf(path), null)?.use { while (it.moveToNext()) add(it.getString(0)) }
        }

        private fun relativePathOf(uri: Uri): String? =
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }

        fun assertUnchanged() {
            assertEquals(3, namesIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, FIXTURE_PATH).size)
            assertEquals(1, namesIn(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, VIDEO_PATH).size)
            uris.forEachIndexed { index, uri ->
                assertEquals(if (index == 1) VIDEO_PATH else FIXTURE_PATH, relativePathOf(uri))
                assertTrue("fixture bytes remain readable: $uri", context.contentResolver.openInputStream(uri)!!.use { it.read() >= 0 })
            }
        }

        private fun insertAll() {
            val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
            val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            repeat(4) { i ->
                val taken = noon - i * 60_000L
                if (i == 1) {
                    insertVideo(taken)
                    return@repeat
                }
                val name = "IMG_" + stamp.format(java.time.Instant.ofEpochMilli(taken)
                    .atZone(java.time.ZoneId.systemDefault())) + "_hide$i.png"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, FIXTURE_PATH)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = requireNotNull(context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create fixture $i" }
                uris += uri
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.rgb(200 - 30 * i, 80 + 25 * i, 60 + 35 * i))
                try {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    bitmap.recycle()
                }
                context.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                }, null, null)
            }
            assertUnchanged()
        }

        private fun insertVideo(taken: Long) {
            val file = File.createTempFile("hide-585-", ".mp4", context.cacheDir)
            try {
                encodeVideo(file)
                val resolver = context.contentResolver
                val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "VID_hide585.mp4")
                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, VIDEO_PATH)
                        put(MediaStore.Video.Media.DATE_TAKEN, taken)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    })).also { uris += it }
                requireNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
                check(resolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.Video.Media.DATE_TAKEN, taken)
                }, null, null) == 1)
            } finally {
                file.delete()
            }
        }
        /**
         * 3 s offline H.264 clip at 10 fps; first half cyan, second half magenta.
         * Uses the same YUV420Flexible emulator encoder contract as VS-V2 tests.
         */
        private fun encodeVideo(file: File) {
            val frames = 30
            val fps = 10
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIDE, SIDE)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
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
                for (frame in 0 until frames) {
                    var input = encoder.dequeueInputBuffer(100_000L)
                    while (input < 0) {
                        drain(false)
                        input = encoder.dequeueInputBuffer(100_000L)
                    }
                    requireNotNull(encoder.getInputImage(input)).use { fillYuv(it, frame < frames / 2) }
                    encoder.queueInputBuffer(input, 0, SIDE * SIDE * 3 / 2,
                        frame.toLong() * 1_000_000L / fps, 0)
                    drain(false)
                }
                var input = encoder.dequeueInputBuffer(100_000L)
                while (input < 0) {
                    drain(false)
                    input = encoder.dequeueInputBuffer(100_000L)
                }
                encoder.queueInputBuffer(input, 0, 0, frames.toLong() * 1_000_000L / fps,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            } finally {
                if (muxerStarted) muxer.stop()
                muxer.release()
                if (encoderStarted) encoder.stop()
                encoder.release()
            }
        }

        private fun fillYuv(image: Image, cyan: Boolean) {
            val value = if (cyan) byteArrayOf(170.toByte(), 128.toByte(), 40.toByte())
                else byteArrayOf(106.toByte(), 202.toByte(), 222.toByte())
            image.planes.forEachIndexed { index, plane ->
                val side = if (index == 0) SIDE else SIDE / 2
                for (row in 0 until side) for (col in 0 until side) {
                    plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value[index])
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class HiddenItemsLightJourneyTest : HiddenItemsJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class HiddenItemsDarkJourneyTest : HiddenItemsJourney(dark = true)
