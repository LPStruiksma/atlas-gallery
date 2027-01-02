package nl.atlas.gallery

import java.util.Locale
import nl.atlas.gallery.featureperf.FrameBudgetJourneys
import nl.atlas.gallery.featureperf.FrameStats
import nl.atlas.gallery.featureperf.MoveAnswer
import nl.atlas.gallery.featureperf.MoveAnswers

/**
 * BENCH-PHONE-0: the "Run speed test" report. Pure Kotlin so JVM tests pin the
 * wording and the stats. The report carries numbers only: step labels are
 * fixed strings from [SpeedTestSteps], never a name, path, URI or search text.
 */
internal object SpeedTestReport {
    // v3: on-screen steps first, published membership instead of a forced in-memory rebuild.
    // v4: scene search steps, background note, start/end conditions, frame cadence and janky stages (#2156);
    // then library refresh, Find similar, first video frame, People/person/Stories journeys,
    // per-round context, display mode, janky-frame app sections and the heap peak breakdown.
    // v5: how long the screen takes to answer each move, and ten more journeys (#2689).
    const val VERSION = 5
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
        /** How long the screen took to answer each move of a smoothness journey (#2689). */
        val answers: List<MoveAnswer> = emptyList(),
        /** The full trace of a discarded scan, even if its replacement succeeded. */
        val retried: String? = null,
        /** SPEED-TEST-4 (#2156): what ran beside each successful round, in round order (fixed words and numbers). */
        val roundContexts: List<String> = emptyList(),
        /** The whole record of the first time a fast path was refused and its fallback ran instead. */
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

    /**
     * SPEED-TEST-4 (#2156): the rounds' context, runs of equal context merged,
     * e.g. `rounds 1-2: people RUNNING (visual), thermal 0, charging; round 3: people ENQUEUED (idle), thermal 1, charging`.
     */
    fun perRound(contexts: List<String>): String? {
        if (contexts.isEmpty()) return null
        if (contexts.distinct().size == 1) return "each round: ${contexts.first()}"
        val parts = ArrayList<String>()
        var start = 0
        for (i in 1..contexts.size) {
            if (i == contexts.size || contexts[i] != contexts[start]) {
                parts += (if (i - start == 1) "round ${start + 1}" else "rounds ${start + 1}-$i") + ": " + contexts[start]
                start = i
            }
        }
        return parts.joinToString("; ")
    }

    /** One part of the heap at the run's peak sample: measured bytes, or why there is no number. */
    data class HeapPart(val label: String, val bytes: Long?, val how: String)

    /** The run's highest Java heap sample and the named stores read at that same moment. */
    data class HeapPeak(val step: String, val usedBytes: Long, val maxBytes: Long, val nativeBytes: Long?,
                        val parts: List<HeapPart>,
                        /** #2349: what was still there after a collection; the rest of [usedBytes] was garbage. */
                        val heldBytes: Long? = null)

    private fun mb(bytes: Long) = if (bytes in 0 until 1024L * 1024L)
        String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    /**
     * e.g. `62 % of maximum (318.0 MB of 512.0 MB) after people_status · native 41.0 MB ·
     * thumbnails 96.2 MB (measured) · inventory no number (…)`.
     */
    fun heapPeak(p: HeapPeak): String = buildString {
        append(if (p.maxBytes > 0) "${Math.round(100.0 * p.usedBytes / p.maxBytes)} % of maximum " else "")
        append("(").append(mb(p.usedBytes)).append(" of ").append(mb(p.maxBytes)).append(") after ").append(p.step)
        p.heldBytes?.let {
            append(" · still in use after a collection ").append(mb(it))
            if (p.maxBytes > 0) append(" (${Math.round(100.0 * it / p.maxBytes)} %)")
        }
        p.nativeBytes?.let { append(" · native ").append(mb(it)) }
        p.parts.forEach { part ->
            append(" · ").append(part.label).append(' ')
            append(part.bytes?.let { "${mb(it)} (${part.how})" } ?: "no number (${part.how})")
        }
    }

    /** One line per step. Only successful rounds contribute timings and item counts. */
    fun line(r: Result): String {
        val head = "${r.id} · ${r.label}: "
        if (r.skipped != null) return head + "skipped (${r.skipped})"
        r.frames?.let { return head + FrameStats.line(it) + (r.note?.let { n -> " · $n" } ?: "") }
        val s = stats(r.roundsMs)
        val body = if (s == null) "no rounds" else buildString {
            append("median ").append(ms(s.median))
            if (r.roundsMs.size > 1) append(" (min ").append(ms(s.min)).append(", max ").append(ms(s.max)).append(')')
            append(" · ").append(r.roundsMs.size).append(if (r.roundsMs.size == 1) " round" else " rounds")
            r.items?.let { append(" · ").append(it).append(" items") }
        }
        return head + body + (r.note?.let { " · $it" } ?: "") +
            (perRound(r.roundContexts)?.let { " · $it" } ?: "") +
            (if (r.retried != null) " · retried after a library change (see Problems)" else "") +
            (if (r.missed > 0) " · ${r.missed} not read (see Problems)" else "") +
            (r.failed?.let { " · stopped: " + it.lineSequence().first() + " (see Problems)" } ?: "")
    }

    /** Whole records of every failure, after the table, so the lines stay short. */
    fun problems(results: List<Result>): String? {
        val parts = results.flatMap { r ->
            listOfNotNull(r.retried?.let { "${r.id} discarded scan before retry:\n${it.trimEnd()}" },
                r.fallback?.let { "${r.id} first fallback:\n${it.trimEnd()}" },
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
        results.forEach { append(line(it)).append('\n') }
        MoveAnswers.overall(results.map { it.id to it.answers })
            ?.let { append("\nWaiting for the screen, all smoothness steps: ").append(it).append('\n') }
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
    const val FEEL_VIEWER_SHEET = FrameBudgetJourneys.VIEWER_SHEET
    const val FEEL_PEOPLE_TAB = FrameBudgetJourneys.PEOPLE_TAB
    const val FEEL_PERSON_PAGE = FrameBudgetJourneys.PERSON_PAGE
    const val FEEL_STORIES = FrameBudgetJourneys.STORIES
    // #2689: going back, moves that do not wait, and the pages the steps above leave out.
    const val FEEL_VIEWER_BACK = FrameBudgetJourneys.VIEWER_BACK
    const val FEEL_QUICK_SWIPES = FrameBudgetJourneys.QUICK_SWIPES
    const val FEEL_QUICK_BACK = FrameBudgetJourneys.QUICK_BACK
    const val FEEL_ZOOM = FrameBudgetJourneys.ZOOM
    const val FEEL_VIDEO = FrameBudgetJourneys.VIDEO
    const val FEEL_EDITOR = FrameBudgetJourneys.EDITOR
    const val FEEL_DATE_SCRUB = FrameBudgetJourneys.DATE_SCRUB
    const val FEEL_SEARCH = FrameBudgetJourneys.SEARCH
    const val FEEL_ALBUMS = FrameBudgetJourneys.ALBUMS
    const val FEEL_PAGES = FrameBudgetJourneys.PAGES
    // The rest of SPEED-TEST-4 (#2156).
    const val LIBRARY_REFRESH = "library_refresh"
    const val FIND_SIMILAR = "find_similar"
    const val VIDEO_FIRST_FRAME = "video_first_frame"

    val peopleSteps = setOf(PEOPLE_READY, PEOPLE_STATUS, PEOPLE_MEMBERSHIP, PERSON_OPEN, PHOTO_PEOPLE, SWAP_REFS)
    /**
     * The original five FEEL-1 journeys first, unchanged, then the photo with its details (#142), the v4 screens
     * and those of v5. A new one goes to the end: what ran before a step is part of its number.
     */
    val feelSteps = listOf(FEEL_GRID_FLING, FEEL_GRID_PINCH, FEEL_VIEWER_SWIPE, FEEL_DETAILS, FEEL_FILMSTRIP,
        FEEL_VIEWER_SHEET, FEEL_PEOPLE_TAB, FEEL_PERSON_PAGE, FEEL_STORIES, FEEL_VIEWER_BACK, FEEL_QUICK_SWIPES,
        FEEL_QUICK_BACK, FEEL_ZOOM, FEEL_VIDEO, FEEL_EDITOR, FEEL_DATE_SCRUB, FEEL_SEARCH, FEEL_ALBUMS, FEEL_PAGES)

    val labels = linkedMapOf(
        FEEL_GRID_FLING to "Smoothness: fling the Pictures grid",
        FEEL_GRID_PINCH to "Smoothness: pinch the Pictures grid out and back",
        FEEL_VIEWER_SWIPE to "Smoothness: swipe to the next 10 photos",
        FEEL_DETAILS to "Smoothness: open and close photo details",
        FEEL_FILMSTRIP to "Smoothness: scrub the viewer filmstrip",
        FEEL_VIEWER_SHEET to "Smoothness: open a photo and swipe with its details",
        FEEL_PEOPLE_TAB to "Smoothness: open People",
        FEEL_PERSON_PAGE to "Smoothness: scroll the first person's page",
        FEEL_STORIES to "Smoothness: open Stories",
        FEEL_VIEWER_BACK to "Smoothness: go back from a photo",
        FEEL_QUICK_SWIPES to "Smoothness: open a photo again and swipe on without waiting",
        FEEL_QUICK_BACK to "Smoothness: swipe back three times without waiting",
        FEEL_ZOOM to "Smoothness: zoom in on a photo and out",
        FEEL_VIDEO to "Smoothness: open a video, swipe on and back",
        FEEL_EDITOR to "Smoothness: open the editor and leave it",
        FEEL_DATE_SCRUB to "Smoothness: drag through the years of Pictures",
        FEEL_SEARCH to "Smoothness: type in Search",
        FEEL_ALBUMS to "Smoothness: open and scroll Albums and an album",
        FEEL_PAGES to "Smoothness: open every page of Collections and go back",
        LIBRARY to "Read photo library (cold full scan)",
        INCREMENTAL_RELOAD to "Load with previous inventory (full scan)",
        LIBRARY_REFRESH to "Refresh photo library (the app's generation delta)",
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
        SCENE_WARM to "Scene search: next queries (text model loaded)",
        FIND_SIMILAR to "Find similar to one photo",
        VIDEO_FIRST_FRAME to "Open one video to its first frame"
    )
}
