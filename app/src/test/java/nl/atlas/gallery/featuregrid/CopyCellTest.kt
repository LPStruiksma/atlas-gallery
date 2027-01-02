package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GridTileRecompositionProbe
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.LocalGridTileRecompositionProbe
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.TileImageProbe
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * #2708: a cell of the year draws a copy that is in memory itself. Each pair of cells here has the same picture,
 * in memory for the first and only in the store for the second, which MediaPreview then shows as before.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CopyCellTest {
    @get:Rule val compose = createComposeRule()
    private val photos = List(2 * PAIRS) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/2708/$i", "Year $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i * 60_000L, isVideo = i / 2 % 3 == 1, providerVersion = "synthetic-2708",
            generationModified = 1L, widthPixels = 4000, heightPixels = 3000)
    }
    private val epoch = 2708L
    private val probe = TileImageProbe()
    private val previews = mutableSetOf<Long>()
    private val opened = mutableListOf<Long>()

    /** Four colours and a dot beside the middle: a picture that is turned, shifted or squeezed shows it. */
    private fun picture(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        for ((i, colour) in listOf(0xFFB03020, 0xFF208040, 0xFF2040A0, 0xFFD0B030).withIndex()) {
            paint.color = colour.toInt()
            val left = if (i % 2 == 0) 0f else width / 2f
            val top = if (i < 2) 0f else height / 2f
            canvas.drawRect(left, top, left + width / 2f, top + height / 2f, paint)
        }
        paint.color = Color.WHITE
        canvas.drawCircle(width * .4f, height * .6f, 16f, paint)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    @Before fun copies() {
        // First use of the native buffers has to be on the test thread (see FakeMediaLibrary).
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(4))
        MicroThumbnails.install(RuntimeEnvironment.getApplication())
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val shapes = listOf(picture(171, 128), picture(128, 171), picture(128, 128))
        // Robolectric's decoder aborts the process when two threads are the first to use it.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(shapes[0])))
        val store = MicroThumbnails.store!!
        for ((i, photo) in photos.withIndex())
            assertTrue(store.write(microThumbnailDiskKey(photo)!!, shapes[i / 2 % shapes.size]))
        runBlocking { for (photo in photos) if (inMemory(photo.id))
            MicroThumbnails.loadFor(photo, epoch, YEAR_PIXELS, generate = false) }
        ThumbnailPipeline.probe = probe
    }

    /** The stored copies are deleted on a thread of their own: not under the next test. */
    @After fun noAccess() {
        ThumbnailPipeline.probe = null
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        Thread.getAllStackTraces().keys.filter { it.name == "atlas-micro-clear" }.forEach { it.join() }
    }

    private fun inMemory(photo: Long) = photo % 2 == 0L

    private fun showTheYear() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch,
                    LocalGridTileRecompositionProbe provides GridTileRecompositionProbe { previews += it }) {
                    AtlasTimelineGallery(items = photos, sort = TimelineSort.NEWEST, gridState = LazyGridState(),
                        onOpen = { opened += it.id }, viewKey = "year-2708", catalogueEpoch = epoch,
                        entryDensity = GridDensity.YEAR, modifier = Modifier.fillMaxSize())
                }
            }
        }
        val until = System.nanoTime() + 30_000_000_000L
        while (!photos.all { probe.showsImage(it.uri) }) {
            check(System.nanoTime() < until) { "never: ${photos.filter { !probe.showsImage(it.uri) }.map { it.id }}" }
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
            compose.waitForIdle()
        }
    }

    private fun cell(photo: Int): SemanticsNode = compose.onNodeWithTag("atlas-timeline-media-$photo").fetchSemanticsNode()

    @Test fun aCellLooksTheSameWhoeverDrawsIt() {
        showTheYear()
        assertEquals("only what was not in memory", photos.map { it.id }.filterNot(::inMemory).toSet(), previews)

        val path = "build/outputs/roborazzi/year-cells-2708.png"
        val grid = compose.onNodeWithTag("atlas-timeline-grid")
        grid.captureRoboImage(path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val shot = checkNotNull(BitmapFactory.decodeFile(path))
        val origin = grid.fetchSemanticsNode().boundsInRoot.topLeft
        var compared = 0
        for (pair in 0 until PAIRS) {
            val (own, before) = listOf(2 * pair, 2 * pair + 1).map { cell(it).boundsInRoot.translate(-origin) }
            // Some columns are a pixel wider than others, and their picture too.
            if (own.size != before.size) continue
            compared++
            var worst = 0
            for (y in 0 until own.height.toInt()) for (x in 0 until own.width.toInt()) {
                val a = shot.getPixel(own.left.toInt() + x, own.top.toInt() + y)
                val b = shot.getPixel(before.left.toInt() + x, before.top.toInt() + y)
                worst = maxOf(worst, abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)),
                    abs(Color.blue(a) - Color.blue(b)))
            }
            assertTrue("cells ${2 * pair} and ${2 * pair + 1}: a colour is $worst off", worst <= 16)
        }
        assertTrue("$compared of $PAIRS pairs", compared > PAIRS / 2)
    }

    @Test fun aCellSaysAndDoesTheSameWhoeverDrawsIt() {
        showTheYear()
        for (photo in photos) {
            val said = cell(photo.id.toInt()).config
            assertEquals(if (photo.isVideo) listOf(photo.name, "Video") else listOf(photo.name),
                said.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals("role of ${photo.id}", cell(1).config.getOrNull(SemanticsProperties.Role),
                said.getOrNull(SemanticsProperties.Role))
        }
        for (photo in listOf(4, 5)) compose.onNodeWithTag("atlas-timeline-media-$photo").performClick()
        assertEquals(listOf(4L, 5L), opened)
    }

    private companion object {
        const val PAIRS = 42
        const val YEAR_PIXELS = 96
    }
}
