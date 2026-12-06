package nl.atlas.gallery

import java.util.Locale

/**
 * BENCH-PHONE-0: the "Run speed test" report. Pure Kotlin so JVM tests pin the
 * wording and the stats. The report carries numbers only: step labels are
 * fixed strings from [SpeedTestSteps], never a name, path, URI or search text.
 */
internal object SpeedTestReport {
    const val VERSION = 1
    const val HEADER = "ATLAS speed test v$VERSION (numbers only)"

    /** One finished step: wall-clock ms per round, items handled per round, or why it did not run. */
    data class Result(
        val id: String,
        val label: String,
        val roundsMs: List<Double>,
        val items: Int? = null,
        val skipped: String? = null,
        val failed: String? = null
    )

    data class Stats(val min: Double, val median: Double, val max: Double)

    fun stats(values: List<Double>): Stats? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
        return Stats(sorted.first(), median, sorted.last())
    }

    fun ms(value: Double): String = when {
        value >= 10_000.0 -> String.format(Locale.US, "%.1f s", value / 1000.0)
        value >= 10.0 -> String.format(Locale.US, "%.0f ms", value)
        else -> String.format(Locale.US, "%.1f ms", value)
    }

    /** One line per step, e.g. `people_rebuild · People grouping, full rebuild: median 8.4 s (min 7.9 s, max 9.1 s) · 5 rounds · 263556 faces`. */
    fun line(r: Result): String {
        val head = "${r.id} · ${r.label}: "
        if (r.skipped != null) return head + "skipped (${r.skipped})"
        val s = stats(r.roundsMs)
        val body = if (s == null) "no rounds" else buildString {
            append("median ").append(ms(s.median))
            if (r.roundsMs.size > 1) append(" (min ").append(ms(s.min)).append(", max ").append(ms(s.max)).append(')')
            append(" · ").append(r.roundsMs.size).append(if (r.roundsMs.size == 1) " round" else " rounds")
            r.items?.let { append(" · ").append(it).append(" items") }
        }
        return head + body + (r.failed?.let { " · stopped: $it" } ?: "")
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
    const val SEARCH = "search_year"
    const val THUMBS = "thumbnails"
    const val FULL_PHOTO = "full_photo"
    const val PEOPLE_STATUS = "people_status"
    const val PEOPLE_REBUILD = "people_rebuild"
    const val PERSON_OPEN = "person_open"
    const val PHOTO_PEOPLE = "photo_people"
    const val SWAP_REFS = "swap_person_photos"
    const val FACE_FIND = "face_find"

    val labels = linkedMapOf(
        LIBRARY to "Read photo library (full MediaStore scan)",
        SEARCH to "Search a year over all photos",
        THUMBS to "Make 30 thumbnails",
        FULL_PHOTO to "Open 3 photos at full size",
        PEOPLE_STATUS to "People status",
        PEOPLE_REBUILD to "People grouping, full rebuild",
        PERSON_OPEN to "Open the biggest person",
        PHOTO_PEOPLE to "Who is in 20 photos",
        SWAP_REFS to "Swap person: find a person's photos",
        FACE_FIND to "Find faces in 3 photos"
    )
}
