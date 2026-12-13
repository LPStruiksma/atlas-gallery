package nl.atlas.gallery.featurepeople.attire

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Which of the three WHOLE-1 attire signals is used. */
enum class AttireSignalKind {
    /** S1: model-free HSV colour + CS-LBP/edge texture histogram similarity on crop (a). */
    S1_HISTOGRAM,
    /** S2: SigLIP 2 embedding cosine on crop (a) (geometric below face). */
    S2_SIGLIP_CROP_A,
    /** S3: SigLIP 2 embedding cosine on crop (b) (MediaPipe person + BlazePose torso). */
    S3_SIGLIP_CROP_B
}

/**
 * Compact, model-free colour + texture histogram for S1 attire comparison.
 *
 * - [colorBins]: 8 achromatic V bins (saturation < 0.12, preventing hue noise on black/grey/white
 *   clothing) + 12 H x 3 S x 3 V = 108 chromatic bins (116 total), L1-normalised.
 * - [textureBins]: 16 centre-symmetric LBP (CS-LBP) bins + 8 gradient-magnitude bins (24 total),
 *   each sub-histogram L1-normalised and weighted equally (0.5 / 0.5) inside the texture vector.
 */
class AttireHistogram(
    colorBins: FloatArray,
    textureBins: FloatArray
) {
    private val color = colorBins.copyOf()
    private val texture = textureBins.copyOf()

    init {
        require(color.size == COLOR_BINS) { "Expected $COLOR_BINS color bins, got ${color.size}" }
        require(texture.size == TEXTURE_BINS) { "Expected $TEXTURE_BINS texture bins, got ${texture.size}" }
    }

    internal fun colorArray(): FloatArray = color
    internal fun textureArray(): FloatArray = texture

    fun copyColor(): FloatArray = color.copyOf()
    fun copyTexture(): FloatArray = texture.copyOf()

    companion object {
        const val ACHROMATIC_BINS = 8
        const val HUE_BINS = 12
        const val SAT_BINS = 3
        const val VAL_BINS = 3
        const val COLOR_BINS = ACHROMATIC_BINS + HUE_BINS * SAT_BINS * VAL_BINS // 116

        const val CSLBP_BINS = 16
        const val EDGE_BINS = 8
        const val TEXTURE_BINS = CSLBP_BINS + EDGE_BINS // 24

        const val COLOR_WEIGHT = 0.70f
        const val TEXTURE_WEIGHT = 0.30f
    }
}

/** Pure Kotlin colour + texture histogram extractor and Bhattacharyya comparator (S1). */
object AttireHistogramExtractor {
    private const val ACHROMATIC_SAT_FLOOR = 0.12f
    private const val CSLBP_MARGIN = 4 // luminance tolerance to ignore 8-bit compression noise

    fun extract(imageArgb: IntArray, imageWidth: Int, imageHeight: Int, crop: PixelBox): AttireHistogram {
        require(imageWidth > 0 && imageHeight > 0 && imageArgb.size >= imageWidth * imageHeight) {
            "Invalid image ${imageWidth}x$imageHeight"
        }
        require(crop.right <= imageWidth && crop.bottom <= imageHeight) {
            "Crop $crop outside ${imageWidth}x$imageHeight"
        }
        val cw = crop.width
        val ch = crop.height
        val colorCounts = FloatArray(AttireHistogram.COLOR_BINS)
        val luma = IntArray(cw * ch)

        var totalPixels = 0
        for (ry in 0 until ch) {
            val rowOff = (crop.top + ry) * imageWidth + crop.left
            val lumaRow = ry * cw
            for (rx in 0 until cw) {
                val p = imageArgb[rowOff + rx]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                luma[lumaRow + rx] = (77 * r + 150 * g + 29 * b) ushr 8
                colorCounts[hsvBin(r, g, b)] += 1f
                totalPixels++
            }
        }
        if (totalPixels > 0) {
            val inv = 1f / totalPixels
            for (i in colorCounts.indices) colorCounts[i] *= inv
        }

        val textureCounts = FloatArray(AttireHistogram.TEXTURE_BINS)
        val cslbp = FloatArray(AttireHistogram.CSLBP_BINS)
        val edges = FloatArray(AttireHistogram.EDGE_BINS)
        var interior = 0
        if (cw >= 3 && ch >= 3) {
            for (y in 1 until ch - 1) {
                val up = (y - 1) * cw
                val mid = y * cw
                val dn = (y + 1) * cw
                for (x in 1 until cw - 1) {
                    // 4 opposite neighbor pairs around (x, y) for CS-LBP (16 bins).
                    val n0 = luma[mid + x + 1]
                    val n4 = luma[mid + x - 1]
                    val n1 = luma[dn + x + 1]
                    val n5 = luma[up + x - 1]
                    val n2 = luma[dn + x]
                    val n6 = luma[up + x]
                    val n3 = luma[dn + x - 1]
                    val n7 = luma[up + x + 1]
                    var code = 0
                    if (n0 - n4 > CSLBP_MARGIN) code = code or 1
                    if (n1 - n5 > CSLBP_MARGIN) code = code or 2
                    if (n2 - n6 > CSLBP_MARGIN) code = code or 4
                    if (n3 - n7 > CSLBP_MARGIN) code = code or 8
                    cslbp[code] += 1f

                    // Simple gradient magnitude bucketed into 8 bins (captures plain vs patterned fabric).
                    val gx = abs(n0 - n4)
                    val gy = abs(n2 - n6)
                    val mag = (gx + gy) ushr 1
                    val eBin = min(mag ushr 4, AttireHistogram.EDGE_BINS - 1)
                    edges[eBin] += 1f
                    interior++
                }
            }
        }
        if (interior > 0) {
            val halfInv = 0.5f / interior
            for (i in 0 until AttireHistogram.CSLBP_BINS) textureCounts[i] = cslbp[i] * halfInv
            for (i in 0 until AttireHistogram.EDGE_BINS) {
                textureCounts[AttireHistogram.CSLBP_BINS + i] = edges[i] * halfInv
            }
        } else {
            // Tiny crop fallback (< 3x3): uniform flat texture bin.
            textureCounts[0] = 0.5f
            textureCounts[AttireHistogram.CSLBP_BINS] = 0.5f
        }
        return AttireHistogram(colorCounts, textureCounts)
    }

    fun extract(cropArgb: IntArray, width: Int, height: Int): AttireHistogram =
        extract(cropArgb, width, height, PixelBox(0, 0, width, height))

    /** Weighted Bhattacharyya similarity in `[0, 1]`; 1.0 for identical histograms. */
    fun similarity(a: AttireHistogram, b: AttireHistogram): Float {
        val colorSim = bhattacharyya(a.colorArray(), b.colorArray())
        val textureSim = bhattacharyya(a.textureArray(), b.textureArray())
        return (AttireHistogram.COLOR_WEIGHT * colorSim + AttireHistogram.TEXTURE_WEIGHT * textureSim)
            .coerceIn(0f, 1f)
    }

    /** Histogram distance in `[0, 1]` (`1 - similarity`); 0.0 for identical histograms. */
    fun distance(a: AttireHistogram, b: AttireHistogram): Float =
        (1f - similarity(a, b)).coerceIn(0f, 1f)

    private fun bhattacharyya(p: FloatArray, q: FloatArray): Float {
        var sum = 0.0
        for (i in p.indices) {
            val prod = p[i].toDouble() * q[i].toDouble()
            if (prod > 0.0) sum += sqrt(prod)
        }
        return sum.toFloat().coerceIn(0f, 1f)
    }

    private fun hsvBin(r: Int, g: Int, b: Int): Int {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val v = maxC / 255f
        val s = if (maxC == 0) 0f else delta.toFloat() / maxC.toFloat()
        if (s < ACHROMATIC_SAT_FLOOR || delta == 0) {
            return min((v * AttireHistogram.ACHROMATIC_BINS).toInt(), AttireHistogram.ACHROMATIC_BINS - 1)
        }
        var hDeg = when (maxC) {
            r -> 60f * (((g - b).toFloat() / delta) % 6f)
            g -> 60f * (((b - r).toFloat() / delta) + 2f)
            else -> 60f * (((r - g).toFloat() / delta) + 4f)
        }
        if (hDeg < 0f) hDeg += 360f
        val hBin = min((hDeg / 360f * AttireHistogram.HUE_BINS).toInt(), AttireHistogram.HUE_BINS - 1)
        val sNorm = ((s - ACHROMATIC_SAT_FLOOR) / (1f - ACHROMATIC_SAT_FLOOR)).coerceIn(0f, 1f)
        val sBin = min((sNorm * AttireHistogram.SAT_BINS).toInt(), AttireHistogram.SAT_BINS - 1)
        val vBin = min((v * AttireHistogram.VAL_BINS).toInt(), AttireHistogram.VAL_BINS - 1)
        return AttireHistogram.ACHROMATIC_BINS +
            (hBin * AttireHistogram.SAT_BINS + sBin) * AttireHistogram.VAL_BINS + vBin
    }
}

/** Pure Kotlin cosine helpers for SigLIP 2 and face vectors. */
object AttireCosine {
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size && a.isNotEmpty()) {
            "Vector size mismatch: ${a.size} vs ${b.size}"
        }
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            na += av * av
            nb += bv * bv
        }
        val denom = sqrt(na * nb)
        if (!denom.isFinite() || denom <= 1e-12) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    /** Maps cosine in `[-1, 1]` to a `[0, 1]` support value for [nl.atlas.gallery.featurepeople.identity.EvidenceReading]. */
    fun cosineToSupport(cosine: Float): Float =
        if (!cosine.isFinite()) 0f else ((cosine + 1f) * 0.5f).coerceIn(0f, 1f)
}
