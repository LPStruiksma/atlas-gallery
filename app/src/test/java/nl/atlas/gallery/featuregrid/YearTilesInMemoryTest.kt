package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.decodedImageFence
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featuremedia.microThumbnailMemoryKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * PINCH-FLOW-2 (#1913): the year shows ~1,700 photos at once. Before the fingers move, all of them
 * have to be in memory, and warming them may not cost the photos that are on screen. At micro size
 * they never fitted: the warm-up went on past the limit and pushed out the ones it loaded first.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class YearTilesInMemoryTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val epoch = 1913L
    private val photos = List(5_000) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/1913/$i", "Year $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i * 3_600_000L, isVideo = false, providerVersion = "synthetic-1913",
            generationModified = 1L, widthPixels = 4000, heightPixels = 3000)
    }

    @Before fun storedCopies() {
        // First use of the native buffers has to be on the test thread (see FakeMediaLibrary).
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(4))
        MicroThumbnails.install(context)
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val store = MicroThumbnails.store!!
        val micro = Bitmap.createBitmap(171, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(47, 127, 134)) }
        val jpeg = ByteArrayOutputStream().also { micro.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        for (photo in photos.subList(0, STORED)) assertTrue(store.write(microThumbnailDiskKey(photo)!!, jpeg))
    }

    /** The stored copies are deleted on a thread of their own: not under the next test. */
    @After fun noAccess() {
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        Thread.getAllStackTraces().keys.filter { it.name == "atlas-micro-clear" }.forEach { it.join() }
    }

    private fun cached(index: Int) = MicroThumbnails.cached(microThumbnailMemoryKey(photos[index], epoch)!!)

    private fun warm(shown: IntRange, vararg columns: Int, onlyStored: Boolean = false) = runBlocking {
        warmNeighbourLevels(context, photos, epoch, shown.first, shown.last, HEIGHT, shownPixels = 128,
            columns.map { NeighbourWarmLevel(it, side(it), gridPreviewRequestPixels(side(it), side(it))) }, onlyStored)
    }

    private fun side(columns: Int) = GridViewportGeometry(1080, HEIGHT, 8, 8, photos.size).cellSidePx(columns)

    @Test fun beforeAPinchToTheYearItsWholeScreenAndThisOneAreInMemory() {
        val month = 2_000 until 2_000 + cellsPerScreen(12, side(12), HEIGHT)
        runBlocking { for (i in month) MicroThumbnails.load(photos[i], epoch) }
        warm(month, 7, 28)

        val year = cellsPerScreen(28, side(28), HEIGHT)
        assertTrue("a year screen is $year photos", year in 1_500..2_300)
        // The photo under the fingers stays there: from the top of the screen to the bottom.
        for (anchor in listOf(month.first, (month.first + month.last) / 2, month.last)) {
            val part = (anchor - month.first).toFloat() / (month.last - month.first)
            val from = (anchor - (year - 1) * part).toInt()
            val missing = (from until from + year).filter { cached(it) == null }
            assertEquals("photos without a picture, of a year screen from $from", emptyList<Int>(), missing)
        }
        for (i in month) assertTrue("photo $i keeps its larger copy", MicroThumbnails.fits(cached(i), 128))
        assertTrue("${MicroThumbnails.tiny.sizeBytes()} bytes", MicroThumbnails.tiny.sizeBytes() <= 16L * 1024 * 1024)
    }

    /** Pictures opens on the day rows, and one pinch runs from there to the year too. */
    @Test fun aRestingPageOfDayRowsHasTheYearInMemory() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                    AtlasRatioGallery(items = photos, aspectRatioOf = { 4f / 3f }, onOpen = {},
                        modifier = Modifier.fillMaxSize(), state = remember { LazyListState(firstVisibleItemIndex = 300) },
                        catalogueEpoch = epoch, dayStop = GalleryZoomStop.MEDIUM, onDayStopChange = {},
                        dateMillisOf = { it.takenAtMillis }, onCompactGridRequested = {},
                        squareStopSort = MediaSort.default)
                }
            }
        }
        fun small() = photos.indices.filter { MicroThumbnails.tiny.get(microThumbnailMemoryKey(photos[it], epoch)!!) != null }
        val screen = cellsPerScreen(28, side(28), 1_000)
        // The page's own photos and the squares beside it have larger copies, so [cached] counts too.
        // The last few are still being read when the others are there.
        fun missing(year: List<Int>) = (year.first()..year.last()).filter { cached(it) == null }
        compose.waitUntil(30_000L) {
            compose.mainClock.advanceTimeByFrame()
            small().let { it.size >= 2 * screen && missing(it).isEmpty() }
        }
    }

    @Test fun aYearCellTakesTheSmallCopyAndALargerCellReplacesIt() = runBlocking {
        val small = MicroThumbnails.loadFor(photos[0], epoch, requestPixels = 96)!!
        assertEquals("a quarter of the stored copy", 32, min(small.width, small.height))
        assertTrue("good enough for the year", MicroThumbnails.fits(small, 96))
        assertTrue("not for a month cell", !MicroThumbnails.fits(small, 128))
        val large = MicroThumbnails.loadFor(photos[0], epoch, requestPixels = 128)!!
        assertEquals(128, min(large.width, large.height))
        assertEquals("the larger copy is shown from now on", large, cached(0))
    }

    @Test fun fromFartherAwayOnlyStoredCopiesAreRead() {
        warm(STORED - 60..STORED + 60, 28, onlyStored = true)
        assertNotNull("stored, so read", cached(STORED - 30))
        assertNull("nothing is made from the photo itself", cached(STORED + 30))
    }

    @Test fun withoutFullAccessNoCopyStays() {
        runBlocking { MicroThumbnails.loadFor(photos[1], epoch, requestPixels = 96) }
        assertNotNull(cached(1))
        MicroThumbnails.applyGrant(images = true, videos = false, selected = true)
        assertNull(cached(1))
        assertEquals(0L, MicroThumbnails.tiny.sizeBytes())
    }

    /** #1209: other hand-picked photos change no permission bit; the pictures of the last ones go all the same. */
    @Test fun anotherPickOfPhotosEmptiesTheSmallCopiesToo() {
        runBlocking { MicroThumbnails.loadFor(photos[1], epoch, requestPixels = 96) }
        assertNotNull(cached(1))
        try {
            decodedImageFence.publishing(GalleryMediaGrant(images = false, videos = false, selected = true))
            assertNull(cached(1))
        } finally {
            decodedImageFence.observe(GalleryMediaGrant(images = true, videos = true, selected = false))
        }
    }

    private companion object {
        const val HEIGHT = 2340
        const val STORED = 4_400
    }
}
