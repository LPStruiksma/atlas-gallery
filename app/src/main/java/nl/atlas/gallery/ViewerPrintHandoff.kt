package nl.atlas.gallery

import android.content.Context
import android.util.Log
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.FileOutputStream

/** Only the bitmap pixels are drawn; no EXIF or location metadata enters the PDF. */
internal object ViewerPrintHandoff {
    enum class Result(val message: String) {
        STARTED("Android print preview opened"),
        UNSUPPORTED("Only local still photos can be printed"),
        UNREADABLE("This photo could not be opened for printing"),
        UNAVAILABLE("Android printing is unavailable")
    }

    /** Android specifies MediaSize in mils and resolution in dots per inch. */
    internal data class PageGeometry(
        val width: Int, val height: Int, val marginLeft: Int,
        val marginTop: Int, val drawableWidth: Int, val drawableHeight: Int
    )

    internal fun geometry(attributes: PrintAttributes): PageGeometry {
        val size = attributes.mediaSize ?: PrintAttributes.MediaSize.NA_LETTER
        val margins = attributes.minMargins ?: PrintAttributes.Margins.NO_MARGINS
        return geometryMils(
            size.widthMils, size.heightMils,
            margins.leftMils, margins.topMils, margins.rightMils, margins.bottomMils
        )
    }

    /**
     * Pure page geometry in thousandths of an inch, testable without Android
     * framework stubs. The platform adapter supplies the selected print options.
     */
    internal fun geometryMils(
        widthMils: Int, heightMils: Int,
        leftMils: Int, topMils: Int, rightMils: Int, bottomMils: Int
    ): PageGeometry {
        require(widthMils > 0 && heightMils > 0)
        // PdfDocument page coordinates are points (1/72 inch); orientation is
        // supplied by the selected paper geometry, not by the photo bitmap.
        fun points(mils: Int): Int =
            ((mils.toLong() * 72L + 500L) / 1000L).toInt()
        val w = points(widthMils).coerceAtLeast(1)
        val h = points(heightMils).coerceAtLeast(1)
        val left = points(leftMils).coerceIn(0, w - 1)
        val top = points(topMils).coerceIn(0, h - 1)
        val right = points(rightMils).coerceAtLeast(0)
        val bottom = points(bottomMils).coerceAtLeast(0)
        return PageGeometry(w, h, left, top,
            (w - left - right).coerceAtLeast(1), (h - top - bottom).coerceAtLeast(1))
    }

    /** Power-of-two sampling keeps high-resolution photos below the printable pixel budget. */
    internal fun sampleSize(imageWidth: Int, imageHeight: Int, pageWidth: Int, pageHeight: Int): Int {
        require(imageWidth > 0 && imageHeight > 0 && pageWidth > 0 && pageHeight > 0)
        val targetWidth = pageWidth * 4L
        val targetHeight = pageHeight * 4L
        var sample = 1
        while (sample < 1 shl 30 &&
            ((imageWidth.toLong() / sample) > targetWidth * 2 ||
                (imageHeight.toLong() / sample) > targetHeight * 2 ||
                (imageWidth.toLong() / sample) * (imageHeight.toLong() / sample) > 16_000_000L)
        ) sample *= 2
        return sample
    }

    fun print(context: Context, record: MediaRecord): Result {
        if (record.isVideo ||
            !ViewerImageActionHandoff.isSingleMediaStoreImage(record.uri, record.id))
            return Result.UNSUPPORTED
        try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(record.uri), "r")?.use {
                if (it.length == 0L) return Result.UNREADABLE
            } ?: return Result.UNREADABLE
        } catch (error: Exception) {
            Log.w("AtlasPrint", "Opening photo for print failed", error)
            return Result.UNREADABLE
        }
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: return Result.UNAVAILABLE
        return try {
            manager.print("ATLAS photo", PhotoAdapter(context, record.uri), null)
            Result.STARTED
        } catch (error: Exception) {
            Log.e("AtlasPrint", "Android print handoff failed", error)
            Result.UNAVAILABLE
        }
    }

    private class PhotoAdapter(private val context: Context, private val uri: String) :
        PrintDocumentAdapter() {
        private var attributes: PrintAttributes? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?, newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal, callback: LayoutResultCallback,
            extras: android.os.Bundle?
        ) {
            attributes = newAttributes
            if (cancellationSignal.isCanceled) {
                callback.onLayoutCancelled()
                return
            }
            callback.onLayoutFinished(
                PrintDocumentInfo.Builder("ATLAS photo.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                    .setPageCount(1)
                    .build(),
                oldAttributes != newAttributes
            )
        }

        override fun onWrite(
            pages: Array<out PageRange>, destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal, callback: WriteResultCallback
        ) {
            if (cancellationSignal.isCanceled) {
                callback.onWriteCancelled()
                return
            }
            if (pages.none { it.start <= 0 && it.end >= 0 }) {
                callback.onWriteFinished(emptyArray())
                return
            }
            val chosen = attributes ?: run {
                callback.onWriteFailed("Print layout attributes are unavailable")
                return
            }
            val pageSize = geometry(chosen)
            val document = PdfDocument()
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(Uri.parse(uri))?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                } ?: throw IllegalStateException("The selected photo stream could not be opened")
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                    throw IllegalStateException("The selected photo dimensions could not be decoded")
                val sample = sampleSize(bounds.outWidth, bounds.outHeight,
                    pageSize.drawableWidth, pageSize.drawableHeight)
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = context.contentResolver.openInputStream(Uri.parse(uri))?.use {
                    BitmapFactory.decodeStream(it, null, options)
                } ?: throw IllegalStateException("The sampled photo could not be decoded")
                try {
                    if (cancellationSignal.isCanceled) {
                        callback.onWriteCancelled()
                        return
                    }
                    val page = document.startPage(PdfDocument.PageInfo.Builder(
                        pageSize.width, pageSize.height, 1).create())
                    val scale = minOf(
                        pageSize.drawableWidth.toFloat() / bitmap.width,
                        pageSize.drawableHeight.toFloat() / bitmap.height
                    )
                    val width = bitmap.width * scale
                    val height = bitmap.height * scale
                    val left = pageSize.marginLeft + (pageSize.drawableWidth - width) / 2f
                    val top = pageSize.marginTop + (pageSize.drawableHeight - height) / 2f
                    page.canvas.drawBitmap(bitmap, null,
                        android.graphics.RectF(left, top, left + width, top + height), null)
                    document.finishPage(page)
                } finally {
                    bitmap.recycle()
                }
                if (cancellationSignal.isCanceled) {
                    callback.onWriteCancelled()
                } else {
                    // The print framework owns destination; do not close its descriptor.
                    val output = FileOutputStream(destination.fileDescriptor)
                    document.writeTo(output)
                    output.flush()
                    callback.onWriteFinished(arrayOf(PageRange(0, 0)))
                }
            } catch (error: Exception) {
                Log.e("AtlasPrint", "Writing print document failed", error)
                callback.onWriteFailed(error.stackTraceToString())
            } finally {
                document.close()
            }
        }
    }
}
