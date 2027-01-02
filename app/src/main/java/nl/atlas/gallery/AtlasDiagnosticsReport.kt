package nl.atlas.gallery

import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase

/**
 * #45: the only representation permitted across the diagnostics export boundary.
 * Strings arriving from Android, SQLite or media code are UNTRUSTED. This formatter
 * emits only explicit labels, nonnegative numbers, booleans and fixed vocabularies.
 * It must never append a URI, path, media name, error message or identity.
 * One exception (#2324): Android's description and thread dump of an ANR are copied line by line
 * through [withoutPrivateText], because no fixed vocabulary can say which code froze.
 */
internal data class AtlasScanDiagnostic(
    val durationMs: Long,
    val rows: Int?,
    val reused: Int?,
    val heapUsedBytes: Long,
    val heapLimitBytes: Long,
    val outcome: String,
    /** #2575: who asked ([GalleryScanAsk.code]), joined by "+". */
    val asked: String? = null,
    /** `checkpoint`: only what changed was read in full; `every_photo`. */
    val from: String? = null,
    /** Why every photo was read. */
    val because: String? = null,
    /** Why the delta before this scan gave up. */
    val deltaGaveUp: String? = null,
    /** The scan's own failure. */
    val failure: String? = null
)

/** The kind of failure; its own words are in [AtlasScanDiagnostic.failure]. */
internal fun atlasScanFailureOutcome(error: Throwable): String = when (error) {
    is GalleryProviderSnapshotChanged -> "SNAPSHOT_CHANGED"
    is OutOfMemoryError, is GalleryScanOutOfMemory -> "OUT_OF_MEMORY"
    is java.util.concurrent.CancellationException -> "CANCELLED"
    is SecurityException -> "PERMISSION_DENIED"
    else -> "FAILED"
}

internal data class AtlasWorkDiagnostic(
    val state: String,
    val attempts: Int?,
    val stopReason: Int?
)

internal data class AtlasProcessExitDiagnostic(
    val reason: Int,
    val pssKb: Long,
    val rssKb: Long,
    val timestampMillis: Long? = null,
    /** The version that was running, which the process noted itself; null for an older process. */
    val version: String? = null,
    val importance: Int? = null,
    /** Android's own words and thread dump, only for an ANR. */
    val description: String? = null,
    val trace: String? = null,
    /** Why there is no [trace]. */
    val traceMissing: String? = null
)

internal data class AtlasDiagnosticsSnapshot(
    val version: String = "unknown",
    val build: Long = 0,
    val androidApi: Int = 0,
    val deviceModel: String = "unknown",
    val memoryClassMb: Int = 0,
    val heapUsedBytes: Long = 0,
    val heapLimitBytes: Long = 0,
    val freeStorageBytes: Long = 0,
    /** Null: this process has no published library (a background run), never reported as 0. */
    val images: Int? = 0,
    val videos: Int? = 0,
    val mediaStoreImages: Int? = null,
    val mediaStoreVideos: Int? = null,
    val volumes: Int? = 0,
    val folders: Int? = 0,
    val photoAccess: String = "NONE",
    val peoplePhase: String = "UNAVAILABLE",
    val peopleEligible: Int? = null,
    val peopleProcessed: Int? = null,
    val peopleFaces: Int? = null,
    val peopleClusters: Int? = null,
    val peopleDirty: Boolean? = null,
    val peoplePending: Int? = null,
    val peopleOptIn: Boolean? = null,
    val lastPublicationMs: Long? = null,
    val publicationDurationMs: Long? = null,
    /** #2380: whether that was a few new faces or every one, and why: numbers and fixed words. */
    val publicationWay: String? = null,
    /** #1546: the last long People step, kept across process death. */
    val peopleStep: PeopleStepRecord? = null,
    /** #2157: People home served vs rebuilt and visual-count times, numbers only. */
    val peopleReads: PeopleReadStats.Snapshot? = null,
    /** TABLE-1 (#2413): the gatherings Stories last looked for; null before it was open. */
    val tableYears: TableYearsCounts.Last? = null,
    /** SWAP-L1 (#1531): Swap person step timings by [PerformanceAggregates.SWAP_KEYS] key. */
    val swapTimings: Map<String, PerformanceAggregates.Summary> = emptyMap(),
    val visualOptIn: Boolean? = null,
    val visualDone: Int? = null,
    val visualTotal: Int? = null,
    val visualSkipped: Int? = null,
    val visualModelPresent: Boolean? = null,
    val visualModelVerified: Boolean? = null,
    /** SPEED-TEST-4 (#2192): per-model visual indexing throughput from actual indexed counts and elapsed time. */
    val visualThroughput: List<VisualModelThroughput> = emptyList(),
    /** #2726: who made the copy a scene search reads, the scan or the search, and how long it took. */
    val searchCopy: String? = null,
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val thermalStatus: Int? = null,
    val powerSave: Boolean? = null,
    val batteryExempt: Boolean? = null,
    val fileBytes: Map<String, Long?> = emptyMap(),
    /** #2630: what charging made of the sharp copies, numbers and fixed words. */
    val sharpFill: String? = null,
    val work: Map<String, AtlasWorkDiagnostic> = emptyMap(),
    /** #2610: when each stretch of the background scan began, and what it did; newest first. */
    val backgroundScans: List<Pair<java.time.Instant, String>> = emptyList(),
    val lastCrash: String? = null,
    val exits: List<AtlasProcessExitDiagnostic> = emptyList(),
    /** #2689: [nl.atlas.gallery.featureperf.WaitLog.lines]. */
    val waits: List<Pair<String, String>> = emptyList(),
    /** #2689: [WorkingThreads.now]. */
    val workingThreads: List<String> = emptyList(),
    val scans: List<AtlasScanDiagnostic> = emptyList(),
    val logLines: List<String> = emptyList(),
    val nearbySound: NearbySoundCount? = null
)

/** `ApplicationExitInfo.REASON_ANR`. */
internal const val ANR_EXIT = 6
private val VERSION = Regex("[0-9]+(?:\\.[0-9]+){1,5}(?:-[0-9]+)?")
private val DEVICE = Regex("(?:SM-[A-Z0-9]{3,12}|Pixel [0-9]{1,2}[a-z]?(?: Pro| XL)?|sdk_gphone[0-9]{1,2}(?:_[a-z0-9]+)*)")
private val PHASES = FaceDiscoveryPhase.entries.mapTo(HashSet()) { it.name }
private val ACCESS = setOf("NONE", "FULL", "SELECTED", "PARTIAL")
private val OUTCOMES = setOf("SUCCESS", "FAILED", "SNAPSHOT_CHANGED", "OUT_OF_MEMORY",
    "CANCELLED", "SUPERSEDED", "PROVIDER_ERROR", "PERMISSION_DENIED")
private val SCAN_ASKS = GalleryScanAsk.entries.mapTo(HashSet()) { it.code }
private val SCAN_FROM = setOf("checkpoint", "every_photo")
private val STATES = setOf("ENQUEUED", "RUNNING", "SUCCEEDED", "FAILED", "BLOCKED", "CANCELLED")
private val CRASH_TIME = Regex("(?m)^Time: (\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?Z)$")
private val CRASH_VERSION = Regex("(?m)^Version: ([A-Za-z0-9_.-]{1,64})$")
private val CRASH_EXCEPTION = Regex(
    "(?m)^Exception: (java\\.lang\\.(?:OutOfMemoryError|IllegalStateException|" +
        "IllegalArgumentException|NullPointerException|RuntimeException|" +
        "SecurityException|ArrayIndexOutOfBoundsException)|OtherThrowable)$")
private val LOG_KEYS = setOf("rows", "reused", "elapsed_ms", "duration_ms", "heap_used",
    "heap_limit", "processed", "eligible", "faces", "clusters", "pending", "skipped",
    "done", "total", "attempts", "outcome", "phase", "state")
private val LOG_TAGS = setOf("ATLAS_SCAN", "ATLAS_PEOPLE", "ATLAS_VISUAL", "ATLAS_WORK")
private val LOG_ENUMS = OUTCOMES + PHASES + STATES

internal fun safeLog(raw: String): String? {
    val fields = raw.split(' ')
    if (fields.size !in 2..12 || fields.first() !in LOG_TAGS) return null
    for (field in fields.drop(1)) {
        val kv = field.split('=', limit = 2)
        if (kv.size != 2 || kv[0] !in LOG_KEYS) return null
        val value = kv[1]
        if (value.toLongOrNull() == null && value !in LOG_ENUMS) return null
    }
    return raw.takeIf { it.length <= 240 }
}

/**
 * #2575: the whole record of a look for changes that failed or had to start over: class, message, causes and
 * where it happened. Atlas' own refusals say everything in their words, so they need no trace.
 */
internal fun scanFailure(failure: Throwable): String =
    if (failure.cause == null && (failure is GalleryDeltaUnavailable || failure is GalleryProviderSnapshotChanged))
        failure.javaClass.name + failure.message?.let { ": $it" }.orEmpty()
    else failure.stackTraceToString().trimEnd()

/** [record] line by line; an address, a path or a photo's file name is replaced where it stood, and nothing else. */
internal fun withoutPrivateLines(record: String): List<String> = record.lines().map(::withoutPrivateText)

private val STEP_FAILURE = Regex("[A-Za-z0-9_.$]{1,120}(?:: [ -~]{0,400})?")

/**
 * #1546: the raw exception class and message of a failed People step. Our own
 * failures carry fixed messages and SQLite's carry codes, never row values.
 * #45 still holds for this export: a message with a path or URI, or one that
 * is not a single printable line, is withheld, and the line says exactly that
 * (the full message stays in the ATLAS_FACE logcat line on the phone).
 */
internal fun stepFailure(raw: String?): String {
    if (raw == null) return "none"
    val type = raw.substringBefore(": ")
    if (!STEP_FAILURE.matches(raw)) return if (Regex("[A-Za-z0-9_.$]{1,120}").matches(type))
        "$type: message withheld (not one printable line, ${raw.length} chars)"
        else "withheld (not an exception line, ${raw.length} chars)"
    if ('/' in raw || '\\' in raw) return "$type: message withheld (contains a path or URI)"
    return raw
}

private fun code(value: String?, allowed: Set<String>): String =
    value?.takeIf { it in allowed } ?: "unknown"
private fun count(value: Number?): String {
    if (value == null) return "unavailable"
    if (value is Double && !value.isFinite()) return "unavailable"
    if (value is Float && !value.isFinite()) return "unavailable"
    return value.toLong().takeIf { it >= 0L }?.toString() ?: "unavailable"
}
private fun yesNo(value: Boolean?): String = when (value) {
    true -> "yes"
    false -> "no"
    null -> "unavailable"
}

// The grouping fast path deliberately omits progress while the writer is busy.
private fun progressOmitted(phase: String, eligible: Int?): Boolean =
    phase == FaceDiscoveryPhase.GROUPING.name && eligible == 0

private fun validSwapSummary(summary: PerformanceAggregates.Summary?): Boolean {
    if (summary == null || summary.count <= 0) return false
    val p50 = summary.p50 ?: return false
    val p90 = summary.p90 ?: return false
    val max = summary.max ?: return false
    return p50.isFinite() && p50 >= 0.0 && p90.isFinite() && p90 >= 0.0 &&
        max.isFinite() && max >= 0.0
}

private fun formatVisualThroughput(
    s: AtlasDiagnosticsSnapshot,
    line: (String, String) -> Unit
) {
    if (s.visualOptIn == false) {
        line("Visual indexing throughput", "unavailable (visual indexing opted out)")
        return
    }
    if (s.visualThroughput.isEmpty()) {
        val reason = when {
            s.photoAccess !in setOf("FULL", "SELECTED", "PARTIAL") ->
                "unavailable (no photo access)"
            s.visualModelPresent == false ->
                "unavailable (visual model not present)"
            s.visualModelVerified == false ->
                "unavailable (visual model not verified)"
            s.visualDone != null && s.visualTotal != null && s.visualTotal > 0 &&
                s.visualDone >= s.visualTotal ->
                "no samples (visual index complete; no batches ran this session)"
            else ->
                "no samples (no visual indexing batches completed this session)"
        }
        line("Visual indexing throughput", reason)
        return
    }
    val valid = ArrayList<VisualModelThroughput>(s.visualThroughput.size)
    var withheld = 0
    for (entry in s.visualThroughput) {
        if (VISUAL_MODEL_ID.matches(entry.modelVersion)) valid += entry else withheld++
    }
    if (valid.isEmpty()) {
        val word = if (withheld == 1) "identifier" else "identifiers"
        line("Visual indexing throughput", "unavailable ($withheld invalid model $word withheld)")
        return
    }
    for (entry in valid.sortedBy { it.modelVersion }) {
        line("Visual indexing throughput (${entry.modelVersion})", entry.formatValue())
    }
    if (withheld > 0) {
        line("Visual indexing throughput invalid entries withheld", withheld.toString())
    }
}

internal fun formatAtlasDiagnostics(s: AtlasDiagnosticsSnapshot): String = buildString(4096) {
    fun line(name: String, value: String) {
        append(name).append(": ").append(value).append('\n')
    }
    append("ATLAS diagnostics v2 (aggregate-only)\n")
    line("Version", s.version.takeIf(VERSION::matches) ?: "unknown")
    line("Build", count(s.build))
    line("Android API", count(s.androidApi))
    line("Device model", s.deviceModel.takeIf(DEVICE::matches) ?: "unknown")
    line("Heap memory class MiB", count(s.memoryClassMb))
    line("Heap used bytes", count(s.heapUsedBytes))
    line("Heap limit bytes", count(s.heapLimitBytes))
    line("Free storage bytes", count(s.freeStorageBytes))
    line("Images", count(s.images))
    line("Videos", count(s.videos))
    s.nearbySound?.let { n ->
        line("Nearby sound (5 min, 100 m)", "${count(n.nearby)}/${count(n.photos)}" +
            " unknown=${count(n.unknown)} time_only=${count(n.byTime)} time_unknown=${count(n.timeUnknown)}" +
            " photos_without_place=${count(n.photosWithoutPlace)} photos_unreadable=${count(n.photoReadFailures)}" +
            " videos_without_place=${count(n.videosWithoutPlace)} videos_unreadable=${count(n.unreadable)}" +
            " no_location_permission=${if (n.noPermission) 1 else 0}" +
            " videos_read=${count(n.read)}/${count(n.candidates)} timed_out=${if (n.timedOut) 1 else 0}")
    }
    val published = if (s.images != null && s.videos != null) s.images.toLong() + s.videos else null
    line("Published library items", count(published))
    line("MediaStore images", count(s.mediaStoreImages))
    line("MediaStore videos", count(s.mediaStoreVideos))
    line("MediaStore items", if (s.mediaStoreImages != null && s.mediaStoreVideos != null)
        count(s.mediaStoreImages.toLong() + s.mediaStoreVideos) else "unavailable")
    line("Library minus MediaStore", if (published != null && s.mediaStoreImages != null && s.mediaStoreVideos != null)
        (published - s.mediaStoreImages - s.mediaStoreVideos).toString()
        else "unavailable")
    line("Volumes", count(s.volumes))
    line("Folders", count(s.folders))
    line("Photo access", code(s.photoAccess, ACCESS))
    line("People phase", code(s.peoplePhase, PHASES))
    val omitted = progressOmitted(s.peoplePhase, s.peopleEligible)
    line("People eligible", count(s.peopleEligible.takeUnless { omitted }))
    line("People processed", count(s.peopleProcessed.takeUnless { omitted }))
    line("People faces", count(s.peopleFaces))
    line("People clusters", count(s.peopleClusters))
    line("People dirty", yesNo(s.peopleDirty))
    line("People pending", count(s.peoplePending))
    line("People opted in", yesNo(s.peopleOptIn))
    line("Last People publication epoch ms", count(s.lastPublicationMs))
    line("Last People publication duration ms", count(s.publicationDurationMs))
    line("Last People publication placed", s.publicationWay ?: "unavailable")
    // #1546: a STARTED step with no later DONE/FAILED was cut off by process death.
    line("People last step", code(s.peopleStep?.step, PeopleStepRecord.STEPS))
    line("People last step state", code(s.peopleStep?.state, PeopleStepRecord.STATES))
    line("People last step epoch ms", count(s.peopleStep?.atMs))
    line("People last step duration ms", count(s.peopleStep?.durationMs))
    line("People last step failure", stepFailure(s.peopleStep?.failure))
    line("People reads this session", s.peopleReads?.line() ?: "not read")
    line("Gatherings through the years", TableYearsCounts.line(s.tableYears))
    // SWAP-L1 (#1531) & SPEED-TEST-4 (#2192): p50 / p90 / max in ms, then sample count; numbers only.
    val anySwapRecorded = PerformanceAggregates.SWAP_KEYS.any { key ->
        validSwapSummary(s.swapTimings[key])
    }
    for (key in PerformanceAggregates.SWAP_KEYS) {
        val t = s.swapTimings[key]
        line("Swap person $key", when {
            t == null || t.count <= 0 ->
                if (anySwapRecorded) "no samples (phase not reached)"
                else "no samples (not run in this version)"
            !validSwapSummary(t) -> "unavailable (invalid timing summary)"
            else -> "p50 ${count(t.p50)} · p90 ${count(t.p90)} · max ${count(t.max)} · ${t.count} samples"
        })
    }
    line("Visual opted in", yesNo(s.visualOptIn))
    line("Visual done", count(s.visualDone))
    line("Visual total", count(s.visualTotal))
    line("Visual skipped", count(s.visualSkipped))
    line("Visual model present", yesNo(s.visualModelPresent))
    line("Visual model verified", yesNo(s.visualModelVerified))
    formatVisualThroughput(s, ::line)
    line("Scene search copy", s.searchCopy ?: "unavailable")
    line("Battery percent", s.batteryPercent?.takeIf { it in 0..100 }?.toString() ?: "unavailable")
    line("Charging", yesNo(s.charging))
    line("Thermal status", count(s.thermalStatus))
    line("Power save", yesNo(s.powerSave))
    line("Battery optimisation exempt", yesNo(s.batteryExempt))
    for ((key, label) in listOf(
        "people" to "People database bytes", "face" to "Face database bytes",
        "visual" to "Visual database bytes", "curation" to "Curation database bytes",
        "thumbnail" to "Thumbnail cache bytes", "thumbnail files" to "Thumbnail cache files", "sharp" to "Sharp thumbnail cache bytes",
        "inventory" to "Inventory cache bytes"
    )) line(label, count(s.fileBytes[key]))
    line("Sharp thumbnails while charging", s.sharpFill ?: "none made yet")
    for (key in listOf("people", "thumbnail", "visual")) {
        val work = s.work[key]
        line("Background $key", work?.let { code(it.state, STATES) } ?: "unavailable")
        line("Background $key attempts", count(work?.attempts))
        line("Background $key stop reason code", count(work?.stopReason))
    }
    if (s.backgroundScans.isEmpty()) line("Background scan", "none since this record began")
    for ((at, what) in s.backgroundScans) line("Background scan $at", what)
    if (s.waits.isEmpty()) line("Waiting in normal use", "none since this record began")
    for ((name, what) in s.waits) line(name, what)
    line("At work while this was written", if (s.workingThreads.isEmpty()) "nothing in Atlas" else "these threads")
    s.workingThreads.forEach { append("    ").append(it.trim()).append('\n') }
    // Never copy the stored report verbatim. Even a corrupted/app-modified file
    // cannot smuggle its free-text message into an export: every line has to be in the
    // form Atlas writes (#2349).
    line("Last crash recorded", yesNo(s.lastCrash != null))
    // Historical crash metadata must not be mistaken for this build's failure.
    line("Crash time", s.lastCrash?.let { CRASH_TIME.find(it)?.groupValues?.get(1) }
        ?: "unavailable")
    line("Crash version", s.lastCrash?.let { CRASH_VERSION.find(it)?.groupValues?.get(1) }
        ?.takeIf(VERSION::matches) ?: "unavailable")
    line("Crash exception", s.lastCrash?.let { CRASH_EXCEPTION.find(it)?.groupValues?.get(1) }
        ?: "unavailable")
    s.lastCrash?.let(CrashRecordLines::exported)?.forEach { append("Crash record | ").append(it).append('\n') }
    for (exit in s.exits) {
        append("Process exit: reason=").append(count(exit.reason))
            .append(" (").append(processExitReasonName(exit.reason)).append(')')
            .append(" time=").append(exit.timestampMillis?.let(java.time.Instant::ofEpochMilli) ?: "unavailable")
            .append(" version=").append(exit.version?.takeIf(VERSION::matches) ?: "not_recorded")
            .append(" importance=").append(count(exit.importance))
            .append(" pss_kb=").append(count(exit.pssKb))
            .append(" rss_kb=").append(count(exit.rssKb)).append('\n')
        if (exit.reason != ANR_EXIT) continue
        line("  Description", exit.description?.lines()?.joinToString(" / ", transform = ::withoutPrivateText)
            ?: "none from Android")
        val trace = exit.trace?.let(::anrTraceLines)
        line("  Threads", if (trace == null) exit.traceMissing ?: "unavailable"
            else "main in full, others by their first frames and every Atlas frame")
        trace?.forEach { append("    ").append(it).append('\n') }
    }
    if (s.scans.isEmpty()) line("Scan history", "unavailable")
    for (scan in s.scans.takeLast(20)) {
        append("Scan: elapsed_ms=").append(count(scan.durationMs))
            .append(" rows=").append(count(scan.rows))
            .append(" reused=").append(count(scan.reused))
            .append(" heap_used=").append(count(scan.heapUsedBytes))
            .append(" heap_limit=").append(count(scan.heapLimitBytes))
            .append(" outcome=").append(code(scan.outcome, OUTCOMES))
        scan.asked?.let { asked ->
            append(" asked=").append(asked.split('+').joinToString("+") { code(it, SCAN_ASKS) })
        }
        scan.from?.let { append(" from=").append(code(it, SCAN_FROM)) }
        append('\n')
        fun record(name: String, text: String?) {
            val lines = withoutPrivateLines(text ?: return)
            line("  $name", lines.first())
            lines.drop(1).forEach { append("    ").append(it.trim()).append('\n') }
        }
        record("Delta gave up", scan.deltaGaveUp)
        record("Every photo because", scan.because)
        record("Failure", scan.failure)
    }
    if (s.logLines.isEmpty()) line("ATLAS log ring", "unavailable")
    s.logLines.takeLast(500).mapNotNull(::safeLog).forEach {
        line("Log", it)
    }
}


/**
 * In-process ring: only aggregate events published while this process is alive.
 * This cannot recover historical logcat or previous-process scans; those remain
 * explicitly unavailable after restart. No persisted identifiers or media data.
 */
internal object AtlasDiagnosticsRing {
    private val lock = Any()
    private val history = ArrayDeque<AtlasScanDiagnostic>()
    private val lines = ArrayDeque<String>()

    fun scan(
        durationMs: Long, rows: Int?, outcome: String, reused: Int? = null,
        asked: String? = null, from: String? = null, because: String? = null,
        deltaGaveUp: String? = null, failure: String? = null
    ) {
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0)
        val limit = runtime.maxMemory()
        val safeOutcome = code(outcome, OUTCOMES)
        val event = AtlasScanDiagnostic(durationMs.coerceAtLeast(0), rows?.takeIf { it >= 0 },
            reused?.takeIf { it >= 0 }, used, limit, safeOutcome,
            asked?.takeIf { it.isNotEmpty() }, from, because, deltaGaveUp, failure)
        synchronized(lock) {
            history.addLast(event)
            while (history.size > 20) history.removeFirst()
            appendLog("ATLAS_SCAN elapsed_ms=" + event.durationMs +
                (event.rows?.let { " rows=" + it } ?: "") +
                (event.reused?.let { " reused=" + it } ?: "") + " heap_used=" + used +
                " heap_limit=" + limit + " outcome=" + safeOutcome)
        }
    }

    fun people(phase: String, processed: Int, eligible: Int) {
        synchronized(lock) {
            val label = "ATLAS_PEOPLE phase=" + code(phase, PHASES)
            appendLog(if (progressOmitted(phase, eligible)) label else
                "$label processed=${processed.coerceAtLeast(0)} eligible=${eligible.coerceAtLeast(0)}")
        }
    }

    // Called only under lock. No raw message can pass the safeLog grammar.
    private fun appendLog(line: String) {
        safeLog(line)?.let {
            lines.addLast(it)
            while (lines.size > 500) lines.removeFirst()
        }
    }
    fun scans(): List<AtlasScanDiagnostic> = synchronized(lock) { history.toList() }
    fun logs(): List<String> = synchronized(lock) { lines.toList() }
}
