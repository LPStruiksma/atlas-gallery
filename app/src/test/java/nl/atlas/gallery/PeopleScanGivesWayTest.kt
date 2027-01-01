package nl.atlas.gallery

import android.app.Application
import android.graphics.Bitmap
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.BoundedFaceFrame
import nl.atlas.gallery.featureface.FaceBatchResult
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceEmbeddingReservation
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceInferenceReservation
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.work.PeopleScanRunPlan
import nl.atlas.gallery.featureface.work.PeopleScanRunPlan.Decision
import nl.atlas.gallery.featureface.work.PeopleScanSession
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.PeopleVisualScanStep
import nl.atlas.gallery.featureface.work.PeopleWorkStage
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featureface.work.runPeopleScanRun
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.VisualScanResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The automatic face and scene scan gives way while someone uses Atlas: the app's own run, host and
 * index over drawn photos. The scan reads nothing meanwhile, and in the end each photo once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeopleScanGivesWayTest {
    private val context = RuntimeEnvironment.getApplication()
    private val faces = FaceIndexStore(context)
    /** The photos read, in order. */
    private val reads = Collections.synchronizedList(ArrayList<String>())
    /** How many photos had been read each time the groups were asked for. */
    private val groupings = ArrayList<Int>()
    private var beforeRead: () -> Unit = {}

    private val host = PeopleDiscoveryHost(
        store = faces,
        photoGrantCurrent = { true }, photoGrantToken = { "synthetic-full-grant" },
        inferenceFactory = { SameFace },
        readerFor = {
            FaceFrameReader { lease, _ ->
                reads += lease.media.canonicalMediaKey
                beforeRead()
                AndroidBitmapFaceFrame(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888))
            }
        },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        publishClusters = { epoch, drained -> groupings += reads.size; faces.publishClustersIfDue(epoch, drained) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = PeopleScanWorkScheduler.enqueueNextBatch(context)
            override fun later() = PeopleScanWorkScheduler.enqueueNextBatch(context, delayed = true)
            override fun cancel() = Unit
        })

    private object SameFace : OnDeviceFaceLocator {
        override fun locate(frame: BoundedFaceFrame) = listOf(FacePixelBounds(20, 20, 80, 80))
        override fun tryReserve(): FaceInferenceReservation = object : FaceEmbeddingReservation {
            override val detectorVersion = YuNetModel.DETECTOR_VERSION
            override val embedderVersion = SFaceModel.EMBEDDER_VERSION
            override fun locate(frame: BoundedFaceFrame) = SameFace.locate(frame)
            override fun detectAndEmbed(frame: BoundedFaceFrame) = locate(frame).map {
                FaceEmbeddedDetection(it, FloatArray(SFaceModel.DIMENSION) { axis -> if (axis == 0) 1f else 0f }) }
            override fun close() = Unit
        }
    }

    @After fun close() {
        AtlasInUse.left()
        PeopleScanWorkRuntime.clear()
        faces.close()
    }

    private fun turnOn() = host.start("gallery", MediaRecordFaceView((1L..PHOTOS).map { id ->
        MediaRecord(id, "content://media/external_primary/images/media/$id", "synthetic-$id",
            "DCIM/Synthetic/", sizeBytes = 1_000L + id, takenAtMillis = 1_600_000_000_000L + id * 60_000L,
            isVideo = false, durationMillis = 0L, modifiedAtSeconds = 1_700_000_000L,
            volumeName = "external_primary", providerVersion = "synthetic-provider", generationModified = id,
            widthPixels = 480, heightPixels = 360)
    }))

    private fun TestScope.plan(maxRunMs: Long = PeopleScanRunPlan.MAX_RUN_MS) = PeopleScanRunPlan(maxRunMs) { currentTime }

    private fun assertEveryPhotoReadOnceAndGrouped() {
        assertEquals(PHOTOS.toInt(), reads.size)
        assertEquals(PHOTOS.toInt(), reads.toSet().size)
        assertEquals(PHOTOS.toInt(), groupings.last())
        val review = checkNotNull(faces.peopleReview(checkNotNull(faces.activeEpoch())))
        assertEquals(PHOTOS.toInt(), review.clusters.unknownClusters.single().members.size)
    }

    @Test fun waitsForTheUserAndThenScansEverything() = runTest {
        turnOn()
        var used = true
        val run = async { runPeopleScanRun(context, plan(), { true }, inUse = { used }) { false } }
        advanceTimeBy(60_000)
        assertEquals(emptyList<String>(), reads.toList())
        assertEquals(PeopleWorkStage.GIVES_WAY, PeopleWorkStage.now)
        used = false
        assertEquals(Decision.STOP, run.await())
        assertEveryPhotoReadOnceAndGrouped()
        assertEquals(PeopleWorkStage.IDLE, PeopleWorkStage.now)
    }

    @Test fun aTouchInTheMiddleEndsTheBatchAfterThePhotoItIsOn() = runTest {
        turnOn()
        var used = false
        beforeRead = { if (reads.size == 3) used = true }
        val run = async { runPeopleScanRun(context, plan(), { true }, inUse = { used }) { false } }
        advanceTimeBy(60_000)
        assertEquals("the photo it was on is finished, no other begun", 3, reads.size)
        assertEquals("nothing is grouped beside the user", emptyList<Int>(), groupings)
        used = false
        assertEquals(Decision.STOP, run.await())
        assertEveryPhotoReadOnceAndGrouped()
    }

    /** The app's own answer to "in use", as the worker asks it. */
    @Test fun theWorkerAsksWhetherAtlasIsUsed() = runTest {
        turnOn()
        val waitedFor = CompletableDeferred<Unit>()
        val user = launch { AtlasInUse.during { waitedFor.await() } }
        runCurrent()
        val run = async { runPeopleScanRun(context, plan(), { true }) { false } }
        advanceTimeBy(60_000)
        assertEquals(emptyList<String>(), reads.toList())
        waitedFor.complete(Unit)
        user.join()
        assertEquals(Decision.STOP, run.await())
        assertEveryPhotoReadOnceAndGrouped()
    }

    @Test fun longUseHandsOverBeforeTheLimitOfOneRun() = runTest {
        turnOn()
        val decision = runPeopleScanRun(context, plan(), { true }, inUse = { true }) { false }
        assertEquals(Decision.ENQUEUE_NOW, decision)
        assertTrue("$currentTime", currentTime in PeopleScanRunPlan.MAX_RUN_MS..PeopleScanRunPlan.MAX_RUN_MS + 1_000)
        assertEquals(emptyList<String>(), reads.toList())
    }

    @Test fun aWaitingRunStillStopsAtOnce() = runTest {
        turnOn()
        var stopped = false
        val run = async { runPeopleScanRun(context, plan(), { true }, inUse = { true }) { stopped } }
        advanceTimeBy(10_000)
        assertFalse(run.isCompleted)
        stopped = true
        advanceTimeBy(1_000)
        assertTrue(run.isCompleted)
        assertEquals(Decision.STOP, run.await())
        assertEquals(emptyList<String>(), reads.toList())
    }

    /** The scene step, after the faces, has the same guard before each of its photos. */
    @Test fun theSceneStepGivesWayToo() = runTest {
        turnOn()
        val session = checkNotNull(PeopleScanWorkRuntime.acquire(context))
        var used = false
        var sceneSteps = 0
        val allowed = ArrayList<Boolean>()
        val ended = ArrayList<Pair<FaceBatchResult, VisualScanResult?>>()
        PeopleScanWorkRuntime.installForOptedInHost {
            object : PeopleScanSession by session {
                override val visualStage = PeopleVisualScanStep { canContinue ->
                    sceneSteps++
                    allowed += canContinue()
                    used = true
                    allowed += canContinue()
                    null
                }
                override fun afterBatch(result: FaceBatchResult, visual: VisualScanResult?) { ended += result to visual }
                override fun close() = Unit
            }
        }
        val first = runPeopleScanBatch(context, { true }, inUse = { used }) { false }
        assertNotNull(first)
        assertEquals(listOf(true, false), allowed)
        assertEquals(listOf(FaceBatchStop.IN_USE), ended.map { it.first.stop })
        val read = reads.size
        assertTrue(read > 0)
        runPeopleScanBatch(context, { true }, inUse = { used }) { false }
        assertEquals("neither a photo nor the scene step while in use", read to 1, reads.size to sceneSteps)
        // Scan now, which the user started, asks nobody.
        AtlasInUse.touched()
        used = false
        runPeopleScanBatch(context, { true }) { false }
        assertTrue(reads.size > read)
        session.close()
    }

    private companion object { const val PHOTOS = 20L }
}
