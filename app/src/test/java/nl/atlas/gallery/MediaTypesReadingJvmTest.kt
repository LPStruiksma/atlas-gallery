package nl.atlas.gallery

import android.Manifest
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.os.BatteryManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuremedia.FileMarks
import nl.atlas.gallery.testkit.CameraFile
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * COLLECT-1 (#576) in the real MainActivity: when the photos' own files are read, what is kept of
 * it, and that Collections stays where it is when the first count comes in. More photos than are
 * read during a test, two in three a selfie. Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesReadingJvmTest : ReadingDriver() {
    @Test fun onBatteryFilesAreReadWhereTheTypesAreAndNowhereElse() {
        power(BatteryManager.BATTERY_STATUS_DISCHARGING)
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("before Collections was opened", false)
        openCollections()
        assertRead("in Collections", true)
        openSelfies()
        assertRead("on the page of a type", true)
        openPhoto(ids().first())
        assertRead("behind an open photo", false)
        back()
        waitFor("the page again") { !exists(hasTestTag("atlas-viewer")) }
        assertRead("on the page after the photo", true)
        back()
        openCollection("albums", hasTestTag("atlas-album-grid"))
        assertRead("in Albums", false)
        openCollections()
        assertRead("in Collections again", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("in Pictures", false)
    }

    @Test fun onTheChargerItGoesOnButNeverBehindAnOpenPhoto() {
        power(BatteryManager.BATTERY_STATUS_CHARGING)
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("in Pictures on the charger", true)
        openPhoto(ids().first())
        assertRead("behind an open photo on the charger", false)
        back()
        waitFor("Pictures") { !exists(hasTestTag("atlas-viewer")) }
        assertRead("in Pictures again", true)
        power(BatteryManager.BATTERY_STATUS_DISCHARGING)
        assertRead("in Pictures off the charger", false)
        power(BatteryManager.BATTERY_STATUS_FULL)
        assertRead("in Pictures, full and on the charger", true)
    }

    /** The viewer is open as long as one of its own pages is on screen (#142): a video, Details, a folder above it. */
    @Test fun neverBehindAVideoNorBehindWhatDetailsOpens() {
        power(BatteryManager.BATTERY_STATUS_CHARGING)
        openCollections()
        assertRead("in Collections", true)
        waitFor("Videos") { scrollsTo("atlas-collections-type-video") }
        compose.onNodeWithTag("atlas-collections-type-video").performClick()
        waitFor("the page") { exists(hasTestTag("atlas-header-title") and hasText("Videos")) && ids().isNotEmpty() }
        openPhoto(VIDEO)
        waitFor("the video's own page") { listOf("player", "poster").any { exists(hasTestTag("atlas-viewer-video-$it")) } }
        assertRead("behind a video", false)
        back()
        waitFor("the page again") { !exists(hasTestTag("atlas-viewer")) }
        back()
        openSelfies()
        openPhoto(ids().first())
        openFromDetails("atlas-details-open-folder", "atlas-details-folder-album")
        assertRead("behind the folder that Details opened", false)
        back()
        waitFor("the photo with its details") { !exists(hasTestTag("atlas-details-folder-album")) }
        assertRead("behind Details", false)
        back()
        waitFor("one Back leaves both") { !exists(hasTestTag("atlas-viewer")) }
        assertRead("on the page after the photo", true)
    }

    /** Android can end Atlas at any moment it is not in front. */
    @Test fun whatWasReadIsKeptAsSoonAsItWaits() {
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("the marks to be kept") { marksFile.exists() }
        val read = READS.get()
        val next = FileMarkStore(marksFile) { FileMarks(0, null) }
        runBlocking { next.load() }
        assertEquals("every photo that was read", read,
            model.publishedInventory.value.items.count { next.marksOf(it) != null })
    }

    @Test fun collectionsStaysWhereItIsWhenTheTypesAreCounted() {
        val counted = holdTheFirstCount()
        look(font = 2f)
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("the other rows") { exists(hasText(HARBOUR, substring = true)) && scrollsTo("atlas-collections-trash-row") }
        frames(20)
        assertFalse("nothing counted yet", exists(hasTestTag("atlas-collections-types")))
        val stories = top("atlas-collections-category-stories")
        assertTrue("scrolled", !exists(hasTestTag("atlas-collections-category-people")) || top("atlas-collections-category-people") < 1_200f)
        counted.countDown()
        waitFor("the types under it") { exists(hasTestTag("atlas-collections-types")) }
        frames(20)
        assertEquals("Stories is still where the finger left it", stories, top("atlas-collections-category-stories"), 1f)
    }

    /** Android ends an app that loses full access; this is the first thing the next start does. */
    @Test fun withPickedPhotosOnlyTheKeptMarksAreDeleted() {
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("the marks to be kept") { marksFile.exists() }
        shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        rotate()
        waitFor("the marks to be gone") { !marksFile.exists() }
        waitFor("the picked photos") { ids().isNotEmpty() }
        openCollections()
        assertRead("in Collections with picked photos only", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        assertRead("in Pictures", false)
        assertFalse("and nothing is written again", marksFile.exists())
    }
}

/** The hidden photos cannot be read for a while: then the library is unknown, not empty. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesWithoutHiddenJvmTest : ReadingDriver() {
    private val database get() = RuntimeEnvironment.getApplication().getDatabasePath("atlas_hidden_media.db")

    /** Before the app starts: a hidden list of a later version, and the marks of the last time. */
    @get:Rule(order = -3) val before = object : ExternalResource() {
        override fun before() {
            database.parentFile!!.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(database, null).use { it.version = 9 }
            val gone = List(1_200) { MediaRecord(10_000L + it, "content://x/$it", "$it.jpg", "DCIM/", 1, 1, false) }
            FileMarkStore(marksFile) { FileMarks(0, null) }.run {
                runBlocking { load(); readMissing(gone, MutableStateFlow(true)) { _, _ -> } }
            }
        }
    }

    @Test fun marksStayWhileTheHiddenPhotosAreUnknown() {
        val kept = marksFile.readBytes()
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val until = System.nanoTime() + 2_500_000_000L
        while (System.nanoTime() < until) frames(1)
        assertEquals("no photo is read", 0, READS.get())
        assertArrayEquals(kept, marksFile.readBytes())
        assertFalse("nor is a library counted that is not known", asksForTheTypes())
        SQLiteDatabase.openOrCreateDatabase(database, null).use {
            it.execSQL("CREATE TABLE hidden_media(media_key TEXT PRIMARY KEY NOT NULL)")
            it.version = 1
        }
        waitFor("the types once they are known") { scrollsTo("atlas-collections-type-selfie") }
        assertTrue(asksForTheTypes())
    }

    private fun asksForTheTypes() = library.questions.any { it == "date_added >= ?" }
}

internal abstract class ReadingDriver : SortedPagesDriver(PICTURES,
    listOf(FakeVideo(VIDEO.toLong(), "clip.mp4", "Pictures/$HARBOUR/", NOW, 8_000L))) {
    init { READS.set(0) }
    protected val marksFile get() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "file-marks")

    protected fun power(status: Int) = RuntimeEnvironment.getApplication()
        .sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_STATUS, status))

    protected fun openCollections() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag(LANDING)) }
    }

    protected fun openSelfies() {
        waitFor("a selfie") { scrollsTo("atlas-collections-type-selfie") }
        compose.onNodeWithTag("atlas-collections-type-selfie").performClick()
        waitFor("the page") { exists(hasTestTag("atlas-header-title") and hasText("Selfies")) && ids().isNotEmpty() }
    }

    protected fun scrollsTo(tag: String) =
        runCatching { compose.onNodeWithTag(LANDING).performScrollToNode(hasTestTag(tag)) }.isSuccess

    protected fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    /** Whether files are opened now; the one that was open when the page changed may be finished. */
    protected fun assertRead(where: String, expected: Boolean) {
        frames(20)
        Thread.sleep(100)
        val from = READS.get()
        if (expected) return waitFor("photos to be read $where") { READS.get() > from + 5 }
        val until = System.nanoTime() + 700_000_000L
        while (System.nanoTime() < until) frames(1)
        assertEquals("no photo is read $where", from, READS.get())
    }

    private var held: CountDownLatch? = null
    @After fun letGo() { held?.countDown() }

    /** The process has one thread for the files: as long as this photo takes, nothing is counted. */
    protected fun holdTheFirstCount(): CountDownLatch {
        val gate = CountDownLatch(1).also { held = it }
        val started = CountDownLatch(1)
        val other = FileMarkStore(File(RuntimeEnvironment.getApplication().cacheDir, "other-marks")) {
            started.countDown(); gate.await(); FileMarks(0, null)
        }
        thread {
            runBlocking {
                other.readMissing(listOf(MediaRecord(1, "content://x/1", "a.jpg", "DCIM/", 1, 1, false)),
                    MutableStateFlow(true)) { _, _ -> }
            }
        }
        started.await()
        return gate
    }

    protected companion object {
        const val LANDING = "atlas-collections-list"
        const val VIDEO = 9_001
        val READS = AtomicInteger()
        private val JPEG = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).run {
                eraseColor(0xff337788.toInt())
                compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
        }.toByteArray()
        val PICTURES = (1..2_000).map { n ->
            FakePicture("p%04d.jpg".format(n), "Pictures/$HARBOUR/", NOW - n * 7_200_000L, file = {
                if (Thread.currentThread().name.startsWith("atlas-file-marks")) { READS.incrementAndGet(); Thread.sleep(8) }
                CameraFile(if (n % 3 != 0) CameraFile.FRONT_LENS else null, picture = JPEG).bytes()
            })
        }
    }
}
