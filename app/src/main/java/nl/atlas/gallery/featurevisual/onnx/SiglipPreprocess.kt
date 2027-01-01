package nl.atlas.gallery.featurevisual.onnx

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Pixel preprocessing for the SigLIP 2 B/16 224 image embedder, per the VS-S0 contract
 * (`docs/visual-search/VS_S0_MODEL_SPIKE.md`, "Contract for VS-S1"):
 * oriented RGB → 224×224 bilinear resize without cropping (aspect ratio is not kept)
 * → `x/255`, then `(x − 0.5) / 0.5` → NCHW float32.
 *
 * The resize reproduces Pillow's `Image.resize(size, Image.BILINEAR)` bit for bit: a separable
 * triangle filter whose support widens with the downscale factor (so large photos are
 * antialiased, not point-sampled), horizontal pass first, 22-bit fixed-point weights and
 * rounding to 8 bits between the passes. That is the resampler the spike measured with and
 * the one `export_onnx.py` uses for the golden vectors, so on-device vectors match host ones.
 *
 * Pure Kotlin on ARGB `IntArray`s, so it runs in JVM tests. Alpha is dropped, as Pillow's
 * `convert("RGB")` does.
 */
object SiglipPreprocess {
    const val INPUT_SIZE = 224

    private const val PRECISION_BITS = 32 - 8 - 2
    private const val HALF = 1 shl (PRECISION_BITS - 1)
    /** Rows read from a picture at a time. */
    private const val STRIP_ROWS = 16

    /** Full preprocessing of one oriented ARGB frame into a fresh `[3, 224, 224]` NCHW buffer. */
    fun preprocess(argb: IntArray, width: Int, height: Int): FloatArray {
        val out = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
        preprocessInto(argb, width, height, out)
        return out
    }

    /** As [preprocess], writing into [out] (length `3 * 224 * 224`). */
    fun preprocessInto(argb: IntArray, width: Int, height: Int, out: FloatArray) =
        toNchw(resizeBilinear(argb, width, height, INPUT_SIZE, INPUT_SIZE), out)

    /** The same for a picture that is read a few rows at a time. */
    fun preprocessInto(width: Int, height: Int, source: Rows, out: FloatArray) =
        toNchw(resizeBilinear(width, height, INPUT_SIZE, INPUT_SIZE, source), out)

    /** `(v/255 − 0.5) / 0.5` per channel, planar R, G, B. [rgb] is ARGB, alpha ignored. */
    fun toNchw(rgb: IntArray, out: FloatArray) {
        val plane = rgb.size
        require(out.size == 3 * plane) { "Output holds ${out.size} floats, expected ${3 * plane}" }
        for (i in 0 until plane) {
            val p = rgb[i]
            out[i] = normalize((p shr 16) and 0xFF)
            out[plane + i] = normalize((p shr 8) and 0xFF)
            out[2 * plane + i] = normalize(p and 0xFF)
        }
    }

    /** One channel value 0..255 to the model's [-1, 1] range. */
    fun normalize(v: Int): Float = (v / 255f - 0.5f) / 0.5f

    /** Pixels of an image, top down: fills [into] with [rows] whole rows from row [y] on. */
    fun interface Rows { fun read(y: Int, rows: Int, into: IntArray) }

    /**
     * Pillow-exact bilinear resize of an ARGB image to [outW]×[outH]; the result is opaque ARGB.
     * The aspect ratio is not kept (SigLIP "squash" resize).
     */
    fun resizeBilinear(argb: IntArray, width: Int, height: Int, outW: Int, outH: Int): IntArray {
        require(width > 0 && height > 0) { "Empty image ${width}x$height -> ${outW}x$outH" }
        require(argb.size >= width * height) { "Pixel buffer holds ${argb.size}, expected ${width * height}" }
        return resizeBilinear(width, height, outW, outH) { y, rows, into -> argb.copyInto(into, 0, y * width, (y + rows) * width) }
    }

    /**
     * #2611: the same, a few rows at a time. Pillow makes the whole image narrow first and then
     * low; here each row is made narrow and added to the one or two result rows it is part of,
     * with the same weights and the same rounding to 8 bits in between. So the bytes are the
     * same, and a photo of 2000 by 1500 needs 1 MB of heap for it instead of 53.
     */
    fun resizeBilinear(width: Int, height: Int, outW: Int, outH: Int, source: Rows): IntArray {
        require(width > 0 && height > 0 && outW > 0 && outH > 0) { "Empty image ${width}x$height -> ${outW}x$outH" }
        val across = Coefficients.of(width, outW)
        val down = Coefficients.of(height, outH)
        val strip = IntArray(width * minOf(STRIP_ROWS, height))
        // R, G, B after each other. A sum stays under 2^31: the weights of one pixel are 2^22 together.
        val row = IntArray(3 * outW)
        val sums = IntArray(3 * outW * outH) { HALF }
        var first = 0
        for (y in 0 until height) {
            val inStrip = y % STRIP_ROWS
            if (inStrip == 0) source.read(y, minOf(STRIP_ROWS, height - y), strip)
            narrow(strip, inStrip * width, across, row)
            while (first < outH && down.bounds[2 * first] + down.bounds[2 * first + 1] <= y) first++
            var to = first
            while (to < outH && down.bounds[2 * to] <= y) {
                add(row, down.weights[to * down.size + y - down.bounds[2 * to]], sums, to * row.size)
                to++
            }
        }
        return IntArray(outW * outH) { at ->
            (0xFF shl 24) or (clip8(sums[3 * at]) shl 16) or (clip8(sums[3 * at + 1]) shl 8) or clip8(sums[3 * at + 2])
        }
    }

    private fun narrow(argb: IntArray, from: Int, k: Coefficients, row: IntArray) {
        val weights = k.weights
        for (x in 0 until row.size / 3) {
            var at = from + k.bounds[2 * x]
            val base = x * k.size
            var r = HALF
            var g = HALF
            var b = HALF
            for (i in base until base + k.bounds[2 * x + 1]) {
                val p = argb[at++]
                val w = weights[i]
                r += ((p shr 16) and 0xFF) * w
                g += ((p shr 8) and 0xFF) * w
                b += (p and 0xFF) * w
            }
            row[3 * x] = clip8(r)
            row[3 * x + 1] = clip8(g)
            row[3 * x + 2] = clip8(b)
        }
    }

    private fun add(row: IntArray, weight: Int, sums: IntArray, at: Int) {
        for (i in row.indices) sums[at + i] += row[i] * weight
    }

    private fun clip8(sum: Int): Int {
        val v = sum shr PRECISION_BITS
        return if (v <= 0) 0 else if (v >= 255) 255 else v
    }

    /** Pillow `precompute_coeffs` + `normalize_coeffs_8bpc` for the bilinear (triangle) filter. */
    private class Coefficients(val size: Int, val bounds: IntArray, val weights: IntArray) {
        companion object {
            fun of(inSize: Int, outSize: Int): Coefficients {
                val scale = inSize.toDouble() / outSize
                val filterScale = max(scale, 1.0)
                val support = 1.0 * filterScale
                val size = ceil(support).toInt() * 2 + 1
                val bounds = IntArray(outSize * 2)
                val weights = IntArray(outSize * size)
                val tmp = DoubleArray(size)
                val ss = 1.0 / filterScale
                for (xx in 0 until outSize) {
                    val center = (xx + 0.5) * scale
                    // C's (int) cast truncates toward zero, as Kotlin's toInt() does.
                    val xmin = max((center - support + 0.5).toInt(), 0)
                    val xmax = min((center + support + 0.5).toInt(), inSize) - xmin
                    var ww = 0.0
                    for (x in 0 until xmax) {
                        val t = (x + xmin - center + 0.5) * ss
                        val wgt = triangle(t)
                        tmp[x] = wgt
                        ww += wgt
                    }
                    for (x in 0 until xmax) {
                        val v = if (ww != 0.0) tmp[x] / ww else tmp[x]
                        weights[xx * size + x] = if (v < 0) (-0.5 + v * (1 shl PRECISION_BITS)).toInt()
                            else (0.5 + v * (1 shl PRECISION_BITS)).toInt()
                    }
                    bounds[2 * xx] = xmin
                    bounds[2 * xx + 1] = xmax
                }
                return Coefficients(size, bounds, weights)
            }

            private fun triangle(x: Double): Double {
                val a = if (x < 0) -x else x
                return if (a < 1.0) 1.0 - a else 0.0
            }
        }
    }
}
