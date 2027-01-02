package nl.atlas.gallery.featureface.onnx

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.Executors
import java.util.Random
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceDiscoveryContract
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceEyesLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the bundled YuNet model on ONNX Runtime in the emulator. Inputs are generated
 * (flat colour and seeded noise), never real photos. Positive detections are covered by
 * the JVM decoder tests on synthetic tensors.
 */
@RunWith(AndroidJUnit4::class)
class OnnxFaceDetectorTest {
    private val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets

    private fun flat(width: Int, height: Int, color: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test
    fun bundledModelLoadsFromAssetsAndFindsNoFaceInAFlatFrame() {
        OnnxFaceDetector.fromAssets(assets).use { detector ->
            assertEquals(YuNetModel.DETECTOR_VERSION, detector.detectorVersion)
            val frame = flat(960, 720, Color.GRAY)
            assertTrue(detector.detect(frame).isEmpty())
            assertTrue(detector.detectFaces(flat(540, 960, Color.WHITE)).isEmpty())
            frame.recycle()
        }
    }

    @Test
    fun noiseFrameStaysWithinTheFrameAndTheFaceCap() {
        val random = Random(402)
        val frame = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(800 * 600) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
        frame.setPixels(pixels, 0, 800, 0, 0, 800, 600)
        OnnxFaceDetector.fromAssets(assets, scoreThreshold = 0.3f).use { detector ->
            val boxes = detector.detect(frame)
            assertTrue(boxes.size <= FaceDiscoveryContract.MAX_FACES_PER_IMAGE)
            boxes.forEach { assertTrue(it.left >= 0 && it.top >= 0 && it.right <= 800 && it.bottom <= 600 && it.left < it.right && it.top < it.bottom) }
        }
        frame.recycle()
    }

    /** Degrees, in a photo of 480 x 640. */
    private fun tiltOf(eyes: FaceEyes): Double =
        Math.toDegrees(Math.atan2(((eyes.leftY - eyes.rightY) * 640).toDouble(), ((eyes.leftX - eyes.rightX) * 480).toDouble()))

    /** #2344: the real model on a drawn head: how far it is tilted, and that it says nothing when it cannot know. */
    @Test
    fun aCloserLookFindsTheTiltOfAHead() {
        val near = Bitmap.createBitmap(YuNetModel.INPUT_SIZE, YuNetModel.INPUT_SIZE, Bitmap.Config.ARGB_8888)
        OnnxFaceDetector.fromAssets(assets).use { detector ->
            fun look(head: DrawnHead) = head.photo(480, 640).let { photo ->
                try { detector.eyesOf(head.box(480, 640), photo, near) { true } } finally { photo.recycle() }
            }
            for ((at, tilt) in listOf(-26f, -18f, -9f, 0f, 7f, 14f, 22f, 26f).withIndex()) {
                val head = DrawnHead(200f + at * 10, 260f + at * 10, 130f + at * 18, tilt, hue = at * 37f)
                val eyes = (look(head) as? FaceEyesLook.Found)?.eyes ?: error("no eyes at $tilt degrees: ${look(head)}")
                assertEquals("a head of ${head.height} pixels", tilt.toDouble(), tiltOf(eyes), 4.0)
                // The middle of the eyes: a little above the middle of the head, along the head.
                val above = Math.hypot(((eyes.rightX + eyes.leftX) / 2 * 480 - head.x).toDouble(), ((eyes.rightY + eyes.leftY) / 2 * 640 - head.y).toDouble())
                assertEquals("a head of ${head.height} pixels", 0.13, above / head.size, 0.05)
            }
            assertEquals("a face without eyes", FaceEyesLook.Unsure, look(DrawnHead(230f, 290f, 184f, 7f, DrawnHead.Look.NO_EYES)))
            // Half a face: whether its looks agree differs per device. It says nothing, or how the head is tilted.
            when (val profile = look(DrawnHead(230f, 290f, 184f, 7f, DrawnHead.Look.PROFILE))) {
                is FaceEyesLook.Found -> assertEquals("a head seen from the side", 7.0, tiltOf(profile.eyes), 4.0)
                else -> assertEquals(FaceEyesLook.Unsure, profile)
            }
        }
        near.recycle()
    }

    @Test
    fun asyncLocatorRunsOffTheCallerAndReleasesItsSlot() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            OnnxFaceDetector.fromAssets(assets).use { detector ->
                val locator = detector.asyncLocator(executor)
                val frame = AndroidBitmapFaceFrame(flat(640, 480, Color.DKGRAY))
                frame.use {
                    val reservation = checkNotNull(locator.tryReserve())
                    reservation.use { assertTrue(it.locate(frame).isEmpty()) }
                }
                assertTrue(locator.canStart())
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun tamperedModelBytesAreRefusedBeforeTheRuntime() {
        val bytes = assets.open(YuNetModel.ASSET_PATH).use { it.readBytes() }
        bytes[100] = (bytes[100].toInt() xor 0x55).toByte()
        try {
            OnnxFaceDetector.fromModelBytes(bytes)
            fail("tampered model must not load")
        } catch (_: FaceModelIntegrityFailure) {
        }
    }
}
