package nl.atlas.gallery.featuremedia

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
