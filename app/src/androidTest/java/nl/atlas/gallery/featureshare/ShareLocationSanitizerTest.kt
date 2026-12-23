package nl.atlas.gallery.featureshare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64

/** Framework decode corroboration; exact-head hosted emulator execution is still required. */
@RunWith(AndroidJUnit4::class)
class ShareLocationSanitizerTest {
    @Test fun jpegCopyMatchesFrameworkEncodingByteForByteAfterRemovingXmp() {
        val encoded = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888)
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, encoded))
        bitmap.recycle()
        // Some framework encoders add a color profile. Use the same compressed
        // image without optional leading APP segments as the byte comparison fixture.
        val raw = encoded.toByteArray()
        var start = 2
        while (raw[start] == (-1).toByte() && (raw[start + 1].toInt() and 255) in 0xe0..0xef) {
            start += 2 + (raw[start + 2].toInt() and 255) * 256 + (raw[start + 3].toInt() and 255)
        }
        val jpeg = raw.copyOf(2) + raw.copyOfRange(start, raw.size)
        val xmp = "http://ns.adobe.com/xap/1.0/\u0000<rdf:Description exif:GPSLatitude='1,2N'/>".toByteArray()
        val bytes = jpeg.copyOf(2) + byteArrayOf(-1, -31, 0, (xmp.size + 2).toByte()) +
            xmp + jpeg.copyOfRange(2, jpeg.size)
        val source = object : ShareLocationSanitizer.Source {
            override fun identity() = ShareLocationSanitizer.Identity(
                "content://synthetic/jpeg", 2, bytes.size.toLong(), 1, 1, "image/jpeg", true,
            )
            override fun open() = bytes.inputStream()
        }
        val root = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("share-jpeg-test")
        try {
            val result = ShareLocationSanitizer(root).sanitize(source) as ShareLocationSanitizer.Result.Verified
            result.handle.use { handle ->
                val copy = handle.open().use { it.readBytes() }
                assertArrayEquals(jpeg, copy)
                assertEquals(8, checkNotNull(BitmapFactory.decodeByteArray(copy, 0, copy.size)).width)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun generatedPngDerivativeDecodesWithPreservedDimensions() {
        val bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQMgkDAAD4AJ3MaiF4AAAAAElFTkSuQmCC")
        val id = ShareLocationSanitizer.Identity("content://synthetic/1", 1, bytes.size.toLong(), 1, 1, "image/png", true)
        val source = object : ShareLocationSanitizer.Source { override fun identity() = id; override fun open() = ByteArrayInputStream(bytes) }
        val root = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.resolve("share-sanitizer-test")
        root.deleteRecursively()
        val verified = ShareLocationSanitizer(root).sanitize(source) as ShareLocationSanitizer.Result.Verified
        verified.handle.open().use { val bitmap = BitmapFactory.decodeStream(it); assertNotNull(bitmap); assertEquals(1, bitmap.width); assertEquals(1, bitmap.height) }
        verified.handle.close(); root.deleteRecursively()
    }
}
