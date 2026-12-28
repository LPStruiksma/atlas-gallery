package nl.atlas.gallery.featuremedia

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.EventListener
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.pxOrElse
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.DecodedImageFence
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.ViewerInstantPreview
import nl.atlas.gallery.featuregrid.gridPreviewRequestPixels
import nl.atlas.gallery.mayLosePhotos
import nl.atlas.gallery.mediaPreviewRequest
import nl.atlas.gallery.viewerBaseRequestOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * PERF-KEY-1 (#1209): a library change keeps every decoded picture, and access
 * that shrank keeps none. Real requests, a real Coil memory cache, invented
 * photos; an [EventListener] counts each picture that had to be read again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DecodedImageFenceTest {
    private val none = GalleryMediaGrant(images = false, videos = false, selected = false)
    private val all = GalleryMediaGrant(images = true, videos = true, selected = true)
    private val photosOnly = GalleryMediaGrant(images = true, videos = false, selected = false)
    private val videosOnly = GalleryMediaGrant(images = false, videos = true, selected = false)
    private val picked = GalleryMediaGrant(images = false, videos = false, selected = true)

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val reads = AtomicInteger()
    private val loader = ImageLoader.Builder(context)
        .components {
            add(Fetcher.Factory<Uri> { _, options, _ ->
                Fetcher {
                    ImageFetchResult(ColorImage(width = options.size.width.pxOrElse { 1 },
                        height = options.size.height.pxOrElse { 1 }, size = 1_000L),
                        isSampled = true, dataSource = DataSource.DISK)
                }
            })
        }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(64L * 1024 * 1024).build() }
        .eventListener(object : EventListener() {
            override fun fetchStart(request: ImageRequest, fetcher: Fetcher, options: coil3.request.Options) {
                reads.incrementAndGet()
            }
        })
        .interceptorCoroutineContext(Dispatchers.Default)
        .build()
    private val fence = DecodedImageFence().apply { emptyOnLoss { loader.memoryCache?.clear() } }

    private fun photo(id: Long) = MediaRecord(id, "content://media/external/images/media/$id",
        "Synthetic_$id.jpg", "DCIM/Camera/", 1_000_000L, 1_760_000_000_000L - id * 1_000L, isVideo = false,
        modifiedAtSeconds = 1_760_000_000L, providerVersion = "synthetic-v1", generationModified = 40L + id,
        widthPixels = 4000, heightPixels = 3000)

    private val library = (1L..2_000L).map(::photo)

    /** What a phone has in memory with Pictures open: the screen, the rows warmed around it, one opened photo. */
    private fun requests(items: List<MediaRecord>, scope: Long): List<ImageRequest> =
        items.take(TILES).map { mediaPreviewRequest(context, it, 400, scope) } +
            mediaPreviewRequest(context, items[3], ViewerInstantPreview.VIEWER_PREVIEW_PIXELS, scope) +
            viewerBaseRequestOrNull(context, items[3], scope, forceFresh = false, imageRevision = 0L, requireKey = true)!!

    /** Shows the pictures and returns how many of them were not in memory. */
    private fun show(items: List<MediaRecord>, scope: Long): Int = load(requests(items, scope))

    private fun load(batch: List<ImageRequest>): Int {
        val before = reads.get()
        val work = Dispatchers.Default
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        Thread {
            try {
                runBlocking(work) {
                    batch.map { async { loader.execute(it) } }.forEach {
                        assertTrue("$it", it.await() is SuccessResult)
                    }
                }
            } catch (t: Throwable) { failure = t } finally { done.countDown() }
        }.start()
        while (!done.await(5, TimeUnit.MILLISECONDS)) shadowOf(Looper.getMainLooper()).idle()
        failure?.let { throw it }
        return reads.get() - before
    }

    @Test fun aLibraryChangeReadsOnlyTheNewPhotoAgain() {
        // The old rule: the key carried the publication's own number.
        assertEquals(TILES + 2, show(library, scope = 1L))
        val oldUnchanged = show(library.toList(), scope = 2L)
        val oldOneAdded = show(listOf(photo(5_001L)) + library, scope = 3L)

        // The fence, driven the way GalleryViewModel publishes.
        loader.memoryCache!!.clear()
        fun publish(items: List<MediaRecord>): Int {
            fence.publishing(all)
            return show(items, fence.generation.value)
        }
        assertEquals(TILES + 2, publish(library))
        val unchanged = publish(library.map { it.copy() })
        val oneAdded = publish(listOf(photo(5_001L)) + library)
        println("ATLAS_KEY1 pictures=${TILES + 2} library=${library.size} read_again " +
            "unchanged: before=$oldUnchanged after=$unchanged; " +
            "one_photo_added: before=$oldOneAdded after=$oneAdded")

        assertEquals("the old key read everything again", TILES + 2, oldUnchanged)
        assertEquals("the old key read everything again", TILES + 2, oldOneAdded)
        assertEquals("nothing changed, so nothing is read", 0, unchanged)
        // The opened photo is now the added photo's neighbour: its two sizes are new, and so is the new tile.
        assertEquals("only the new photo and the newly opened one", 1 + 2, oneAdded)
    }

    @Test fun insertingAtTheTopKeepsEachDecodedTileAtBothGridWidths() {
        for (columns in listOf(4, 7)) {
            loader.memoryCache!!.clear()
            val pixels = gridPreviewRequestPixels(1080 / columns, 1080 / columns)
            fun window(items: List<MediaRecord>): List<ImageRequest> {
                fence.publishing(all)
                return items.take(15 * columns).map {
                    mediaPreviewRequest(context, it, pixels, fence.generation.value)
                }
            }
            val cold = window(library)
            assertEquals(cold.size, load(cold))
            fun image(request: ImageRequest) =
                checkNotNull(loader.memoryCache!![MemoryCache.Key(request.memoryCacheKey!!)]).image
            val decoded = cold.associate { it.data to image(it) }
            assertEquals(0, load(window(library.map { it.copy() })))
            val inserted = window(listOf(photo(5_001L)) + library)
            assertEquals("$columns columns", 1, load(inserted))
            for (tile in inserted.drop(1)) {
                org.junit.Assert.assertSame(decoded.getValue(tile.data), image(tile))
            }
            // Jump away and back. Only the cold window needs fetching.
            val away = window(library.drop(500))
            assertEquals(away.size, load(away))
            assertEquals(0, load(inserted))
            fence.observe(photosOnly)
            assertEquals(inserted.size, load(window(listOf(photo(5_001L)) + library)))
        }
    }

    @Test fun anEditedPhotoIsTheOnlyOneReadAgain() {
        fence.publishing(all)
        show(library, fence.generation.value)
        fence.publishing(all)
        val edited = library.map { if (it.id == 9L) it.copy(generationModified = 9_000L, sizeBytes = 7L) else it }
        assertEquals(1, show(edited, fence.generation.value))
    }

    @Test fun noPictureSurvivesAccessThatShrank() {
        for ((from, to) in listOf(all to photosOnly, all to videosOnly, all to picked, all to none, photosOnly to picked)) {
            val fence = DecodedImageFence().apply { emptyOnLoss { loader.memoryCache?.clear() } }
            fence.publishing(from)
            val before = fence.generation.value
            show(library, before)
            fence.observe(to)
            assertEquals("$from to $to: the memory cache is empty", 0L, loader.memoryCache!!.size)
            assertNotEquals("$from to $to: old keys are out of reach", before, fence.generation.value)

            // A read that began under the old access ends now and stores its picture.
            show(library, before)
            val now = fence.generation.value
            for (request in requests(library, now))
                assertNull("$from to $to", loader.memoryCache!![MemoryCache.Key(request.memoryCacheKey!!)])
            // Giving access back does not bring that picture back either.
            fence.observe(from)
            assertEquals(TILES + 2, show(library, fence.generation.value))
            loader.memoryCache!!.clear()
        }
    }

    @Test fun everyCatalogueOfHandPickedPhotosStartsAfresh() {
        fence.publishing(picked)
        show(library, fence.generation.value)
        // The same permission bits, perhaps other photos.
        fence.publishing(picked)
        assertEquals(0L, loader.memoryCache!!.size)
        assertEquals(TILES + 2, show(library, fence.generation.value))
    }

    @Test fun moreAccessKeepsWhatIsDecoded() {
        fence.publishing(photosOnly)
        show(library, fence.generation.value)
        fence.publishing(all)
        assertEquals(0, show(library, fence.generation.value))
    }

    @Test fun onlyTheAccessThatWentAwayCounts() {
        assertFalse(mayLosePhotos(none, all))
        assertFalse(mayLosePhotos(none, picked))
        assertFalse(mayLosePhotos(photosOnly, all))
        assertFalse(mayLosePhotos(picked, all))
        assertFalse(mayLosePhotos(all, all.copy(selected = false)))
        assertFalse(mayLosePhotos(photosOnly, photosOnly.copy(selected = true)))
        assertTrue(mayLosePhotos(all, photosOnly))
        assertTrue(mayLosePhotos(all, videosOnly))
        assertTrue(mayLosePhotos(all, picked))
        assertTrue(mayLosePhotos(all, none))
        assertTrue(mayLosePhotos(photosOnly, videosOnly))
        assertTrue(mayLosePhotos(picked, none))
        // All photos plus hand-picked videos, then photos only: the picked videos are gone.
        assertTrue(mayLosePhotos(photosOnly.copy(selected = true), photosOnly))
        // Hand-picked, then all photos: a picked video is gone.
        assertTrue(mayLosePhotos(picked, photosOnly))
    }

    private companion object {
        /** Four columns: a screen of 7 rows and 4 warmed rows on each side. */
        const val TILES = 60
    }
}
