package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** #1229: the folder of sharp copies: its budget, the phone's free space, and how it is emptied. */
class SharpThumbnailStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var free = Long.MAX_VALUE
    private fun store(budget: Long, root: File = File(tmp.root, "sharp")) =
        SharpThumbnailStore(root, budget) { free }.also { it.files.scan() }

    private fun photo(id: Long, takenAt: Long = id * 1_000L, generation: Long = 7L) = MediaRecord(
        id = id, uri = "content://atlas.sharp/$id", name = "Synthetic_$id.jpg", relativePath = "Pictures/ATLAS-TEST/",
        sizeBytes = 4_000_000L, takenAtMillis = takenAt, isVideo = false, modifiedAtSeconds = 1_760_000_000L,
        providerVersion = "synth-v1", generationModified = generation, widthPixels = 4000, heightPixels = 3000)

    private fun SharpThumbnailStore.keep(media: MediaRecord, bytes: Int = 100) =
        write(sharpThumbnailDiskKey(media)!!, ByteArray(bytes), files.epoch)
    private fun SharpThumbnailStore.has(media: MediaRecord) = files.contains(sharpThumbnailDiskKey(media)!!)

    @Test fun browsingGoesALittlePastTheBudgetAndTheOldestPhotosMakeRoomAfterwards() = runBlocking {
        val store = store(budget = 1_600)
        // Not in the order they were taken: the library is ordered by when a photo was added.
        val photos = List(20) { photo(it.toLong(), takenAt = ((it * 7) % 20) * 1_000L) }
        val kept = photos.takeWhile { store.keep(it) }
        assertEquals("the budget and a sixteenth", 17, kept.size)
        assertTrue(store.overfull())
        assertFalse("the next one waits for room", store.keep(photos[18]))

        assertEquals(2, store.evict(photos))
        assertEquals("a sixteenth under the budget", 1_500L, store.files.bytesUsed)
        val oldest = kept.sortedBy { it.takenAtMillis }.take(2)
        assertEquals(oldest.toSet(), kept.filterNot { store.has(it) }.toSet())
        assertFalse(store.overfull())
        assertEquals("nothing more to do", 0, store.evict(photos))
        assertTrue(store.keep(photos[18]))
    }

    @Test fun copiesOfPhotosThatAreGoneMakeRoomBeforeAnyPhotoDoes() = runBlocking {
        val store = store(budget = 1_600)
        val photos = List(17) { photo(it.toLong()) }
        photos.forEach { assertTrue(store.keep(it)) }
        // The newest two were deleted outside Atlas, and one photo has another revision by now.
        val library = photos.take(14) + photo(14, generation = 8L)
        assertEquals(3, store.evict(library))
        assertTrue(photos.take(14).all { store.has(it) })
        assertTrue(photos.drop(14).none { store.has(it) })
    }

    @Test fun aPhoneThatIsNearlyFullGetsItsSpaceBackAndNothingIsAdded() = runBlocking {
        val store = store(budget = 1_000_000)
        val photos = List(10) { photo(it.toLong()) }
        photos.forEach { assertTrue(store.keep(it)) }

        free = SHARP_FREE_FLOOR_BYTES + 99
        assertFalse("it would leave less than the floor", store.keep(photo(11)))
        free = SHARP_FREE_FLOOR_BYTES + 100
        assertTrue(store.keep(photo(11)))

        free = SHARP_FREE_FLOOR_BYTES - 250
        assertTrue(store.overfull())
        assertEquals("three copies of 100 bytes", 3, store.evict(photos + photo(11)))
        assertEquals(listOf(0L, 1L, 2L), photos.filterNot { store.has(it) }.map { it.id })

        free = 0L
        store.evict(photos + photo(11))
        assertEquals("what it holds is all it can give back", 0L, store.files.bytesUsed)
        assertFalse(store.overfull())
    }

    @Test fun makingRoomStopsWhenItIsToldTo() = runBlocking {
        val store = store(budget = 1_600)
        val photos = List(17) { photo(it.toLong()) }
        photos.forEach { store.keep(it) }
        assertEquals(0, store.evict(photos) { false })
        assertEquals(1_700L, store.files.bytesUsed)
    }

    /** A later process finds the copies by their names alone. */
    @Test fun theSameRevisionIsFoundAgainAfterARestart() {
        val bytes = ByteArray(300) { it.toByte() }
        val key = sharpThumbnailDiskKey(photo(1))!!
        assertTrue(store(10_000).write(key, bytes, 0L))
        val later = store(10_000)
        assertArrayEquals(bytes, later.files.read(sharpThumbnailDiskKey(photo(1))!!))
        assertEquals(300L, later.files.bytesUsed)
    }

    @Test fun aNameStandsForOneRevisionAndNeverForAProcess() {
        fun key(change: (Map<String, Any?>) -> Map<String, Any?> = { it }): String? {
            val of = change(mapOf("uri" to "content://atlas.sharp/1", "volume" to "external", "version" to "v1",
                "generation" to 7L, "size" to 10L, "modified" to 20L, "width" to 4000, "height" to 3000, "turn" to 0,
                "video" to false))
            return sharpThumbnailDiskKey(MediaRecord(id = 1L, uri = of["uri"] as String, name = "a", relativePath = "b",
                sizeBytes = of["size"] as Long, takenAtMillis = 1L, isVideo = of["video"] as Boolean,
                modifiedAtSeconds = of["modified"] as Long, volumeName = of["volume"] as String,
                providerVersion = of["version"] as String?, generationModified = of["generation"] as Long,
                widthPixels = of["width"] as Int, heightPixels = of["height"] as Int, orientationDegrees = of["turn"] as Int))
        }
        val plain = key()!!
        assertEquals(plain, key())
        val changed = listOf("uri" to "content://atlas.sharp/2", "volume" to "sd", "version" to "v2", "generation" to 8L,
            "size" to 11L, "modified" to 21L, "width" to 4001, "height" to 3001, "turn" to 90, "video" to true)
        for ((part, value) in changed) assertNotEquals(part, plain, key { it + (part to value) })
        assertNull("no provider version", key { it + ("version" to null) })
        assertNull("no generation", key { it + ("generation" to 0L) })
        assertTrue(plain.startsWith("atlas-sharp-v1|544|"))
    }

    @Test fun nothingIsReadOrAddedFromTheMomentAccessNarrows() {
        val store = store(10_000)
        val key = sharpThumbnailDiskKey(photo(1))!!
        val before = store.files.epoch
        assertTrue(store.write(key, ByteArray(100), before))
        store.files.bar()
        // Access can be back before the folder is empty: nothing of it may show, nothing may be added.
        assertNull(store.files.read(key))
        assertFalse(store.files.contains(key))
        assertFalse(store.write(key, ByteArray(100), store.files.epoch))

        store.files.clear()
        assertFalse("read before access narrowed", store.write(key, ByteArray(100), before))
        assertNull(store.files.read(key))
        assertEquals(0L, store.files.bytesUsed)
        assertTrue(store.write(key, ByteArray(100), store.files.epoch))
        assertEquals(listOf("sharp"), tmp.root.list()!!.toList())
    }

    @Test fun twoLossesInARowNeedOneEmptying() {
        val store = store(10_000)
        store.files.bar()
        store.files.bar()
        store.files.clear()
        assertFalse(store.files.barred)
        store.files.clear()
        assertFalse(store.files.barred)
    }

    @Test fun whatAnInterruptedEmptyingLeftIsDeletedAtTheNextStart() {
        val left = File(tmp.root, "sharp.gone-12/ab").apply { mkdirs() }
        File(left, "copy.jpg").writeBytes(ByteArray(10))
        val store = store(10_000).also { it.keep(photo(1)) }
        store.files.deleteLeftovers()
        assertFalse(left.parentFile!!.exists())
        assertTrue(store.has(photo(1)))
    }

    /** Copies written while the store is emptied again and again: none made before an emptying survives it. */
    @Test fun aCopyBeingWrittenWhenAccessNarrowsIsNeverFoundAfterwards() {
        val store = store(Long.MAX_VALUE / 2)
        val stop = AtomicBoolean()
        val round = AtomicInteger()
        val wrong = AtomicInteger()
        val started = CountDownLatch(4)
        val writers = List(4) { lane ->
            thread {
                started.countDown()
                var i = 0
                while (!stop.get()) {
                    val since = store.files.epoch
                    val madeIn = round.get()
                    // The content says in which round the photo was read.
                    store.write(sharpThumbnailDiskKey(photo((lane * 1_000 + i++ % 50).toLong()))!!,
                        ByteArray(4) { (madeIn shr (8 * it)).toByte() }, since)
                }
            }
        }
        started.await()
        repeat(200) {
            store.files.bar()
            val now = round.incrementAndGet()
            store.files.clear()
            for (lane in 0 until 4) for (i in 0 until 50 step 7) {
                val bytes = store.files.read(sharpThumbnailDiskKey(photo((lane * 1_000 + i).toLong()))!!) ?: continue
                val madeIn = (0 until 4).sumOf { (bytes[it].toInt() and 0xFF) shl (8 * it) }
                if (madeIn < now) wrong.incrementAndGet()
            }
        }
        stop.set(true)
        writers.forEach { it.join() }
        assertEquals("copies of an earlier access", 0, wrong.get())
    }

    @Test fun theBudgetIsFourGigabytesAndLessOnASmallPhone() {
        val gb = 1024L * 1024L * 1024L
        assertEquals(4 * gb, sharpThumbnailDiskBudgetBytes(512 * gb))
        assertEquals(4 * gb, sharpThumbnailDiskBudgetBytes(128 * gb))
        assertEquals(2 * gb, sharpThumbnailDiskBudgetBytes(64 * gb))
        assertEquals("unknown", 256L * 1024L * 1024L, sharpThumbnailDiskBudgetBytes(0L))
    }

    // ---- under which access the copies were made ----

    private val both = KeptCopiesAccess.PHOTOS or KeptCopiesAccess.VIDEOS
    private fun access(folder: File = tmp.root) = KeptCopiesAccess(folder, listOf(File(folder, "micro"), File(folder, "sharp")))

    @Test fun narrowerAccessEmptiesTheCopiesOncePerChange() {
        val access = access()
        assertEquals("a first start", 0, access.observe(both))
        assertEquals(0, access.observe(both))
        for (narrower in listOf(KeptCopiesAccess.PHOTOS, KeptCopiesAccess.VIDEOS, 0)) {
            val ticket = access.observe(narrower)
            assertNotEquals("from both to $narrower", 0, ticket)
            assertEquals("asked once", 0, access.observe(narrower))
            access.emptied(ticket)
            assertEquals(0, access.observe(narrower))
            assertEquals("more access loses nothing", 0, access.observe(both))
        }
        // From one kind to the other: what was made under the first is out of reach.
        access.emptied(access.observe(KeptCopiesAccess.PHOTOS))
        assertNotEquals(0, access.observe(KeptCopiesAccess.VIDEOS))
    }

    @Test fun accessThatNarrowedWhileAtlasWasNotRunningCountsAtTheNextStart() {
        access().observe(both)
        val next = access()
        val ticket = next.observe(KeptCopiesAccess.PHOTOS)
        assertNotEquals(0, ticket)
        next.emptied(ticket)
        assertEquals("noted", 0, access().observe(KeptCopiesAccess.PHOTOS))
        assertNotEquals(0, access().observe(0))
    }

    /** Lost, and back before the folders were empty, in this process or by the next one. */
    @Test fun anEmptyingThatDidNotEndIsDoneAgain() {
        val access = access().apply { observe(both) }
        val first = access.observe(0)
        assertEquals("back at once", 0, access.observe(both))
        // The process ends here. The next one has full access and would see nothing wrong.
        val next = access()
        val again = next.observe(both)
        assertNotEquals(0, again)
        next.emptied(again)
        assertEquals(0, access().observe(both))

        // In the same process the one that was asked for first does not stand for the second.
        access.emptied(first)
        val one = access.observe(0)
        access.observe(both)
        val two = access.observe(KeptCopiesAccess.VIDEOS)
        access.emptied(one)
        assertNotEquals("still to be emptied", 0, access().observe(both))
        access.emptied(two)
        assertEquals(0, access().observe(KeptCopiesAccess.VIDEOS))
    }

    /** Versions before this one kept small copies and no note of the access they were made under. */
    @Test fun copiesWithoutANoteMayBeOfBothKinds() {
        File(tmp.root, "micro").mkdirs()
        assertNotEquals(0, access().observe(KeptCopiesAccess.PHOTOS))
        val other = tmp.newFolder("other")
        assertEquals("nothing was kept", 0, access(other).observe(KeptCopiesAccess.PHOTOS))
        val third = tmp.newFolder("third").also { File(it, "micro").mkdirs() }
        assertEquals("nothing is out of reach", 0, access(third).observe(both))
    }

    // ---- what is gone between two catalogues ----

    @Test fun onlyPhotosAndRevisionsThatAreGoneAreNamed() {
        val photos = List(1_000) { photo(it.toLong()) }
        assertEquals(emptyList<MediaRecord>(), goneSince(photos, photos.toList()))
        assertEquals(listOf(photos[500]), goneSince(photos, photos - photos[500]))
        assertEquals(listOf(photos[0], photos[999]), goneSince(photos, photos.subList(1, 999)))
        val added = listOf(photo(5_000)) + photos
        assertEquals(emptyList<MediaRecord>(), goneSince(photos, added))
        // Edited: the same photo in another revision, at the front of the list.
        val edited = listOf(photo(300, generation = 9L)) + (photos - photos[300])
        assertEquals(listOf(photos[300]), goneSince(photos, edited))
        // A whole new read shares no record with the last one.
        assertEquals(listOf(photos[7]), goneSince(photos, List(1_000) { photo(it.toLong()) }.filter { it.id != 7L }))
        assertEquals(photos, goneSince(photos, emptyList()))
    }

    // ---- what waits to be copied ----

    private fun wish(id: Long) = SharpCopy(photo(id), keeps = true)

    @Test fun theNewestWishComesFirstAndOldOnesMakeRoom() {
        val queue = SharpCopyQueue(limit = 3)
        assertEquals(SharpCopyQueue.Added(start = true, dropped = 0), queue.add(wish(1)))
        assertEquals(SharpCopyQueue.Added(start = false, dropped = 0), queue.add(wish(2)))
        queue.add(wish(3))
        assertEquals(SharpCopyQueue.Added(start = false, dropped = 1), queue.add(wish(4)))
        assertEquals(listOf(4L, 3L), List(2) { queue.next()!!.media.id })
        queue.add(wish(5))
        assertEquals(2, queue.clear())
        assertNull(queue.next())
        assertTrue("whoever worked on it has stopped", queue.add(wish(6)).start)
    }

    @Test fun aPictureThatBreaksOffIsNotWhole() {
        val jpeg = ByteArray(200).apply { this[0] = -1; this[1] = 0xD8.toByte(); this[198] = -1; this[199] = 0xD9.toByte() }
        assertTrue(isWholePicture(jpeg))
        assertFalse(isWholePicture(jpeg.copyOf(150)))
        assertFalse("zeros after a power cut", isWholePicture(jpeg.copyOf(4_096)))
        assertFalse(isWholePicture(ByteArray(0)))
        val webp = "RIFF".toByteArray() + byteArrayOf(192.toByte(), 0, 0, 0) + "WEBP".toByteArray() + ByteArray(188)
        assertTrue(isWholePicture(webp))
        assertFalse(isWholePicture(webp.copyOf(100)))
        assertFalse(isWholePicture(ByteArray(200)))
    }

    @Test fun copiesAreMadeOfWhatIsWorthIt() {
        assertEquals(725 to 544, sharpCopySize(4000, 3000))
        assertEquals(544 to 967, sharpCopySize(2160, 3840))
        assertNull("hardly larger than its copy", sharpCopySize(900, 680))
        assertNull("a long panorama", sharpCopySize(12_000, 2_000))
        assertNull(sharpCopySize(0, 0))
        assertTrue("a size the provider does not know is looked at later", worthACopy(0, 0))
    }
}
