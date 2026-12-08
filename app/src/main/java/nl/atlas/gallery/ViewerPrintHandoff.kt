package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.net.Uri
import java.io.FileOutputStream
import java.io.IOException

/**
 * SYS-1: the selected MediaStore still is rendered into a single printable page.
 * The Android print framework owns preview, printer selection, cancellation and
 * the final output. No media metadata or EXIF is copied into the print document.
 */
internal object ViewerPrintHandoff {
    enum class Result(val message: String) {
        STARTED("Android print preview opened"),
        UNSUPPORTED("Only local still photos can be printed"),
        UNREADABLE("This photo could not be opened for printing"),
        UNAVAILABLE("Android printing is unavailable")
    }

    fun print(context: Context, record: MediaRecord): Result {
        if (record.isVideo ||
            !ViewerImageActionHandoff.isSingleMediaStoreImage(record.uri, record.id))
            return Result.UNSUPPORTED
        val resolver = context.contentResolver
        try {
            resolver.openAssetFileDescriptor(Uri.parse(record.uri), "r")?.use {
                if (it.length == 0L) return Result.UNREADABLE
            } ?: return Result.UNREADABLE
        } catch (_: Exception) {
            return Result.UNREADABLE
        }
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: return Result.UNAVAILABLE
        return try {
            manager.print("ATLAS photo", PhotoAdapter(context, record.uri), null)
            Result.STARTED
        } catch (_: Exception) {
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
            pages: Array<out android.print.PageRange>,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal,
            callback: WriteResultCallback
        ) {
            if (cancellationSignal.isCanceled) {
                callback.onWriteCancelled()
                return
            }
            val document = PdfDocument()
            try {
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                    BitmapFactory.decodeStream(input)
                }?.let { bitmap ->
                    val pageWidth = 612
                    val pageHeight = 792
                    val page = document.startPage(PdfDocument.PageInfo.Builder(
                        pageWidth, pageHeight, 1).create())
                    val scale = minOf(
                        pageWidth.toFloat() / bitmap.width,
                        pageHeight.toFloat() / bitmap.height
                    )
                    val w = bitmap.width * scale
                    val h = bitmap.height * scale
                    val left = (pageWidth - w) / 2f
                    val top = (pageHeight - h) / 2f
                    page.canvas.drawBitmap(bitmap, null,
                        android.graphics.RectF(left, top, left + w, top + h), null)
                    document.finishPage(page)
                    bitmap.recycle()
                    if (cancellationSignal.isCanceled) callback.onWriteCancelled()
                    else {
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            document.writeTo(output)
                        }
                        callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                    }
                } ?: callback.onWriteFailed("The selected photo could not be decoded")
            } catch (error: Exception) {
                callback.onWriteFailed(error.message ?: error.toString())
            } finally {
                document.close()
            }
        }
    }
}
