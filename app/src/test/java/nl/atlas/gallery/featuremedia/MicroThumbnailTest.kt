package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.async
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

/** #555: micro-thumbnail store, keys, sizes and the access rule (pure JVM). */
class MicroThumbnailTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun photo(
        generation: Long = 7L, width: Int = 4000, height: Int = 3000, orientation: Int = 0,
        version: String? = "v1"
    ) = MediaRecord(
        id = 42L, uri = "content://media/external/images/media/42", name = "IMG_42.jpg",
        relativePath = "DCIM/Camera/", sizeBytes = 3_000_000L, takenAtMillis = 1_700_000_000_000L,
        isVideo = false, modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
        providerVersion = version, generationModified = generation,
        widthPixels = width, heightPixels = height, orientationDegrees = orientation
    )

    @Test fun storeWritesReadsAndRemovesAtomically() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 1_000)
        assertNull(store.read("k1"))
        assertFalse(store.contains("k1"))
        assertTrue(store.write("k1", byteArrayOf(1, 2, 3)))
        assertTrue(store.contains("k1"))
        assertArrayEquals(byteArrayOf(1, 2, 3), store.read("k1"))
        // No temp files left behind; one file in a two-hex-digit subfolder.
        val files = store.root.walkTopDown().filter { it.isFile }.toList()
        assertEquals(1, files.size)
        assertTrue(files[0].name.endsWith(".jpg"))
        assertEquals(2, files[0].parentFile!!.name.length)
        assertFalse(store.write("k2", ByteArray(0)))
        store.remove("k1")
        assertFalse(store.contains("k1"))
    }

    @Test fun sizeIsTrackedAfterScanAndBudgetMarksFull() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        store.write("a", ByteArray(40))
        assertEquals(-1L, store.bytesUsed) // unknown until scanned
        assertFalse(store.full())
        assertEquals(40L, store.scan())
        store.write("b", ByteArray(40))
        assertEquals(80L, store.bytesUsed)
        store.write("b", ByteArray(30)) // replacing counts the difference
        assertEquals(70L, store.bytesUsed)
        store.write("c", ByteArray(40))
        assertTrue(store.full())
        store.clear()
        assertEquals(0L, store.bytesUsed)
        assertFalse(store.contains("a"))
    }

    @Test fun provisionalBudgetNeverEvictsExistingCopiesBeforeRefinement() = kotlinx.coroutines.runBlocking {
        val root = tmp.newFolder("pending")
        val items = library(3)
        val existing = MicroThumbnailStore(root, budgetBytes = 100)
        items.take(2).forEach { existing.write(microThumbnailDiskKey(it)!!, ByteArray(10)) }
        val store = MicroThumbnailStore(root, budgetBytes = 10, budgetPending = true)
        assertFalse(store.budgetReady)
        assertTrue(store.contains(microThumbnailDiskKey(items[0])!!))
        val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            fillMicroStore(store, items, active = { true }, yieldWhile = { false }) { _, key ->
                store.write(key, ByteArray(10))
            }
        }
        assertFalse(pending.isCompleted)
        items.take(2).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        store.updateBudget(100)
        assertEquals(1, pending.await().generated)
        assertTrue(store.budgetReady)
        items.forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        assertEquals(30L, store.bytesUsed)
    }

    @Test fun retainOnlyDeletesCopiesOfPhotosThatAreGone() = kotlinx.coroutines.runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        for (i in 0 until 4) store.write("k$i", ByteArray(20))
        assertEquals(2, store.retainOnly(listOf("k1", "k3", "missing")))
        assertFalse(store.contains("k0"))
        assertTrue(store.contains("k1"))
        assertFalse(store.contains("k2"))
        assertTrue(store.contains("k3"))
        assertEquals(40L, store.bytesUsed)
        // A thumbnail that is being written right now is no stale file; one left behind long ago is.
        val folder = store.fileFor("k1").parentFile!!
        val writing = java.io.File(folder, "a.jpg.7.tmp").apply { writeBytes(ByteArray(5)) }
        val left = java.io.File(folder, "b.jpg.7.tmp").apply { writeBytes(ByteArray(5)) }
        assertTrue(left.setLastModified(System.currentTimeMillis() - 7_200_000L))
        assertEquals(0, store.retainOnly(listOf("k1", "k3")))
        assertTrue(writing.exists())
        assertFalse(left.exists())
        assertEquals(40L, store.bytesUsed)
    }

    /** It takes seconds in a full folder, so it waits for a scroll and ends when access does. */
    @Test fun theSweepAsksAllAlongAndStopsWhenTold() = kotlinx.coroutines.runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100_000)
        store.scan()
        repeat(300) { store.write("k$it", ByteArray(20)) }
        var asked = 0
        val deleted = store.retainOnly(emptyList()) { ++asked < 40 }
        assertEquals("nothing is asked again after the no", 40, asked)
        assertTrue("some folders only: $deleted", deleted in 1..299)
        assertEquals("what went is accounted for", (300L - deleted) * 20, store.bytesUsed)
        assertEquals(store.bytesUsed, store.scan())
    }

    /** Photos taken one minute apart, newest last in the list (the warmer sorts). */
    private fun library(count: Int) = (0 until count).map { i ->
        photo().copy(id = 1_000L + i, uri = "content://media/external/images/media/${1_000 + i}",
            takenAtMillis = 1_700_000_000_000L + i * 60_000L, generationModified = 100L + i)
    }

    private fun fill(store: MicroThumbnailStore, items: List<MediaRecord>, made: MutableList<Long>) =
        kotlinx.coroutines.runBlocking {
            fillMicroStore(store, items, active = { true }, yieldWhile = { false }) { media, key ->
                made += media.id
                store.write(key, ByteArray(10))
            }
        }

    @Test fun fillStopsAtBudgetKeepingTheNewest() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(15)
        val made = ArrayList<Long>()
        val report = fill(store, items, made)
        assertEquals(10, report.generated)
        assertEquals((1_014L downTo 1_005L).toList(), made) // newest first
        assertTrue(store.full())
        // Full and nothing new: no writes and no deletes.
        made.clear()
        assertEquals(0, fill(store, items, made).generated)
        assertTrue(made.isEmpty())
        items.takeLast(10).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
    }

    @Test fun aNewPhotoInAFullStoreEvictsOnlyTheOldestTaken() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(15)
        fill(store, items, ArrayList())
        val newest = library(16).last()
        val made = ArrayList<Long>()
        val report = fill(store, items + newest, made)
        assertEquals(listOf(newest.id), made)
        assertEquals(1, report.generated)
        assertTrue(store.contains(microThumbnailDiskKey(newest)!!))
        // Exactly one copy went: the oldest stored one (1005); every newer one stays.
        assertFalse(store.contains(microThumbnailDiskKey(items[5])!!))
        items.subList(6, 15).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        assertEquals(100L, store.bytesUsed)
    }

    @Test fun aFullStoreOfDeletedPhotosIsSweptOnce() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        fill(store, library(10), ArrayList()) // these photos are later deleted
        assertTrue(store.full())
        val others = library(20).drop(10).map { it.copy(generationModified = it.generationModified + 1_000) }
        val made = ArrayList<Long>()
        assertEquals(10, fill(store, others, made).generated)
        others.forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
    }

    /** #2323: good copies used to go first, so stale files stayed while flings made thumbnails again. */
    @Test fun staleFilesLeaveAFullStoreBeforeAnyGoodCopy() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(9)
        repeat(4) { store.write("stale-$it", ByteArray(10)) }
        fill(store, items.take(6), ArrayList())
        assertTrue(store.full())
        val made = ArrayList<Long>()
        fill(store, items, made)
        assertEquals((1_008L downTo 1_006L).toList(), made)
        repeat(4) { assertFalse(store.contains("stale-$it")) }
        items.forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        // Not again the same day: the next new photo takes the place of the oldest.
        store.write("stale-later", ByteArray(10))
        fill(store, library(10), made)
        assertTrue(store.contains("stale-later"))
        assertFalse(store.contains(microThumbnailDiskKey(items.first())!!))
    }

    private fun fillPhotosOnly(store: MicroThumbnailStore, items: List<MediaRecord>) = kotlinx.coroutines.runBlocking {
        fillMicroStore(store, items, active = { true }, yieldWhile = { false }, complete = false) { _, key ->
            store.write(key, ByteArray(10))
        }.generated
    }

    /** Copies of videos are not stale while Atlas may see only photos: they go last. */
    @Test fun filesOfTheOtherKindGoLastWhileAtlasMaySeeOnlyPhotos() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(12)
        fill(store, items.take(5), ArrayList())
        repeat(5) { store.write("video-$it", ByteArray(10)) }
        // Older photos give room, one for each new one.
        assertEquals(4, fillPhotosOnly(store, items.take(9)))
        repeat(5) { assertTrue(store.contains("video-$it")) }
        assertEquals(100L, store.bytesUsed)
        items.take(4).forEach { assertFalse(store.contains(microThumbnailDiskKey(it)!!)) }
        // Nothing older is left: the store must not stay full of files no photo asks for.
        val others = items.map { it.copy(generationModified = it.generationModified + 1_000) }
        assertEquals(10, fillPhotosOnly(store, others))
        repeat(5) { assertFalse(store.contains("video-$it")) }
        others.takeLast(10).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
    }

    /** Photos hidden in Atlas are in no fill, but their copies are not stale either. */
    @Test fun copiesOfHiddenPhotosAreNotStale() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val all = library(9)
        val hidden = all.take(2)
        repeat(2) { store.write("stale-$it", ByteArray(10)) }
        fill(store, all.take(8), ArrayList())
        assertTrue(store.full())
        kotlinx.coroutines.runBlocking {
            fillMicroStore(store, all - hidden.toSet(), active = { true }, yieldWhile = { false },
                library = all) { _, key -> store.write(key, ByteArray(10)) }
        }
        all.forEach { assertTrue("${it.id}", store.contains(microThumbnailDiskKey(it)!!)) }
        repeat(2) { assertFalse(store.contains("stale-$it")) }
    }

    /** #2323: one new photo used to bring the folder back to the budget, so all that browsing kept went. */
    @Test fun aNewPhotoTakesOneCopyAndLeavesTheRestOfWhatBrowsingKept() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 1_600)
        val items = library(200)
        fill(store, items, ArrayList())
        val browsed = items.take(6)
        browsed.forEach { store.write(microThumbnailDiskKey(it)!!, ByteArray(10)) }
        assertEquals(1_660L, store.bytesUsed)
        val made = ArrayList<Long>()
        fill(store, library(201), made)
        assertEquals(listOf(1_200L), made)
        assertEquals(1_660L, store.bytesUsed)
        assertFalse(store.contains(microThumbnailDiskKey(browsed.first())!!))
        browsed.drop(1).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        // Nothing new: nothing is made in place of what browsing kept.
        made.clear()
        fill(store, library(201), made)
        assertTrue(made.isEmpty())
        browsed.drop(1).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
    }

    @Test fun aPhotoThatCannotBeReadCostsNoCopyAndIsNotTriedAgain() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(12)
        val unreadable = HashSet<String>()
        val tried = ArrayList<Long>()
        fun fillAround(broken: Set<Long>, list: List<MediaRecord>) = kotlinx.coroutines.runBlocking {
            fillMicroStore(store, list, active = { true }, yieldWhile = { false }, makeLimit = 2,
                unreadable = unreadable) { media, key ->
                tried += media.id
                media.id !in broken && store.write(key, ByteArray(10))
            }
        }
        fill(store, items.take(10), ArrayList())
        val broken = setOf(1_011L, 1_010L)
        assertEquals(2, fillAround(broken, items).failed)
        items.take(10).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        // Two that fail used up the pass; the next one looks past them.
        val more = items + library(13).last().copy(takenAtMillis = items.first().takenAtMillis + 30_000L)
        tried.clear()
        fillAround(broken, more)
        assertEquals(listOf(1_012L), tried)
    }

    @Test fun aFullStoreIsNotSweptWhileAGridScrolls() = kotlinx.coroutines.runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 100)
        val items = library(9)
        repeat(4) { store.write("stale-$it", ByteArray(10)) }
        fill(store, items.take(6), ArrayList())
        val scrolling = java.util.concurrent.atomic.AtomicBoolean(true)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val pass = async(kotlinx.coroutines.Dispatchers.Default) {
            fillMicroStore(store, items, active = { true },
                yieldWhile = { asked.incrementAndGet() > 1 && scrolling.get() }) { _, key ->
                store.write(key, ByteArray(10))
            }
        }
        // The first look finds a photo missing; from then on the user scrolls.
        while (asked.get() < 3) kotlinx.coroutines.delay(5)
        repeat(4) { assertTrue(store.contains("stale-$it")) }
        assertEquals(100L, store.bytesUsed)
        scrolling.set(false)
        assertEquals(3, pass.await().generated)
        repeat(4) { assertFalse(store.contains("stale-$it")) }
    }

    /** #2323: a full store dropped what a fling had just made, so the next fling made it again. */
    @Test fun whatAScrollMakesIsKeptPastTheBudgetUntilTheNextFill() {
        val store = MicroThumbnailStore(tmp.newFolder("micro"), budgetBytes = 1_600)
        val items = library(200)
        fill(store, items, ArrayList())
        assertTrue(store.full())
        var kept = 0
        while (store.keepsBrowsed()) store.write(microThumbnailDiskKey(items[kept++])!!, ByteArray(10))
        assertEquals("a sixteenth of the budget", 10, kept)
        // The next fill has nothing to make, and brings the folder back to the budget by age.
        val made = ArrayList<Long>()
        fill(store, items, made)
        assertTrue(made.isEmpty())
        assertTrue(store.bytesUsed < 1_600L)
        assertTrue(store.keepsBrowsed())
        items.takeLast(159).forEach { assertTrue(store.contains(microThumbnailDiskKey(it)!!)) }
        items.take(41).forEach { assertFalse(store.contains(microThumbnailDiskKey(it)!!)) }
    }

    @Test fun twoRequestsForOnePhotoMakeItOnce() = kotlinx.coroutines.runBlocking {
        val turns = OneAtATime()
        val memory = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val made = java.util.concurrent.atomic.AtomicInteger()
        suspend fun load(key: String) = turns.run(key) {
            memory[key] ?: run { kotlinx.coroutines.delay(20); memory.getOrPut(key) { made.incrementAndGet() } }
        }
        val results = (1..8).map { async(kotlinx.coroutines.Dispatchers.Default) { load("a") } }.map { it.await() }
        assertEquals(List(8) { 1 }, results)
        assertEquals(1, made.get())
        assertEquals(2, load("b"))
        assertEquals("no key stays behind", 0, turns.waitingFor)
    }

    /**
     * #2323: a row goes from "ahead" to "on screen" while its thumbnails are made. The load ahead is
     * then cancelled, but a decode cannot be interrupted: the tile that waits gets its result.
     */
    @Test fun theTileGetsWhatACancelledLoadAheadWasMaking() = kotlinx.coroutines.runBlocking {
        val turns = OneAtATime()
        val memory = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val made = java.util.concurrent.atomic.AtomicInteger()
        val decoding = java.util.concurrent.CountDownLatch(1)
        val decoded = java.util.concurrent.CountDownLatch(1)
        suspend fun load() = turns.run("a") {
            memory["a"] ?: run {
                decoding.countDown()
                check(decoded.await(20, java.util.concurrent.TimeUnit.SECONDS))
                made.incrementAndGet().also { memory["a"] = it }
            }
        }
        val ahead = async(kotlinx.coroutines.Dispatchers.IO) { load() }
        check(decoding.await(20, java.util.concurrent.TimeUnit.SECONDS))
        val tile = async(kotlinx.coroutines.Dispatchers.IO) { load() }
        ahead.cancel()
        kotlinx.coroutines.delay(50)
        assertFalse("the tile waits for the running decode", tile.isCompleted)
        decoded.countDown()
        assertEquals(1, tile.await())
        assertEquals(1, made.get())
    }

    @Test fun diskKeySurvivesRestartsButNotEditsMemoryKeyIsPerPublication() {
        val p = photo()
        val disk = microThumbnailDiskKey(p)!!
        assertEquals(disk, microThumbnailDiskKey(p.copy()))
        // Epoch changes on every catalogue re-read: memory key changes, disk key does not.
        assertNotEquals(microThumbnailMemoryKey(p, 1L), microThumbnailMemoryKey(p, 2L))
        assertTrue(microThumbnailMemoryKey(p, 1L)!!.startsWith("atlas-micro|"))
        assertTrue(disk.startsWith("atlas-micro-v1|"))
        // An edit (new generation), rotation or resize is a new file.
        assertNotEquals(disk, microThumbnailDiskKey(photo(generation = 8L)))
        assertNotEquals(disk, microThumbnailDiskKey(photo(orientation = 90)))
        assertNotEquals(disk, microThumbnailDiskKey(photo(width = 3000)))
        // Unknown provider revision: no durable copy at all (fail closed).
        assertNull(microThumbnailDiskKey(photo(version = null)))
        assertNull(microThumbnailDiskKey(photo(generation = 0L)))
    }

    @Test fun onlyFullAccessKeepsCopies() {
        assertTrue(microThumbnailsAllowed(images = true, videos = true, selected = false))
        assertTrue(microThumbnailsAllowed(images = true, videos = false, selected = false))
        assertTrue(microThumbnailsAllowed(images = true, videos = true, selected = true))
        assertFalse(microThumbnailsAllowed(images = false, videos = false, selected = true))
        assertFalse(microThumbnailsAllowed(images = true, videos = false, selected = true))
        assertFalse(microThumbnailsAllowed(images = false, videos = false, selected = false))
    }

    @Test fun subsampleKeepsShortestSideAtLeastMicro() {
        assertEquals(16, microSampleSize(4000, 3000, 128)) // 3000/16 = 187
        assertEquals(4, microSampleSize(1280, 960, 128)) // 960/4 = 240, /8 = 120 < 128
        assertEquals(1, microSampleSize(200, 150, 128))
        assertEquals(1, microSampleSize(0, 0, 128))
        assertEquals(64, microSampleSize(100_000, 100_000, 128))
    }

    @Test fun targetSizeKeepsAspectAndSkipsSmallImages() {
        assertEquals(171 to 128, microTargetSize(320, 240, 128))
        assertEquals(128 to 228, microTargetSize(540, 960, 128))
        assertNull(microTargetSize(160, 120, 128)) // already micro-sized
        assertNull(microTargetSize(0, 100, 128))
    }

    @Test fun embeddedPreviewOnlyAtTheRightShape() {
        val landscape = expectedOrientedAspect(photo())!!
        assertEquals(4.0 / 3.0, landscape, 1e-9)
        assertEquals(3.0 / 4.0, expectedOrientedAspect(photo(orientation = 90))!!, 1e-9)
        assertNull(expectedOrientedAspect(photo(width = 0)))
        assertNull(expectedOrientedAspect(photo(orientation = 45)))
        assertTrue(exifPreviewUsable(512, 384, landscape, 128))
        assertTrue(exifPreviewUsable(160, 120, landscape, 128)) // 120 >= 96
        assertFalse(exifPreviewUsable(384, 512, landscape, 128)) // wrong orientation
        assertFalse(exifPreviewUsable(512, 288, landscape, 128)) // 16:9 crop of a 4:3 photo
        assertFalse(exifPreviewUsable(80, 60, landscape, 128)) // too small
    }

    @Test fun diskBudgetScalesWithStorage() {
        val mb = 1024L * 1024L
        assertEquals(64 * mb, microThumbnailDiskBudgetBytes(0L))
        assertEquals(64 * mb, microThumbnailDiskBudgetBytes(1024L * mb))
        assertEquals("1 TB", 3_072 * mb, microThumbnailDiskBudgetBytes(1024L * 1024 * mb))
        // #2649: every photo of a library of 500,000, at 5.4 KB each, on a phone of 256 GB.
        assertTrue(microThumbnailDiskBudgetBytes(256L * 1024 * mb) > 500_000L * 5_400L)
        assertEquals(16L * 1024 * mb / 33, microThumbnailDiskBudgetBytes(16L * 1024 * mb))
    }

    @Test fun fastScrollHasHysteresis() {
        val fast = ThumbnailPipeline.FAST_ROWS_PER_SECOND
        assertFalse(nextFastScroll(false, fast, scrolling = true)) // must exceed
        assertTrue(nextFastScroll(false, fast + 1f, scrolling = true))
        assertTrue(nextFastScroll(false, -(fast + 1f), scrolling = true)) // either direction
        assertTrue(nextFastScroll(true, fast / 2, scrolling = true)) // stays fast down to half
        assertFalse(nextFastScroll(true, fast / 2 - 0.1f, scrolling = true))
        assertFalse(nextFastScroll(true, fast * 3, scrolling = false)) // stopped = slow
        assertFalse(nextFastScroll(true, Float.NaN, scrolling = true))
    }
}
