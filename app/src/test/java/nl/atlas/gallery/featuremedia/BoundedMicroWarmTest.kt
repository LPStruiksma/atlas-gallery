package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.refreshRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Synthetic data only: a full second catalogue is never allocated by these tests. */
class BoundedMicroWarmTest {
    @get:Rule val temp = TemporaryFolder()

    private fun photo(id: Long) = MediaRecord(
        id = id, uri = "content://media/external_primary/images/media/" + id,
        name = "invented-" + id + ".jpg", relativePath = "DCIM/Test/",
        sizeBytes = 1234L, takenAtMillis = id * 1_000L, isVideo = false,
        modifiedAtSeconds = 1_700_000_000L, volumeName = "external_primary",
        providerVersion = "synthetic-v1", generationModified = 2L,
        widthPixels = 1000, heightPixels = 800, orientationDegrees = 0
    )

    private class SyntheticPages(
        private val count: Int, private val pageSize: Int,
        private val row: (Int) -> MediaRecord
    ) : MicroWarmPageReader {
        var next = 0
        var maxPage = 0
        override fun nextPage(): List<MediaRecord> {
            if (next >= count) return emptyList()
            val end = (next + pageSize).coerceAtMost(count)
            val page = (next until end).map(row)
            next = end
            maxPage = maxOf(maxPage, page.size)
            return page
        }
        override fun close() {}
    }

    @Test fun streams250kRowsNewestFirstWithAtMost128RecordsInMemory() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("large"), Long.MAX_VALUE)
        val newest = SyntheticPages(250_000, 128) { i -> photo((250_000 - i).toLong()) }
        var oldestOpened = false
        val first = ArrayList<Long>()
        val report = newest.use {
            fillMicroStorePaged(store, it, totalItems = 250_000,
                oldest = {
                    oldestOpened = true
                    SyntheticPages(250_000, 128) { i -> photo((i + 1).toLong()) }
                }, active = { true }, yieldWhile = { false },
                make = { media, _ ->
                    if (first.size < 5) first += media.id
                    true
                })
        }
        assertEquals(250_000, report.checked)
        assertEquals(250_000, report.generated)
        assertEquals(listOf(250_000L, 249_999L, 249_998L, 249_997L, 249_996L), first)
        assertTrue(newest.maxPage <= 128)
        assertFalse(oldestOpened) // no eviction work when no budget pressure
    }

    @Test fun smallLibraryMatchesOldestFirstEvictionAndDoesNotRewarmCachedItems() = runBlocking {
        val items = (1L..15L).map(::photo)
        val baseline = MicroThumbnailStore(temp.newFolder("baseline"), 100)
        val paged = MicroThumbnailStore(temp.newFolder("paged"), 100)
        val oldMade = mutableListOf<Long>()
        val newMade = mutableListOf<Long>()
        fun write(store: MicroThumbnailStore, item: MediaRecord, key: String, made: MutableList<Long>): Boolean {
            made += item.id
            return store.write(key, ByteArray(10))
        }
        fillMicroStore(baseline, items, { true }, { false }) { item, key ->
            write(baseline, item, key, oldMade)
        }
        suspend fun runPaged() {
            val desc = items.sortedByDescending { it.takenAtMillis }
            val newest = SyntheticPages(desc.size, 4) { i -> desc[i] }
            newest.use { reader ->
                fillMicroStorePaged(paged, reader, desc.size,
                    oldest = { SyntheticPages(desc.size, 4) { i -> desc[desc.size - 1 - i] } },
                    active = { true }, yieldWhile = { false },
                    make = { item, key -> write(paged, item, key, newMade) })
            }
        }
        runPaged()
        assertEquals(oldMade, newMade)
        oldMade.clear()
        newMade.clear()
        fillMicroStore(baseline, items, { true }, { false }) { item, key ->
            write(baseline, item, key, oldMade)
        }
        runPaged()
        assertTrue(oldMade.isEmpty())
        assertTrue(newMade.isEmpty())
        val newer = photo(16)
        val desc = (items + newer).sortedByDescending { it.takenAtMillis }
        fillMicroStore(baseline, items + newer, { true }, { false }) { item, key ->
            write(baseline, item, key, oldMade)
        }
        SyntheticPages(desc.size, 4) { desc[it] }.use { reader ->
            fillMicroStorePaged(paged, reader, desc.size,
                oldest = { SyntheticPages(desc.size, 4) { i -> desc[desc.size - 1 - i] } },
                active = { true }, yieldWhile = { false },
                make = { item, key -> write(paged, item, key, newMade) })
        }
        assertEquals(oldMade, newMade)
        assertEquals(listOf(16L), newMade)
        items.forEach {
            assertEquals(baseline.contains(microThumbnailDiskKey(it)!!),
                paged.contains(microThumbnailDiskKey(it)!!))
        }
    }

    /** #2323: as in the list version, what browsing kept past the budget is not swept away by one new photo. */
    @Test fun aNewPhotoTakesOneCopyAndLeavesTheRestOfWhatBrowsingKept() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("browsed"), 1_600).apply { scan() }
        val items = (1L..201L).map(::photo)
        fun keep(id: Int) = store.write(microThumbnailDiskKey(items[id - 1])!!, ByteArray(10))
        for (id in 41..200) keep(id) // the newest 160 fill the budget
        for (id in 1..6) keep(id) // six old ones were browsed
        assertEquals(1_660L, store.bytesUsed)
        val made = mutableListOf<Long>()
        suspend fun fill() = SyntheticPages(201, 16) { items[200 - it] }.use { reader ->
            fillMicroStorePaged(store, reader, 201, oldest = { SyntheticPages(201, 16) { items[it] } },
                active = { true }, yieldWhile = { false }, sweepOrphans = { true }) { media, key ->
                made += media.id
                store.write(key, ByteArray(10))
            }
        }
        repeat(2) { fill() } // the second has nothing to make
        assertEquals(listOf(201L), made)
        assertEquals(1_660L, store.bytesUsed)
        assertFalse(store.contains(microThumbnailDiskKey(items[0])!!))
        for (id in 2..6) assertTrue(store.contains(microThumbnailDiskKey(items[id - 1])!!))
    }

    @Test fun onlyCompleteCatalogueMaySweepOrphansAndNoOtherPageIsDeleted() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("orphans"), 40)
        val live = (1L..4L).map(::photo)
        val valid = live.map { microThumbnailDiskKey(it)!! }
        val orphan = "synthetic-deleted-photo"
        valid.forEach { store.write(it, ByteArray(10)) }
        store.write(orphan, ByteArray(10))
        val desc = live.reversed()
        var sweeps = 0
        SyntheticPages(4, 2) { desc[it] }.use { reader ->
            fillMicroStorePaged(store, reader, 4,
                oldest = { SyntheticPages(4, 2) { i -> live[i] } },
                active = { true }, yieldWhile = { false },
                sweepOrphans = {
                    sweeps++
                    store.retainOnly(valid)
                    true
                },
                make = { _, _ -> true })
        }
        assertEquals(0, sweeps) // all current entries are hits: never purge
        assertTrue(store.contains(orphan))
        assertTrue(store.contains(valid.first()))
    }

    @Test fun completeCatalogueSweepReclaimsDeletedRevisionsBeforeNewWrite() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("sweep"), 30)
        val deletedKeys = listOf("removed-1", "removed-2", "removed-3")
        deletedKeys.forEach { store.write(it, ByteArray(10)) }
        val live = (1L..3L).map(::photo)
        val kept = live.map { microThumbnailDiskKey(it)!! }
        var sweeps = 0
        val made = mutableListOf<Long>()
        SyntheticPages(3, 1) { i -> live[2 - i] }.use { reader ->
            fillMicroStorePaged(store, reader, 3,
                oldest = { SyntheticPages(3, 1) { i -> live[i] } },
                active = { true }, yieldWhile = { false },
                sweepOrphans = {
                    sweeps++
                    store.retainOnly(kept)
                    true
                },
                make = { media, key ->
                    made += media.id
                    store.write(key, ByteArray(10))
                })
        }
        assertEquals(1, sweeps)
        assertEquals(listOf(3L, 2L, 1L), made)
        deletedKeys.forEach { assertFalse(store.contains(it)) }
        kept.forEach { assertTrue(store.contains(it)) }
    }

    @Test fun recountAfterDirectOrphanDeletionSavesTheOldestLiveCopy() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("recount"), 20)
        val live = microThumbnailDiskKey(photo(1))!!
        check(store.write(live, ByteArray(10)))
        check(store.write("orphan", ByteArray(10)))
        SyntheticPages(2, 2) { photo(2L - it) }.use { reader ->
            val report = fillMicroStorePaged(store, reader, 2,
                oldest = { error("space was reclaimed") },
                active = { true }, yieldWhile = { false },
                sweepOrphans = { store.fileFor("orphan").delete() },
                make = { _, key -> store.write(key, ByteArray(10)) })
            assertEquals(1, report.generated)
        }
        assertTrue(store.contains(live))
        assertEquals(20L, store.bytesUsed)
    }

    @Test fun grantLossStopsBeforeNextPageOrWrite() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("grant"), Long.MAX_VALUE)
        var grant = true
        var made = 0
        SyntheticPages(300, 16) { photo((300 - it).toLong()) }.use { reader ->
            fillMicroStorePaged(store, reader, 300,
                oldest = { error("no eviction expected") },
                active = { true }, yieldWhile = { false }, gate = { grant },
                make = { _, _ ->
                    made++
                    if (made == 19) grant = false
                    true
                })
        }
        assertEquals(19, made)
    }

    @Test fun cancellationSignalsInFlightProviderCallAndThumbnailDecode() = runBlocking {
        // No Android runtime or real media required: both operations emulate a
        // blocking provider call that returns only when its signal is cancelled.
        for (phase in listOf("provider-query", "thumbnail-decode")) {
            val entered = CountDownLatch(1)
            val signalCancelled = CountDownLatch(1)
            val releaseBlockingCall = CountDownLatch(1)
            val worker = launch(Dispatchers.IO) {
                val watcher = CoroutineScope(coroutineContext)
                    .watchMicroWarmCancellation {
                        signalCancelled.countDown()
                        releaseBlockingCall.countDown()
                    }
                try {
                    entered.countDown()
                    check(releaseBlockingCall.await(10, TimeUnit.SECONDS)) {
                        "$phase remained blocked after cancellation"
                    }
                    coroutineContext.ensureActive()
                } finally {
                    watcher.cancel()
                }
            }
            try {
                assertTrue("$phase did not start", entered.await(3, TimeUnit.SECONDS))
                worker.cancel()
                assertTrue("$phase was not signalled while blocked",
                    signalCancelled.await(3, TimeUnit.SECONDS))
            } finally {
                releaseBlockingCall.countDown()
                worker.cancelAndJoin()
            }
        }
    }

    @Test fun coroutineCancellationStopsMidStream() = runBlocking {
        val store = MicroThumbnailStore(temp.newFolder("cancel"), Long.MAX_VALUE)
        var made = 0
        lateinit var child: Job
        child = launch(start = CoroutineStart.LAZY) {
            SyntheticPages(1000, 16) { photo((1000 - it).toLong()) }.use { reader ->
                fillMicroStorePaged(store, reader, 1000,
                    oldest = { error("no eviction expected") },
                    active = { true }, yieldWhile = { false },
                    make = { _, _ ->
                        made++
                        if (made == 23) child.cancel()
                        true
                    })
            }
        }
        child.start()
        child.join()
        assertTrue(child.isCancelled)
        assertEquals(23, made)
    }

    // ---- #2323: sizing a populated store yields to scrolling ---------------------------------

    private fun populated(name: String, count: Int = 40): Pair<MicroThumbnailStore, Long> {
        val store = MicroThumbnailStore(temp.newFolder(name), Long.MAX_VALUE)
        var bytes = 0L
        repeat(count) { store.write("k$it", ByteArray(10 + it)); bytes += 10 + it }
        // A fresh store object knows nothing of these files: the size is unknown again.
        return MicroThumbnailStore(store.root, Long.MAX_VALUE) to bytes
    }

    @Test fun sizingWaitsWhileScrollingThenPublishesTheCompleteSize() = runBlocking {
        val (store, bytes) = populated("wait")
        var scrolling = true
        var waits = 0
        val sized = store.scan {
            while (scrolling) { waits++; if (waits == 3) scrolling = false; kotlinx.coroutines.delay(1) }
            true
        }
        assertTrue(sized)
        assertTrue(waits >= 3)
        assertEquals(bytes, store.bytesUsed)
    }

    @Test fun onlyRefreshWithUsableInventoryWaitsAndCancellationStopsTheRead() = runBlocking {
        ThumbnailPipeline.gridScrolling = true
        try {
            val first = kotlinx.coroutines.withTimeout(5_000) { refreshRead(false) { 1 } }
            assertEquals(1, first)
            val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
                refreshRead(true) { error("cancelled refresh read the provider") }
            }
            cancelled.cancelAndJoin()
            val queued = async(start = CoroutineStart.UNDISPATCHED) { refreshRead(true) { 2 } }
            assertFalse(queued.isCompleted)
            ThumbnailPipeline.gridScrolling = false
            assertEquals(2, queued.await())
        } finally {
            ThumbnailPipeline.gridScrolling = false
        }
    }

    @Test fun batteryCatalogPausesMidWalkWithoutBlockingVisibleCopies() = runBlocking {
        val (store, bytes) = populated("battery")
        val costs = MicroThumbnailStore.Costs()
        store.costs = costs
        var checks = 0
        try {
            val sizing = async(start = CoroutineStart.UNDISPATCHED) {
                store.prepareCatalog(40) {
                    if (++checks == 8) ThumbnailPipeline.gridScrolling = true
                    true
                }
            }
            assertFalse(sizing.isCompleted)
            val probes = costs.directoryProbes
            assertTrue(probes > 0)
            assertEquals(-1L, store.bytesUsed)
            assertEquals(10, store.read("k0")!!.size)
            assertEquals(probes, costs.directoryProbes)
            assertTrue(store.write("visible", ByteArray(9)))
            ThumbnailPipeline.gridScrolling = false
            assertTrue(sizing.await())
            assertEquals(bytes + 9, store.bytesUsed)
        } finally {
            ThumbnailPipeline.gridScrolling = false
        }
    }

    @Test fun clearingAfterGrantLossInvalidatesTheWalkEvenIfAccessReturns() = runBlocking {
        val (store, _) = populated("revoked")
        var checks = 0
        assertFalse(store.scan {
            if (++checks == 180) store.clear()
            true
        })
        assertEquals(0L, store.bytesUsed)
        assertTrue(store.scan { true })
        assertEquals(0L, store.bytesUsed)
    }

    @Test fun failedListingIsNeverAnEmptyStore() = runBlocking {
        val store = MicroThumbnailStore(temp.newFile("unlistable"), 100)
        assertFalse(store.scan { true })
        assertEquals(-1L, store.bytesUsed)
    }

    @Test fun sizingStoppedMidWalkPublishesNothing() = runBlocking {
        val (store, _) = populated("stop")
        var asked = 0
        val sized = store.scan { ++asked < 3 } // grant lost or constraint changed on the third folder
        assertFalse(sized)
        assertEquals(-1L, store.bytesUsed)
    }

    @Test fun sizingCancelledMidWalkPublishesNothingAndCanBeRunAgain() = runBlocking {
        val (store, bytes) = populated("cancel")
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            var checks = 0
            store.scan { if (++checks == 5) kotlinx.coroutines.delay(60_000); true }
        }
        job.cancelAndJoin()
        assertEquals(-1L, store.bytesUsed)
        assertTrue(store.scan { true })
        assertEquals(bytes, store.bytesUsed)
    }

    @Test fun copyWrittenAndRemovedDuringTheWalkIsCountedOnce() = runBlocking {
        val (store, bytes) = populated("during", count = 60)
        var folders = 0
        val sized = store.scan {
            // Half way through: one new copy and one removal, in folders already walked or not yet reached.
            if (++folders == 5) { store.write("late-a", ByteArray(7)); store.remove("k3") }
            true
        }
        assertTrue(sized)
        val onDisk = store.root.walkTopDown().filter { it.isFile && it.name.endsWith(".jpg") }.sumOf { it.length() }
        assertEquals(onDisk, store.bytesUsed)
        assertEquals(bytes + 7 - 13, onDisk)
    }

    @Test fun pagedWarmerDoesNotSizeWhileScrollingAndResumesAfterwards() = runBlocking {
        val (store, _) = populated("paged")
        val scrolling = java.util.concurrent.atomic.AtomicBoolean(true)
        val items = (1L..3L).map(::photo)
        val desc = items.sortedByDescending { it.takenAtMillis }
        val run = async(Dispatchers.Default) {
            SyntheticPages(desc.size, 4) { i -> desc[i] }.use { reader ->
                fillMicroStorePaged(store, reader, desc.size,
                    oldest = { SyntheticPages(desc.size, 4) { i -> desc[desc.size - 1 - i] } },
                    active = { true }, yieldWhile = { scrolling.get() },
                    make = { _, key -> store.write(key, ByteArray(5)) })
            }
        }
        kotlinx.coroutines.delay(200)
        assertEquals(-1L, store.bytesUsed) // still waiting: nothing walked, nothing made
        assertTrue(store.root.walkTopDown().none { it.name.endsWith(".jpg") && it.length() == 5L })
        scrolling.set(false)
        val report = run.await()
        assertEquals(3, report.generated)
        assertTrue(store.bytesUsed >= 0L)
    }

    @Test fun pagedWarmerLosingItsGrantWhileSizingMakesNothing() = runBlocking {
        val (store, _) = populated("grant")
        var granted = true
        var made = 0
        SyntheticPages(2, 4) { photo(it + 1L) }.use { reader ->
            val report = fillMicroStorePaged(store, reader, 2, oldest = { reader },
                active = { true }, yieldWhile = { false }, gate = { granted.also { granted = false } },
                make = { _, _ -> made++; true })
            assertEquals(0, report.generated)
        }
        assertEquals(0, made)
        assertEquals(-1L, store.bytesUsed)
    }

    @Test fun overlapSaysWhatRanBesideTheCapture() {
        var now = 0L
        val log = WorkOverlap { now }
        log.start(WorkOverlap.REFRESH)                  // running when the capture starts
        now = 1_000_000_000L
        val before = log.snapshot()
        now = 2_000_000_000L
        log.start(WorkOverlap.SIZING)                   // begins within the capture
        log.stepped(WorkOverlap.SIZING) { now += 300_000_000L }
        now = 3_000_000_000L
        log.finish(WorkOverlap.REFRESH)                 // finishes within the capture
        now = 4_000_000_000L
        val text = log.describe(before)
        assertTrue(text, "library refresh: running at start, 1 finished in capture, open 2000 ms of 3000 ms" in text)
        assertTrue(text, "thumbnail store sizing: 1 began in capture, still running at end, open 2000 ms of 3000 ms, walking 300 ms" in text)
        assertFalse(log.idle())
        log.finish(WorkOverlap.SIZING)
        assertTrue(log.idle())
        assertEquals("no startup work overlapped", log.describe(log.snapshot()))
    }
}
