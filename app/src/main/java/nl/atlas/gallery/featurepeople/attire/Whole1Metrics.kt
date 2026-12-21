package nl.atlas.gallery.featurepeople.attire

import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.ceil

/** One raw diagnostic failure captured during a WHOLE-1 run. */
data class Whole1FailureEntry(
    val stage: String,
    val exceptionClass: String,
    val message: String,
    val stackTrace: String
) {
    companion object {
        fun fromThrowable(stage: String, error: Throwable): Whole1FailureEntry =
            Whole1FailureEntry(
                stage = stage,
                exceptionClass = error.javaClass.name,
                message = error.message ?: "no_message",
                stackTrace = error.stackTraceToString()
            )

        fun fromReason(stage: String, reason: String): Whole1FailureEntry =
            Whole1FailureEntry(
                stage = stage,
                exceptionClass = "none",
                message = reason,
                stackTrace = ""
            )
    }
}

/**
 * File-backed full diagnostic record for WHOLE-1 failures.
 *
 * Keeps every failure's exact stage, exception class, full untruncated UTF-8 message,
 * cause chain, stack trace, and aggregate run state; omits only embedded filesystem paths
 * or content URIs judged by content.
 */
class Whole1DiagnosticStore(private val recordFile: File) {
    fun write(
        timestampUtc: String,
        stage: String,
        stopReason: String,
        state: Map<String, Any?>,
        failures: List<Whole1FailureEntry>
    ): Boolean {
        val body = formatRecord(timestampUtc, stage, stopReason, state, failures)
        return runCatching {
            val parent = recordFile.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val temp = File(parent ?: File("."), "${recordFile.name}.tmp")
            FileOutputStream(temp).use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
                runCatching { out.fd.sync() }
            }
            if (!temp.renameTo(recordFile)) {
                recordFile.writeBytes(body.toByteArray(Charsets.UTF_8))
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun read(): String? = runCatching {
        recordFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
    }.getOrNull()

    companion object {
        const val RELATIVE_PATH = "diagnostics/whole1-last-failure.txt"
        const val DISPLAY_PATH = "files/$RELATIVE_PATH"

        fun formatRecord(
            timestampUtc: String,
            stage: String,
            stopReason: String,
            state: Map<String, Any?>,
            failures: List<Whole1FailureEntry>
        ): String = buildString(1024) {
            append("whole1_diagnostic_record v=1\n")
            append("timestamp_utc=").append(timestampUtc).append('\n')
            append("stage=").append(Whole1Metrics.sanitizeSingleLine(stage)).append('\n')
            append("stop_reason=").append(Whole1Metrics.sanitizeStopReason(stopReason)).append('\n')
            append("state=")
            append(state.entries.joinToString(" ") { (k, v) ->
                "$k=${Whole1Metrics.sanitizeSingleLine(v?.toString() ?: "null")}"
            })
            append('\n')
            append("failure_count=").append(failures.size).append('\n')
            failures.forEachIndexed { idx, entry ->
                append("--- failure #").append(idx + 1)
                    .append(" stage=").append(Whole1Metrics.sanitizeSingleLine(entry.stage))
                    .append(" ---\n")
                append("exception=").append(Whole1Metrics.sanitizeSingleLine(entry.exceptionClass)).append('\n')
                append("message=").append(Whole1Metrics.sanitizeMultilineRecord(entry.message)).append('\n')
                if (entry.stackTrace.isNotEmpty()) {
                    append("stack_trace:\n")
                    append(Whole1Metrics.sanitizeMultilineRecord(entry.stackTrace).trimEnd()).append('\n')
                }
            }
        }
    }
}

/** One evaluated same-session pair observation (aggregate metrics only; no IDs or names). */
data class Whole1PairObservation(
    val positive: Boolean,
    val hardPositive: Boolean,
    val s1: Float?,
    val s2: Float?,
    val s3: Float?
) {
    init {
        require(!hardPositive || positive) { "hardPositive must also be positive" }
    }
}

/** Per-signal aggregate summary for S1, S2, or S3. */
data class Whole1SignalSummary(
    val auc: Double?,
    val rescued: Int?,
    val hardPos: Int,
    val p50Ms: Double?,
    val p95Ms: Double?
)

/** Complete aggregate-only WHOLE-1 diagnostics measurement summary. */
data class Whole1Summary(
    val pos: Int,
    val neg: Int,
    val hardPos: Int,
    val s1: Whole1SignalSummary,
    val s2: Whole1SignalSummary,
    val s3: Whole1SignalSummary,
    val cropBFound: Int,
    val cropBTotal: Int,
    val stopReason: String,
    val fullRecordRef: String? = null
)

/**
 * Pure Kotlin ROC AUC, negative-1% rescue, latency percentiles and `whole1:` line formatter.
 *
 * Output contains strictly aggregate counts, rates, timings and an explicit stop reason:
 * never names, People IDs, face UIDs, filenames, paths, URIs, crops or embeddings.
 */
object Whole1Metrics {
    const val VERSION = 1
    const val EXPORT_STOP_MAX_CHARS = 240

    private val PATH_OR_URI = Regex(
        """(?:content://\S+|file://\S+|/(?:storage|data|sdcard|mnt|emulated|proc|sys|tmp|var|home|Users)/\S+)"""
    )

    /**
     * Exact ROC AUC via Mann-Whitney U with midrank credit (0.5) for ties.
     * Returns null when either [positives] or [negatives] is empty.
     */
    fun rocAuc(positives: List<Float>, negatives: List<Float>): Double? {
        val pos = positives.filter { it.isFinite() }
        val neg = negatives.filter { it.isFinite() }
        if (pos.isEmpty() || neg.isEmpty()) return null

        val items = ArrayList<ScoredLabel>(pos.size + neg.size)
        for (v in pos) items += ScoredLabel(v, true)
        for (v in neg) items += ScoredLabel(v, false)
        items.sortBy { it.score }

        var rankSumPos = 0.0
        var i = 0
        while (i < items.size) {
            var j = i + 1
            while (j < items.size && items[j].score == items[i].score) j++
            // 1-indexed average rank over [i, j)
            val avgRank = (i + 1 + j) * 0.5
            for (k in i until j) {
                if (items[k].positive) rankSumPos += avgRank
            }
            i = j
        }
        val p = pos.size.toDouble()
        val n = neg.size.toDouble()
        val u = rankSumPos - p * (p + 1.0) * 0.5
        return (u / (p * n)).coerceIn(0.0, 1.0)
    }

    /**
     * 99th percentile of negative scores (the `neg-1%` threshold): at most 1% of negatives
     * exceed this threshold. Returns null when [negatives] has no finite scores.
     */
    fun negOnePercentThreshold(negatives: List<Float>): Float? {
        val sorted = negatives.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return null
        val index = ceil(0.99 * sorted.size).toInt().coerceIn(1, sorted.size) - 1
        return sorted[index]
    }

    /**
     * Counts hard positives whose attire score strictly beats [negThreshold].
     * A missing (null) signal score on a hard positive counts as not rescued.
     * Returns null only when [negThreshold] is null (no negatives measured for that signal).
     */
    fun countRescued(hardPositives: List<Float?>, negThreshold: Float?): Int? {
        if (negThreshold == null || !negThreshold.isFinite()) return null
        return hardPositives.count { it != null && it.isFinite() && it > negThreshold }
    }

    /** Nearest-rank percentile in `[0, 1]` over finite millisecond samples. */
    fun percentileMs(samplesMs: List<Double>, p: Double): Double? {
        require(p in 0.0..1.0) { "Percentile must be in [0, 1]" }
        val sorted = samplesMs.filter { it.isFinite() && it >= 0.0 }.sorted()
        if (sorted.isEmpty()) return null
        val index = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size) - 1
        return sorted[index]
    }

    fun summarize(
        observations: List<Whole1PairObservation>,
        s1Ms: List<Double>,
        s2Ms: List<Double>,
        s3Ms: List<Double>,
        cropBFound: Int,
        cropBTotal: Int,
        stopReason: String,
        fullRecordRef: String? = null
    ): Whole1Summary {
        val posObs = observations.filter { it.positive }
        val negObs = observations.filter { !it.positive }
        val hardObs = posObs.filter { it.hardPositive }

        fun signalSummary(pick: (Whole1PairObservation) -> Float?, ms: List<Double>): Whole1SignalSummary {
            val posScores = posObs.mapNotNull(pick)
            val negScores = negObs.mapNotNull(pick)
            val auc = rocAuc(posScores, negScores)
            val thr = negOnePercentThreshold(negScores)
            val rescued = countRescued(hardObs.map(pick), thr)
            return Whole1SignalSummary(
                auc = auc,
                rescued = rescued,
                hardPos = hardObs.size,
                p50Ms = percentileMs(ms, 0.50),
                p95Ms = percentileMs(ms, 0.95)
            )
        }

        return Whole1Summary(
            pos = posObs.size,
            neg = negObs.size,
            hardPos = hardObs.size,
            s1 = signalSummary({ it.s1 }, s1Ms),
            s2 = signalSummary({ it.s2 }, s2Ms),
            s3 = signalSummary({ it.s3 }, s3Ms),
            cropBFound = cropBFound.coerceAtLeast(0),
            cropBTotal = cropBTotal.coerceAtLeast(0),
            stopReason = sanitizeStopReason(stopReason),
            fullRecordRef = fullRecordRef?.trim()?.takeIf { it.isNotEmpty() }?.let(::sanitizeSingleLine)
        )
    }

    fun empty(stopReason: String, fullRecordRef: String? = null): Whole1Summary = summarize(
        observations = emptyList(),
        s1Ms = emptyList(),
        s2Ms = emptyList(),
        s3Ms = emptyList(),
        cropBFound = 0,
        cropBTotal = 0,
        stopReason = stopReason,
        fullRecordRef = fullRecordRef
    )

    /**
     * Formats the exact single-line `whole1:` diagnostics record:
     * `whole1: v=1 pos=… neg=… hard_pos=… | S1 auc=… S2 auc=… S3 auc=… | at neg-1%: S1 rescued=…/hard_pos S2 … S3 … | crop_b_found=… | ms p50/p95 S1 … S2 … S3 … | stop=<exact reason>`
     */
    fun formatLine(s: Whole1Summary): String {
        fun fmtAuc(v: Double?): String = if (v == null || !v.isFinite()) "na"
        else String.format(Locale.US, "%.3f", v)

        fun fmtRescued(sig: Whole1SignalSummary): String =
            "${sig.rescued?.toString() ?: "na"}/${sig.hardPos}"

        fun fmtMs(sig: Whole1SignalSummary): String {
            val p50 = sig.p50Ms?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f", it) } ?: "na"
            val p95 = sig.p95Ms?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f", it) } ?: "na"
            return "$p50/$p95"
        }

        return buildString(256) {
            append("whole1: v=").append(VERSION)
            append(" pos=").append(s.pos)
            append(" neg=").append(s.neg)
            append(" hard_pos=").append(s.hardPos)
            append(" | S1 auc=").append(fmtAuc(s.s1.auc))
            append(" S2 auc=").append(fmtAuc(s.s2.auc))
            append(" S3 auc=").append(fmtAuc(s.s3.auc))
            append(" | at neg-1%: S1 rescued=").append(fmtRescued(s.s1))
            append(" S2 rescued=").append(fmtRescued(s.s2))
            append(" S3 rescued=").append(fmtRescued(s.s3))
            append(" | crop_b_found=").append(s.cropBFound).append('/').append(s.cropBTotal)
            append(" | ms p50/p95 S1 ").append(fmtMs(s.s1))
            append(" S2 ").append(fmtMs(s.s2))
            append(" S3 ").append(fmtMs(s.s3))
            append(" | stop=").append(formatStopReason(s.stopReason, s.fullRecordRef))
        }
    }

    /**
     * Preserves full multiline diagnostic text (including non-ASCII Unicode details and stack traces),
     * omitting only embedded filesystem paths or content URIs and non-whitespace control characters.
     */
    fun sanitizeMultilineRecord(raw: String): String {
        val noPaths = PATH_OR_URI.replace(raw, "<path>")
        return buildString(noPaths.length) {
            for (ch in noPaths) {
                append(
                    if (ch == '\n' || ch == '\r' || ch == '\t' || !Character.isISOControl(ch)) ch
                    else ' '
                )
            }
        }
    }

    /**
     * Collapses newlines and control characters to a single line while preserving all printable
     * Unicode characters (never ASCII-only) and stripping only embedded filesystem paths / URIs.
     * Never truncates.
     */
    fun sanitizeSingleLine(raw: String): String {
        val noPaths = PATH_OR_URI.replace(raw, "<path>")
        return buildString(noPaths.length) {
            var prevSpace = false
            for (ch in noPaths) {
                val out = if (ch == '\r' || ch == '\n' || ch == '\t' || Character.isISOControl(ch)) ' ' else ch
                if (out == ' ') {
                    if (!prevSpace) {
                        append(' ')
                        prevSpace = true
                    }
                } else {
                    append(out)
                    prevSpace = false
                }
            }
        }.trim()
    }

    /**
     * Preserves the full exact stop reason on a single line (including non-ASCII error details,
     * never truncating and never swapping for a generic label), stripping only embedded filesystem
     * paths or content URIs.
     */
    fun sanitizeStopReason(raw: String): String {
        val cleaned = sanitizeSingleLine(raw)
        require(cleaned.isNotEmpty()) { "Stop reason must not be blank" }
        return cleaned
    }

    /**
     * Formats the `stop=` value for the single-line `whole1:` export.
     *
     * - When [fullRecordRef] is null, never truncates (the export is the only copy).
     * - When [fullRecordRef] points to a persisted full diagnostic record, appends `[full=<ref>]`,
     *   and if [raw] exceeds [maxExportChars], marks the shortened copy with its original length
     *   and pointer to the full record.
     */
    fun formatStopReason(
        raw: String,
        fullRecordRef: String? = null,
        maxExportChars: Int = EXPORT_STOP_MAX_CHARS
    ): String {
        val cleaned = sanitizeStopReason(raw)
        val ref = fullRecordRef?.trim()?.takeIf { it.isNotEmpty() }?.let(::sanitizeSingleLine)
            ?: return cleaned
        val pointer = "[full=$ref]"
        if (cleaned.length <= maxExportChars) {
            return "$cleaned $pointer"
        }
        val marker = "... [truncated ${cleaned.length}c; full=$ref]"
        val prefixLen = (maxExportChars - marker.length).coerceAtLeast(32)
        var cut = prefixLen.coerceAtMost(cleaned.length)
        if (cut > 0 && cut < cleaned.length && Character.isHighSurrogate(cleaned[cut - 1])) {
            cut--
        }
        return cleaned.substring(0, cut).trimEnd() + marker
    }

    private class ScoredLabel(val score: Float, val positive: Boolean)
}
