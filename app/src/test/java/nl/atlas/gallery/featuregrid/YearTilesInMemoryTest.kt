package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featuremedia.microThumbnailMemoryKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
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

    private companion object {
        const val HEIGHT = 2340
        const val STORED = 4_400
    }
}
