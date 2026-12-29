package nl.atlas.gallery.featuremedia

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionPhotoLookupDeviceTest {
    @Test fun lookupSyntheticMediaStoreImages() = runBlocking {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val lookup = MotionPhotoLookup(resolver)

        suspend fun lookupImage(bytes: ByteArray): MotionPhotoDetectionResult {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "atlas-motion-${UUID.randomUUID()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            return try {
                requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
                val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                assertEquals(1, resolver.update(uri, publish, null, null))
                lookup.lookup(uri, uri.toString(), 1)
            } finally {
                resolver.delete(uri, null, null)
            }
        }

        suspend fun checkImage(bytes: ByteArray, expected: MotionPhotoDetectionResult) =
            assertEquals(expected, lookupImage(bytes))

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

        // Samsung without XMP. Still and clip are both longer than the 256 KiB read at each end of the
        // file, so only the directory leads to the clip.
        val longStill = jpeg.copyOf(300 * 1024)
        val longClip = clip.copyOf(600 * 1024)
        checkImage(
            longStill + samsungTrailer(longClip),
            MotionPhotoDetectionResult.Found(MotionVideoRange(longStill.size + 24L, longClip.size.toLong())),
        )
        val header = "mpv2".toByteArray() + ByteBuffer.allocate(8).putInt(longStill.size).putInt(longClip.size).array()
        checkImage(
            longStill + longClip + samsungTrailer(header),
            MotionPhotoDetectionResult.Found(MotionVideoRange(longStill.size.toLong(), longClip.size.toLong())),
        )
        val damaged = lookupImage(longStill + samsungTrailer(longClip, directoryLength = -1))
        assertTrue("$damaged", damaged is MotionPhotoDetectionResult.Failure && "4294967295" in "${damaged.cause}")
    }

    /** One MotionPhoto_Data block (type 0x0a30), the SEFH directory that points back at it, and SEFT. */
    internal fun samsungTrailer(data: ByteArray, directoryLength: Int = 24): ByteArray {
        val name = "MotionPhoto_Data".toByteArray()
        val blockSize = 8 + name.size + data.size
        return ByteBuffer.allocate(blockSize + 32).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x0a30 shl 16).putInt(name.size).put(name).put(data)
            .put("SEFH".toByteArray()).putInt(101).putInt(1)
            .putInt(0x0a30 shl 16).putInt(blockSize).putInt(blockSize)
            .putInt(directoryLength).put("SEFT".toByteArray())
            .array()
    }
}
