package nl.atlas.gallery.featuremedia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Looper
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuregrid.warmMediaTiles
import nl.atlas.gallery.presentationCacheKeyOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What is decoded ahead of a scroll or pinch is the very picture its tile shows. It used to be decoded to fit
 * inside the asked size while a tile fills it, so for every photo that is not square the tile decoded the
 * original once more, and stayed empty meanwhile: it had counted on the picture in memory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TileAheadJvmTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = AtomicInteger()
    private val sources = java.util.concurrent.CopyOnWriteArrayList<DataSource?>()

    private fun photo(id: Long, width: Int, height: Int) = MediaRecord(
        id = id, uri = "content://atlas.ahead/$id", name = "Synthetic_$id.png",
        relativePath = "Pictures/ATLAS-TEST/", sizeBytes = 1024L, takenAtMillis = 1_760_000_000_000L,
        isVideo = false, modifiedAtSeconds = 1_760_000_000L, providerVersion = "synth-v1",
        generationModified = 42L, widthPixels = width, heightPixels = height)

    private fun picture(width: Int, height: Int) {
        MicroThumbnailMakeTest.PictureProvider.picture = tmp.newFile().apply {
            outputStream().use { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // Robolectric's decoder aborts the process when two threads are the first to use it.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(MicroThumbnailMakeTest.PictureProvider.picture))
    }

    @Before fun provider() {
        // No small copies: the sharp picture is all a tile has.
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        Robolectric.setupContentProvider(MicroThumbnailMakeTest.PictureProvider::class.java, "atlas.ahead")
        MicroThumbnailMakeTest.PictureProvider.onOpen = { opened.incrementAndGet() }
        gridReadProbe = { path, _, source -> if (path == "visible") sources += source }
    }

    @After fun reset() {
        gridReadProbe = null
        MicroThumbnailMakeTest.PictureProvider.onOpen = {}
        SingletonImageLoader.get(context).memoryCache?.clear()
    }

    private fun tileOf(media: MediaRecord) {
        var shown by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides EPOCH) {
                if (shown) MediaPreview(media, Modifier.size(100.dp), ContentScale.Crop, PIXELS, gridTile = true)
            }
        }
        compose.runOnIdle { shown = true }
        waitFor("the picture of the tile") { compose.waitForIdle(); sources.isNotEmpty() }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            check(System.nanoTime() < until) { "$what never came" }
            shadowOf(Looper.getMainLooper()).idle()
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
        }
    }

    private fun decodedAheadOnce(media: MediaRecord, width: Int, height: Int) {
        // Coil ends a request on the main thread, so that thread may not wait for it standing still.
        val warming = CoroutineScope(Dispatchers.Default).launch {
            warmMediaTiles(context, listOf(media), EPOCH, mapOf(0 to PIXELS), IntArray(0), "test")
        }
        waitFor("the picture decoded ahead") { warming.isCompleted }
        val key = MemoryCache.Key(media.presentationCacheKeyOrNull(PIXELS, EPOCH)!!)
        val ahead = SingletonImageLoader.get(context).memoryCache?.get(key)
        assertNotNull(ahead)
        assertEquals("$width x $height", "${ahead!!.image.width} x ${ahead.image.height}")
        val before = opened.get()
        tileOf(media)
        assertEquals("the photo was opened again", before, opened.get())
        assertEquals(listOf<DataSource?>(DataSource.MEMORY_CACHE), sources.toList())
    }

    @Test fun aWidePhotoIsDecodedOnce() {
        picture(1600, 1200)
        decodedAheadOnce(photo(1, 1600, 1200), 533, 400)
    }

    @Test fun aTallPhotoIsDecodedOnce() {
        picture(900, 1600)
        decodedAheadOnce(photo(2, 900, 1600), 400, 711)
    }

    @Test fun aSmallPhotoIsNotBlownUp() {
        picture(200, 150)
        decodedAheadOnce(photo(3, 200, 150), 200, 150)
    }

    private companion object {
        const val EPOCH = 3L
        const val PIXELS = 400
    }
}
