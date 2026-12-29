package nl.atlas.gallery.featurestories

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How one photo lies in the frame: its size and the place of its top left corner, in the frame's
 * own pixels. It always covers the frame. [aligned] is false when the photo has no room to put the
 * face exactly where the others are (a face at the very edge, or a very close portrait).
 */
data class YearsPlacement(
    val width: Float, val height: Float, val left: Float, val top: Float, val aligned: Boolean
)

/**
 * YEARS-1 (#586): "Faces are aligned across the years so only time moves". Every photo of a
 * Story is enlarged and moved so that the face has the same size at the same place. It works on
 * the face box the People index already keeps, so it reads no photo and runs no model. A box says
 * nothing about a tilted head; that would need the eyes, which are not stored.
 */
object YearsFaceAlignment {
    /** The middle of the face: in the centre, a little above the middle, so the year has room below. */
    const val CENTRE_X = 0.5f
    const val CENTRE_Y = 0.42f
    /** The face's size as a part of the frame's shorter side; a thumbnail shows it larger. */
    const val SMALLEST_FACE = 0.42f
    const val SMALLEST_FACE_THUMBNAIL = 0.5f
    const val LARGEST_FACE = 0.62f
    /** The part of the photos that must fit exactly; the rest gets as close as it can. */
    private const val EXACT_SHARE = 0.9f
    /** A small face in a wide photo is not enlarged beyond this: it would be a blur. */
    const val MAX_ZOOM = 6f

    /** One photo: width divided by height as shown, and the face in it. */
    data class Photo(val aspect: Float, val face: YearsFace)

    /**
     * The one face size of a whole Story, in frame pixels: the smallest at which nearly every photo
     * can have the face exactly in its place, so that nothing is enlarged more than it must be. A
     * photo that cannot get there at [LARGEST_FACE] either does not make the others larger.
     */
    fun faceSize(photos: List<Photo>, frameWidth: Float, frameHeight: Float,
                 smallest: Float = SMALLEST_FACE): Float {
        val side = minOf(frameWidth, frameHeight)
        if (photos.isEmpty()) return side * smallest
        val needed = photos.map { it.sizeAt(exactHeight(it, frameWidth, frameHeight)) }
            .filter { it <= side * LARGEST_FACE }.sorted()
        if (needed.isEmpty()) return side * LARGEST_FACE
        val most = needed[(ceil(needed.size * EXACT_SHARE).toInt() - 1).coerceIn(needed.indices)]
        return most.coerceIn(side * smallest, side * LARGEST_FACE)
    }

    fun place(photo: Photo, faceSize: Float, frameWidth: Float, frameHeight: Float): YearsPlacement {
        val covers = coverHeight(photo.aspect, frameWidth, frameHeight)
        val height = (faceSize / photo.sizeAt(1f)).coerceIn(covers, covers * MAX_ZOOM)
        val width = height * photo.aspect
        val left = frameWidth * CENTRE_X - photo.centreX * width
        val top = frameHeight * CENTRE_Y - photo.centreY * height
        // min: a photo that just covers the frame can come out a rounding error smaller than it.
        val inLeft = left.coerceIn(min(frameWidth - width, 0f), 0f)
        val inTop = top.coerceIn(min(frameHeight - height, 0f), 0f)
        val exact = close(inLeft, left) && close(inTop, top) && close(photo.sizeAt(height), faceSize)
        return YearsPlacement(width, height, inLeft, inTop, exact)
    }

    /** A photo without a known face: whole, centred, and without a claim about where the face is. */
    fun cover(aspect: Float, frameWidth: Float, frameHeight: Float): YearsPlacement {
        val height = coverHeight(aspect, frameWidth, frameHeight)
        val width = height * aspect
        return YearsPlacement(width, height, (frameWidth - width) / 2, (frameHeight - height) / 2, aligned = false)
    }

    private fun coverHeight(aspect: Float, frameWidth: Float, frameHeight: Float): Float {
        require(aspect > 0f && frameWidth > 0f && frameHeight > 0f) { "No size: $aspect, $frameWidth x $frameHeight" }
        return max(frameHeight, frameWidth / aspect)
    }

    /** The lowest height at which the face reaches its place and the photo still covers the frame. */
    private fun exactHeight(photo: Photo, frameWidth: Float, frameHeight: Float): Float = maxOf(
        frameWidth * CENTRE_X / (photo.centreX * photo.aspect),
        frameWidth * (1 - CENTRE_X) / ((1 - photo.centreX) * photo.aspect),
        frameHeight * CENTRE_Y / photo.centreY,
        frameHeight * (1 - CENTRE_Y) / (1 - photo.centreY)
    )

    private val Photo.centreX get() = (face.left + face.right) / 2
    private val Photo.centreY get() = (face.top + face.bottom) / 2

    /** The face's size (the side of a square with its area) when the photo is [height] high. */
    private fun Photo.sizeAt(height: Float) =
        height * sqrt((face.right - face.left) * aspect * (face.bottom - face.top))

    private fun close(a: Float, b: Float) = kotlin.math.abs(a - b) < 1f
}
