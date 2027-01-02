package nl.atlas.gallery.featureface

import kotlin.math.roundToLong

/**
 * #2344: where both eyes of a face are, as fractions of its photo as it is shown. "Right" is the
 * person's own right eye, the one on the left of a face that looks at the camera, as in YuNet.
 * It is part of the face it belongs to: the index keeps it in that face's row, and it goes with it.
 */
data class FaceEyes(val rightX: Float, val rightY: Float, val leftX: Float, val leftY: Float) {
    init { require(listOf(rightX, rightY, leftX, leftY).all { it in 0f..1f }) { "An eye outside the photo" } }

    /** All four in one number: to 1/65,535 of a side, less than a pixel of any photo. */
    fun packed(): Long = listOf(rightX, rightY, leftX, leftY)
        .fold(0L) { all, one -> (all shl 16) or (one.toDouble() * STEPS).roundToLong() }

    companion object {
        private const val STEPS = 0xFFFF

        fun unpacked(all: Long): FaceEyes {
            fun one(shift: Int) = (((all ushr shift) and STEPS.toLong()).toDouble() / STEPS).toFloat()
            return FaceEyes(one(48), one(32), one(16), one(0))
        }

        /** Two points in a picture of [width] x [height]; null when one of them is not in the picture. */
        fun of(rightX: Float, rightY: Float, leftX: Float, leftY: Float, width: Int, height: Int): FaceEyes? {
            val all = listOf(rightX / width, rightY / height, leftX / width, leftY / height)
            return if (all.all { it in 0f..1f }) FaceEyes(all[0], all[1], all[2], all[3]) else null
        }
    }
}

/** What a closer look at one face said about its eyes ([nl.atlas.gallery.featureface.onnx.FaceEyesFinder]). */
sealed interface FaceEyesLook {
    data class Found(val eyes: FaceEyes) : FaceEyesLook
    /** Not this face, two that could be it, or no steady answer: what is known of it stays as it is. */
    data object Unsure : FaceEyesLook
    /** The work had to stop, or the face finder was busy: nothing was looked at. */
    data object Stopped : FaceEyesLook
}
