package nl.atlas.gallery.featuremedia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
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
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.allowHardware
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.mediaPreviewRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.shadows.util.DataSource
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/** #1229: what a grid tile and the viewer's film strip get from Atlas's own sharp copies, through the app's real loader. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharpThumbnailsTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val loader get() = SingletonImageLoader.get(context)
    private val files get() = SharpThumbnails.store!!.files
    private val opened = AtomicInteger()

    private fun photo(id: Long, width: Int = 1600, height: Int = 1200, generation: Long = 42L, video: Boolean = false) =
        MediaRecord(id = id, uri = "content://atlas.sharp/$id", name = "Synthetic_$id.png",
            relativePath = "Pictures/ATLAS-TEST/", sizeBytes = 1024L, takenAtMillis = 1_760_000_000_000L, isVideo = video,
            modifiedAtSeconds = 1_760_000_000L, providerVersion = "synth-v1", generationModified = generation,
            widthPixels = width, heightPixels = height)

    /** Fine lines, letters and colour: what a small picture loses first. */
    private fun detailed(width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (y in 0 until height step 8) {
            paint.color = Color.rgb(40 + 180 * y / height, 90, 200 - 150 * y / height)
            canvas.drawRect(0f, y.toFloat(), width.toFloat(), y + 8f, paint)
        }
        paint.color = Color.WHITE
        for (i in 0 until 40) canvas.drawLine(0f, i * 31f, width.toFloat(), i * 47f, paint.apply { strokeWidth = 1f + i % 5 })
        paint.textSize = height / 9f
        canvas.drawText("Synthetic 1229", width * 0.1f, height * 0.6f, paint)
    }

    private fun show(picture: Bitmap, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): File {
        val file = tmp.newFile()
        file.outputStream().use { picture.compress(format, 97, it) }
        MicroThumbnailMakeTest.PictureProvider.picture = file
        // Robolectric's decoder aborts the process when two threads are the first to use it.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file))
        return file
    }

    @Before fun provider() {
        Robolectric.setupContentProvider(MicroThumbnailMakeTest.PictureProvider::class.java, "atlas.sharp")
        MicroThumbnailMakeTest.PictureProvider.onOpen = { opened.incrementAndGet() }
        MicroThumbnails.install(context)
        // 8 GB free of 32, in blocks of 4 kB.
        ShadowStatFs.registerStats(files.root.parentFile, 8_000_000, 2_000_000, 2_000_000)
        grant(images = true, videos = true)
        SharpThumbnails.making = true
        SharpThumbnails.stats.reset()
        show(detailed(1600, 1200))
    }

    @After fun reset() {
        SharpThumbnails.making = false
        gridReadProbe = null
        ThumbnailPipeline.fastScroll.value = false
        ThumbnailPipeline.gridScrolling = false
        MicroThumbnailMakeTest.PictureProvider.onOpen = {}
        loader.memoryCache?.clear()
        grant(images = false, videos = false)
    }

    private fun grant(images: Boolean, videos: Boolean, selected: Boolean = false) {
        MicroThumbnails.applyGrant(images, videos, selected)
        emptied()
    }

    private fun emptied() =
        Thread.getAllStackTraces().keys.filter { it.name == "atlas-micro-clear" }.forEach { it.join() }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            check(System.nanoTime() < until) { "$what never came" }
            shadowOf(Looper.getMainLooper()).idle()
            CountDownLatch(1).await(10, TimeUnit.MILLISECONDS)
        }
    }

    /** As a tile asks for it. Coil ends a request on the main thread, so that thread may not wait standing still. */
    private fun asking(media: MediaRecord, pixels: Int): Deferred<ImageResult> = CoroutineScope(Dispatchers.Default).async {
        loader.execute(gridTileRequest(context, media, pixels, EPOCH).newBuilder().allowHardware(false).build())
    }

    private fun picture(media: MediaRecord, pixels: Int): Bitmap {
        val asked = asking(media, pixels)
        waitFor("the picture") { asked.isCompleted }
        return ((runBlocking { asked.await() } as SuccessResult).image as BitmapImage).bitmap
    }

    private fun has(media: MediaRecord) = files.contains(sharpThumbnailDiskKey(media)!!)
    private fun copied(media: MediaRecord, pixels: Int = 400) {
        picture(media, pixels)
        waitFor("the copy") { has(media) }
        loader.memoryCache?.clear()
    }

    /** Lets whatever the copies' own thread still has to do come first. */
    private fun worked() {
        CountDownLatch(1).await(300, TimeUnit.MILLISECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun theOriginalIsOpenedOnceForTheTileAndOnceForTheCopyAndThenNeverAgain() {
        val photo = photo(1)
        assertEquals("533 x 400", picture(photo, 400).run { "$width x $height" })
        waitFor("the copy") { has(photo) }
        assertEquals(2, opened.get())
        // Three and four columns on a screen of 1,080 pixels, seven columns, and the film strip.
        for ((pixels, size) in listOf(544 to "725 x 544", 416 to "554 x 416", 224 to "299 x 224", 144 to "192 x 144")) {
            loader.memoryCache?.clear()
            assertEquals(size, picture(photo, pixels).run { "$width x $height" })
        }
        assertEquals("the original was opened again", 2, opened.get())
        assertEquals(4L, SharpThumbnails.stats.read.get())
        assertEquals(1L, SharpThumbnails.stats.originals.get())
        // What is in memory comes before the copy.
        picture(photo, 144)
        assertEquals(4L, SharpThumbnails.stats.read.get())
    }

    @Test fun theDayViewAndEverythingLargerKeepTheOriginal() {
        val photo = photo(2)
        copied(photo)
        val before = opened.get()
        assertEquals("768 x 576", picture(photo, 576).run { "$width x $height" })
        assertEquals("1200 x 900", picture(photo, 900).run { "$width x $height" })
        assertEquals(before + 2, opened.get())
        assertEquals(0L, SharpThumbnails.stats.read.get())
    }

    /** Three by two, so that every size below comes out in whole pixels and the two can be laid on each other. */
    @Test fun aCopyLooksLikeTheOriginalAtTheSizeOfATile() {
        val source = detailed(2400, 1600)
        show(source)
        val photo = photo(3, 2400, 1600)
        for (pixels in listOf(544, 416, 224)) {
            SharpThumbnails.enabled = false
            val original = try { picture(photo, pixels) } finally { SharpThumbnails.enabled = true }
            loader.memoryCache?.clear()
            copied(photo)
            val copy = picture(photo, pixels)
            assertEquals(pixels * 3 / 2 to pixels, original.width to original.height)
            assertEquals(original.width to original.height, copy.width to copy.height)
            val exact = averaged(source, pixels)
            // At 416 and 224 the original is made smaller in other steps than the copy, so the two are
            // not compared with each other but both with the photo itself.
            val ofOriginal = psnr(asDrawn(original, pixels), exact)
            val ofCopy = psnr(asDrawn(copy, pixels), exact)
            assertTrue("at $pixels the copy is $ofCopy dB from the photo, the original $ofOriginal", ofCopy > ofOriginal - 1.0)
            val sharpness = edges(asDrawn(copy, pixels)) / edges(exact)
            assertTrue("at $pixels $sharpness of the edges of the photo", sharpness > 0.9)
            loader.memoryCache?.clear()
        }
    }

    /** [source] as a tile of [pixels] would show it at its very best: every pixel the average of what it covers. */
    private fun averaged(source: Bitmap, pixels: Int): Bitmap {
        val height = pixels * 2 / 3
        val width = height * source.width / source.height
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val from = IntArray(source.width * source.height).also { source.getPixels(it, 0, source.width, 0, 0, source.width, source.height) }
        for (y in 0 until height) for (x in 0 until width) {
            val left = x * source.width / width; val right = max(left + 1, (x + 1) * source.width / width)
            val top = y * source.height / height; val bottom = max(top + 1, (y + 1) * source.height / height)
            var r = 0L; var g = 0L; var b = 0L
            for (j in top until bottom) for (i in left until right) {
                val p = from[j * source.width + i]
                r += Color.red(p); g += Color.green(p); b += Color.blue(p)
            }
            val n = (right - left) * (bottom - top)
            out.setPixel(x, y, Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()))
        }
        return out
    }

    /** How much neighbouring pixels differ: what goes first when a picture is enlarged or pressed too hard. */
    private fun edges(picture: Bitmap): Double {
        var sum = 0L
        for (y in 1 until picture.height) for (x in 1 until picture.width) {
            val here = Color.green(picture.getPixel(x, y))
            sum += abs(here - Color.green(picture.getPixel(x - 1, y))) + abs(here - Color.green(picture.getPixel(x, y - 1)))
        }
        return sum.toDouble() / (picture.width * picture.height)
    }

    /** A tile asks for one and a half times the pixels it covers. */
    private fun asDrawn(picture: Bitmap, pixels: Int): Bitmap {
        val short = pixels * 2 / 3
        val long = short * max(picture.width, picture.height) / min(picture.width, picture.height)
        return if (picture.width > picture.height) Bitmap.createScaledBitmap(picture, long, short, true)
        else Bitmap.createScaledBitmap(picture, short, long, true)
    }

    private fun psnr(a: Bitmap, b: Bitmap): Double {
        var sum = 0.0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            for (shift in listOf(0, 8, 16)) {
                val d = ((p shr shift) and 0xFF) - ((q shr shift) and 0xFF)
                sum += d * d
            }
        }
        return 10 * log10(255.0 * 255.0 / (sum / (3.0 * a.width * a.height)).coerceAtLeast(1e-9))
    }

    @Test fun aPictureWithTransparencyKeepsIt() {
        show(Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawRect(800f, 0f, 1600f, 1200f, Paint().apply { color = Color.rgb(200, 40, 40) })
        })
        val photo = photo(4)
        copied(photo)
        assertEquals("RIFF", String(files.read(sharpThumbnailDiskKey(photo)!!)!!, 0, 4))
        val copy = picture(photo, 544)
        assertEquals(1L, SharpThumbnails.stats.read.get())
        assertEquals("not black", 0, Color.alpha(copy.getPixel(100, 272)))
        val red = copy.getPixel(600, 272)
        assertTrue(Integer.toHexString(red), Color.alpha(red) == 255 && Color.red(red) in 190..210 && Color.green(red) in 30..50)
    }

    @Test fun aTurnedPhotoIsStoredAsItIsShown() {
        val file = show(detailed(1600, 1200), Bitmap.CompressFormat.JPEG)
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val photo = photo(5)
        val shown = picture(photo, 544)
        waitFor("the copy") { has(photo) }
        loader.memoryCache?.clear()
        val copy = picture(photo, 544)
        assertEquals("544 x 725", "${shown.width} x ${shown.height}")
        assertEquals("544 x 725", "${copy.width} x ${copy.height}")
        val likeness = psnr(asDrawn(shown, 544), asDrawn(copy, 544))
        assertTrue("$likeness dB", likeness > 35.0)
        assertEquals(1L, SharpThumbnails.stats.read.get())
    }

    @Test fun aBrokenCopyIsReplacedByTheOriginalAndMadeAgain() {
        val photo = photo(6)
        val key = sharpThumbnailDiskKey(photo)!!
        copied(photo)
        val whole = files.read(key)!!
        val broken = listOf("cut off" to whole.copyOf(whole.size / 2),
            "whole to look at, and nothing in it" to ByteArray(4_000).apply {
                this[0] = -1; this[1] = 0xD8.toByte(); this[3_998] = -1; this[3_999] = 0xD9.toByte() })
        for ((how, bytes) in broken) {
            assertTrue(files.write(key, bytes))
            loader.memoryCache?.clear()
            val before = opened.get()
            assertEquals(how, "725 x 544", picture(photo, 544).run { "$width x $height" })
            assertTrue(how, opened.get() > before)
            waitFor("a new copy, $how") { files.read(key)?.contentEquals(whole) == true }
        }
        assertEquals(2L, SharpThumbnails.stats.broken.get())
    }

    @Test fun aTileAndTheReadAheadOfItShareOneDecode() {
        SharpThumbnails.making = false
        val photo = photo(7)
        val open = CountDownLatch(1)
        MicroThumbnailMakeTest.PictureProvider.onOpen = { opened.incrementAndGet(); open.await(10, TimeUnit.SECONDS) }
        val both = listOf(asking(photo, 400), asking(photo, 400))
        waitFor("the first to open the photo") { opened.get() == 1 }
        worked()
        open.countDown()
        waitFor("both pictures") { both.all { it.isCompleted } }
        assertEquals(1, opened.get())
        assertTrue(both.all { runBlocking { it.await() } is SuccessResult })
    }

    @Test fun nothingIsCopiedDuringAFastFlingAndWhatWaitedIsDropped() {
        ThumbnailPipeline.gridScrolling = true
        picture(photo(8), 400)
        picture(photo(9), 400)
        worked()
        assertFalse("the grid moves", has(photo(8)) || has(photo(9)))
        ThumbnailPipeline.fastScroll.value = true
        waitFor("the wishes to be dropped") { SharpThumbnails.stats.dropped.get() == 2L }
        picture(photo(10), 400)
        assertEquals(3L, SharpThumbnails.stats.dropped.get())
        ThumbnailPipeline.fastScroll.value = false
        ThumbnailPipeline.gridScrolling = false
        worked()
        assertFalse(has(photo(8)) || has(photo(9)) || has(photo(10)))
        loader.memoryCache?.clear()
        copied(photo(8))
    }

    @Test fun aRevisionNobodyVouchesForAndAFreshEditGoToTheOriginal() {
        fun served(media: MediaRecord, pixels: Int = 400, fresh: Boolean = false, revision: Long = 0L, uri: String = media.uri) =
            mediaPreviewRequest(context, media, pixels, EPOCH, fresh, revision, uri).extras[SharpThumbnails.extra] != null
        assertTrue(served(photo(11)))
        assertFalse("unknown revision", served(photo(11, generation = 0L)))
        assertTrue("video", served(photo(11, video = true)))
        assertFalse("large frame of a video", served(photo(11, video = true), pixels = 545))
        assertFalse("back from an editor", served(photo(11), fresh = true, revision = 1L))
        assertFalse("another address", served(photo(11), uri = "content://elsewhere/11"))
        assertFalse("larger", served(photo(11), pixels = 545))
        assertFalse("small already", served(photo(11, width = 800, height = 600)))
    }

    /** The provider can keep the old revision of a photo for a while after it was edited. */
    @Test fun aPhotoThatGoesToAnEditorLosesItsCopiesAndGetsNoneUnderThatRevision() {
        val photo = photo(12)
        copied(photo)
        assertTrue(MicroThumbnails.store!!.write(microThumbnailDiskKey(photo)!!, ByteArray(10)))
        SharpThumbnails.forget(photo)
        waitFor("the copies to go") { !has(photo) && !MicroThumbnails.store!!.contains(microThumbnailDiskKey(photo)!!) }
        show(Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) })
        assertEquals(Color.GREEN, picture(photo, 544).getPixel(200, 200))
        worked()
        assertFalse(has(photo))
        // The library has read the edit: a revision of its own.
        copied(photo(12, generation = 43L))
    }

    @Test fun losingOnlyVideosOrOnlyPhotosEmptiesBothStores() {
        for ((images, videos) in listOf(true to false, false to true)) {
            val photo = photo(13)
            grant(images = true, videos = true)
            copied(photo)
            val micro = MicroThumbnails.store!!
            assertTrue(micro.write(microThumbnailDiskKey(photo)!!, ByteArray(10)))
            grant(images, videos)
            assertFalse("sharp, photos $images, videos $videos", has(photo))
            assertFalse("small, photos $images, videos $videos", micro.contains(microThumbnailDiskKey(photo)!!))
        }
        // What is still allowed works on, and more access keeps it.
        grant(images = true, videos = false)
        copied(photo(14))
        grant(images = true, videos = true)
        assertTrue(has(photo(14)))
        // Hand-picked photos: nothing is kept.
        grant(images = false, videos = false, selected = true)
        assertFalse(has(photo(14)))
        picture(photo(14), 400)
        worked()
        assertFalse(has(photo(14)))
    }

    @Test fun aCopyOfAPhotoReadBeforeAccessNarrowedIsNotKept() {
        val photo = photo(15)
        val copy = SharpCopy(photo, keeps = true)
        runBlocking { files.scan() }
        MicroThumbnailMakeTest.PictureProvider.onOpen = {
            // While the photo is read: access goes and comes back at once.
            MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
            MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        }
        runBlocking { SharpThumbnails.make(copy) }
        emptied()
        assertFalse(has(photo))
        assertEquals(0L, files.bytesUsed)
        MicroThumbnailMakeTest.PictureProvider.onOpen = {}
        runBlocking { SharpThumbnails.make(copy) }
        assertTrue("read after it came back", has(photo))
    }

    @Test fun aCopyReadWhileAccessGoesIsNotShown() {
        val photo = photo(16)
        copied(photo)
        val copy = SharpCopy(photo, keeps = true)
        assertNotNull(SharpThumbnails.read(copy))
        MicroThumbnails.applyGrant(images = true, videos = false, selected = false)
        assertNull("before the folder is empty", SharpThumbnails.read(copy))
        emptied()
        assertNull(SharpThumbnails.read(copy))
    }

    @Test fun theCopiesOfADeletedPhotoGoWithTheNextCatalogue() {
        val photos = listOf(photo(17), photo(18), photo(19))
        val micro = MicroThumbnails.store!!
        for (photo in photos) {
            copied(photo)
            assertTrue(micro.write(microThumbnailDiskKey(photo)!!, ByteArray(10)))
        }
        val full = GalleryMediaGrant(images = true, videos = true, selected = false)
        // The catalogue kept from the last time is not asked what is gone.
        SharpThumbnails.published(photos, GalleryPublishedInventory(1L, photos.take(1), full, fromCache = true))
        worked()
        assertTrue(photos.all { has(it) })

        SharpThumbnails.published(photos, GalleryPublishedInventory(2L, listOf(photos[0], photos[2]), full))
        waitFor("the copies to go") { !has(photos[1]) && !micro.contains(microThumbnailDiskKey(photos[1])!!) }
        assertTrue(has(photos[0]) && has(photos[2]))
        assertTrue(micro.contains(microThumbnailDiskKey(photos[0])!!))
    }

    @Test fun theSweepKeepsWhatTheLibraryHas() {
        val photos = listOf(photo(20), photo(21))
        photos.forEach { copied(it) }
        assertEquals(1, runBlocking { SharpThumbnails.sweep(photos.take(1)) })
        assertTrue(has(photos[0]))
        assertFalse(has(photos[1]))
    }

    /** A tile of the grid and one of the viewer's film strip, as the app draws them. */
    @Test fun aTileAndAPictureOfTheFilmStripAreDrawnFromTheCopy() {
        val photo = photo(22)
        copied(photo)
        // The small copy has its own way to the photo.
        val small = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(171, 128, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 75, it) }
        assertTrue(MicroThumbnails.store!!.write(microThumbnailDiskKey(photo)!!, small.toByteArray()))
        val before = opened.get()
        var strip by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides EPOCH) {
                if (strip) MediaPreview(photo, Modifier.size(48.dp), ContentScale.Crop, 144)
                else MediaPreview(photo, Modifier.size(120.dp), ContentScale.Crop, 544, gridTile = true)
            }
        }
        waitFor("the tile") { compose.waitForIdle(); SharpThumbnails.stats.read.get() == 1L }
        compose.runOnIdle { strip = true }
        waitFor("the film strip") { compose.waitForIdle(); SharpThumbnails.stats.read.get() == 2L }
        assertEquals("the photo was opened", before, opened.get())
    }

    /** #2630: the frame Coil shows of a video, the first one, and not the one from its middle as the small copy has. */
    @Config(shadows = [ScaledFrames::class])
    @Test fun aVideoIsSearchedForItsFrameOnceAndThenReadFromTheCopy() {
        val video = photo(24, width = 1920, height = 1080, video = true)
        val from = DataSource.toDataSource(context, Uri.parse(video.uri))
        ShadowMediaMetadataRetriever.addMetadata(from, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1920")
        ShadowMediaMetadataRetriever.addMetadata(from, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "1080")
        ShadowMediaMetadataRetriever.addMetadata(from, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "90")
        ShadowMediaMetadataRetriever.addScaledFrame(from, 0L, 544, 967, solid(Color.GREEN, 544, 967))
        val bytes = makeSharpVideoCopy(context, Uri.parse(video.uri))!!
        val copy = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals("turned as it is shown", 544 to 967, copy.width to copy.height)
        assertTrue(Color.green(copy.getPixel(200, 400)) > 200)
        assertTrue(isWholePicture(bytes))

        files.write(sharpThumbnailDiskKey(video)!!, bytes, files.epoch)
        opened.set(0)
        val shown = picture(video, 400)
        assertEquals(0, opened.get())
        assertEquals("the tile", 400, min(shown.width, shown.height))
        assertTrue(Color.green(shown.getPixel(200, 300)) > 200)
    }

    /** #2630: on the charger the copies come newest first, and what the user looks at meanwhile goes before the rest. */
    @Test fun aChargeMakesTheCopiesNewestFirstAndWhatIsLookedAtGoesBefore() {
        val library = (36L downTo 31L).map(::photo)
        val rows = object : MicroWarmRows {
            override val totalItems = library.size
            override fun openNewest() = pages(library)
            override fun openOldest() = pages(library.asReversed())
            private fun pages(of: List<MediaRecord>) = object : MicroWarmPageReader {
                private var left = of
                override fun nextPage() = left.also { left = emptyList() }
                override fun close() = Unit
            }
        }
        val edited = library[4]
        SharpThumbnails.forget(edited)
        worked()
        val looked = photo(40)
        val there = CopyOnWriteArrayList<List<Long>>()
        opened.set(0)
        MicroThumbnailMakeTest.PictureProvider.onOpen = {
            there += (library + looked).filter(::has).map { it.id }
            if (opened.incrementAndGet() == 2)
                SharpThumbnails.shown(SharpThumbnails.copyFor(looked, 400)!!, coil3.decode.DataSource.DISK, 1_000L)
        }
        assertTrue(SharpThumbnails.fillDue())
        val fill = CoroutineScope(Dispatchers.Default).async { SharpThumbnails.fill(rows, { true }) }
        waitFor("the charge") { fill.isCompleted }
        val said = runBlocking { fill.await() }!!
        assertEquals(listOf(listOf(), listOf(36L), listOf(36L, 35L), listOf(36L, 35L, 40L), listOf(36L, 35L, 34L, 40L),
            listOf(36L, 35L, 34L, 33L, 40L)), there.toList())
        assertEquals(listOf(5, 1, SharpFillLog.End.ALL), listOf(said.made, said.failed, said.end))
        assertFalse("the edited one", has(edited))
        assertFalse(SharpThumbnails.fillDue())
        picture(library.last(), 400)
        assertEquals("read from the copy", 6, opened.get())

        grant(images = false, videos = false)
        grant(images = true, videos = true)
        assertTrue("the copies went with the access", SharpThumbnails.fillDue())
    }

    private fun solid(color: Int, width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** What the speed test and the diagnostics say about it. */
    @Test fun theNumbersSayWhereThePicturesCameFrom() {
        val before = SharpThumbnails.stats.snapshot()
        copied(photo(23))
        picture(photo(23), 400)
        val said = SharpThumbnails.stats.describeSince(before)
        assertTrue(said, Regex("sharp pictures: 1 from a copy \\([0-9.]+ ms each\\), 1 from the photo \\([0-9.]+ ms each\\); " +
            "1 copies made \\([0-9.]+ ms each\\) of [0-9]+ kB, 0 dropped, 0 failed, 0 broken").matches(said))
        assertNotNull(BitmapFactory.decodeByteArray(files.read(sharpThumbnailDiskKey(photo(23))!!)!!, 0,
            files.sizeOf(sharpThumbnailDiskKey(photo(23))!!).toInt()))
    }

    /** Robolectric has the scaled frame, but not with a wish for the kind of pixels. */
    @Implements(MediaMetadataRetriever::class)
    class ScaledFrames : ShadowMediaMetadataRetriever() {
        @Implementation(minSdk = 30)
        protected fun getScaledFrameAtTime(
            timeUs: Long, option: Int, width: Int, height: Int, params: MediaMetadataRetriever.BitmapParams
        ): Bitmap? = getScaledFrameAtTime(timeUs, option, width, height)
    }

    private companion object {
        const val EPOCH = 5L
    }
}
