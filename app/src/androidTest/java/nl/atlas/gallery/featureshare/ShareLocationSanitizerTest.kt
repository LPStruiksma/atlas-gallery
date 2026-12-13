package nl.atlas.gallery.featureshare

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.Base64

/** Framework decode corroboration; exact-head hosted emulator execution is still required. */
@RunWith(AndroidJUnit4::class)
class ShareLocationSanitizerTest {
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
