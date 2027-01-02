package nl.atlas.gallery.featurecreate

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * CREATE-1 (#1596): turns the chosen photos into bytes. Runs on a background dispatcher
 * chosen by the caller; checks for cancellation between photos and frames. Nothing is
 * written anywhere here: [CreateSaver] owns MediaStore.
 */
class CreateRenderer(private val resolver: ContentResolver) {

    /** Decode with EXIF orientation applied, longest side at most [maxSide] (never upscaled). */
    fun decode(uri: Uri, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val w = info.size.width; val h = info.size.height
            val longest = max(w, h)
            if (longest > maxSide) {
                val s = maxSide.toFloat() / longest
                decoder.setTargetSize(max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt()))
            }
        }

    /**
     * Draw the collage at full size: one photo decoded at a time and released, so six
     * photos never hold six full-resolution bitmaps. [onPhoto] reports 1-based progress.
     */
    suspend fun collageJpeg(photos: List<Uri>, layout: CollageLayout, quality: Int = 92,
                            onPhoto: (Int) -> Unit = {}): ByteArray {
        require(photos.size == layout.cells.size) { "Layout ${layout.id} needs ${layout.cells.size} photos, got ${photos.size}" }
        val w = CreateLimits.COLLAGE_WIDTH; val h = CreateLimits.COLLAGE_HEIGHT
        val canvasBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val rects = CollageLayouts.cellRects(layout, w, h, CreateLimits.COLLAGE_GAP)
            photos.forEachIndexed { k, uri ->
                currentCoroutineContext().ensureActive()
                val cell = rects[k]
                val bitmap = decode(uri, max(cell.width, cell.height) * 2)
                try {
                    val crop = CreateGeometry.centerCrop(bitmap.width, bitmap.height, cell.width.toFloat() / cell.height)
                    canvas.drawBitmap(bitmap, Rect(crop.left, crop.top, crop.right, crop.bottom),
                        Rect(cell.left, cell.top, cell.right, cell.bottom), paint)
                } finally {
                    bitmap.recycle()
                }
                onPhoto(k + 1)
            }
            currentCoroutineContext().ensureActive()
            val out = ByteArrayOutputStream(4 shl 20)
            check(canvasBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "JPEG encoder refused the collage" }
            return out.toByteArray()
        } finally {
            canvasBitmap.recycle()
        }
    }

    /** Encode the GIF: frame shape of photo 1, longest side 720 px, others centre-cropped to it. */
    suspend fun gif(photos: List<Uri>, secondsPerPhoto: Float, onFrame: (Int) -> Unit = {}): ByteArray {
        require(photos.size >= CreateLimits.MIN_PHOTOS) { "A GIF needs at least ${CreateLimits.MIN_PHOTOS} photos" }
        val delay = CreateGeometry.delayCentis(secondsPerPhoto)
        val out = ByteArrayOutputStream(1 shl 20)
        var encoder: GifEncoder? = null
        var frameW = 0; var frameH = 0
        val frame = IntArray(CreateLimits.GIF_LONGEST_SIDE * CreateLimits.GIF_LONGEST_SIDE)
        photos.forEachIndexed { k, uri ->
            currentCoroutineContext().ensureActive()
            val bitmap = decode(uri, CreateLimits.GIF_LONGEST_SIDE * 2)
            try {
                if (encoder == null) {
                    val size = CreateGeometry.gifFrameSize(bitmap.width, bitmap.height)
                    frameW = size.first; frameH = size.second
                    encoder = GifEncoder(out, frameW, frameH)
                }
                val scaled = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
                try {
                    val crop = CreateGeometry.centerCrop(bitmap.width, bitmap.height, frameW.toFloat() / frameH)
                    Canvas(scaled).apply {
                        drawColor(Color.WHITE)
                        drawBitmap(bitmap, Rect(crop.left, crop.top, crop.right, crop.bottom),
                            Rect(0, 0, frameW, frameH), Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    scaled.getPixels(frame, 0, frameW, 0, 0, frameW, frameH)
                } finally {
                    scaled.recycle()
                }
            } finally {
                bitmap.recycle()
            }
            encoder!!.addFrame(if (frame.size == frameW * frameH) frame else frame.copyOf(frameW * frameH), delay)
            onFrame(k + 1)
        }
        currentCoroutineContext().ensureActive()
        encoder!!.finish()
        return out.toByteArray()
    }
}
