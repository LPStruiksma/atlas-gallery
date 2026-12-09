package nl.atlas.gallery.featureeditor.auto

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import nl.atlas.gallery.featureeditor.engine.EditOperation

/** A clockwise correction, in degrees, and the share of directional edge evidence supporting it. */
data class StraightenSuggestion(val degrees: Double, val confidence: Double) {
    init {
        require(degrees.isFinite() && degrees in -45.0..45.0)
        require(confidence.isFinite() && confidence in 0.0..1.0)
    }

    fun asOperation(id: String = "auto-straighten"): EditOperation.Straighten {
        require(id.isNotBlank()) { "Operation id must not be blank" }
        return EditOperation.Straighten(id, degrees)
    }
}

/** Deterministic Sobel-gradient voting for prominent horizontal and vertical lines. */
object AutoStraighten {
    /**
     * [luma] contains one unsigned 8-bit luminance value per pixel, row-major, with no stride.
     * Input should already be reduced to at most 512 px on its long edge.
     */
    fun suggest(luma: ByteArray, width: Int, height: Int): StraightenSuggestion? {
        require(width >= 3 && height >= 3) { "Image must be at least 3 by 3" }
        require(width.toLong() * height == luma.size.toLong()) { "Luminance size does not match dimensions" }

        // One primitive direction plane avoids boxing every dense Sobel edge.
        val directions = ByteArray(luma.size)
        var horizontal = 0
        var vertical = 0
        fun p(x: Int, y: Int) = luma[y * width + x].toInt() and 0xff
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val tl = p(x - 1, y - 1)
            val tc = p(x, y - 1)
            val tr = p(x + 1, y - 1)
            val ml = p(x - 1, y)
            val mr = p(x + 1, y)
            val bl = p(x - 1, y + 1)
            val bc = p(x, y + 1)
            val br = p(x + 1, y + 1)
            val gx = -tl + tr - 2 * ml + 2 * mr - bl + br
            val gy = -tl - 2 * tc - tr + bl + 2 * bc + br
            // Sobel components are at most 1020; integer squares cannot overflow.
            if (gx * gx + gy * gy < MIN_GRADIENT_SQUARED) continue
            val index = y * width + x
            if (abs(gy) >= abs(gx)) {
                directions[index] = 1
                horizontal++
            } else {
                directions[index] = 2
                vertical++
            }
        }
        val isHorizontal = horizontal >= vertical
        val edgeCount = if (isHorizontal) horizontal else vertical
        if (edgeCount < maxOf(24, (width + height) / 8)) return null
        val stride = voteSampleStride(edgeCount)
        val sampledCount = (edgeCount - 1) / stride + 1
        val sampledX = IntArray(sampledCount)
        val sampledY = IntArray(sampledCount)
        val direction: Byte = if (isHorizontal) 1 else 2
        var skip = 0
        var sample = 0
        // Same row-major order and ceiling stride as the previous boxed point list.
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            if (directions[y * width + x] != direction) continue
            if (skip == 0) {
                sampledX[sample] = x
                sampledY[sample] = y
                sample++
                skip = stride - 1
            } else {
                skip--
            }
        }
        val diagonal = hypot(width.toDouble(), height.toDouble()).roundToInt()
        val accumulator = IntArray(diagonal * 2 + 3)
        val scores = DoubleArray(ANGLE_STEPS)
        for (step in 0 until ANGLE_STEPS) {
            accumulator.fill(0)
            val angle = (-MAX_EVIDENCE_ANGLE + step * ANGLE_STEP) * Math.PI / 180.0
            val nx = if (isHorizontal) -sin(angle) else cos(angle)
            val ny = if (isHorizontal) cos(angle) else sin(angle)
            for (i in 0 until sampledCount) {
                val projection = (sampledX[i] * nx + sampledY[i] * ny).roundToInt() + diagonal
                accumulator[projection]++
            }
            scores[step] = accumulator.sumOf { it.toDouble() * it }
        }
        val best = scores.indices.maxByOrNull(scores::get) ?: return null
        val runner = scores.indices.filter { abs(it - best) > 4 }.maxOfOrNull(scores::get) ?: 0.0
        val baseline = sampledCount.toDouble() * sampledCount / accumulator.size + sampledCount
        val concentration = ((scores[best] - baseline) / (sampledCount.toDouble() * sampledCount) * 12.0).coerceIn(0.0, 1.0)
        val dominance = ((scores[best] - runner) / scores[best]).coerceIn(0.0, 1.0)
        // Parallel dense lines dilute absolute concentration even when one angle has a sharp,
        // dominant peak. Reward that dominance instead of rejecting an otherwise clear tilt.
        // Diffuse random texture retains a near-zero confidence via its weak dominance.
        val confidence = (concentration * (1.0 + dominance) * (dominance * 4.0).coerceAtMost(1.0)).coerceIn(0.0, 1.0)
        if (dominance < 0.015 || confidence < 0.08) return null
        val lineAngle = -MAX_EVIDENCE_ANGLE + best * ANGLE_STEP
        // A clockwise source tilt needs the opposite (counter-clockwise) recipe correction.
        val correction = (-lineAngle).coerceIn(-45.0, 45.0)
        return StraightenSuggestion(correction, confidence)
    }

    /** Ceiling stride ensures that even the densest admissible edge plane votes at most 8,000 points. */
    internal fun voteSampleStride(edgeCount: Int): Int =
        ((edgeCount + MAX_POINTS - 1) / MAX_POINTS).coerceAtLeast(1)

    private const val MAX_EVIDENCE_ANGLE = 20.0
    private const val ANGLE_STEP = 0.25
    private const val ANGLE_STEPS = 161
    private const val MAX_POINTS = 8_000
    private const val MIN_GRADIENT_SQUARED = 80 * 80
}
