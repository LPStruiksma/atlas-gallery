package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * ALBUM-M1d (#1856): true MediaProvider journey using invented pixels in disposable
 * folders. No owner media is read, and only the rows inserted by this fixture are deleted.
 */
@RunWith(AndroidJUnit4::class)
class FileRenameJourneyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun seed(name: String, folder: String, bytes: ByteArray): Uri {
        val uri = requireNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            return uri
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    private fun file(uri: Uri): MediaRecord {
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE)
        return requireNotNull(resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else MediaRecord(
                id = requireNotNull(uri.lastPathSegment).toLong(),
                uri = uri.toString(),
                name = cursor.getString(0),
                relativePath = cursor.getString(1),
                sizeBytes = cursor.getLong(2),
                takenAtMillis = 0L,
                isVideo = false,
                volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY)
        })
    }

    private fun pixels(): ByteArray {
        val bmp = Bitmap.createBitmap(18, 12, Bitmap.Config.ARGB_8888)
        return try {
            bmp.eraseColor(Color.rgb(38, 72, 131))
            ByteArrayOutputStream().use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bmp.recycle() }
    }

    private fun bytes(uri: Uri): ByteArray =
        requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

    @Test fun renameCancelCollisionAndBytesAreRealProviderOutcomes() {
        assumeTrue("MediaStore RELATIVE_PATH requires API29+", Build.VERSION.SDK_INT >= 29)
        val token = UUID.randomUUID().toString()
        val path = "Pictures/ATLAS-M1d-$token/"
        val originalName = "before-$token.png"
        val newName = "after-$token.png"
        val existingName = "occupied-$token.png"
        val fixture = pixels()
        val owned = ArrayList<Uri>()
        try {
            val uri = seed(originalName, path, fixture).also(owned::add)
            val record = file(uri)
            assertArrayEquals("Synthetic bytes must survive publishing", fixture, bytes(uri))
            val canceled = MediaStoreFileRename.prepare(context, record, newName)
            // App-owned provider rows need no Android consent. A user cancel would
            // simply abstain from apply: the source remains unchanged.
            if (canceled is FileRenameOutcome.Consent) {
                assertEquals(originalName, file(uri).name)
            } else {
                // On an app-owned source prepare immediately applies the rename.
                assertTrue("Unexpected prepare outcome: $canceled",
                    canceled is FileRenameOutcome.Confirmed)
                assertEquals(newName, file(uri).name)
                assertArrayEquals("Rename must preserve file bytes", fixture, bytes(uri))
            }
            val renamed = file(uri)
            if (renamed.name != newName) {
                val afterConsent = MediaStoreFileRename.apply(context, record, newName)
                assertTrue("Provider rename denied: $afterConsent",
                    afterConsent is FileRenameOutcome.Confirmed)
            }
            assertEquals("Identity must remain the same URI", uri.toString(), file(uri).uri)
            assertEquals(newName, file(uri).name)
            assertArrayEquals("Bytes unchanged across provider update", fixture, bytes(uri))

            val collisionUri = seed(existingName, path, fixture).also(owned::add)
            assertEquals(existingName, file(collisionUri).name)
            val beforeCollision = file(uri)
            val blocked = MediaStoreFileRename.prepare(context, beforeCollision, existingName)
            assertTrue("Same-folder collision must be refused: $blocked",
                blocked is FileRenameOutcome.Refused)
            assertEquals(newName, file(uri).name)
            assertEquals(existingName, file(collisionUri).name)
            assertArrayEquals(fixture, bytes(uri))
            assertArrayEquals(fixture, bytes(collisionUri))
            // A rejected draft and a canceled dialog never call apply.
            assertTrue(planFileNameRename(newName, "bad/name", emptySet())
                is FileNameRenameDecision.Refused)
            assertEquals(newName, file(uri).name)
        } finally {
            owned.forEach { resolver.delete(it, null, null) }
        }
    }
}
