package nl.atlas.gallery.featureface.onnx

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featureface.UnknownFaceBox

/** The eyes among [YuNetFace.landmarks], in a picture of [width] x [height]. */
fun YuNetFace.eyesIn(width: Int, height: Int): FaceEyes? =
    FaceEyes.of(landmarks[0], landmarks[1], landmarks[2], landmarks[3], width, height)

/**
 * A square picture of [YuNetModel.INPUT_SIZE] pixels cut from a photo around one face: [scale]
 * times as large, and turned so that a head tilted by [tiltDegrees] stands upright in it.
 */
class FaceCloseUp(val centreX: Float, val centreY: Float, val scale: Float, val tiltDegrees: Float) {
    private val along = cos(Math.toRadians(tiltDegrees.toDouble()))
    private val across = sin(Math.toRadians(tiltDegrees.toDouble()))

    /** The place in the photo of a point of this picture. */
    fun toPhoto(x: Float, y: Float): Pair<Float, Float> {
        val dx = (x - MIDDLE) / scale
        val dy = (y - MIDDLE) / scale
        return (centreX + along * dx - across * dy).toFloat() to (centreY + across * dx + along * dy).toFloat()
    }

    companion object { const val MIDDLE = YuNetModel.INPUT_SIZE / 2f }
}

/**
 * #2344: the eyes of a face that is already known, from nearby and with the head upright.
 *
 * The eyes that come with every face of a scan say little about a tilted head: YuNet draws them
 * nearly level. Measured on public portraits turned by 20 degrees: 2 to 4 degrees for faces up to 96 of its 640
 * pixels, 8 to 13 at 128, 16 to 18 at 192 and more. Looking again at the face alone, [FACE_PX]
 * large and turned by what the look before it said, comes within 1 degree for tilts up to 30 after
 * three looks (faces of 40 pixels and more in the photo; 1 to 3 degrees at 20 to 30 pixels).
 */
class FaceEyesFinder(private val detect: (FaceCloseUp) -> List<YuNetFace>) {
    /** The eyes of the one face at [box] in a photo of [width] x [height]. */
    fun find(box: UnknownFaceBox, width: Int, height: Int, canContinue: () -> Boolean = { true }): FaceEyesLook {
        require(width > 0 && height > 0)
        val size = sqrt((box.right - box.left) * width * (box.bottom - box.top) * height)
        val x = (box.left + box.right) / 2 * width
        val y = (box.top + box.bottom) / 2 * height
        var tilt = 0f
        repeat(MOST_LOOKS) { look ->
            if (!canContinue()) return FaceEyesLook.Stopped
            val near = FaceCloseUp(x, y, FACE_PX / size, tilt)
            val face = detect(near).filter(::isThisFace).singleOrNull() ?: return FaceEyesLook.Unsure
            val (rightX, rightY) = near.toPhoto(face.landmarks[0], face.landmarks[1])
            val (leftX, leftY) = near.toPhoto(face.landmarks[2], face.landmarks[3])
            val now = Math.toDegrees(atan2(leftY - rightY, leftX - rightX).toDouble()).toFloat()
            val change = abs(now - tilt)
            // The first look sees too little of a tilt to be the last one.
            if (look > 0 && change <= STEADY || look == MOST_LOOKS - 1 && change <= NEARLY_STEADY)
                return FaceEyes.of(rightX, rightY, leftX, leftY, width, height)
                    ?.let(FaceEyesLook::Found) ?: FaceEyesLook.Unsure
            tilt = now
        }
        return FaceEyesLook.Unsure
    }

    /** In the middle and as large as it was asked to be; somebody else close by is neither. */
    private fun isThisFace(face: YuNetFace): Boolean =
        hypot(face.left + face.width / 2 - FaceCloseUp.MIDDLE, face.top + face.height / 2 - FaceCloseUp.MIDDLE) <= FACE_PX * 0.35f &&
            sqrt(face.width * face.height) in FACE_PX * 0.6f..FACE_PX * 1.6f

    companion object {
        /** The side of the face in the picture that is looked at. */
        const val FACE_PX = 200f
        const val MOST_LOOKS = 4
        private const val STEADY = 1.5f
        private const val NEARLY_STEADY = 3f
        /** A close look knows that there is a face: it may be less sure of it than a scan must be. */
        const val SCORE = 0.5f
    }
}
