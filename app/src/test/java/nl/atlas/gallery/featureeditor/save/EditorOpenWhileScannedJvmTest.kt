package nl.atlas.gallery.featureeditor.save

import android.content.ContentUris
import android.provider.MediaStore
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Android stamps the row of a photo again just after it was written, while the editor opens it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class EditorOpenWhileScannedJvmTest {
    private val photo = ChangingPicture(7, "just-saved.png", "Pictures/", 1_790_000_000_000L)
    @get:Rule val library = ChangingMediaLibrary(listOf(photo))

    private val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, photo.id)
    private var reads = 0

    /** A saver whose first [stamped] reads of the photo each meet a new stamp on its row. */
    private fun saver(stamped: Int) = EditorSaver(RuntimeEnvironment.getApplication(), beforeRead = {
        reads++
        if (reads <= stamped) library.pictures = listOf(library.pictures.single().let { it.copy(generation = it.generation + 1) })
    })

    @Test fun aScanDuringTheOpenIsWaitedFor() = runBlocking {
        val opened = saver(stamped = 1).openSource(uri)
        assertEquals("two reads that met the scan, two that did not", 4, reads)
        val bytes = RuntimeEnvironment.getApplication().contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertArrayEquals(bytes, opened.renderBytes())
    }

    @Test fun aPhotoThatKeepsChangingIsRefused() = runBlocking {
        val refused = runCatching { saver(stamped = Int.MAX_VALUE).openSource(uri) }.exceptionOrNull()
        assertTrue("$refused", refused is IllegalStateException)
        assertEquals("Media changed while opening editor source", refused!!.message)
    }
}
