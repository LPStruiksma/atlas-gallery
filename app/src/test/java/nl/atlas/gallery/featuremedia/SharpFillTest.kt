package nl.atlas.gallery.featuremedia

import java.io.File
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #2630: which sharp copies charging makes, in which order and where it stops. Invented photos only. */
class SharpFillTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hour = 3_600_000L
    private var clock = 1_800_000_000_000L
    private var free = 100L shl 30
    private val note by lazy { File(tmp.root, "filled") }
    private val log by lazy { SharpFillLog(note) { clock } }

    private fun item(id: Long, width: Int = 4000, height: Int = 3000, video: Boolean = false) = MediaRecord(
        id = id, uri = "content://media/external_primary/images/media/$id", name = "invented-$id",
        relativePath = "DCIM/Test/", sizeBytes = 1234L, takenAtMillis = id * 1_000L, isVideo = video,
        modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary", providerVersion = "synthetic-v1",
        generationModified = 2L, widthPixels = width, heightPixels = height)

    private fun store(budget: Long = 1L shl 30) = SharpThumbnailStore(File(tmp.root, "sharp"), budget) { free }

    private class Pages(private val items: List<MediaRecord>) : MicroWarmPageReader {
        private var next = 0
        override fun nextPage() = items.subList(next, minOf(items.size, next + MICRO_WARM_PAGE_SIZE)).also { next += it.size }
        override fun close() = Unit
    }

    /** One run; [stopAfter] copies the phone leaves the charger. Returns what was made, in that order. */
    private fun fill(
        store: SharpThumbnailStore, library: List<MediaRecord>, stopAfter: Int = Int.MAX_VALUE,
        bytes: Int = 1_000, cannot: Set<Long> = emptySet()
    ): List<Long> = runBlocking {
        val made = mutableListOf<Long>()
        val newest = library.sortedByDescending { it.takenAtMillis }
        log.began()
        fillSharpStore(store, Pages(newest), library.size, { Pages(newest.asReversed()) }, log,
            active = { true }, yieldWhile = { false }, gate = { made.size < stopAfter }) { media, key ->
            media.id !in cannot && store.write(key, ByteArray(bytes), store.files.epoch).also { if (it) made += media.id }
        }
        made
    }

    private fun SharpThumbnailStore.has(id: Long) = files.contains(sharpThumbnailDiskKey(item(id))!!)

    @Test fun aPhotoWithASmallCopyStillGetsItsSharpOne() = runBlocking {
        val small = MicroThumbnailStore(File(tmp.root, "small"), 1L shl 30)
        small.scan()
        val library = (1L..5L).map { item(it) }
        for (media in library) small.write(microThumbnailDiskKey(media)!!, ByteArray(10), small.epoch)
        val sharp = store()
        assertEquals("newest first", listOf(5L, 4L, 3L, 2L, 1L), fill(sharp, library))
        assertEquals("and only once", emptyList<Long>(), fill(sharp, library))
        assertEquals(SharpFillLog.End.ALL, log.read()!!.end)
    }

    @Test fun videosCountAndWhatIsQuickToDecodeAnywayDoesNot() {
        val library = listOf(item(1), item(2, 640, 480, video = true), item(3, 640, 480), item(4, 20_000, 2_000))
        assertEquals(listOf(2L, 1L), fill(store(), library))
        assertEquals(SharpFillLog.End.ALL, log.read()!!.end)
    }

    @Test fun aFullStoreHasTheNewestOnesAndANewPhotoTakesThePlaceOfTheOldest() {
        val store = store(budget = 16_000)
        val library = (1L..40L).map { item(it) }
        assertEquals("down from the newest, to what tidying up leaves", (40L downTo 26L).toList(), fill(store, library))
        assertEquals(SharpFillLog.End.BUDGET, log.read()!!.end)
        assertFalse("nothing for the tidying up to do", store.overfull())
        assertEquals("an old one never takes the place of a newer one", emptyList<Long>(), fill(store, library))

        assertEquals(listOf(42L, 41L), fill(store, library + item(41) + item(42)))
        assertFalse(store.has(26) || store.has(27))
        assertTrue((28L..42L).all { store.has(it) })
    }

    @Test fun aPhoneThatRunsOutOfSpaceGetsNoMoreAndLosesNone() {
        val store = store()
        val library = (1L..10L).map { item(it) }
        assertEquals(3, fill(store, library, stopAfter = 3).size)
        free = SHARP_FREE_FLOOR_BYTES
        assertEquals(emptyList<Long>(), fill(store, library))
        assertEquals(SharpFillLog.End.SPACE, log.read()!!.end)
        assertTrue((8L..10L).all { store.has(it) })
    }

    @Test fun offTheChargerItStopsAndTheNextTimeItGoesOn() {
        val store = store()
        val library = (1L..10L).map { item(it) }
        assertEquals((10L downTo 7L).toList(), fill(store, library, stopAfter = 4))
        assertNull(log.read()!!.end)
        assertTrue(log.due())
        clock += hour
        assertEquals((6L downTo 1L).toList(), fill(store, library))
        val all = log.read()!!
        assertEquals(listOf(2, 10, 0), listOf(all.runs, all.made, all.failed))
        assertEquals("the same one goes on", clock - hour, all.beganAt)
        assertEquals(SharpFillLog.End.ALL, all.end)
    }

    @Test fun whatCannotBeMadeHoldsNothingUpAndCountsOnce() {
        val store = store()
        val library = (1L..10L).map { item(it) }
        assertEquals(3, fill(store, library, stopAfter = 3, cannot = setOf(9L)).size)
        assertEquals(6, fill(store, library, cannot = setOf(9L)).size)
        assertEquals(1, log.read()!!.failed)
    }

    @Test fun onceDoneItIsDueAgainTheNextNight() {
        assertTrue("never done", log.due())
        fill(store(), listOf(item(1)))
        assertFalse(log.due())
        clock += 19 * hour
        assertFalse(log.due())
        clock += hour
        assertTrue(log.due())
        clock -= 40 * hour
        assertTrue("the clock was set back", log.due())
        fill(store(), listOf(item(1), item(2)))
        assertEquals("a new one begins at nothing", 1, log.read()!!.made)
        log.forget()
        assertNull(log.read())
        assertTrue("the copies went", log.due())
    }

    @Test fun theDiagnosticsSayWhatItDid() {
        val fill = SharpFillLog.Fill(1_800_000_000_000L, 1_800_030_000_000L, SharpFillLog.End.BUDGET, 18, 76_500, 12, 7_650_000L)
        assertEquals(fill, SharpFillLog.Fill.decode(fill.encode()))
        assertEquals("76500 made ahead in 127 min, 600 a minute, 12 could not be made, 18 runs since 2027-01-15T08:00:00Z, " +
            "done 2027-01-15T16:20:00Z: the store is full with the newest ones", fill.words())
        assertEquals("0 made ahead in 0 min, 0 could not be made, 1 run since 2027-01-15T08:00:00Z, not done yet",
            SharpFillLog.Fill(1_800_000_000_000L, runs = 1).words())
        for (broken in listOf("", "v1", "v2 1 2 ALL 3 4 5 6", "v1 1 2 ALL 3 4 x 6")) assertNull(broken, SharpFillLog.Fill.decode(broken))
    }
}
