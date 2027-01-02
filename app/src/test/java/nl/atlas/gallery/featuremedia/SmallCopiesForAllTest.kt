package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * #2649: room for a small copy of every photo, as long as the phone has the space. The copies
 * here are files that say they are large and use nothing on the disk.
 */
class SmallCopiesForAllTest {
    @get:Rule val tmp = TemporaryFolder()

    private val mb = 1024L * 1024L

    /** Of a phone of 512 GB, as Atlas works it out. */
    private val budget = microThumbnailDiskBudgetBytes(512L * 1024 * mb)

    private fun photo(id: Long) = MediaRecord(
        id = id, uri = "content://media/external/images/media/$id", name = "synthetic_$id.jpg",
        relativePath = "DCIM/Camera/", sizeBytes = 3_000_000L, takenAtMillis = id * 1_000L,
        isVideo = false, modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
        providerVersion = "synthetic-v1", generationModified = 2L,
        widthPixels = 4000, heightPixels = 3000, orientationDegrees = 0
    )

    private fun key(media: MediaRecord) = microThumbnailDiskKey(media)!!

    private fun MicroThumbnailStore.put(media: MediaRecord, bytes: Long) {
        val file = fileFor(key(media)).apply { parentFile!!.mkdirs() }
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
    }

    private fun MicroThumbnailStore.has(media: MediaRecord) = contains(key(media))

    /** A store of [photos], the last one the newest, [each] bytes a copy. */
    private fun store(photos: List<MediaRecord>, each: Long, free: () -> Long) =
        MicroThumbnailStore(File(tmp.root, "small"), budget, freeBytes = free).apply {
            photos.forEach { put(it, each) }
        }

    private class Rows(private val rows: List<MediaRecord>) : MicroWarmPageReader {
        private var next = 0
        override fun nextPage() = rows.drop(next).take(MICRO_WARM_PAGE_SIZE).also { next += it.size }
        override fun close() = Unit
    }

    /** The fill while Atlas is open, and the one of the charging worker. */
    private fun fills(items: List<MediaRecord>): List<suspend (MicroThumbnailStore) -> MicroThumbnailWarmer.Report> {
        fun make(store: MicroThumbnailStore) = { _: MediaRecord, key: String -> store.write(key, ByteArray(5_400)) }
        return listOf(
            { store -> fillMicroStore(store, items, { true }, { false }, make = make(store)) },
            { store ->
                fillMicroStorePaged(store, Rows(items.sortedByDescending { it.takenAtMillis }), items.size,
                    { Rows(items.sortedBy { it.takenAtMillis }) }, { true }, { false }, make = make(store))
            })
    }

    @Test fun photosPastTheOldLimitGetTheirCopyToo() = runBlocking {
        val items = (1L..20L).map(::photo)
        for (fill in fills(items)) {
            // The newest 15 are 810 MB: more than the 768 MB there used to be for all.
            val store = store(items.drop(5), 54 * mb) { 100_000 * mb }
            assertEquals(5, fill(store).generated)
            assertTrue(items.all { store.has(it) })
            assertTrue(store.root.deleteRecursively())
        }
    }

    @Test fun theSpaceOfThePhoneComesFirst() = runBlocking {
        val items = (1L..20L).map(::photo)
        for (fill in fills(items)) {
            // 810 MB are there and the phone is at the last it keeps free: nothing is added.
            val store = store(items.drop(5), 54 * mb) { MICRO_FREE_FLOOR_BYTES }
            assertEquals(0, fill(store).generated)
            assertEquals(items.drop(5), items.filter { store.has(it) })
            assertTrue(store.root.deleteRecursively())
        }
    }

    @Test fun aPhoneThatRunsShortGetsTheOldestOnesBack() = runBlocking {
        val items = (1L..40L).map(::photo)
        val phone = 2_500 * mb
        lateinit var store: MicroThumbnailStore
        store = store(items, 50 * mb) { phone - store.bytesUsed }
        fills(items).first()(store)
        // 2,000 MB were there and left 500 free; 1,024 is what the phone keeps.
        assertEquals(items.takeLast(29), items.filter { store.has(it) })
        assertEquals(29 * 50 * mb, store.bytesUsed)
        assertFalse(store.bytesUsed > store.room())
    }

    @Test fun roomFollowsTheFreeSpaceBetweenTheSureAndTheWholeBudget() = runBlocking {
        var free = 0L
        val store = store(listOf(photo(1)), 1_000 * mb) { free }
        assertEquals("the size is not known yet", budget, store.room())
        assertNull(store.copies)
        assertTrue(store.prepareCatalog(1))
        assertEquals(1, store.copies)
        for ((given, room) in listOf(
            0L to MICRO_SURE_BYTES, 1_000 * mb to 976 * mb, 1_024 * mb to 1_000 * mb,
            2_000 * mb to 1_976 * mb, 9_000 * mb to budget
        )) {
            free = given
            assertEquals("$given free", room, store.room())
        }
        // A small phone has a budget below that; its free space was never asked for.
        val small = MicroThumbnailStore(tmp.newFolder(), 400 * mb, freeBytes = { error("asked") })
        assertTrue(small.prepareCatalog(1))
        assertEquals(400 * mb, small.room())
    }

    @Test fun everyCopyIsAskedForOnceWhenTheFolderIsRead() = runBlocking {
        val items = (1L..600L).map(::photo)
        val store = store(items, 5_400L) { 100_000 * mb }
        for (read in listOf<suspend () -> Boolean>({ store.scan { true } }, { store.prepareCatalog(items.size) })) {
            val costs = MicroThumbnailStore.Costs().also { store.costs = it }
            assertTrue(read())
            assertEquals(600, costs.probes)
            assertEquals(600 * 5_400L, store.bytesUsed)
        }
        assertEquals(600, store.copies)
        store.remove(key(items[7]))
        assertEquals(599, store.copies)
    }

    @Test fun aFileLeftEmptyIsMadeAgain() = runBlocking {
        val items = listOf(photo(1), photo(2))
        for (fill in fills(items)) {
            val store = store(items.take(1), 5_400L) { 100_000 * mb }
            store.put(items[1], 0L)
            assertEquals(1, fill(store).generated)
            assertEquals(5_400, store.read(key(items[1]))!!.size)
            assertTrue(store.root.deleteRecursively())
        }
    }
}
