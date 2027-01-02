package nl.atlas.gallery.featureface.onnx

import kotlin.math.cos
import kotlin.math.sin
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featureface.UnknownFaceBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #2344: a drawn-up face finder that is as short-sighted about tilted heads as YuNet was measured to
 * be: of the tilt that a head has in the picture it is given, it sees only a part.
 */
class FaceEyesFinderTest {
    private val width = 960
    private val height = 720

    private class Head(val x: Float, val y: Float, val size: Float, val tilt: Float)

    private val looks = ArrayList<FaceCloseUp>()

    private fun finder(vararg heads: Head, sees: Float = 0.7f, turn: (Int) -> Float = { 0f }) = FaceEyesFinder { view ->
        looks += view
        heads.mapNotNull { head ->
            // Where the head is in this picture: the way back of FaceCloseUp.toPhoto.
            val back = Math.toRadians(-view.tiltDegrees.toDouble())
            val dx = (head.x - view.centreX) * view.scale
            val dy = (head.y - view.centreY) * view.scale
            val x = (dx * cos(back) - dy * sin(back)).toFloat() + FaceCloseUp.MIDDLE
            val y = (dx * sin(back) + dy * cos(back)).toFloat() + FaceCloseUp.MIDDLE
            if (x !in 0f..640f || y !in 0f..640f) return@mapNotNull null
            val size = head.size * view.scale
            val seen = Math.toRadians(((head.tilt - view.tiltDegrees) * sees + turn(looks.size)).toDouble())
            fun eye(side: Int): List<Float> {
                val along = side * 0.205f * size
                val up = 0.13f * size
                return listOf((x + along * cos(seen) + up * sin(seen)).toFloat(), (y + along * sin(seen) - up * cos(seen)).toFloat())
            }
            YuNetFace(x - size / 2, y - size / 2, size, size, 0.9f,
                (eye(-1) + eye(1) + listOf(x, y, x, y, x, y)).toFloatArray())
        }
    }

    private fun box(head: Head) = UnknownFaceBox((head.x - head.size / 2) / width, (head.y - head.size / 2) / height,
        (head.x + head.size / 2) / width, (head.y + head.size / 2) / height)

    private fun tilt(eyes: FaceEyes): Double =
        Math.toDegrees(Math.atan2(((eyes.leftY - eyes.rightY) * height).toDouble(), ((eyes.leftX - eyes.rightX) * width).toDouble()))

    @Test fun turningThePictureFindsTheWholeTilt() {
        for (lean in listOf(-30f, -18f, -5f, 0f, 2f, 9f, 27f)) for (size in listOf(24f, 90f, 400f)) {
            looks.clear()
            val head = Head(480f, 360f, size, lean)
            val found = finder(head).find(box(head), width, height) as FaceEyesLook.Found
            assertEquals("$lean degrees, $size pixels", lean.toDouble(), tilt(found.eyes), 1.0)
            assertEquals(480f, (found.eyes.rightX + found.eyes.leftX) / 2 * width - 0.13f * size * sin(Math.toRadians(lean.toDouble())).toFloat(), size * 0.02f)
            assertTrue("${looks.size} looks", looks.size in 2..FaceEyesFinder.MOST_LOOKS)
            looks.forEach { assertEquals("each look is as close", FaceEyesFinder.FACE_PX, it.scale * size, 0.1f) }
        }
    }

    /** Two people cheek to cheek: everybody gets their own eyes, also when the other one is larger. */
    @Test fun theEyesAreThoseOfTheFaceThatWasAskedFor() {
        val left = Head(400f, 360f, 90f, 20f)
        val right = Head(500f, 350f, 110f, -15f)
        for (head in listOf(left, right)) {
            val found = finder(left, right).find(box(head), width, height) as FaceEyesLook.Found
            assertEquals(head.tilt.toDouble(), tilt(found.eyes), 1.0)
            assertEquals(head.x / width, (found.eyes.rightX + found.eyes.leftX) / 2, 0.03f)
        }
    }

    @Test fun whatIsNotClearlyThisFaceSaysNothing() {
        val head = Head(480f, 360f, 90f, 10f)
        assertEquals("nobody there", FaceEyesLook.Unsure, finder().find(box(head), width, height))
        assertEquals("somebody next to it", FaceEyesLook.Unsure,
            finder(Head(560f, 360f, 90f, 10f)).find(box(head), width, height))
        assertEquals("a face inside a face", FaceEyesLook.Unsure,
            finder(head, Head(482f, 362f, 70f, 0f)).find(box(head), width, height))
        assertEquals("much larger", FaceEyesLook.Unsure,
            finder(Head(480f, 360f, 200f, 10f)).find(box(head), width, height))
        assertEquals("another answer every time", FaceEyesLook.Unsure,
            finder(head, sees = 0f) { if (it % 2 == 0) 25f else -25f }.find(box(head), width, height))
        assertEquals(FaceEyesFinder.MOST_LOOKS, looks.size - 4)
    }

    @Test fun nothingIsLookedAtOnceTheWorkHasToStop() {
        val head = Head(480f, 360f, 90f, 10f)
        assertEquals(FaceEyesLook.Stopped, finder(head).find(box(head), width, height) { false })
        assertEquals(0, looks.size)
        assertEquals(FaceEyesLook.Stopped, finder(head).find(box(head), width, height) { looks.size < 1 })
        assertEquals(1, looks.size)
    }
}
