package nl.atlas.gallery.featuregrid

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.SuccessResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryViewer
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.ViewerPhotoFirstFrameAtKey
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.TileImageProbe
import nl.atlas.gallery.featuremedia.TileLayer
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #2565: the year has over a thousand cells of about 2 mm on screen. Each one shows the small copy of its photo,
 * and used to have the photo itself decoded as well, one after the other for seconds, each with a frame of its own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class YearCellsShowTheirCopyTest {
    @get:Rule val compose = createComposeRule()
    private val photos = List(4_000) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/2565/$i", "Year $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i * 3_600_000L, isVideo = false, providerVersion = "synthetic-2565",
            generationModified = 1L, widthPixels = 4000, heightPixels = 3000)
    }
    /** Photos the image library was asked for, and at which sizes. */
    private val decoded = ConcurrentHashMap<Int, Int>()
    /** Every photo is still being decoded. */
    @Volatile private var slowPhotos = false
    private val probe = TileImageProbe()
    private val epoch = 2565L
    private val state = LazyGridState()

    @Before fun storedCopies() {
        // First use of the native buffers has to be on the test thread (see FakeMediaLibrary).
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(4))
        MicroThumbnails.install(RuntimeEnvironment.getApplication())
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val copy = Bitmap.createBitmap(171, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(47, 127, 134)) }
        val jpeg = ByteArrayOutputStream().also { copy.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        // Robolectric's decoder aborts the process when two threads are the first to use it.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(jpeg)))
        val store = MicroThumbnails.store!!
        for ((i, photo) in photos.withIndex()) if (i !in WITHOUT) assertTrue(store.write(microThumbnailDiskKey(photo)!!, jpeg))
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(coil3.intercept.Interceptor { chain ->
                if (slowPhotos) awaitCancellation()
                decoded.merge(chain.request.data.toString().substringAfterLast('/').toInt(), 1, Int::plus)
                SuccessResult(copy.asImage(), chain.request, DataSource.DISK)
            })
        }.build())
        ThumbnailPipeline.probe = probe
    }

    /** The stored copies are deleted on a thread of their own: not under the next test. */
    @After fun noAccess() {
        ThumbnailPipeline.probe = null
        ThumbnailPipeline.fastScroll.value = false
        SingletonImageLoader.reset()
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        Thread.getAllStackTraces().keys.filter { it.name == "atlas-micro-clear" }.forEach { it.join() }
    }

    private fun show(density: GridDensity) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                    AtlasTimelineGallery(items = photos, sort = TimelineSort.NEWEST, gridState = state, onOpen = {},
                        viewKey = "year-2565", catalogueEpoch = epoch, entryDensity = density,
                        modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun onScreen(): List<Int> = compose.onAllNodes(SemanticsMatcher("photo") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TILE) == true
    }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(TILE).toInt() }

    /** Copies are read on worker threads, whose results the test's main thread only takes in while it runs. */
    private fun await(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + 60_000_000_000L
        while (!done()) {
            check(System.nanoTime() < until) { "never: $what; decoded ${decoded.size}" }
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
            compose.waitForIdle()
        }
    }

    private fun layer(photo: Int) = probe.layer(photos[photo].uri)

    @Test fun onlyAPhotoWithoutACopyIsDecodedForTheYear() {
        show(GridDensity.YEAR)
        await("a year of photos") { onScreen().let { it.size > 1_000 && it.all { photo -> probe.showsImage(photos[photo].uri) } } }
        val year = onScreen()
        await("the photos without a copy") { WITHOUT.all { layer(it) == TileLayer.SHARP } }
        // Whatever still comes in gets the time to.
        CountDownLatch(1).await(300, TimeUnit.MILLISECONDS)
        compose.waitForIdle()

        assertTrue("$WITHOUT are on screen", year.containsAll(WITHOUT.toList()))
        assertEquals("photos decoded of the ${year.size} on screen", WITHOUT.toSet(), decoded.keys.toSet())
        assertEquals("what the others show", setOf(TileLayer.MICRO_ONLY), (year - WITHOUT.toSet()).map(::layer).toSet())
        // TalkBack and the tests find a photo by its name, with or without the decoded one.
        val named = compose.onAllNodes(SemanticsMatcher("named") {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { name -> name.startsWith("Year ") } == true
        }, useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(year.size, named)
    }

    /** A month cell of 8 mm shows more than the copy has: everything stays as it was there. */
    @Test fun largerCellsStillGetTheirOwnPicture() {
        show(GridDensity.MONTH)
        await("a month screen of decoded photos") { onScreen().let { it.size > 100 && it.all { photo -> layer(photo) == TileLayer.SHARP } } }
        assertTrue(decoded.keys.containsAll(onScreen()))
    }

    /** During a fast fling nothing is decoded; after it only what has no copy. */
    @Test fun afterAFlingOnlyWhatHasNoCopyIsDecoded() {
        val row = 30..60
        ThumbnailPipeline.fastScroll.value = true
        // Without the grid, which says itself that it does not fling.
        compose.setContent {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                Row {
                    for (i in row) MediaPreview(photos[i], Modifier.size(10.dp), ContentScale.Crop, 96,
                        gridTile = true, copyOnly = MicroThumbnails.enoughFor(30))
                }
            }
        }
        await("copies while it flings") { (row - WITHOUT.toSet()).all { layer(it) == TileLayer.MICRO_ONLY } }
        CountDownLatch(1).await(300, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
        assertEquals(emptySet<Int>(), decoded.keys.toSet())
        compose.runOnIdle { ThumbnailPipeline.fastScroll.value = false }
        await("the photos without a copy") { WITHOUT.all { layer(it) == TileLayer.SHARP } }
        assertEquals(WITHOUT.toSet(), decoded.keys.toSet())
    }

    /** Its cell had no decoded photo to lend: the viewer starts with the same small copy, not with a black page. */
    @Test fun aTappedYearPhotoShowsItsCopyWhileThePhotoIsDecoded() {
        slowPhotos = true
        val copied = photos[WITHOUT.first - 1]
        val without = photos[WITHOUT.first]
        runBlocking { for (photo in listOf(copied, without)) MicroThumbnails.loadFor(photo, epoch, 96, generate = false) }
        var open by mutableStateOf(copied)
        compose.setContent {
            AtlasGalleryTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                    key(open) { GalleryViewer(listOf(open), open.uri, onBack = {}) }
                }
            }
        }
        fun firstFrameAt() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(ViewerPhotoFirstFrameAtKey))
            .fetchSemanticsNodes().single().config[ViewerPhotoFirstFrameAtKey]
        compose.waitForIdle()
        assertTrue("the copy is there at once", firstFrameAt() > 0L)
        compose.runOnIdle { open = without }
        compose.waitForIdle()
        assertEquals("nothing to show yet without one", 0L, firstFrameAt())
    }

    private companion object {
        val WITHOUT = 40..52
        const val TILE = "atlas-timeline-media-"
    }
}
