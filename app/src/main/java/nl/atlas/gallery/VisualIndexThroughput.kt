package nl.atlas.gallery

import java.util.Locale
import nl.atlas.gallery.featurevisual.VisualScanResult
import nl.atlas.gallery.featurevisual.VisualScanStop

/**
 * SPEED-TEST-4 (#2192): strict visual model identifier grammar (for example
 * `siglip2_b16_224.int8:74da3ac2b46e`). Keeps names, paths, URIs and free text
 * out of diagnostics exports (#45).
 */
internal val VISUAL_MODEL_ID = Regex("[a-z0-9][a-z0-9._-]{0,63}:[a-z0-9._-]{1,64}")

/**
 * Per-model visual indexing aggregate from actual committed batch counts and
 * positive elapsed batch indexing time. Aggregate numbers and model IDs only.
 */
internal data class VisualModelThroughput(
    val modelVersion: String,
    val indexedItems: Long,
    val elapsedMs: Long,
    val measuredBatches: Int,
    val interruptedBatches: Int = 0,
    val skippedOnlyBatches: Int = 0,
    val invalidTimingBatches: Int = 0,
    /** #2610: what reading the picture and running the model took of it; a video's moments too. */
    val pictureMs: Long = 0L,
    val modelMs: Long = 0L
) {
    /**
     * Aggregate items/minute across all valid measured batches for [modelVersion],
     * or null when no valid measured work was recorded (never reported as 0).
     */
    val itemsPerMinute: Double?
        get() {
            if (measuredBatches <= 0 || indexedItems <= 0L || elapsedMs <= 0L) return null
            val rate = indexedItems.toDouble() * 60_000.0 / elapsedMs.toDouble()
            return rate.takeIf { it.isFinite() && it > 0.0 }
        }

    /**
     * Mean indexing time per indexed item in milliseconds across all valid
     * measured batches for [modelVersion], or null when unmeasured.
     */
    val msPerItem: Double?
        get() {
            if (measuredBatches <= 0 || indexedItems <= 0L || elapsedMs <= 0L) return null
            val perItem = elapsedMs.toDouble() / indexedItems.toDouble()
            return perItem.takeIf { it.isFinite() && it > 0.0 }
        }

    private fun parts(): String = if (pictureMs <= 0L && modelMs <= 0L) "" else
        "of which picture ${"%.1f".format(Locale.US, pictureMs.toDouble() / indexedItems)} " +
            "and model ${"%.1f".format(Locale.US, modelMs.toDouble() / indexedItems)}, "

    /** Formats one aggregate-only value string for diagnostics v2. */
    fun formatValue(): String {
        val notes = buildList {
            if (interruptedBatches > 0) add("$interruptedBatches interrupted")
            if (skippedOnlyBatches > 0) add("$skippedOnlyBatches skipped-only")
            if (invalidTimingBatches > 0) add("$invalidTimingBatches invalid-timing")
        }
        val rate = itemsPerMinute
        val perItem = msPerItem
        if (rate != null && perItem != null) {
            val batchWord = if (measuredBatches == 1) "batch" else "batches"
            val extra = if (notes.isEmpty()) "" else ", " + notes.joinToString(", ")
            return "${"%.1f".format(Locale.US, rate)} items/min " +
                "($indexedItems items in $elapsedMs ms, " +
                "${"%.1f".format(Locale.US, perItem)} ms/item, " + parts() +
                "$measuredBatches $batchWord$extra)"
        }
        val reason = when {
            notes.isNotEmpty() -> notes.joinToString(", ")
            indexedItems > 0L && elapsedMs <= 0L -> "invalid elapsed time"
            else -> "no completed indexing batches"
        }
        return "unmeasured ($reason)"
    }
}

/**
 * SPEED-TEST-4 (#2192): thread-safe in-process tracker for per-model visual
 * indexing throughput. Batches are keyed by the model version actually used for
 * that batch so measurements stay separate across model changes. Unmeasured,
 * interrupted, skipped-only, or invalid-timing batches never fabricate a 0 rate.
 */
internal class VisualIndexThroughput {
    private class Bucket {
        var indexedItems = 0L
        var elapsedMs = 0L
        var measuredBatches = 0
        var interruptedBatches = 0
        var skippedOnlyBatches = 0
        var invalidTimingBatches = 0
        var pictureMs = 0L
        var modelMs = 0L
    }

    private val lock = Any()
    private val byModel = LinkedHashMap<String, Bucket>()

    /**
     * Records the outcome of one visual indexing batch for [modelVersion].
     * Returns true only when valid measured work (`indexed > 0` and positive
     * elapsed time `endElapsedMs > startElapsedMs >= 0`) was added.
     */
    fun recordBatch(
        modelVersion: String,
        result: VisualScanResult,
        startElapsedMs: Long,
        endElapsedMs: Long,
        pictureMs: Long = 0L,
        modelMs: Long = 0L
    ): Boolean = recordBatch(
        modelVersion = modelVersion,
        indexed = result.indexed,
        startElapsedMs = startElapsedMs,
        endElapsedMs = endElapsedMs,
        stop = result.stop,
        skipped = result.skipped,
        pictureMs = pictureMs,
        modelMs = modelMs
    )

    /**
     * Records one batch from raw counts and monotonic timestamps.
     * - `indexed > 0` with valid `startElapsedMs >= 0` and `endElapsedMs > startElapsedMs`
     *   adds actual indexed items and elapsed time to [modelVersion]'s bucket.
     * - `indexed > 0` with zero, negative, or reversed timestamps records an
     *   invalid-timing batch without corrupting throughput totals.
     * - `indexed <= 0` with `HELD` or `BUDGET_OR_GUARD` records an interrupted batch.
     * - `indexed <= 0` with `COMPLETED` and `skipped > 0` records a skipped-only batch.
     * - `NOTHING_CLAIMED` with `indexed <= 0` leaves buckets untouched.
     */
    fun recordBatch(
        modelVersion: String,
        indexed: Int,
        startElapsedMs: Long,
        endElapsedMs: Long,
        stop: VisualScanStop = VisualScanStop.COMPLETED,
        skipped: Int = 0,
        pictureMs: Long = 0L,
        modelMs: Long = 0L
    ): Boolean {
        if (!VISUAL_MODEL_ID.matches(modelVersion)) return false
        synchronized(lock) {
            if (indexed > 0) {
                if (startElapsedMs < 0L || endElapsedMs <= startElapsedMs) {
                    byModel.getOrPut(modelVersion) { Bucket() }.invalidTimingBatches++
                    return false
                }
                val elapsed = endElapsedMs - startElapsedMs
                val bucket = byModel.getOrPut(modelVersion) { Bucket() }
                if (Long.MAX_VALUE - bucket.indexedItems < indexed ||
                    Long.MAX_VALUE - bucket.elapsedMs < elapsed
                ) {
                    bucket.invalidTimingBatches++
                    return false
                }
                bucket.indexedItems += indexed
                bucket.elapsedMs += elapsed
                bucket.measuredBatches++
                // Parts of [elapsed], so they stay under the same limit.
                bucket.pictureMs += pictureMs.coerceIn(0L, elapsed)
                bucket.modelMs += modelMs.coerceIn(0L, elapsed)
                return true
            }
            when {
                stop == VisualScanStop.HELD || stop == VisualScanStop.BUDGET_OR_GUARD -> {
                    byModel.getOrPut(modelVersion) { Bucket() }.interruptedBatches++
                }
                stop == VisualScanStop.COMPLETED && skipped > 0 -> {
                    byModel.getOrPut(modelVersion) { Bucket() }.skippedOnlyBatches++
                }
            }
            return false
        }
    }

    /** Records an interrupted batch (for example coroutine cancellation mid-batch). */
    fun recordInterrupted(modelVersion: String): Boolean {
        if (!VISUAL_MODEL_ID.matches(modelVersion)) return false
        synchronized(lock) {
            byModel.getOrPut(modelVersion) { Bucket() }.interruptedBatches++
            return true
        }
    }

    /** Deterministic per-model snapshots sorted by [VisualModelThroughput.modelVersion]. */
    fun snapshot(): List<VisualModelThroughput> = synchronized(lock) {
        byModel.entries
            .sortedBy { it.key }
            .map { (model, b) ->
                VisualModelThroughput(
                    modelVersion = model,
                    indexedItems = b.indexedItems,
                    elapsedMs = b.elapsedMs,
                    measuredBatches = b.measuredBatches,
                    interruptedBatches = b.interruptedBatches,
                    skippedOnlyBatches = b.skippedOnlyBatches,
                    invalidTimingBatches = b.invalidTimingBatches,
                    pictureMs = b.pictureMs,
                    modelMs = b.modelMs
                )
            }
    }
}
