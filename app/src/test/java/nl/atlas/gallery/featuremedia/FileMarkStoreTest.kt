package nl.atlas.gallery.featuremedia

import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.MediaRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/** COLLECT-1 (#576): a photo's file is read once, and what it said is kept. */
@RunWith(RobolectricTestRunner::class)
class FileMarkStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val reads = Collections.synchronizedList(ArrayList<Long>())
    private val file get() = File(folder.root, "file-marks")
    /** Whether photos may be read. */
    private val go = MutableStateFlow(true)

    @After fun noScrolling() { ThumbnailPipeline.gridScrolling = false }

    private fun waitUntil(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000L
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached: $what; ${reads.size} read, kept ${file.length()} bytes")
            Thread.sleep(5)
        }
    }

    private fun photo(id: Long, taken: Long = id, name: String = "IMG_$id.jpg", modified: Long = 7L, size: Long = 100L,
                      path: String = "DCIM/Camera/", video: Boolean = false, favourite: Boolean = false,
                      volume: String = "external_primary") = MediaRecord(
        id, "content://media/$volume/images/media/$id", name, path, size, taken, video,
        modifiedAtSeconds = modified, volumeName = volume, isFavorite = favourite, generationModified = if (favourite) 9 else 1)

    /** Every third photo is a selfie. */
    private fun marksFor(id: Long) = if (id % 3 == 0L) MARK_FRONT_CAMERA else 0

    /** Atlas as it starts: nothing in memory, only the kept file. */
    private fun store(read: (MediaRecord) -> FileMarks = { FileMarks(marksFor(it.id), null) }) =
        FileMarkStore(file) { reads += it.id; read(it) }

    private fun FileMarkStore.look(photos: List<MediaRecord>): FileMarkStore = apply {
        runBlocking { load(); readMissing(photos, go) { _, _ -> } }
    }

    @Test fun eachPhotoIsReadOnceAlsoAfterARestart() {
        val photos = List(50) { photo(it + 1L) }
        store().look(photos)
        assertEquals("newest first", (50L downTo 1L).toList(), reads.toList())
        reads.clear()
        val next = store().look(photos)
        assertEquals(emptyList<Long>(), reads.toList())
        photos.forEach { assertEquals("photo ${it.id}", marksFor(it.id), next.marksOf(it)) }
        assertNull("not read", next.marksOf(photo(99)))
    }

    @Test fun onlyAChangedFileIsReadAgain() {
        store().look(List(9) { photo(it + 1L) })
        reads.clear()
        val now = listOf(photo(1, favourite = true), photo(2, taken = 900), photo(3, name = "Renamed.jpg", path = "Pictures/New/"),
            photo(4, modified = 8), photo(5, size = 101), photo(6, volume = "0123-4567"), photo(7), photo(10))
        val next = store()
        runBlocking { next.load() }
        assertNull("what the old file said is not said of the new one", next.marksOf(now[3]))
        next.look(now)
        assertEquals("a heart, a new date or a new name is the same file", setOf(4L, 5L, 6L, 10L), reads.toSet())
    }

    @Test fun onlyWhatACameraWritesIsOpened() {
        val photos = listOf(photo(1), photo(2, name = "a.HEIC"), photo(3, name = "b.jpeg"), photo(4, name = "c.heif"),
            photo(5, name = "d.png"), photo(6, name = "e.webp"), photo(7, name = "jpg"), photo(8, name = "f.jpg.tmp"),
            photo(9, name = "g.mp4", video = true), photo(10, path = "Pictures/Screenshots/"))
        var last: FileMarkProgress? = null
        runBlocking { store().run { load(); readMissing(photos, go) { at, _ -> last = at } } }
        assertEquals(setOf(1L, 2L, 3L, 4L), reads.toSet())
        assertEquals("the count is of what is looked at", FileMarkProgress(4, 4), last)
    }

    @Test fun aFileThatCannotBeReadIsLeftOutAndTriedAtTheNextStart() {
        val gone = IOException("EIO on photo 3")
        val first = store { if (it.id == 3L) throw gone else FileMarks(marksFor(it.id), null) }
        val photos = List(6) { photo(it + 1L) }
        first.look(photos).look(photos)
        assertEquals("once in this process", 1, reads.count { it == 3L })
        assertNull(first.marksOf(photos[2]))
        assertTrue("the reason is kept", ShadowLog.getLogsForTag("AtlasFileMarks").any { it.throwable === gone })
        reads.clear()
        assertEquals(MARK_FRONT_CAMERA, store().look(photos).marksOf(photos[2]))
        assertEquals(listOf(3L), reads.toList())
    }

    @Test fun aDamagedFileIsNotBelieved() {
        val photos = List(30) { photo(it + 1L) }
        store().look(photos)
        val kept = file.readBytes()
        for ((why, bytes) in listOf("a changed bit" to kept.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() },
            "cut off" to kept.copyOf(kept.size - 8), "nothing" to ByteArray(0), "another file" to ByteArray(500) { 1 })) {
            file.writeBytes(bytes)
            reads.clear()
            val next = store().look(photos)
            assertEquals(why, photos.size, reads.size)
            photos.forEach { assertEquals("$why, photo ${it.id}", marksFor(it.id), next.marksOf(it)) }
        }
    }

    @Test fun stoppingKeepsWhatWasRead() {
        val photos = List(40) { photo(it + 1L) }
        runBlocking {
            lateinit var pass: Job
            val store = store { if (reads.size == 25) pass.cancel(); FileMarks(marksFor(it.id), null) }
            store.load()
            pass = launch(start = CoroutineStart.LAZY) { store.readMissing(photos, go) { _, _ -> } }
            pass.join()
        }
        assertEquals("stopped", 25, reads.size)
        store().look(photos)
        assertEquals("no photo twice", photos.map { it.id }.toSet().size, reads.size)
    }

    /** Android ends an app in the background without a word: what was read is kept before the wait. */
    @Test fun waitingKeepsWhatWasRead() {
        val photos = List(40) { photo(it + 1L) }
        runBlocking {
            val waits = store { if (reads.size == 25) go.value = false; FileMarks(marksFor(it.id), null) }
            waits.load()
            val pass = launch(Dispatchers.Default) { waits.readMissing(photos, go) { _, _ -> } }
            try {
                waitUntil("the first 25 are kept") { reads.size == 25 && file.exists() }
                Thread.sleep(100)
                assertEquals("and it waits", 25, reads.size)
                // Atlas is gone here: the next one has only the file.
                val next = File(folder.root, "next").also { file.copyTo(it) }
                val again = ArrayList<Long>()
                FileMarkStore(next) { again += it.id; FileMarks(0, null) }.run { load(); readMissing(photos, MutableStateFlow(true)) { _, _ -> } }
                assertEquals("only the other 15", (15L downTo 1L).toList(), again)
            } finally {
                pass.cancelAndJoin()
            }
        }
    }

    @Test fun nothingIsReadWhileAGridScrolls() {
        val photos = List(400) { photo(it + 1L) }
        runBlocking {
            val store = store { Thread.sleep(2); FileMarks(0, null) }
            store.load()
            val pass = launch(Dispatchers.Default) { store.readMissing(photos, go) { _, _ -> } }
            waitUntil("it reads") { reads.size > 5 }
            ThumbnailPipeline.gridScrolling = true
            Thread.sleep(50)
            val before = reads.size
            Thread.sleep(300)
            assertEquals("still scrolling", before, reads.size)
            // Atlas goes to the background with a grid that never came to rest.
            go.value = false
            waitUntil("what was read is kept") { file.exists() }
            go.value = true
            ThumbnailPipeline.gridScrolling = false
            pass.join()
        }
        assertEquals("all of them, once", photos.size, reads.size)
    }

    /** The hidden photos cannot be read for a moment: no photo is known then, and none has gone. */
    @Test fun anEmptyLibraryLeavesTheMarksAlone() {
        val photos = List(3_000) { photo(it + 1L) }
        val store = store().look(photos)
        val kept = file.length()
        reads.clear()
        store.look(emptyList())
        assertEquals(kept, file.length())
        store.look(photos)
        store().look(photos)
        assertEquals("nothing is read again", emptyList<Long>(), reads.toList())
    }

    /** A turned phone loads again: a photo that takes long must not keep the rows away. */
    @Test fun loadingAgainDoesNotWaitForAPhotoThatIsBeingRead() {
        val started = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val store = store { started.countDown(); gate.await(); FileMarks(0, null) }
        runBlocking {
            store.load()
            val pass = async(Dispatchers.Default) { store.readMissing(listOf(photo(1)), go) { _, _ -> } }
            started.await()
            val again = async(Dispatchers.Default) { store.load() }
            val loaded = withTimeoutOrNull(5_000L) { again.join() }
            gate.countDown()
            pass.await()
            assertNotNull("waited for the photo", loaded)
        }
    }

    @Test fun progressSaysHowFarAndWhetherThereIsMore() {
        val photos = List(9) { photo(it + 1L) }
        val told = ArrayList<Pair<FileMarkProgress, Boolean>>()
        runBlocking { store().run { load(); readMissing(photos, go, everyMillis = 0L) { at, found -> told += at to found } } }
        assertEquals((1..9).map { it } + 9, told.map { it.first.done })
        assertEquals("photos 9, 6 and 3 are selfies", listOf(1, 4, 7), told.filter { it.second }.map { it.first.done })
        // One more photo: the others count as looked through.
        told.clear()
        runBlocking { store().run { load(); readMissing(photos + photo(20), go, everyMillis = 0L) { at, found -> told += at to found } } }
        assertEquals(listOf(FileMarkProgress(10, 10) to false, FileMarkProgress(10, 10) to false), told)
    }

    @Test fun withoutFullAccessNothingIsKeptOnThePhone() {
        val photos = List(5) { photo(it + 1L) }
        store().look(photos)
        assertTrue(file.exists())
        val limited = store()
        limited.applyGrant(fullAccess = false)
        limited.look(photos)
        val until = System.nanoTime() + 5_000_000_000L
        while (file.exists() && System.nanoTime() < until) Thread.sleep(5)
        assertFalse(file.exists())
        assertEquals("the page still works", MARK_FRONT_CAMERA, limited.marksOf(photos[2]))
    }

    @Test fun marksOfPhotosThatAreGoneAreDroppedInTheEnd() {
        store().look(List(3_000) { photo(it + 1L) })
        val before = file.length()
        val left = List(500) { photo(it + 1L) }
        val next = store().look(left)
        assertTrue("$before to ${file.length()}", file.length() * 5 < before)
        reads.clear()
        store().look(left)
        assertEquals(emptyList<Long>(), reads.toList())
        assertEquals(MARK_FRONT_CAMERA, next.marksOf(left[2]))
    }
}
