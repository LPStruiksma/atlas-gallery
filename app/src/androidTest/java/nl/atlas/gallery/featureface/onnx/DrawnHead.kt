package nl.atlas.gallery.featureface.onnx

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.sqrt
import nl.atlas.gallery.featureface.UnknownFaceBox

/**
 * #2344: a photo of an invented person, drawn in code around [SyntheticFace]: a head of [height]
 * pixels at [x], [y], tilted by [tilt] degrees (clockwise), on shoulders, before a level horizon.
 * The bundled YuNet finds the eyes of [Look.FRONT] from nearby within about 2 degrees and sees nobody in
 * [Look.NO_EYES]. Of [Look.PROFILE] it gives another answer at every look on a desktop (ONNX Runtime 1.29),
 * and on the emulator of API 35 answers that agree, 2 degrees off.
 */
data class DrawnHead(val x: Float, val y: Float, val height: Float, val tilt: Float, val look: Look = Look.FRONT,
                     val hue: Float = 200f) {
    enum class Look { FRONT, PROFILE, NO_EYES }

    private val halfHeight = height / 2
    private val halfWidth = halfHeight * FACE.faceA / FACE.faceB

    /** Roughly the box that YuNet draws around it. */
    fun box(width: Int, tall: Int) = UnknownFaceBox((x - halfWidth * 0.9f) / width, (y - halfHeight * 0.85f) / tall,
        (x + halfWidth * 0.9f) / width, (y + halfHeight * 0.85f) / tall)

    /** The side of a square as large as [box], in pixels. */
    val size: Float get() = sqrt(4 * 0.9f * 0.85f * halfWidth * halfHeight)

    fun photo(width: Int, tall: Int): Bitmap = Bitmap.createBitmap(width, tall, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.35f, 0.75f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun fill(colour: Long) = paint.apply { color = colour.toInt() }
        canvas.drawRect(0f, tall * 0.62f, width * 1f, tall * 1f, fill(0xFF968C78))
        canvas.translate(x, y)
        canvas.rotate(tilt)
        val a = halfWidth
        val b = halfHeight
        canvas.drawOval(-a * 1.9f, b * 1.05f, a * 1.9f, b * 4f, fill(0xFF3C466E))
        canvas.drawRect(-a * 0.35f, b * 0.7f, a * 0.35f, b * 1.3f, fill(0xFFC89678))
        canvas.drawOval(-a * 1.07f, -b * 1.07f, a * 1.07f, b * 0.3f, fill(0xFF281C14))
        when (look) {
            Look.FRONT -> face(canvas, RectF(-a, -b, a, b))
            Look.NO_EYES -> canvas.drawOval(-a, -b, a, b, fill(0xFFE0AC8C))
            Look.PROFILE -> {
                canvas.drawOval(-a, -b, a, b, fill(0xFFC89678))
                face(canvas, RectF(-a * 0.97f, -b, a * 0.13f, b))
            }
        }
    }

    private fun face(canvas: Canvas, at: RectF) {
        val drawn = SyntheticFace.bitmap(FACE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.shader = BitmapShader(drawn, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setRectToRect(RectF(FACE.cx - FACE.faceA, FACE.cy - FACE.faceB, FACE.cx + FACE.faceA, FACE.cy + FACE.faceB),
                    at, Matrix.ScaleToFit.FILL)
            })
        }
        canvas.drawOval(at, paint)
        drawn.recycle()
    }

    private companion object { val FACE = SyntheticFace.Spec(size = 1.5f) }
}
