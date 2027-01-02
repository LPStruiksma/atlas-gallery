package nl.atlas.gallery.featurestories

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How one photo lies in the frame: its size and the place of its top left corner, in the frame's
 * own pixels, before it is turned by [turn] degrees (clockwise) around its own middle. It always
 * covers the frame. [aligned] is false when the photo has no room to put the face exactly where the
 * others are (a face at the very edge, or a very close portrait).
 */
data class YearsPlacement(
    val width: Float, val height: Float, val left: Float, val top: Float, val aligned: Boolean,
    val turn: Float = 0f
)

/**
 * YEARS-1 (#586): "Faces are aligned across the years so only time moves". Every photo of a
 * Story is enlarged and moved so that the face has the same size at the same place, and (#2344)
 * turned so that its eyes are level, at the same height as everybody else's. It works on the face
 * box and the eyes that the People index keeps, so it reads no photo and runs no model. Without
 * eyes, or with eyes that cannot be right, the middle of the box stands for the face and the photo
 * is not turned.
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

    /**
     * #2344: how far above the middle of its box a face has its eyes, in face sizes: 0.13 in the
     * middle of 226 faces on public portraits, 0.08 to 0.18 for nine in ten. So a photo with eyes
     * and one without put the face at the same place.
     */
    const val EYES_ABOVE_CENTRE = 0.13f
    /**
     * #2344: a photo is turned by at most this many degrees. The eyes were measured to be right within
     * 1 degree up to here; the face finder itself misses most heads that are tilted further, and a
     * photo that is turned more no longer looks like the photo that was taken.
     */
    const val MOST_TURN = 30f
    /** A head is not held more level than this, and the eyes are not known better: nothing is turned. */
    const val LEAST_TURN = 1f
    /** The eyes' distance in face sizes: 0.36 to 0.45 from the front. Much less is a profile, whose eyes say nothing. */
    private val EYES_APART = 0.27f..0.65f
    /** A turned photo is enlarged to cover the frame, but not so far that the face itself no longer fits. */
    private const val LARGEST_TURNED_FACE = 0.8f
    /** A turned edge is half transparent: it lies this many pixels outside the frame. */
    private const val EDGE = 1f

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
        val needed = photos.map { it.size * exactHeight(it, held(it, frameWidth, frameHeight), frameWidth, frameHeight) }
            .filter { it <= side * LARGEST_FACE }.sorted()
        if (needed.isEmpty()) return side * LARGEST_FACE
        val most = needed[(ceil(needed.size * EXACT_SHARE).toInt() - 1).coerceIn(needed.indices)]
        return most.coerceIn(side * smallest, side * LARGEST_FACE)
    }

    fun place(photo: Photo, faceSize: Float, frameWidth: Float, frameHeight: Float): YearsPlacement {
        val held = held(photo, frameWidth, frameHeight)
        // A face at the edge of its photo can end up half outside the frame when the photo is turned:
        // then it is shown as it was taken, whole.
        return lay(photo, held, faceSize, frameWidth, frameHeight, whole = held.tilt != 0f)
            ?: checkNotNull(lay(photo, Held(held.x, held.y, held.above, 0f), faceSize, frameWidth, frameHeight, whole = false))
    }

    /** [photo] held by [held]; null when the face is to be [whole] and is not. */
    private fun lay(photo: Photo, held: Held, faceSize: Float, frameWidth: Float, frameHeight: Float, whole: Boolean): YearsPlacement? {
        val turned = Turned(held.tilt, frameWidth, frameHeight)
        val covers = coverHeight(photo.aspect, frameWidth, frameHeight)
        val lowest = turned.coverHeight(photo.aspect)
        val height = (faceSize / photo.size).coerceIn(lowest, max(lowest, covers * MAX_ZOOM))
        val width = height * photo.aspect
        // The middle of the frame, seen from the point that is held still, and where that is in the photo.
        val down = frameHeight * (0.5f - CENTRE_Y) + held.above * faceSize
        val x = held.x * width - turned.sin * down
        val y = held.y * height + turned.cos * down
        // min: a photo that just covers the frame can come out a rounding error smaller than it.
        val inX = x.coerceIn(min(turned.width / 2, width / 2), max(width - turned.width / 2, width / 2))
        val inY = y.coerceIn(min(turned.height / 2, height / 2), max(height - turned.height / 2, height / 2))
        if (whole) {
            val (faceX, faceY) = turned.back(photo.centreX * width - inX, photo.centreY * height - inY)
            val room = min(frameWidth / 2 - abs(faceX), frameHeight / 2 - abs(faceY))
            if (room < photo.size * height / 2) return null
        }
        // From the middle of the frame to the middle of the photo.
        val (toX, toY) = turned.back(width / 2 - inX, height / 2 - inY)
        val exact = close(inX, x) && close(inY, y) && close(photo.size * height, faceSize)
        val left = frameWidth / 2 + toX - width / 2
        val top = frameHeight / 2 + toY - height / 2
        if (held.tilt == 0f) return YearsPlacement(width, height, min(left, 0f), min(top, 0f), exact)
        return YearsPlacement(width, height, left, top, exact, -held.tilt)
    }

    /** A photo without a known face: whole, centred, and without a claim about where the face is. */
    fun cover(aspect: Float, frameWidth: Float, frameHeight: Float): YearsPlacement {
        val height = coverHeight(aspect, frameWidth, frameHeight)
        val width = height * aspect
        return YearsPlacement(width, height, (frameWidth - width) / 2, (frameHeight - height) / 2, aligned = false)
    }

    /** What a photo is held by: a point of it, in fractions; how far above the middle of the face that is, in face sizes; and the tilt. */
    private class Held(val x: Float, val y: Float, val above: Float, val tilt: Float)

    private fun held(photo: Photo, frameWidth: Float, frameHeight: Float): Held {
        val middle = Held(photo.centreX, photo.centreY, 0f, 0f)
        val eyes = photo.face.eyes ?: return middle
        // In photo heights: one unit is as long across as it is down.
        val acrossX = (eyes.leftX - eyes.rightX) * photo.aspect
        val downY = eyes.leftY - eyes.rightY
        val tilt = Math.toDegrees(atan2(downY, acrossX).toDouble()).toFloat()
        val x = (eyes.rightX + eyes.leftX) / 2
        val y = (eyes.rightY + eyes.leftY) / 2
        // Seen along the head itself: the eyes are above the middle of the face and near its own axis.
        val (sin, cos) = sinCos(tilt)
        val offX = (x - photo.centreX) * photo.aspect / photo.size
        val offY = (y - photo.centreY) / photo.size
        val beside = offX * cos + offY * sin
        val above = offX * sin - offY * cos
        if (abs(tilt) > MOST_TURN || hypot(acrossX, downY) / photo.size !in EYES_APART ||
            abs(beside) > 0.3f || above !in -0.05f..0.35f) return middle
        if (abs(tilt) < LEAST_TURN) return Held(x, y, EYES_ABOVE_CENTRE, 0f)
        // A very close portrait has no room to be turned in: its eyes keep their height all the same.
        val side = min(frameWidth, frameHeight)
        val turnedFace = photo.size * Turned(tilt, frameWidth, frameHeight).coverHeight(photo.aspect)
        val fits = turnedFace <= side * LARGEST_TURNED_FACE
        return Held(x, y, EYES_ABOVE_CENTRE, if (fits) tilt else 0f)
    }

    /** The frame as a photo sees it that is turned by [tilt] degrees to stand level: [width] x [height] is what it must cover. */
    private class Turned(tilt: Float, frameWidth: Float, frameHeight: Float) {
        val sin: Float
        val cos: Float
        init { sinCos(tilt).let { sin = it.first; cos = it.second } }
        private val edge = if (tilt == 0f) 0f else 2 * EDGE
        val width = frameWidth * cos + frameHeight * abs(sin) + edge
        val height = frameWidth * abs(sin) + frameHeight * cos + edge

        fun coverHeight(aspect: Float) = coverHeight(aspect, width, height)

        /** A distance in the photo as it lies in the frame. */
        fun back(x: Float, y: Float): Pair<Float, Float> = cos * x + sin * y to cos * y - sin * x
    }

    private fun coverHeight(aspect: Float, frameWidth: Float, frameHeight: Float): Float {
        require(aspect > 0f && frameWidth > 0f && frameHeight > 0f) { "No size: $aspect, $frameWidth x $frameHeight" }
        return max(frameHeight, frameWidth / aspect)
    }

    /** The lowest height at which the face reaches its place and the photo still covers the frame. */
    private fun exactHeight(photo: Photo, held: Held, frameWidth: Float, frameHeight: Float): Float {
        val turned = Turned(held.tilt, frameWidth, frameHeight)
        // The middle of the frame lies this far below the middle of the face, which grows with the photo.
        val below = frameHeight * (0.5f - CENTRE_Y)
        val x = held.x * photo.aspect - turned.sin * held.above * photo.size
        val y = held.y + turned.cos * held.above * photo.size
        fun needs(length: Float, perHeight: Float) = if (perHeight > 0f) length / perHeight else Float.MAX_VALUE
        return maxOf(
            needs(turned.width / 2 + turned.sin * below, x),
            needs(turned.width / 2 - turned.sin * below, photo.aspect - x),
            needs(turned.height / 2 - turned.cos * below, y),
            needs(turned.height / 2 + turned.cos * below, 1 - y)
        )
    }

    private val Photo.centreX get() = (face.left + face.right) / 2
    private val Photo.centreY get() = (face.top + face.bottom) / 2

    /** The face's size (the side of a square with its area) in a photo that is 1 high. */
    private val Photo.size get() = sqrt((face.right - face.left) * aspect * (face.bottom - face.top))

    private fun sinCos(degrees: Float): Pair<Float, Float> =
        Math.toRadians(degrees.toDouble()).let { sin(it).toFloat() to cos(it).toFloat() }

    private fun close(a: Float, b: Float) = abs(a - b) < 1f
}
