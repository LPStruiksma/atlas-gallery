package nl.atlas.gallery.featurepeople.attire

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.pose.BlazePoseMath
import nl.atlas.gallery.featurevisual.pose.PoseDescriptor

/** Normalized [0, 1] bounding box in upright image coordinates. */
data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()) {
            "Box coordinates must be finite"
        }
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            "Box coordinates must be in [0, 1]"
        }
        require(left < right && top < bottom) { "Box must have positive area" }
    }
}

/** Integer pixel crop rectangle `[left, right) x [top, bottom)` clamped inside an image. */
data class PixelBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    init {
        require(left >= 0 && top >= 0 && left < right && top < bottom) {
            "Invalid pixel box [$left,$top,$right,$bottom]"
        }
    }

    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height.toLong()
}

/** Records which method produced a torso crop, for auditability and S2 vs S3 accounting. */
enum class TorsoCropMethod {
    /** Crop (a): geometric rectangle below the face box, clamped to the image. */
    GEOMETRIC_A,
    /** Crop (b): MediaPipe person box containing the face, refined via BlazePose shoulder/hip landmarks. */
    BLAZEPOSE_LANDMARKS_B,
    /** Crop (b) fallback: upper-body slice of the containing MediaPipe person box when BlazePose landmarks were unavailable. */
    PERSON_BOX_UPPER_B
}

/** A clamped torso crop rectangle tagged with the method that produced it. */
data class TorsoCrop(
    val box: PixelBox,
    val method: TorsoCropMethod
)

/** One NMS-kept MediaPipe person detection in source image pixels. */
data class DetectedPersonBox(
    val score: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val hipX: Float,
    val hipY: Float,
    val fullX: Float,
    val fullY: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
}

/**
 * Pure Kotlin torso crop geometry and MediaPipe/BlazePose post-processing for WHOLE-1 (#735).
 *
 * Reuses [BlazePoseMath] anchor and affine-map contracts without touching [OnnxPoseEstimator].
 */
object TorsoCropGeometry {
    const val MIN_CROP_SIDE = 16

    /** Crop (a) multiples of the face box (width, gap below chin, height). */
    const val CROP_A_WIDTH_MULT = 2.2f
    const val CROP_A_TOP_OFFSET_MULT = 0.15f
    const val CROP_A_HEIGHT_MULT = 2.2f

    /** MediaPipe person detector defaults matching `blazepose.py`. */
    const val DEFAULT_DET_SCORE = 0.5f
    const val DEFAULT_NMS_IOU = 0.3f

    /** BlazePose 2D image-space landmark output size: 39 landmarks x (x, y, z, vis, pres). */
    const val IMAGE_LANDMARK_STRIDE = 5
    const val IMAGE_LANDMARK_COUNT = 39
    const val IMAGE_LANDMARK_FLOATS = IMAGE_LANDMARK_COUNT * IMAGE_LANDMARK_STRIDE

    /**
     * Crop (a): geometric torso box below [face], width and height as multiples of the face box,
     * clamped to `[0, imageWidth] x [0, imageHeight]`. Returns null if the clamped crop is
     * narrower or shorter than [MIN_CROP_SIDE] pixels.
     */
    fun geometricCropA(face: NormalizedBox, imageWidth: Int, imageHeight: Int): TorsoCrop? {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive" }
        val fl = face.left * imageWidth
        val ft = face.top * imageHeight
        val fr = face.right * imageWidth
        val fb = face.bottom * imageHeight
        val fw = fr - fl
        val fh = fb - ft
        val fcx = (fl + fr) * 0.5f

        val halfW = fw * CROP_A_WIDTH_MULT * 0.5f
        val left = fcx - halfW
        val right = fcx + halfW
        val top = fb + fh * CROP_A_TOP_OFFSET_MULT
        val bottom = top + fh * CROP_A_HEIGHT_MULT
        val clamped = clampToImage(left, top, right, bottom, imageWidth, imageHeight) ?: return null
        return TorsoCrop(clamped, TorsoCropMethod.GEOMETRIC_A)
    }

    /**
     * Decodes all MediaPipe person detections above [minScore] from raw detector outputs
     * ([reg] 2254 x 12, [cls] 2254 logits) in source image pixels, applying greedy IoU NMS.
     * Supports multi-person group photos so each face can select its own containing person box.
     */
    fun decodeAllPersons(
        reg: FloatArray,
        cls: FloatArray,
        letterbox: BlazePoseMath.Letterbox,
        minScore: Float = DEFAULT_DET_SCORE,
        nmsIou: Float = DEFAULT_NMS_IOU
    ): List<DetectedPersonBox> {
        require(reg.size >= BlazePoseMath.ANCHORS * 12) { "Detector reg too short: ${reg.size}" }
        require(cls.size >= BlazePoseMath.ANCHORS) { "Detector cls too short: ${cls.size}" }
        val anchors = BlazePoseMath.anchors
        val scale = letterbox.scale.toFloat()
        val detSize = BlazePoseMath.DET_SIZE.toFloat()

        val candidates = ArrayList<DetectedPersonBox>()
        for (i in 0 until BlazePoseMath.ANCHORS) {
            val logit = cls[i].toDouble().coerceIn(-100.0, 100.0)
            val s = (1.0 / (1.0 + exp(-logit))).toFloat()
            if (s <= minScore) continue
            val ax = anchors[2 * i]
            val ay = anchors[2 * i + 1]
            val base = i * 12
            val cx = reg[base] / detSize + ax
            val cy = reg[base + 1] / detSize + ay
            val bw = reg[base + 2] / detSize
            val bh = reg[base + 3] / detSize
            if (bw <= 0f || bh <= 0f) continue
            val left = (cx - bw * 0.5f) * scale - letterbox.padX
            val top = (cy - bh * 0.5f) * scale - letterbox.padY
            val right = (cx + bw * 0.5f) * scale - letterbox.padX
            val bottom = (cy + bh * 0.5f) * scale - letterbox.padY
            val hipX = (reg[base + 4] / detSize + ax) * scale - letterbox.padX
            val hipY = (reg[base + 5] / detSize + ay) * scale - letterbox.padY
            val fullX = (reg[base + 6] / detSize + ax) * scale - letterbox.padX
            val fullY = (reg[base + 7] / detSize + ay) * scale - letterbox.padY
            candidates += DetectedPersonBox(s, left, top, right, bottom, hipX, hipY, fullX, fullY)
        }
        if (candidates.size <= 1) return candidates
        candidates.sortWith(compareByDescending<DetectedPersonBox> { it.score }
            .thenBy { it.left }.thenBy { it.top })
        val kept = ArrayList<DetectedPersonBox>(candidates.size)
        for (cand in candidates) {
            var suppressed = false
            for (k in kept) {
                if (boxIou(cand, k) > nmsIou) {
                    suppressed = true
                    break
                }
            }
            if (!suppressed) kept += cand
        }
        return kept
    }

    /**
     * Picks the MediaPipe person box that contains [face].
     *
     * A person box matches when it contains the face centre or covers at least 50% of the face
     * box area (allowing tight head-top boxes). Among matches, prefers centre containment, then
     * highest face-overlap fraction, then smallest person area (individual over crowd box), then
     * highest detector score.
     */
    fun selectContainingPerson(
        face: NormalizedBox,
        imageWidth: Int,
        imageHeight: Int,
        persons: List<DetectedPersonBox>
    ): DetectedPersonBox? {
        if (persons.isEmpty()) return null
        val fl = face.left * imageWidth
        val ft = face.top * imageHeight
        val fr = face.right * imageWidth
        val fb = face.bottom * imageHeight
        val fcx = (fl + fr) * 0.5f
        val fcy = (ft + fb) * 0.5f
        val faceArea = (fr - fl) * (fb - ft)
        if (faceArea <= 0f) return null

        var best: DetectedPersonBox? = null
        var bestHasCenter = false
        var bestOverlap = -1f
        var bestArea = Float.POSITIVE_INFINITY
        for (p in persons) {
            val hasCenter = fcx in p.left..p.right && fcy in p.top..p.bottom
            val ix = (min(fr, p.right) - max(fl, p.left)).coerceAtLeast(0f)
            val iy = (min(fb, p.bottom) - max(ft, p.top)).coerceAtLeast(0f)
            val overlap = (ix * iy) / faceArea
            if (!hasCenter && overlap < 0.5f) continue
            val pArea = p.area
            val better = when {
                best == null -> true
                hasCenter != bestHasCenter -> hasCenter
                overlap > bestOverlap + 1e-4f -> true
                bestOverlap > overlap + 1e-4f -> false
                pArea < bestArea - 1f -> true
                bestArea < pArea - 1f -> false
                else -> p.score > best.score
            }
            if (better) {
                best = p
                bestHasCenter = hasCenter
                bestOverlap = overlap
                bestArea = pArea
            }
        }
        return best
    }

    /**
     * Derives crop (b) from BlazePose 2D image-space landmarks ([landmarks195], 39 x 5 in 256x256
     * RoI crop pixels) mapped back through the inverse of [roiForward].
     *
     * Uses shoulders (11, 12) and hips (23, 24) when all four are visible (`sigmoid(vis) >= minVis`).
     * On waist-up portraits where shoulders are visible but hips are below/low-visibility, derives
     * the lower torso boundary from shoulder span clamped to [person] and image height.
     */
    fun cropBFromLandmarks(
        person: DetectedPersonBox,
        landmarks195: FloatArray,
        roiForward: DoubleArray,
        imageWidth: Int,
        imageHeight: Int,
        minVis: Float = 0.3f
    ): TorsoCrop? {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive" }
        if (landmarks195.size < IMAGE_LANDMARK_FLOATS) return null
        val inv = try { BlazePoseMath.invertAffine(roiForward) } catch (_: IllegalArgumentException) { return null }

        fun point(index: Int): Landmark2d {
            val o = index * IMAGE_LANDMARK_STRIDE
            val cx = landmarks195[o].toDouble()
            val cy = landmarks195[o + 1].toDouble()
            val visLogit = landmarks195[o + 3].toDouble().coerceIn(-50.0, 50.0)
            val vis = (1.0 / (1.0 + exp(-visLogit))).toFloat()
            val sx = (inv[0] * cx + inv[1] * cy + inv[2]).toFloat()
            val sy = (inv[3] * cx + inv[4] * cy + inv[5]).toFloat()
            return Landmark2d(sx, sy, vis)
        }

        val lSh = point(PoseDescriptor.L_SH)
        val rSh = point(PoseDescriptor.R_SH)
        val lHip = point(PoseDescriptor.L_HIP)
        val rHip = point(PoseDescriptor.R_HIP)

        if (!lSh.isFinite || !rSh.isFinite || lSh.vis < minVis || rSh.vis < minVis) return null

        val hipsValid = lHip.isFinite && rHip.isFinite && lHip.vis >= minVis && rHip.vis >= minVis
        val rawLeft: Float
        val rawRight: Float
        val rawTop: Float
        val rawBottom: Float
        if (hipsValid) {
            rawLeft = min(min(lSh.x, rSh.x), min(lHip.x, rHip.x))
            rawRight = max(max(lSh.x, rSh.x), max(lHip.x, rHip.x))
            rawTop = min(min(lSh.y, rSh.y), min(lHip.y, rHip.y))
            rawBottom = max(max(lSh.y, rSh.y), max(lHip.y, rHip.y))
        } else {
            val shDx = lSh.x - rSh.x
            val shDy = lSh.y - rSh.y
            val shSpan = sqrt(shDx * shDx + shDy * shDy)
            if (shSpan < MIN_CROP_SIDE * 0.5f) return null
            rawLeft = min(lSh.x, rSh.x)
            rawRight = max(lSh.x, rSh.x)
            rawTop = min(lSh.y, rSh.y)
            rawBottom = min(person.bottom, max(lSh.y, rSh.y) + shSpan * 1.3f)
        }

        val w = rawRight - rawLeft
        val h = rawBottom - rawTop
        if (w < 4f || h < 4f) return null

        val padX = w * 0.15f
        val padY = h * 0.10f
        val clamped = clampToImage(
            rawLeft - padX, rawTop - padY, rawRight + padX, rawBottom + padY,
            imageWidth, imageHeight
        ) ?: return null
        return TorsoCrop(clamped, TorsoCropMethod.BLAZEPOSE_LANDMARKS_B)
    }

    /**
     * Fallback crop (b) when a MediaPipe person box contains [face] but BlazePose landmarks
     * did not pass confidence/visibility: upper-body slice of [person] below the face box.
     */
    fun cropBFromPersonBoxFallback(
        face: NormalizedBox,
        person: DetectedPersonBox,
        imageWidth: Int,
        imageHeight: Int
    ): TorsoCrop? {
        require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive" }
        val faceH = (face.bottom - face.top) * imageHeight
        val faceBottom = face.bottom * imageHeight
        val pw = person.width
        val ph = person.height
        if (pw <= 0f || ph <= 0f) return null
        val left = person.left + pw * 0.10f
        val right = person.right - pw * 0.10f
        val top = max(person.top, faceBottom + faceH * 0.10f)
        val bottom = min(person.bottom, person.top + ph * 0.65f)
        val clamped = clampToImage(left, top, right, bottom, imageWidth, imageHeight) ?: return null
        return TorsoCrop(clamped, TorsoCropMethod.PERSON_BOX_UPPER_B)
    }

    /** Extracts a contiguous row-major ARGB slice for [box] from an upright [imageWidth]x[imageHeight] frame. */
    fun extractCropArgb(
        imageArgb: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        box: PixelBox
    ): IntArray {
        require(imageWidth > 0 && imageHeight > 0 && imageArgb.size >= imageWidth * imageHeight) {
            "Invalid source frame ${imageWidth}x$imageHeight"
        }
        require(box.right <= imageWidth && box.bottom <= imageHeight) {
            "Crop $box exceeds ${imageWidth}x$imageHeight"
        }
        val cw = box.width
        val ch = box.height
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            val srcOffset = (box.top + row) * imageWidth + box.left
            imageArgb.copyInto(out, destinationOffset = row * cw, startIndex = srcOffset, endIndex = srcOffset + cw)
        }
        return out
    }

    internal fun clampToImage(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        imageWidth: Int,
        imageHeight: Int
    ): PixelBox? {
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return null
        val l = floor(left.toDouble()).toInt().coerceIn(0, imageWidth)
        val t = floor(top.toDouble()).toInt().coerceIn(0, imageHeight)
        val r = right.roundToInt().coerceIn(0, imageWidth)
        val b = bottom.roundToInt().coerceIn(0, imageHeight)
        if (r - l < MIN_CROP_SIDE || b - t < MIN_CROP_SIDE) return null
        return PixelBox(l, t, r, b)
    }

    private fun boxIou(a: DetectedPersonBox, b: DetectedPersonBox): Float {
        val ix = (min(a.right, b.right) - max(a.left, b.left)).coerceAtLeast(0f)
        val iy = (min(a.bottom, b.bottom) - max(a.top, b.top)).coerceAtLeast(0f)
        val inter = ix * iy
        val union = a.area + b.area - inter
        return if (union <= 0f) 0f else inter / union
    }

    private class Landmark2d(val x: Float, val y: Float, val vis: Float) {
        val isFinite: Boolean get() = x.isFinite() && y.isFinite() && vis.isFinite()
    }
}
