package nl.atlas.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #1898: the app's own decoder on a real JPEG, for the small crop and for the one large face. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LargeFaceCropDecoderTest {
    class Photos : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/jpeg"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(photo(), ParcelFileDescriptor.MODE_READ_ONLY)
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    /** A grey photo with a red "face" of 480 x 480 px in it, and a blue chin on its lower half. */
    private fun write(width: Int, height: Int): IndexedFaceBox {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val left = width / 2f
        val top = height / 4f
        Canvas(image).apply {
            drawColor(Color.GRAY)
            drawRect(left, top, left + 480, top + 480, Paint().apply { color = Color.RED })
            drawRect(left, top + 240, left + 480, top + 480, Paint().apply { color = Color.BLUE })
        }
        photo().outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        image.recycle()
        return IndexedFaceBox(left / width, top / height, (left + 480) / width, (top + 480) / height)
    }

    private fun <T> background(work: () -> T): T = Executors.newSingleThreadExecutor().let {
        try { it.submit(Callable(work)).get() } finally { it.shutdown() }
    }

    private fun assertFace(crop: Bitmap) {
        fun at(x: Float, y: Float) = crop.getPixel((crop.width * x).toInt(), (crop.height * y).toInt())
        fun red(c: Int) = Color.red(c) > 200 && Color.blue(c) < 60
        fun blue(c: Int) = Color.blue(c) > 200 && Color.red(c) < 60
        assertTrue("the face is in the middle", red(at(0.5f, 0.4f)) && blue(at(0.5f, 0.6f)))
        assertTrue("with its margin around it", !red(at(0.05f, 0.4f)) && !blue(at(0.95f, 0.6f)))
    }

    @Test fun theLargeFaceHasThePhotosOwnPixels() {
        Robolectric.setupContentProvider(Photos::class.java, "media")
        val decoder = MediaStoreFaceCropDecoder(RuntimeEnvironment.getApplication().contentResolver)
        val uri = "content://media/external_primary/images/media/1"
        // 480 px and a quarter of that on each side.
        for ((width, height, edge) in listOf(Triple(3000, 2000, 640), Triple(6000, 2000, 360))) {
            val box = write(width, height)
            val small = background { decoder.decodeAt(uri, box, null) }!!
            val large = background { decoder.decodeLarge(uri, box, null) }!!
            assertFace(small)
            assertFace(large)
            assertTrue("small ${small.width}", small.width <= FaceCropGeometry.TARGET_EDGE + 2)
            assertEquals("a $width px photo", edge.toFloat(), large.width.toFloat(), 2f)
        }
    }

    private companion object {
        fun photo() = File(RuntimeEnvironment.getApplication().cacheDir, "synthetic.jpg")
    }
}
