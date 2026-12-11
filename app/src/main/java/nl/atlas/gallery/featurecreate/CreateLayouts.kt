package nl.atlas.gallery.featurecreate

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** CREATE-1 (#1596) limits, from the unit and the passed design frames. */
object CreateLimits {
    const val MIN_PHOTOS = 2
    const val MAX_COLLAGE = 6
    const val MAX_GIF = 50

    /** Collage canvas is 3:4 portrait; the saved JPEG is 2160 × 2880 px. */
    const val COLLAGE_WIDTH = 2160
    const val COLLAGE_HEIGHT = 2880
    /** Inner gaps are 1 % of the width, white in both themes. */
    const val COLLAGE_GAP = 22

    /** GIF longest side by default. */
    const val GIF_LONGEST_SIDE = 720

    /** Speed: seconds per photo, 0.1 (faster) to 1.0 (slower), steps of 0.1. */
    const val GIF_MIN_SECONDS = 0.1f
    const val GIF_MAX_SECONDS = 1.0f
    const val GIF_DEFAULT_SECONDS = 0.5f
}

enum class CreateKind { COLLAGE, GIF }

/** Which Create choices a selection offers. Empty means no Create item in More at all. */
object CreateEligibility {
    fun kinds(count: Int, anyVideo: Boolean): List<CreateKind> = when {
        anyVideo || count < CreateLimits.MIN_PHOTOS || count > CreateLimits.MAX_GIF -> emptyList()
        count <= CreateLimits.MAX_COLLAGE -> listOf(CreateKind.COLLAGE, CreateKind.GIF)
        else -> listOf(CreateKind.GIF)
    }

    fun offersCreate(count: Int, anyVideo: Boolean) = kinds(count, anyVideo).isNotEmpty()
}

/** A cell in unit space (0..1) of the 3:4 canvas. */
data class CollageCell(val left: Float, val top: Float, val width: Float, val height: Float)

/** [family] orders the picker before crop loss: 0 grid, 1 one large photo, 2 strips. */
data class CollageLayout(val id: String, val name: String, val family: Int, val cells: List<CollageCell>)

/** Integer pixel rectangle (right and bottom exclusive). */
data class PxRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

object CollageLayouts {
    private fun grid(cols: Int, rows: Int) = List(cols * rows) { k ->
        CollageCell((k % cols).toFloat() / cols, (k / cols).toFloat() / rows, 1f / cols, 1f / rows)
    }

    private fun c(l: Float, t: Float, w: Float, h: Float) = CollageCell(l, t, w, h)

    private val all: Map<Int, List<CollageLayout>> = mapOf(
        2 to listOf(
            CollageLayout("2-side", "Side by side", 0, grid(2, 1)),
            CollageLayout("2-stack", "Stacked", 2, grid(1, 2)),
            CollageLayout("2-large", "Large and small", 1, listOf(c(0f, 0f, 1f, 2f / 3), c(0f, 2f / 3, 1f, 1f / 3)))
        ),
        3 to listOf(
            CollageLayout("3-one-over-two", "One over two", 0,
                listOf(c(0f, 0f, 1f, .5f), c(0f, .5f, .5f, .5f), c(.5f, .5f, .5f, .5f))),
            CollageLayout("3-one-beside-two", "One beside two", 1,
                listOf(c(0f, 0f, .5f, 1f), c(.5f, 0f, .5f, .5f), c(.5f, .5f, .5f, .5f))),
            CollageLayout("3-rows", "Three rows", 2, grid(1, 3)),
            CollageLayout("3-columns", "Three columns", 2, grid(3, 1))
        ),
        4 to listOf(
            CollageLayout("4-grid", "Two by two", 0, grid(2, 2)),
            CollageLayout("4-one-over-three", "One over three", 1,
                listOf(c(0f, 0f, 1f, .6f)) + List(3) { c(it / 3f, .6f, 1f / 3, .4f) }),
            CollageLayout("4-one-beside-three", "One beside three", 1,
                listOf(c(0f, 0f, .6f, 1f)) + List(3) { c(.6f, it / 3f, .4f, 1f / 3) }),
            CollageLayout("4-rows", "Four rows", 2, grid(1, 4))
        ),
        5 to listOf(
            CollageLayout("5-two-over-three", "Two over three", 0,
                listOf(c(0f, 0f, .5f, .5f), c(.5f, 0f, .5f, .5f)) + List(3) { c(it / 3f, .5f, 1f / 3, .5f) }),
            CollageLayout("5-one-beside-four", "One beside four", 1,
                listOf(c(0f, 0f, .5f, 1f), c(.5f, 0f, .25f, .5f), c(.75f, 0f, .25f, .5f),
                    c(.5f, .5f, .25f, .5f), c(.75f, .5f, .25f, .5f))),
            CollageLayout("5-three-over-two", "Three over two", 0,
                List(3) { c(it / 3f, 0f, 1f / 3, .5f) } + listOf(c(0f, .5f, .5f, .5f), c(.5f, .5f, .5f, .5f)))
        ),
        6 to listOf(
            CollageLayout("6-two-by-three", "Two by three", 0, grid(2, 3)),
            CollageLayout("6-three-by-two", "Three by two", 0, grid(3, 2)),
            CollageLayout("6-two-over-four", "Two over four", 1,
                listOf(c(0f, 0f, .5f, .5f), c(.5f, 0f, .5f, .5f)) + List(4) { c(it / 4f, .5f, .25f, .5f) })
        )
    )

    /** Only layouts with exactly [count] cells, in design order. */
    fun forCount(count: Int): List<CollageLayout> = all[count].orEmpty()

    /**
     * Picker order: by family, then least crop loss for these photos (aspect = width / height,
     * already rotated). The design default stays first when it ties.
     */
    fun ordered(count: Int, aspects: List<Float>): List<CollageLayout> {
        val layouts = forCount(count)
        return layouts.withIndex().sortedWith(compareBy(
            { it.value.family }, { cropLoss(it.value, aspects) }, { it.index })).map { it.value }
    }

    /** Fraction of each photo cut away by centre-cropping into its cell, summed over cells. */
    fun cropLoss(layout: CollageLayout, aspects: List<Float>,
                 canvasAspect: Float = CreateLimits.COLLAGE_WIDTH.toFloat() / CreateLimits.COLLAGE_HEIGHT): Float {
        var loss = 0f
        layout.cells.forEachIndexed { k, cell ->
            val photo = aspects.getOrNull(k)?.takeIf { it > 0f } ?: return@forEachIndexed
            val cellAspect = cell.width / cell.height * canvasAspect
            loss += 1f - min(cellAspect / photo, photo / cellAspect)
        }
        return loss
    }

    /** Pixel rectangles of [layout] on a [w] × [h] canvas with [gap] px between cells (none at the edge). */
    fun cellRects(layout: CollageLayout, w: Int, h: Int, gap: Int): List<PxRect> = layout.cells.map { cell ->
        val l = (cell.left * w).roundToInt()
        val t = (cell.top * h).roundToInt()
        val r = ((cell.left + cell.width) * w).roundToInt()
        val b = ((cell.top + cell.height) * h).roundToInt()
        val half = gap / 2
        PxRect(if (l > 0) l + (gap - half) else 0, if (t > 0) t + (gap - half) else 0,
            if (r < w) r - half else w, if (b < h) b - half else h)
    }

    /** Swap two cells' photos; the other positions keep theirs. */
    fun <T> swapped(order: List<T>, a: Int, b: Int): List<T> {
        if (a == b || a !in order.indices || b !in order.indices) return order
        return order.toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }
    }
}

object CreateGeometry {
    /** Centre crop of a [srcW] × [srcH] image to [dstAspect] (width / height). */
    fun centerCrop(srcW: Int, srcH: Int, dstAspect: Float): PxRect {
        require(srcW > 0 && srcH > 0 && dstAspect > 0f)
        val srcAspect = srcW.toFloat() / srcH
        return if (srcAspect > dstAspect) {
            val w = max(1, (srcH * dstAspect).roundToInt()).coerceAtMost(srcW)
            val l = (srcW - w) / 2
            PxRect(l, 0, l + w, srcH)
        } else {
            val h = max(1, (srcW / dstAspect).roundToInt()).coerceAtMost(srcH)
            val t = (srcH - h) / 2
            PxRect(0, t, srcW, t + h)
        }
    }

    /** GIF frame size: shape of photo 1, longest side [longest] (never upscaled past photo 1). */
    fun gifFrameSize(firstW: Int, firstH: Int, longest: Int = CreateLimits.GIF_LONGEST_SIDE): Pair<Int, Int> {
        require(firstW > 0 && firstH > 0)
        val side = min(longest, max(firstW, firstH))
        return if (firstW >= firstH) side to max(1, (side.toLong() * firstH / firstW).toInt())
        else max(1, (side.toLong() * firstW / firstH).toInt()) to side
    }

    /** Seconds per photo to a GIF delay in hundredths, snapped to 0.1 s steps within the slider range. */
    fun delayCentis(secondsPerPhoto: Float): Int {
        val snapped = (secondsPerPhoto.coerceIn(CreateLimits.GIF_MIN_SECONDS, CreateLimits.GIF_MAX_SECONDS) * 10f)
            .roundToInt() / 10f
        return (snapped * 100f).roundToInt()
    }

    /** "0.5 s per photo" — the label and the TalkBack value read the same number. */
    fun speedLabel(secondsPerPhoto: Float): String {
        val tenths = (secondsPerPhoto.coerceIn(CreateLimits.GIF_MIN_SECONDS, CreateLimits.GIF_MAX_SECONDS) * 10f)
            .roundToInt()
        val text = if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        return "$text s per photo"
    }
}
