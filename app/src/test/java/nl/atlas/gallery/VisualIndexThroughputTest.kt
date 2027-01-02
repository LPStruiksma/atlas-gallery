package nl.atlas.gallery

import java.util.Locale
import nl.atlas.gallery.featurevisual.VisualScanResult
import nl.atlas.gallery.featurevisual.VisualScanStop
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SPEED-TEST-4 (#2192): per-model visual indexing throughput accounting,
 * separation across model changes, elapsed-time validation, interrupted/missing
 * batches, and privacy filtering of model identifiers.
 */
class VisualIndexThroughputTest {
    private val modelA = SiglipModel.MODEL_VERSION
    private val modelB = "siglip2_so400m_384.int8:abcdef123456"

    @Test fun distinctModelBatchesStaySeparateAndUseActualTotals() {
        val tracker = VisualIndexThroughput()
        // Model A: 8 items in 4,000 ms + 2 items in 2,000 ms = 10 items in 6,000 ms = 100.0 items/min (600.0 ms/item)
        assertTrue(tracker.recordBatch(
            modelA, VisualScanResult(claimed = 8, indexed = 8, held = false, stop = VisualScanStop.COMPLETED),
            startElapsedMs = 1_000L, endElapsedMs = 5_000L
        ))
        // Model B runs between Model A batches (simulating a model change)
        assertTrue(tracker.recordBatch(
            modelB, VisualScanResult(claimed = 4, indexed = 4, held = false, stop = VisualScanStop.COMPLETED),
            startElapsedMs = 6_000L, endElapsedMs = 11_000L
        ))
        // Second Model A batch ended cooperatively by time budget after committing 2 items
        assertTrue(tracker.recordBatch(
            modelA, VisualScanResult(claimed = 8, indexed = 2, held = true, stop = VisualScanStop.BUDGET_OR_GUARD),
            startElapsedMs = 12_000L, endElapsedMs = 14_000L
        ))

        val snap = tracker.snapshot()
        assertEquals(listOf(modelA, modelB), snap.map { it.modelVersion })

        val a = snap[0]
        assertEquals(10L, a.indexedItems)
        assertEquals(6_000L, a.elapsedMs)
        assertEquals(2, a.measuredBatches)
        assertEquals(0, a.interruptedBatches)
        assertEquals(100.0, a.itemsPerMinute!!, 1e-6)
        assertEquals(600.0, a.msPerItem!!, 1e-6)

        val b = snap[1]
        assertEquals(4L, b.indexedItems)
        assertEquals(5_000L, b.elapsedMs)
        assertEquals(1, b.measuredBatches)
        assertEquals(48.0, b.itemsPerMinute!!, 1e-6)
        assertEquals(1250.0, b.msPerItem!!, 1e-6)
    }

    /** #2610: reading the picture and running the model, out of the same time. */
    @Test fun anItemsTimeIsDividedOverPictureAndModel() {
        val tracker = VisualIndexThroughput()
        val four = VisualScanResult(claimed = 4, indexed = 4, held = false)
        assertTrue(tracker.recordBatch(modelA, four, 1_000L, 3_000L, pictureMs = 1_200L, modelMs = 600L))
        assertTrue(tracker.recordBatch(modelA, four, 4_000L, 6_000L, pictureMs = 1_000L, modelMs = 700L))
        // A batch that kept nothing has no item to divide its time by.
        tracker.recordBatch(modelA, VisualScanResult(4, 0, held = true), 7_000L, 9_000L, pictureMs = 1_900L)
        assertEquals("120.0 items/min (8 items in 4000 ms, 500.0 ms/item, of which picture 275.0 and model 162.5, " +
            "2 batches, 1 interrupted)", tracker.snapshot().single().formatValue())
    }

    @Test fun invalidElapsedTimeNeverDividesByZeroOrCorruptsTotals() {
        val tracker = VisualIndexThroughput()
        // Zero elapsed time
        assertFalse(tracker.recordBatch(modelA, indexed = 4, startElapsedMs = 500L, endElapsedMs = 500L))
        // Reversed clock
        assertFalse(tracker.recordBatch(modelA, indexed = 4, startElapsedMs = 900L, endElapsedMs = 800L))
        // Negative start timestamp
        assertFalse(tracker.recordBatch(modelA, indexed = 4, startElapsedMs = -10L, endElapsedMs = 100L))

        val unmeasured = tracker.snapshot().single()
        assertEquals(0L, unmeasured.indexedItems)
        assertEquals(0L, unmeasured.elapsedMs)
        assertEquals(0, unmeasured.measuredBatches)
        assertEquals(3, unmeasured.invalidTimingBatches)
        assertNull(unmeasured.itemsPerMinute)
        assertNull(unmeasured.msPerItem)
        assertEquals("unmeasured (3 invalid-timing)", unmeasured.formatValue())
        assertFalse(unmeasured.formatValue().contains("0 items/min"))
        assertFalse(unmeasured.formatValue().contains("0.0 items/min"))

        // Subsequent valid batch still computes clean throughput without prior invalid counts
        assertTrue(tracker.recordBatch(modelA, indexed = 6, startElapsedMs = 2_000L, endElapsedMs = 5_000L))
        val measured = tracker.snapshot().single()
        assertEquals(6L, measured.indexedItems)
        assertEquals(3_000L, measured.elapsedMs)
        assertEquals(1, measured.measuredBatches)
        assertEquals(3, measured.invalidTimingBatches)
        assertEquals(120.0, measured.itemsPerMinute!!, 1e-6)
        assertEquals(500.0, measured.msPerItem!!, 1e-6)
        assertTrue(measured.formatValue().contains("120.0 items/min"))
        assertTrue(measured.formatValue().contains("3 invalid-timing"))
    }

    @Test fun interruptedSkippedAndEmptyBatchesAreNeverReportedAsZeroRate() {
        val tracker = VisualIndexThroughput()
        // NOTHING_CLAIMED does not fabricate an entry
        assertFalse(tracker.recordBatch(
            modelA, VisualScanResult(claimed = 0, indexed = 0, held = false, stop = VisualScanStop.NOTHING_CLAIMED),
            startElapsedMs = 100L, endElapsedMs = 200L
        ))
        assertTrue(tracker.snapshot().isEmpty())

        // HELD, zero-indexed BUDGET_OR_GUARD, and cancellation interruption
        assertFalse(tracker.recordBatch(
            modelA, VisualScanResult(claimed = 4, indexed = 0, held = true, stop = VisualScanStop.HELD),
            startElapsedMs = 300L, endElapsedMs = 600L
        ))
        assertFalse(tracker.recordBatch(
            modelA, VisualScanResult(claimed = 4, indexed = 0, held = true, stop = VisualScanStop.BUDGET_OR_GUARD),
            startElapsedMs = 700L, endElapsedMs = 900L
        ))
        assertTrue(tracker.recordInterrupted(modelA))

        // Skipped-only batch on a distinct model
        assertFalse(tracker.recordBatch(
            modelB, VisualScanResult(claimed = 3, indexed = 0, held = false, skipped = 3, stop = VisualScanStop.COMPLETED),
            startElapsedMs = 1_000L, endElapsedMs = 1_500L
        ))

        val snap = tracker.snapshot()
        assertEquals(2, snap.size)
        assertNull(snap[0].itemsPerMinute)
        assertEquals(3, snap[0].interruptedBatches)
        assertEquals("unmeasured (3 interrupted)", snap[0].formatValue())
        assertNull(snap[1].itemsPerMinute)
        assertEquals(1, snap[1].skippedOnlyBatches)
        assertEquals("unmeasured (1 skipped-only)", snap[1].formatValue())
    }

    @Test fun injectedPrivateModelIdentifiersAreRejected() {
        val tracker = VisualIndexThroughput()
        val badModels = listOf(
            "",
            "   ",
            "Jane Doe",
            "content://media/external/images/media/42",
            "/sdcard/DCIM/Jane.jpg",
            "$modelA /sdcard/DCIM/secret.jpg",
            "$modelA\nInjected: 1",
            "model:with:two:colons",
            "no_colon_version"
        )
        for (bad in badModels) {
            assertFalse("Should reject $bad", tracker.recordBatch(bad, indexed = 5, startElapsedMs = 10L, endElapsedMs = 1010L))
            assertFalse("Should reject interrupted $bad", tracker.recordInterrupted(bad))
        }
        assertTrue(tracker.snapshot().isEmpty())
    }

    @Test fun formattingUsesDotDecimalRegardlessOfDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("nl-NL"))
            val entry = VisualModelThroughput(
                modelVersion = modelA,
                indexedItems = 3L,
                elapsedMs = 2_000L,
                measuredBatches = 1
            )
            assertNotNull(entry.itemsPerMinute)
            assertEquals("90.0 items/min (3 items in 2000 ms, 666.7 ms/item, 1 batch)", entry.formatValue())
        } finally {
            Locale.setDefault(previous)
        }
    }
}
