package nl.atlas.gallery

import android.app.Application
import android.graphics.Bitmap
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.work.PeopleScanRunPlan
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featureface.work.runPeopleScanRun
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2344: the app's own background run, host and index over drawn photos. Faces first; then, for
 * somebody who has a name and a Story, one closer look at each photo that the Story shows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StoryEyesScanTest {
    private val context = RuntimeEnvironment.getApplication()
    private val faces = FaceIndexStore(context)
    private val reads = Collections.synchronizedList(ArrayList<String>())
    private val closer = FaceEyes(.3f, .35f, .5f, .45f)
    private var eyesLooked = 0
    /** One batch on its own, outside a run: what the host asks for after it is only counted. */
    private var alone = false
    private var askedNext = 0
    private var askedLater = 0
    private var onLook: () -> FaceEyesLook = { FaceEyesLook.Found(closer) }
    private val mila = PersonKey("native-mila")

    private val pipeline = FaceEmbeddingPipeline(YuNetModel.DETECTOR_VERSION, SFaceModel.EMBEDDER_VERSION,
        eyesOnly = { _, _, _ -> eyesLooked++; onLook() }) {
        listOf(FaceEmbeddedDetection(FacePixelBounds(20, 20, 80, 80), FloatArray(SFaceModel.DIMENSION) { axis -> if (axis == 0) 1f else 0f },
            FaceQuality(.8f, belowSizeFloor = false), FaceEyes(.3f, .4f, .5f, .4f)))
    }

    private val host = PeopleDiscoveryHost(
        store = faces,
        photoGrantCurrent = { true }, photoGrantToken = { "synthetic-full-grant" },
        inferenceFactory = { pipeline },
        readerFor = {
            FaceFrameReader { lease, _ ->
                reads += lease.media.canonicalMediaKey
                AndroidBitmapFaceFrame(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888))
            }
        },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() { if (alone) askedNext++ else PeopleScanWorkScheduler.enqueueNextBatch(context) }
            override fun later() { if (alone) askedLater++ else PeopleScanWorkScheduler.enqueueNextBatch(context, delayed = true) }
            override fun cancel() = Unit
        })

    @After fun close() {
        AtlasInUse.left()
        PeopleScanWorkRuntime.clear()
        faces.close()
    }

    /** Eight photos in each of three years. */
    private val photos = (2019..2021).flatMap { year -> (1..8).map { day -> year to day } }.mapIndexed { at, (year, day) ->
        MediaRecord(at + 1L, "content://media/external_primary/images/media/${at + 1}", "synthetic-$at",
            "DCIM/Synthetic/", sizeBytes = 1_000L + at,
            takenAtMillis = LocalDate.of(year, 5, day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            isVideo = false, durationMillis = 0L, modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
            providerVersion = "synthetic-provider", generationModified = at + 1L, widthPixels = 480, heightPixels = 360,
            dateSource = MediaDateSource.TAKEN)
    }

    private suspend fun TestScope.scan(inUse: () -> Boolean = { false }) =
        runPeopleScanRun(context, PeopleScanRunPlan { currentTime }, { true }, inUse = inUse) { false }

    private fun stored() = checkNotNull(faces.servedPersonYears(checkNotNull(faces.activeEpoch()), mila)).faces

    private fun name() {
        val review = checkNotNull(host.reviewState(checkNotNull(faces.activeEpoch())))
        assertTrue(host.review(PeopleClusterReviewCommand(review,
            PeopleReviewAction.NameCluster(review.clusters.unknownClusters.single().id, mila, "Mila"))))
    }

    @Test fun aStoryGetsItsEyesAfterTheFacesAndNothingElseIsReadAgain() = runTest {
        host.start("gallery", MediaRecordFaceView(photos))
        scan()
        assertEquals(photos.size, reads.size)
        assertEquals("nobody has a name, so nobody has a Story", 0, eyesLooked)
        name()
        reads.clear()
        scan()
        assertEquals("three photos for each of three years", 9, reads.size)
        assertEquals(9, reads.toSet().size)
        assertEquals(9, eyesLooked)
        assertEquals(9, host.storyEyesFound)
        val (done, rest) = stored().partition { it.eyesSettled }
        assertEquals(reads.toSet(), done.map { it.media.key }.toSet())
        assertTrue(done.all { it.eyes?.packed() == closer.packed() })
        assertEquals(15, rest.size)
        scan()
        assertEquals("done is done", 9, reads.size)
    }

    @Test fun aManualScanAndSomebodyWhoUsesAtlasKeepItWaiting() = runTest {
        host.start("gallery", MediaRecordFaceView(photos))
        scan()
        name()
        reads.clear()
        alone = true
        runPeopleScanBatch(context, { true }, manualForeground = true) { false }
        assertEquals("Scan now, perhaps unplugged, does only what was asked for", 0, reads.size)
        askedNext = 0
        runPeopleScanBatch(context, { true }) { false }
        assertEquals("one photo in a batch", 1, reads.size)
        assertEquals("and the next batch right after it", 1, askedNext)
        // Somebody takes up the phone during the second look.
        var used = false
        onLook = { used = true; FaceEyesLook.Found(closer) }
        repeat(3) { runPeopleScanBatch(context, { true }, inUse = { used }) { false } }
        assertEquals(2, reads.size)
        assertEquals("the one that was being looked at is looked at again", 1, host.storyEyesFound)
        used = false
        alone = false
        onLook = { FaceEyesLook.Found(closer) }
        scan()
        assertEquals(9, host.storyEyesFound)
        assertEquals(10, reads.size)
    }
}
