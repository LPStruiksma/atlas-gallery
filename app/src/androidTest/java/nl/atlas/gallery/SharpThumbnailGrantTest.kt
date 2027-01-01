package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.featuremedia.MicroThumbnailData
import nl.atlas.gallery.featuremedia.MicroThumbnailStore
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnailInterceptor
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.makeAndStore
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featuremedia.sharpThumbnailDiskKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * #1229 on a device: a tile of the grid and a picture of the film strip come from Atlas's own sharp
 * copy, through the app's image loader, MediaStore and the folders the app really uses, and no copy
 * outlives the access it was made under or its photo. Synthetic photos only, deleted afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SharpThumbnailGrantTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val loader get() = SingletonImageLoader.get(context)
    private val folder = "Pictures/ATLAS-Sharp-Copies/"
    private val inserted = ArrayList<Uri>()
    private val sharp: MicroThumbnailStore get() = checkNotNull(SharpThumbnails.store).files
    private val micro: MicroThumbnailStore get() = checkNotNull(MicroThumbnails.store)

    @Before fun openUp() {
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        // With any other loader no copy is ever made, and each wait below would only time out.
        assertTrue("an earlier test left its own image loader in this process: ${loader.components.interceptors}",
            SharpThumbnailInterceptor in loader.components.interceptors)
        SharpThumbnails.making = true
        fullAccess()
    }

    @After fun tidyUp() {
        SharpThumbnails.making = ThumbnailPipeline.autoWarm
        fullAccess()
        sharp.clear()
        micro.clear()
        forgetPictures()
        inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    @Test fun narrowerAccessToPhotosOrVideosEmptiesBothStores() {
        val photo = photos(1).single()
        // What Android says after the change: photos, videos, only a selection.
        val changes = listOf(
            "videos taken away" to Triple(true, false, false),
            "photos taken away" to Triple(false, true, false),
            "a selection only" to Triple(false, false, true),
            "nothing" to Triple(false, false, false)
        )
        for ((change, access) in changes) {
            keepBothCopies(photo)
            val (images, videos, selected) = access
            MicroThumbnails.applyGrant(images, videos, selected)
            // At once, before the folders are empty.
            assertNull(change, sharp.read(checkNotNull(sharpThumbnailDiskKey(photo))))
            assertNull(change, micro.read(checkNotNull(microThumbnailDiskKey(photo))))
            await("$change: both folders empty") { files(sharp) == 0 && files(micro) == 0 && !sharp.barred && !micro.barred }

            // Back again: nothing of before shows, and the photo itself does.
            fullAccess()
            val before = SharpThumbnails.stats.read.get()
            picture(photo, 544)
            assertEquals(change, before, SharpThumbnails.stats.read.get())
        }
    }

    @Test fun accessThatIsBackAtOnceBringsNoOldCopyBack() {
        val photo = photos(1).single()
        keepBothCopies(photo)
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val before = SharpThumbnails.stats.read.get()
        picture(photo, 544)
        assertEquals("read from a copy of before", before, SharpThumbnails.stats.read.get())
        await("the folders are open again") { !sharp.barred && !micro.barred }
        forgetPictures()
        picture(photo, 544)
        await("a new copy") { hasSharp(photo) }
    }

    @Test fun aPhotoThatIsWrittenAgainIsNeverShownFromItsOldCopy() {
        val photo = photos(1).single()
        keepBothCopies(photo)
        val uri = Uri.parse(photo.uri)
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(jpeg(Color.rgb(30, 60, 200))) }
        val now = awaitRecords("the photo in its new revision") { found ->
            found.singleOrNull { it.uri == photo.uri && it.generationModified != photo.generationModified }
        }
        assertNotEquals(sharpThumbnailDiskKey(photo), sharpThumbnailDiskKey(now))
        forgetPictures()
        val before = SharpThumbnails.stats.read.get()
        val middle = picture(now, 544).let { it.getPixel(it.width / 2, it.height / 2) }
        assertEquals(before, SharpThumbnails.stats.read.get())
        assertTrue(Integer.toHexString(middle), Color.blue(middle) > 150 && Color.red(middle) < 80)
    }

    /** With Atlas open, so the library finds out by itself and says what is gone. */
    @Test fun theCopiesOfADeletedAndOfARewrittenPhotoGoAndTheOthersStay() {
        val (gone, rewritten, stays) = photos(3)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var library: GalleryViewModel
            scenario.onActivity { library = ViewModelProvider(it)[GalleryViewModel::class.java] }
            fun shows(photo: MediaRecord) = library.publishedInventory.value.let { now ->
                !now.fromCache && now.items.any { it.uri == photo.uri && it.generationModified == photo.generationModified }
            }
            await("the library on screen") { shows(gone) && shows(rewritten) && shows(stays) }
            val all = listOf(gone, rewritten, stays)
            for (photo in all) {
                forgetPictures()
                picture(photo, 544)
                await("a sharp copy of ${photo.name}") { hasSharp(photo) }
                keepSmall(photo)
            }
            context.contentResolver.delete(Uri.parse(gone.uri), null, null)
            checkNotNull(context.contentResolver.openOutputStream(Uri.parse(rewritten.uri), "wt")).use { it.write(jpeg(Color.BLUE)) }
            await("the library without them") { !shows(gone) && !shows(rewritten) && shows(stays) }
            await("their copies gone") { listOf(gone, rewritten).none { hasSharp(it) || hasSmall(it) } }
            assertTrue(hasSharp(stays) && hasSmall(stays))
        }
    }

    private fun hasSharp(photo: MediaRecord) = sharp.contains(checkNotNull(sharpThumbnailDiskKey(photo)))
    private fun hasSmall(photo: MediaRecord) = micro.contains(checkNotNull(microThumbnailDiskKey(photo)))

    private fun keepSmall(photo: MediaRecord) {
        val data = MicroThumbnailData(photo, checkNotNull(microThumbnailDiskKey(photo)))
        checkNotNull(makeAndStore(context.contentResolver, micro, data)).recycle()
        assertTrue(hasSmall(photo))
    }

    /** Shows the photo, waits for its copies, and sees three and four columns and the film strip come from the sharp one. */
    private fun keepBothCopies(photo: MediaRecord) {
        forgetPictures()
        picture(photo, 544)
        await("the sharp copy") { hasSharp(photo) }
        keepSmall(photo)
        for (pixels in listOf(544, 416, 144)) {
            forgetPictures()
            val reads = SharpThumbnails.stats.read.get()
            val originals = SharpThumbnails.stats.originals.get()
            val picture = picture(photo, pixels)
            assertEquals("$pixels: from the copy", reads + 1, SharpThumbnails.stats.read.get())
            assertEquals("$pixels: the photo stayed closed", originals, SharpThumbnails.stats.originals.get())
            assertEquals("$pixels: as sharp as asked", pixels, minOf(picture.width, picture.height))
        }
        // The day view asks for more than a copy has.
        forgetPictures()
        val reads = SharpThumbnails.stats.read.get()
        assertEquals(900, picture(photo, 900).let { minOf(it.width, it.height) })
        assertEquals(reads, SharpThumbnails.stats.read.get())
    }

    /** As a tile asks for it: filled, through the app's own loader. */
    private fun picture(photo: MediaRecord, pixels: Int): Bitmap = runBlocking {
        val request = mediaPreviewRequest(context, photo, pixels, publicationEpoch = 1L).newBuilder().scale(Scale.FILL).build()
        when (val result = loader.execute(request)) {
            is SuccessResult -> {
                val shown = (result.image as BitmapImage).bitmap
                if (shown.config == Bitmap.Config.HARDWARE) checkNotNull(shown.copy(Bitmap.Config.ARGB_8888, false)) else shown
            }
            is ErrorResult -> throw AssertionError("$pixels px of ${photo.name}", result.throwable)
        }
    }

    private fun forgetPictures() {
        loader.memoryCache?.clear()
        MicroThumbnails.memory.clear()
        MicroThumbnails.tiny.clear()
    }

    private fun fullAccess() {
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        await("the stores open") { !sharp.barred && !micro.barred }
        assertTrue(SharpThumbnails.active)
    }

    private fun files(store: MicroThumbnailStore) =
        checkNotNull(store.root.parentFile).listFiles { file -> file.name.startsWith(store.root.name) }
            .orEmpty().sumOf { kept -> kept.walk().count { it.isFile } }

    private fun photos(count: Int): List<MediaRecord> {
        repeat(count) { insert(it) }
        return awaitRecords("the $count photos") { found -> found.takeIf { it.size == count } }
    }

    private fun insert(index: Int) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "SHARP_COPY_${index}_${System.nanoTime()}.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        inserted += uri
        checkNotNull(resolver.openOutputStream(uri)).use { it.write(jpeg(Color.rgb(200, 60, 30 + index))) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    private fun jpeg(colour: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).run {
            drawColor(colour)
            drawCircle(300f, 300f, 200f, Paint().apply { color = Color.WHITE })
        }
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
            bitmap.recycle()
            it.toByteArray()
        }
    }

    /** The library as Atlas reads it. The provider may still be writing after an insert: then it is read again. */
    private fun <T : Any> awaitRecords(what: String, pick: (List<MediaRecord>) -> T?): T {
        var last: Throwable? = null
        var seen = emptyList<MediaRecord>()
        val ours = inserted.map(ContentUris::parseId).toSet()
        return runBlocking {
            withTimeoutOrNull(WAIT_MS) {
                var found: T? = null
                while (found == null) {
                    try {
                        seen = withContext(Dispatchers.IO) { GalleryRepository(context).load() }
                            .filter { it.relativePath == folder && it.id in ours }.sortedBy { it.name }
                        found = pick(seen)
                    } catch (e: Exception) {
                        last = e
                    }
                    if (found == null) delay(100)
                }
                found
            }
        } ?: throw AssertionError("waiting for: $what; the library has ${seen.map { it.name to it.generationModified }}", last)
    }

    private fun await(what: String, met: () -> Boolean) = runBlocking {
        val done = withTimeoutOrNull(WAIT_MS) { while (!met()) delay(20); true }
        assertTrue("waiting for: $what; sharp ${files(sharp)} files, small ${files(micro)}, " +
            SharpThumbnails.stats.describeSince(LongArray(SharpThumbnails.stats.snapshot().size)), done == true)
    }

    private companion object {
        const val WAIT_MS = 30_000L
    }
}
