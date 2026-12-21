package nl.atlas.gallery.featuremedia

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionPhotoLookupDeviceTest {
    @Test fun lookupSyntheticMediaStoreImages() = runBlocking {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val lookup = MotionPhotoLookup(resolver)

        suspend fun checkImage(bytes: ByteArray, expected: MotionPhotoDetectionResult) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "atlas-motion-${UUID.randomUUID()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
                val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                assertEquals(1, resolver.update(uri, publish, null, null))
                assertEquals(expected, lookup.lookup(uri, uri.toString(), 1))
            } finally {
                resolver.delete(uri, null, null)
            }
        }

        val output = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
        bitmap.recycle()
        val jpeg = output.toByteArray()
        val clip = byteArrayOf(0, 0, 0, 20) + "ftypisom".toByteArray() + ByteArray(4) + "isom".toByteArray()
        val xmp = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                  GCamera:MicroVideo="1" GCamera:MicroVideoOffset="${clip.size}"/>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent().toByteArray()
        val size = xmp.size + 2
        val app1 = byteArrayOf(0xff.toByte(), 0xe1.toByte(), (size shr 8).toByte(), size.toByte()) + xmp
        val still = jpeg.copyOf(2) + app1 + jpeg.copyOfRange(2, jpeg.size)
        checkImage(still + clip, MotionPhotoDetectionResult.Found(MotionVideoRange(still.size.toLong(), clip.size.toLong())))
        checkImage(jpeg, MotionPhotoDetectionResult.NotFound)
    }
}
