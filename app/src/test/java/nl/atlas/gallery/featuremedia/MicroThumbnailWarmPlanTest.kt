package nl.atlas.gallery.featuremedia

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** #668: exercise the actual UI decision, limit, and WorkManager dispatch path. */
class MicroThumbnailWarmPlanTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun library(count: Int) = (0 until count).map { i ->
        MediaRecord(
            id = i.toLong(), uri = "content://media/external/images/media/$i",
            name = "IMG_$i.jpg", relativePath = "DCIM/Camera/",
            sizeBytes = 100_000L, takenAtMillis = i.toLong() * 60_000L,
            isVideo = false, modifiedAtSeconds = 1_700_000_000L,
            volumeName = "external_primary", providerVersion = "v1",
            generationModified = i.toLong() + 1,
            widthPixels = 4000, heightPixels = 3000, orientationDegrees = 0
        )
    }

    private suspend fun fill(store: MicroThumbnailStore, items: List<MediaRecord>, plan: MicroWarmPlan,
                             made: MutableList<Long>) =
        fillMicroStore(store, items, active = { true }, yieldWhile = { false },
            limit = plan.immediateLimit, makeLimit = plan.makeLimit) { media, key ->
            made += media.id
            store.write(key, byteArrayOf(1))
        }

    @Test fun cancelledCountDoesNotSkipUnvisitedRevisionsOnRetry() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("cancelled"), 100)
        val rows = library(20)
        val pass = launch {
            microWarmForCatalog(rows, false, {
                if (it.id == 5L) cancel()
                store.verifiedSize(it) == 0L
            }, { true }, { error("warm") }, { error("enqueue") }, { error("cancel") },
                prepare = { store.prepareCatalog(rows.size) })
        }
        pass.join()
        assertTrue(pass.isCancelled)
        val made = mutableListOf<Long>()
        fill(store, rows, microWarmPlan(rows.size, false), made)
        assertEquals((19L downTo 0L).toList(), made)
    }

    @Test fun interruptedVerificationNeverSchedulesOrPublishesPartialTotals() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("interrupted"), 100)
        val rows = library(20)
        rows.forEach { store.write(microThumbnailDiskKey(it)!!, byteArrayOf(1)) }
        var allowed = true
        var calls = 0
        microWarmForCatalog(rows, false, { error("partial count") }, { allowed },
            { error("warm") }, { error("enqueue") }, { error("cancel") }, prepare = {
                store.prepareCatalog(rows.size) {
                    if (++calls == 128) allowed = false
                    allowed
                }
            })
        assertEquals(-1L, store.bytesUsed)
        val key = microThumbnailDiskKey(rows.first())!!
        assertTrue(store.fileFor(key).delete())
        assertTrue(store.prepareCatalog(rows.size))
        assertEquals(19L, store.bytesUsed)
        assertEquals(0L, store.verifiedSize(rows.first()))
        val made = mutableListOf<Long>()
        fill(store, rows, microWarmPlan(1, false), made)
        assertEquals(listOf(0L), made)
        assertEquals(20L, store.bytesUsed)
    }

    @Test fun batteryAndFillCostsOnFullyWarmedStore() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("fixture"), 1_000_000)
        val rows = library(250_010)
        val initial = rows.take(250_000)
        initial.forEach { check(store.write(microThumbnailDiskKey(it)!!, byteArrayOf(1))) }

        suspend fun publish(items: List<MediaRecord>, baseline: Boolean, label: String): MicroThumbnailStore.Costs {
            val checks = MicroThumbnailStore.Costs()
            val writes = MicroThumbnailStore.Costs()
            store.costs = checks
            var planning = 0
            var filling = 0
            var writeNs = 0L
            fun make(key: String): Boolean {
                store.costs = writes
                val start = System.nanoTime()
                check(store.write(key, byteArrayOf(1)))
                writeNs += System.nanoTime() - start
                store.costs = checks
                return true
            }
            val start = System.nanoTime()
            microWarmForCatalog(items, false, {
                planning++
                if (baseline) !store.contains(microThumbnailDiskKey(it)!!) else store.verifiedSize(it) == 0L
            }, { true }, { plan ->
                if (baseline) {
                    // Replay the pre-#119 under-budget path, including the post-make length.
                    for (item in items.sortedByDescending { it.takenAtMillis }) {
                        filling++
                        val key = microThumbnailDiskKey(item)!!
                        if (store.sizeOf(key) == 0L && make(key)) check(store.sizeOf(key) == 1L)
                    }
                } else {
                    filling = fillMicroStore(store, items, { true }, { false },
                        plan.immediateLimit, plan.makeLimit) { _, key -> make(key) }.checked
                }
            }, { error("unexpected deferral") }, {}, prepare = { baseline || store.prepareCatalog(items.size) })
            val elapsed = System.nanoTime() - start
            println("$label planning=$planning fill=$filling ns=$elapsed checks=$checks writeNs=$writeNs writes=$writes")
            assertEquals(items.size, planning)
            assertEquals(items.size, filling)
            assertEquals(items.size - initial.size, writes.writes)
            return checks
        }

        fun heapInUse(): Long = (1..3).minOf {
            System.gc()
            Thread.sleep(50)
            Runtime.getRuntime().run { totalMemory() - freeMemory() }
        }
        val heapBefore = heapInUse()
        store.costs = MicroThumbnailStore.Costs()
        val scanStart = System.nanoTime()
        assertTrue(store.prepareCatalog(rows.size))
        println("initial budget and verification scan ns=${System.nanoTime() - scanStart} costs=${store.costs}")
        assertEquals(250_000L, store.bytesUsed)
        assertEquals(500_000, publish(initial, true, "baseline unchanged").probes)
        assertEquals(500_030, publish(rows, true, "baseline ten new").probes)
        rows.takeLast(10).forEach { store.remove(microThumbnailDiskKey(it)!!) }
        publish(initial, false, "cold revisions")
        // This state stays for the life of the process, next to a heap that has run full (#2349).
        val retained = heapInUse() - heapBefore
        println("retained by the verified state bytes=$retained")
        assertTrue("$retained bytes stay in memory", retained < 16_000_000L)
        for (items in listOf(initial, rows)) {
            val checks = publish(items, false, "verified ${items.size}")
            assertEquals(items.size - initial.size, checks.hashes)
            assertEquals(0, checks.probes)
            assertEquals(0, checks.listings)
            assertEquals(0, checks.entries)
            assertEquals(512, checks.directoryProbes)
        }
    }

    @Test fun oldRevisionsNeverCrowdOutTheCatalogueInUse() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("revisions"), 1_000_000)
        val rows = library(500)
        for (round in 1L..6L) {
            val now = rows.map { it.copy(generationModified = round) }
            assertTrue(store.prepareCatalog(now.size))
            // Every second photo gets its copy, one byte longer each round.
            now.forEachIndexed { index, row ->
                if (index % 2 == 0) store.write(microThumbnailDiskKey(row)!!, ByteArray(round.toInt()))
            }
            now.forEach { store.verifiedSize(it) }
            now.forEach { store.verifiedSize(it) }
            store.costs = MicroThumbnailStore.Costs()
            now.forEachIndexed { index, row ->
                assertEquals("round $round photo $index", if (index % 2 == 0) round else 0L, store.verifiedSize(row))
            }
            assertEquals("round $round", 0, store.costs!!.hashes)
            store.costs = null
        }
        // A smaller library keeps its answers, and so does one that grew.
        for (size in listOf(20, 500)) {
            assertTrue(store.prepareCatalog(size))
            rows.take(size).forEachIndexed { index, row ->
                assertEquals(if (index % 2 == 0) 6L else 0L, store.verifiedSize(row.copy(generationModified = 6)))
            }
        }
    }

    @Test fun batteryReconcilesExternalEvictionAndFolderLossBeforeScheduling() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("loss"), 10_000)
        val rows = library(3_001)
        val made = mutableListOf<Long>()
        suspend fun publish(defer: Boolean, count: Int) {
            made.clear()
            var scheduled: Boolean? = null
            microWarmForCatalog(rows, false, { store.verifiedSize(it) == 0L }, { true },
                { fill(store, rows, it, made) }, { scheduled = true }, { scheduled = false },
                prepare = { store.prepareCatalog(rows.size) })
            assertEquals(defer, scheduled)
            assertEquals(count, made.size)
        }
        rows.forEach { store.write(microThumbnailDiskKey(it)!!, byteArrayOf(1)) }
        publish(false, 0)
        val key = microThumbnailDiskKey(rows.first())!!
        assertTrue(store.fileFor(key).delete())
        assertFalse(store.contains(key))
        assertEquals(0L, store.sizeOf(key))
        store.costs = MicroThumbnailStore.Costs()
        publish(false, 1)
        assertEquals(1, store.costs!!.listings)
        assertTrue(store.costs!!.entries < rows.size)
        assertEquals(3_001L, store.bytesUsed)
        assertTrue(store.root.deleteRecursively())
        publish(true, 2_000)
        assertEquals(2_000L, store.bytesUsed)
        publish(false, 1_001)
        assertEquals(3_001L, store.bytesUsed)
    }

    @Test fun verificationFollowsBrowsingSweepsRevisionChangesAndClear() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("mutations"), 100)
        val row = library(1).single()
        val key = microThumbnailDiskKey(row)!!
        store.prepareCatalog(1)
        assertEquals(0L, store.verifiedSize(row))
        store.write(key, ByteArray(9))
        store.write(key, ByteArray(7))
        assertEquals(7L, store.verifiedSize(row.copy()))
        assertEquals(0L, store.verifiedSize(row.copy(generationModified = 2)))
        assertEquals(null, store.verifiedSize(row.copy(providerVersion = null)))
        store.remove(key)
        assertEquals(0L, store.verifiedSize(row))
        store.write(key, ByteArray(3))
        store.retainOnly(emptyList())
        assertEquals(0L, store.verifiedSize(row))
        store.write(key, ByteArray(2))
        assertTrue(store.fileFor(key).delete())
        assertEquals(0L, store.scan())
        assertEquals(0L, store.verifiedSize(row))
        store.write(key, ByteArray(5))
        assertTrue(store.removeFile(store.fileFor(key)))
        assertEquals(0L, store.verifiedSize(row))
        assertEquals(0L, store.bytesUsed)
        store.write(key, ByteArray(4))
        store.clear()
        store.prepareCatalog(1)
        assertEquals(0L, store.verifiedSize(row))
        assertEquals(0L, store.bytesUsed)
    }

    /** #2323: the limit counted entries looked at, so the second start filled nothing. */
    @Test fun everyStartOnBatteryFillsTheNextMissingPhotosNewestFirst() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("bounded"), budgetBytes = 200_000)
        val items = library(5_000)
        val plan = microWarmPlan(3_001, charging = false)
        val first = mutableListOf<Long>()
        val report = fill(store, items, plan, first)
        assertEquals(MICRO_WARM_BATTERY_MAKES, report.checked)
        assertEquals((4_999L downTo 3_000L).toList(), first)
        assertFalse(store.contains(microThumbnailDiskKey(items.first())!!))
        val second = mutableListOf<Long>()
        assertEquals(2 * MICRO_WARM_BATTERY_MAKES, fill(store, items, plan, second).checked)
        assertEquals((2_999L downTo 1_000L).toList(), second)
    }

    @Test fun aBatteryFillLooksNoFurtherThanAFlingCanReach() = runBlocking {
        val store = MicroThumbnailStore(tmp.newFolder("reach"), budgetBytes = 1_000_000)
        val items = library(MICRO_WARM_BATTERY_REACH + 50)
        items.drop(50).forEach { store.write(microThumbnailDiskKey(it)!!, byteArrayOf(1)) }
        val report = fill(store, items, microWarmPlan(3_001, charging = false), mutableListOf())
        assertEquals(MICRO_WARM_BATTERY_REACH, report.checked)
        assertEquals(0, report.generated)
    }

    @Test fun smallTopUpChecksAllEntriesAndCancelsDeferredWork() = runBlocking {
        val events = mutableListOf<String>()
        val items = (0 until 3_000).toList()
        microWarmForCatalog(
            items = items, charging = false,
            isMissing = { it < 2_999 }, authorized = { true },
            warm = { events += "warm:${it.immediateLimit}/${it.makeLimit}" },
            deferRemainder = { events += "enqueue" },
            cancelDeferred = { events += "cancel" }
        )
        assertEquals(listOf("warm:${Int.MAX_VALUE}/${Int.MAX_VALUE}", "cancel"), events)
    }

    @Test fun thresholdAndLargeBatteryFillActuallyLimitAndEnqueue() = runBlocking {
        val boundary = microWarmPlan(missing = 3_000, charging = false)
        assertEquals(Int.MAX_VALUE, boundary.immediateLimit)
        assertFalse(boundary.deferRemainder)
        val events = mutableListOf<String>()
        var scanned = 0
        microWarmForCatalog(
            items = (0 until 3_002).toList(), charging = false,
            isMissing = { scanned++; true }, authorized = { true },
            warm = { events += "warm:${it.immediateLimit}/${it.makeLimit}" },
            deferRemainder = { events += "enqueue" },
            cancelDeferred = { events += "cancel" }
        )
        assertEquals(3_001, scanned) // stop once the threshold is exceeded
        assertEquals(listOf("warm:$MICRO_WARM_BATTERY_REACH/$MICRO_WARM_BATTERY_MAKES", "enqueue"), events)
    }

    @Test fun mostlyCachedLargeCatalogueScansOffCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        var scannedOnCaller = false
        var inspected = 0
        val events = mutableListOf<String>()
        microWarmForCatalog(
            items = (0 until 150_000).toList(), charging = false,
            isMissing = { index ->
                if (Thread.currentThread() === caller) scannedOnCaller = true
                inspected++
                index >= 149_900 // only 100 missing: full cache scan, no deferral
            },
            authorized = { true },
            warm = { events += "warm:${it.immediateLimit}/${it.makeLimit}" },
            deferRemainder = { events += "enqueue" },
            cancelDeferred = { events += "cancel" }
        )
        assertEquals(150_000, inspected)
        assertFalse(scannedOnCaller)
        assertEquals(listOf("warm:${Int.MAX_VALUE}/${Int.MAX_VALUE}", "cancel"), events)
    }

    @Test fun grantChangeDuringScanPreventsWarmAndScheduling() = runBlocking {
        var permitted = true
        var calls = 0
        microWarmForCatalog(
            items = (0 until 3_002).toList(), charging = false,
            isMissing = { permitted = false; true },
            authorized = { permitted },
            warm = { calls++ },
            deferRemainder = { calls++ },
            cancelDeferred = { calls++ }
        )
        assertEquals(0, calls)
    }

    @Test fun chargingSkipsDiskScanAndWarmsUnbounded() = runBlocking {
        val events = mutableListOf<String>()
        microWarmForCatalog(
            items = (0 until 150_000).toList(), charging = true,
            isMissing = { error("charging must not scan the store") },
            authorized = { true },
            warm = { events += "warm:${it.immediateLimit}/${it.makeLimit}" },
            deferRemainder = { events += "enqueue" },
            cancelDeferred = { events += "cancel" }
        )
        assertEquals(listOf("warm:${Int.MAX_VALUE}/${Int.MAX_VALUE}", "cancel"), events)
    }

    @Test fun deferredRequestRequiresCharging() {
        val constraints = MicroThumbnailWarmScheduler.request().workSpec.constraints
        assertTrue(constraints.requiresCharging())
    }
}
