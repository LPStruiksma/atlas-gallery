package nl.atlas.gallery

import android.app.Application
import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.ScanRunLog
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featureface.work.runPeopleScanRun
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.ImageEmbedder
import nl.atlas.gallery.featurevisual.VisualKeyframe
import nl.atlas.gallery.featurevisual.VisualVideoFrames
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * #2608: a whole run of the scene index, with the real host, stores and worker
 * batch over an invented library; only the decoder and the model are replaced.
 * The faces are done, so a batch is one visual step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SceneIndexRunTest {
    private val context = RuntimeEnvironment.getApplication()
    private val faces = FaceIndexStore(context)
    private val visual = VisualIndexStore(context)
    /** What the last batch decoded, by media id. */
    private val decoded = ArrayList<Long>()
    private var refused = -1L
    private var nextBatches = 0
    /** A whole worker execution, which answers the host's "next" itself. */
    private var inRun = false

    private fun record(id: Long): MediaRecord {
        val video = id % 10 == 3L
        return MediaRecord(id, "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
            "synthetic-$id", "DCIM/Synthetic/", sizeBytes = 1_000L + id,
            takenAtMillis = 1_600_000_000_000L + id * 60_000L, isVideo = video,
            durationMillis = if (video) 4_000L else 0L, modifiedAtSeconds = 1_700_000_000L,
            volumeName = "external_primary", providerVersion = "synthetic-provider",
            generationModified = id, widthPixels = 480, heightPixels = 360)
    }

    private val host = PeopleDiscoveryHost(store = faces, visualStore = visual,
        visualModelVersion = "synthetic-visual-v1", visualDimension = 4,
        photoGrantCurrent = { true }, photoGrantToken = { "images+videos" },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no faces left") } },
        visualEmbedderFactory = { object : ImageEmbedder {
            override val modelVersion = "synthetic-visual-v1"
            override val dimension = 4
            override fun embed(bitmap: Bitmap) = floatArrayOf(1f, 0f, 0f, 0f)
            override fun close() = Unit
        } },
        visualDecoderFor = { directory -> { media ->
            val id = directory.authorizedUri(FaceMediaKey(media.key, media.revision)).substringAfterLast('/').toLong()
            decoded += id
            if (id == refused) throw SecurityException("synthetic refusal")
            picture()
        } },
        visualVideoFramesFor = { directory -> { media ->
            decoded += directory.authorizedUri(FaceMediaKey(media.key, media.revision)).substringAfterLast('/').toLong()
            VisualVideoFrames.Sampled(listOf(VisualKeyframe(0L, picture())))
        } },
        // The elapsed time stands still: a step ends on its eight items, not on this machine's speed.
        clockElapsedMs = { 0L },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() {
                nextBatches++
                if (inRun) PeopleScanWorkScheduler.enqueueNextBatch(context)
            }
            override fun later() = Unit
            override fun cancel() = Unit
        })

    private fun picture() = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    private fun start(size: Long) {
        host.start("gallery-0", MediaRecordFaceView((1L..size).map(::record)))
        faces.writableDatabase.execSQL("UPDATE catalog SET state='processed'")
        assertTrue(host.setVisualIndex(true))
    }

    private fun batch(): List<Long> {
        decoded.clear()
        runBlocking { runPeopleScanBatch(context, thermalAllowed = { true }) { false } }
        return decoded.toList()
    }

    private fun queued() = visual.readableDatabase
        .rawQuery("SELECT COUNT(*) FROM catalog WHERE state<>'processed'", null)
        .use { it.moveToFirst(); it.getInt(0) }

    @After fun close() {
        PeopleScanWorkRuntime.clear()
        faces.close()
        visual.close()
    }

    @Test fun everyStepDoesEightPhotosWhileVideosWait() {
        // Two hundred videos: three of the old windows of 64.
        start(2_000)
        val (videos, photos) = (2_000L downTo 1L).partition { it % 10 == 3L }
        for ((step, expected) in photos.chunked(8).withIndex()) {
            val asked = nextBatches
            assertEquals("step $step", expected, batch())
            assertTrue("step $step asks for the next one at once", nextBatches > asked)
        }
        for (video in videos) assertEquals(listOf(video), batch())
        assertEquals(0, queued())
        assertEquals(emptyList<Long>(), batch())
    }

    /** #2610: the record the diagnostics print. */
    @Test fun theRunSaysWhatItDid() {
        start(60)
        val log = ScanRunLog(File(context.cacheDir, "scan_log"))
        inRun = true
        runBlocking { runPeopleScanRun(context, thermalAllowed = { true }, log = log) { false } }
        assertEquals(0, queued())
        val line = log.lines().single().second
        assertTrue(line, line.contains("in 1 run and 14 batches · scenes 60 in "))
        assertTrue(line, line.contains("ended: nothing left to do"))
        runBlocking { runPeopleScanRun(context, thermalAllowed = { true }, log = log, stopCode = { 6 }) { true } }
        val after = log.lines().single().second
        assertTrue(after, after.contains("in 2 runs") && after.contains("went on after nothing left to do 1x"))
        assertTrue(after, after.contains("ended: stopped by Android (code 6)"))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { runPeopleScanRun(context, thermalAllowed = { error("synthetic") }, log = log) { false } }
        }
        val failed = log.lines().single().second
        assertTrue(failed, failed.contains("ended: an error (java.lang.IllegalStateException)"))
    }

    @Test fun aRefusedPhotoDoesNotHoldTheOthers() {
        start(60)
        refused = 55
        assertEquals("the step ends on the refused photo", listOf(60L, 59L, 58L, 57L, 56L, 55L), batch())
        // Nothing of it was kept, and the refused one has stepped aside.
        assertEquals(listOf(60L, 59L, 58L, 57L, 56L, 54L, 52L, 51L), batch())
        repeat(20) { batch() }
        assertEquals("only the refused photo is left", 1, queued())
        refused = -1
        assertEquals(listOf(55L), batch())
        assertEquals(0, queued())
    }
}
