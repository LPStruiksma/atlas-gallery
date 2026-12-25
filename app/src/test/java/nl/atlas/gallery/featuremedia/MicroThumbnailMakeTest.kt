package nl.atlas.gallery.featuremedia

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** #2323: what happens to a thumbnail whose load is cancelled, or whose photo goes out of reach, while it is made. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MicroThumbnailMakeTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Hands out one invented picture; [onOpen] runs when the decoder asks for it. */
    class PictureProvider : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            onOpen()
            return ParcelFileDescriptor.open(picture, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "image/png"
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        companion object {
            lateinit var picture: File
            var onOpen: () -> Unit = {}
        }
    }

    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private lateinit var store: MicroThumbnailStore

    // No size in the catalogue, so the embedded preview is not looked for.
    private val data = MicroThumbnailData(MediaRecord(
        id = 1L, uri = "content://atlas.invented/1", name = "Invented_1.png", relativePath = "Pictures/ATLAS-TEST/",
        sizeBytes = 1024L, takenAtMillis = 1_760_000_000_000L, isVideo = false,
        modifiedAtSeconds = 1_760_000_000L, providerVersion = "synth-v1", generationModified = 42L), "one")

    @Before fun picture() {
        PictureProvider.picture = tmp.newFile("picture.png").apply {
            outputStream().use { Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        PictureProvider.onOpen = {}
        Robolectric.setupContentProvider(PictureProvider::class.java, "atlas.invented")
        store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 1_000_000).apply { scan() }
    }

    @Test fun aPhotoDecodedWhileItsLoadIsCancelledIsKept() {
        val signal = CancellationSignal()
        PictureProvider.onOpen = signal::cancel
        val made = makeAndStore(resolver, store, data, signal, allowed = { true })
        assertTrue(signal.isCanceled)
        assertNotNull("the row came on screen: its tile asks for this very thumbnail", made)
        assertTrue(store.contains("one"))
    }

    @Test fun aLoadCancelledBeforeItsDecodeStartsNone() {
        var opened = false
        PictureProvider.onOpen = { opened = true }
        assertThrows(CancellationException::class.java) {
            makeAndStore(resolver, store, data, CancellationSignal().apply { cancel() }, allowed = { true })
        }
        assertFalse(opened)
        assertFalse(store.contains("one"))
    }

    /** Access that ends empties the folder; a decode that was running must not put a copy back. */
    @Test fun accessLostWhileAPhotoIsDecodedLeavesNoCopy() {
        for (lostAt in 1..2) {
            var asked = 0
            assertNull(makeAndStore(resolver, store, data, allowed = { ++asked < lostAt }))
            assertEquals(lostAt, asked)
            assertFalse("lost at look $lostAt", store.contains("one"))
            assertEquals(0L, store.bytesUsed)
        }
    }

    @Test fun aFullStoreKeepsWhatIsMadeForTheScreen() {
        val full = MicroThumbnailStore(tmp.newFolder("full"), budgetBytes = 100_000).apply { scan() }
        full.write("older", ByteArray(100_000))
        assertTrue(full.full())
        assertNotNull(makeAndStore(resolver, full, data, allowed = { true }))
        assertTrue(full.contains("one"))
        full.write("browsed", ByteArray(7_000))
        assertFalse("its reserve is used", full.keepsBrowsed())
        assertNotNull("still shown", makeAndStore(resolver, full, data.copy(diskKey = "two"), allowed = { true }))
        assertFalse(full.contains("two"))
    }
}
