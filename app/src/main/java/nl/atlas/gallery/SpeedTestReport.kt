package nl.atlas.gallery

import java.util.Locale
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.FrameStats

/**
 * BENCH-PHONE-0: the "Run speed test" report. Pure Kotlin so JVM tests pin the
 * wording and the stats. The report carries numbers only: step labels are
 * fixed strings from [SpeedTestSteps], never a name, path, URI or search text.
 */
internal object SpeedTestReport {
    // v3: on-screen steps first, published membership instead of a forced in-memory rebuild.
    // v4: scene search steps, background note, start/end conditions, frame cadence and janky stages (#2156).
    const val VERSION = 4
    const val HEADER = "ATLAS speed test v$VERSION (numbers only)"

    /** One finished step: wall-clock ms per round, items handled per round, or why it did not run. */
    data class Result(
        val id: String,
        val label: String,
        val roundsMs: List<Double>,
        val items: Int? = null,
        val skipped: String? = null,
        /** Whole record (class, message, trace) of the error that stopped the step. */
        val failed: String? = null,
        /** Photos the step could not read, over all its rounds; [firstMiss] is the first one's whole record. */
        val missed: Int = 0,
        val firstMiss: String? = null,
        /** A smoothness journey's frame numbers (FEEL-1-PHONE #1861) instead of timed rounds. */
        val frames: FrameStats? = null,
        /** What the numbers alone don't say about how the step ran. */
        val note: String? = null,
        /** The full trace of a discarded scan, even if its replacement succeeded. */
        val retried: String? = null,
        val fallback: String? = null
    ) {
        /** Skipped steps keep their reason only; a measured step gains what ran beside it. */
        fun withBackground(before: String, after: String): Result =
            if (skipped != null || frames != null) this
            else copy(note = listOfNotNull(note, backgroundNote(before, after)).joinToString("; "))
    }

    data class Stats(val min: Double, val median: Double, val max: Double)

    fun stats(values: List<Double>): Stats? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
        return Stats(sorted.first(), median, sorted.last())
    }

    /** A zero scan result is never substituted for a failed or skipped library read. */
    fun inventoryComparison(published: Int, scanned: Int?): String =
        "$published published / ${scanned?.toString() ?: "unavailable"} scanned" +
            (scanned?.let { " (difference ${it - published})" } ?: "")

    /** Snapshot values only: no People identifiers, grant epochs or media paths. */
    fun peopleSkipReason(reason: String, phase: String, optedIn: Boolean,
                         scopePresent: Boolean, backgroundAttempts: Int?,
                         lastStep: String? = null): String =
        "$reason; phase=$phase; opted_in=$optedIn; scope_present=$scopePresent; " +
            "background_attempts=${backgroundAttempts?.toString() ?: "unavailable"}" +
            (lastStep?.let { "; last_step=$it" } ?: "")

    /**
     * The People step record as `step/STATE`, with its age and duration when
     * known, e.g. `restage/STARTED age=95 s` or `restage/DONE age=46800 s took=256 s`.
     * Fixed step and state codes only.
     */
    fun peopleStep(step: String, state: String, atMs: Long, nowMs: Long, durationMs: Long?): String =
        "$step/$state age=${((nowMs - atMs).coerceAtLeast(0L)) / 1000} s" +
            (durationMs?.let { " took=${it / 1000} s" } ?: "")

    fun ms(value: Double): String = when {
        value >= 10_000.0 -> String.format(Locale.US, "%.1f s", value / 1000.0)
        value >= 10.0 -> String.format(Locale.US, "%.0f ms", value)
        else -> String.format(Locale.US, "%.1f ms", value)
    }

    /** SPEED-TEST-4 (#2156): background work seen at a timed step's start and end. */
    fun backgroundNote(before: String, after: String): String =
        if (before == after) "background: $before" else "background: $before, then $after"

    fun roundNote(index: Int, before: String, after: String) =
        "round $index " + backgroundNote(before, after)

    /** One line per step. Only successful rounds contribute timings and item counts. */
    fun line(r: Result): String {
        val head = "${r.id} · ${r.label}: "
        if (r.skipped != null && r.roundsMs.isEmpty()) return head + "skipped (${r.skipped})" +
            (r.note?.let { " · $it" } ?: "")
        r.frames?.let { return head + FrameStats.line(it) + (r.note?.let { n -> " · $n" } ?: "") }
        val s = stats(r.roundsMs)
        val body = if (s == null) "no samples (${if (r.failed != null) "step failed" else "stopped before completion"})" else buildString {
            append("median ").append(ms(s.median))
            if (r.roundsMs.size > 1) append(" (min ").append(ms(s.min)).append(", max ").append(ms(s.max)).append(')')
            append(" · ").append(r.roundsMs.size).append(if (r.roundsMs.size == 1) " round" else " rounds")
            r.items?.let { append(" · ").append(it).append(" items") }
        }
        return head + body + (r.note?.let { " · $it" } ?: "") +
            (if (r.retried != null) " · retried after a library change (see Problems)" else "") +
            (if (r.missed > 0) " · ${r.missed} not read (see Problems)" else "") +
            (r.failed?.let { " · stopped: " + it.lineSequence().first() + " (see Problems)" } ?: "")
    }

    /** Whole records of every failure, after the table, so the lines stay short. */
    fun problems(results: List<Result>): String? {
        val parts = results.flatMap { r ->
            listOfNotNull(r.fallback?.let { "${r.id} delta unavailable:\n$it" },
                r.retried?.let { "${r.id} discarded scan before retry:\n${it.trimEnd()}" },
                r.failed?.let { "${r.id} stopped:\n${it.trimEnd()}" },
                r.firstMiss?.let { "${r.id} first of ${r.missed} not read:\n${it.trimEnd()}" })
        }
        return if (parts.isEmpty()) null else "Problems\n" + parts.joinToString("\n\n")
    }

    /**
     * The full paste: header, context lines (app version, device, library size),
     * one line per step, then the existing passive Performance rows and the
     * aggregate diagnostics block, so one Copy carries everything.
     */
    fun format(
        context: List<Pair<String, String>>,
        results: List<Result>,
        cancelled: Boolean,
        totalMs: Double,
        passive: List<PerformanceReport.Row> = emptyList(),
        diagnostics: String? = null
    ): String = buildString {
        append(HEADER).append('\n')
        context.forEach { (k, v) -> append(k).append(": ").append(v).append('\n') }
        append("Total: ").append(ms(totalMs)).append(if (cancelled) " (cancelled)" else "").append('\n')
        append('\n')
        results.forEach {
            append(line(it))
            if (it.skipped != null) {
                if (it.roundsMs.isEmpty()) append(" · no samples")
                else append(" · remaining rounds skipped (").append(it.skipped).append(')')
            }
            append('\n')
        }
        problems(results)?.let { append('\n').append(it).append('\n') }
        if (passive.isNotEmpty()) {
            append("\nRecorded while using the app\n")
            passive.forEach { append(it.label).append(": ").append(it.value).append('\n') }
        }
        if (diagnostics != null) append('\n').append(diagnostics.trimEnd()).append('\n')
    }
}

/** Fixed step ids and labels, in run order. The ids are stable across builds so reports compare. */
internal object SpeedTestSteps {
    const val LIBRARY = "library_read"
    const val INCREMENTAL_RELOAD = "library_incremental_reload"
    const val REFRESH = "library_refresh"
    const val SIMILAR = "find_similar"
    const val VIDEO = "video_first_frame"
    const val SEARCH = "search_year"
    const val THUMBS = "thumbnails"
    const val FULL_PHOTO = "full_photo"
    const val PEOPLE_READY = "people_ready"
    const val PEOPLE_STATUS = "people_status"
    const val PEOPLE_MEMBERSHIP = "people_membership"
    const val PERSON_OPEN = "person_open"
    const val PHOTO_PEOPLE = "photo_people"
    const val SWAP_REFS = "swap_person_photos"
    const val FACE_FIND = "face_find"
    // SPEED-TEST-4 (#2156): scene search ("describe what you see"), first query and later ones.
    const val SCENE_COLD = "scene_search_first"
    const val SCENE_WARM = "scene_search"
    // FEEL-1-PHONE (#1861): run while the caller still has Atlas on screen.
    const val FEEL_GRID_FLING = FrameBudgetJourneys.GRID_FLING
    const val FEEL_GRID_PINCH = FrameBudgetJourneys.GRID_PINCH
    const val FEEL_VIEWER_SWIPE = FrameBudgetJourneys.VIEWER_SWIPE
    const val FEEL_DETAILS = FrameBudgetJourneys.DETAILS
    const val FEEL_FILMSTRIP = FrameBudgetJourneys.FILMSTRIP

    val peopleSteps = setOf(PEOPLE_READY, PEOPLE_STATUS, PEOPLE_MEMBERSHIP, PERSON_OPEN, PHOTO_PEOPLE, SWAP_REFS)
    val feelSteps = listOf(FEEL_GRID_FLING, FEEL_GRID_PINCH, FEEL_VIEWER_SWIPE, FEEL_DETAILS, FEEL_FILMSTRIP)

    val screenSteps = listOf(FrameBudgetJourneys.PEOPLE, FrameBudgetJourneys.PERSON, FrameBudgetJourneys.STORIES)

    val journeys = feelSteps + screenSteps

    val labels = linkedMapOf(
        FEEL_GRID_FLING to "Smoothness: fling the Pictures grid",
        FEEL_GRID_PINCH to "Smoothness: pinch the Pictures grid out and back",
        FEEL_VIEWER_SWIPE to "Smoothness: swipe to the next 10 photos",
        FEEL_DETAILS to "Smoothness: open and close photo details",
        FEEL_FILMSTRIP to "Smoothness: scrub the viewer filmstrip",
        FrameBudgetJourneys.PEOPLE to "Smoothness: open People",
        FrameBudgetJourneys.PERSON to "Smoothness: scroll a person page",
        FrameBudgetJourneys.STORIES to "Smoothness: open Stories",
        LIBRARY to "Read photo library (cold full scan)",
        INCREMENTAL_RELOAD to "load with previous inventory (full scan)",
        REFRESH to "Refresh library",
        SIMILAR to "Find similar photos",
        VIDEO to "Video to first rendered frame",
        SEARCH to "Search a year over all photos",
        THUMBS to "Make 30 thumbnails",
        FULL_PHOTO to "Open 3 photos at full size",
        PEOPLE_READY to "People ready to read (wait for the current catalogue)",
        PEOPLE_STATUS to "People status",
        PEOPLE_MEMBERSHIP to "Read published People counts (faces assigned to people)",
        PERSON_OPEN to "Open the biggest person",
        PHOTO_PEOPLE to "Who is in 20 photos",
        SWAP_REFS to "Swap person: find a person's photos",
        FACE_FIND to "Find faces in 3 photos",
        SCENE_COLD to "Scene search: first query (text model loads)",
        SCENE_WARM to "Scene search: next queries (text model loaded)"
    )
}
