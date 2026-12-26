package nl.atlas.gallery

import nl.atlas.gallery.featuresearch.visual.FindSimilarState

/**
 * SPEED-TEST-4 (#2156): the pure parts of the v4 steps, so JVM tests pin
 * them: the refresh's delta-or-fallback bookkeeping, how a Find similar state
 * becomes a skip or a failure, and the inventory's heap estimate.
 */

/**
 * The rounds of `library_refresh`: each runs the app's generation delta, and
 * when the provider refuses it ([GalleryDeltaUnavailable], the same refusal
 * the app answers with its full scan) times that full scan instead. Counts
 * both and keeps the first refusal's whole record.
 */
internal class LibraryRefreshRounds {
    var deltaRounds = 0
        private set
    var fallbackRounds = 0
        private set
    var firstFallback: String? = null
        private set

    fun round(delta: () -> Int, fullScan: () -> Int): Int = try {
        delta().also { deltaRounds++ }
    } catch (refused: GalleryDeltaUnavailable) {
        fallbackRounds++
        if (firstFallback == null) firstFallback = refused.stackTraceToString()
        fullScan()
    }

    /** The step's line says which path its rounds took; the refusal's record goes to Problems. */
    fun annotate(r: SpeedTestReport.Result): SpeedTestReport.Result {
        val how = when {
            deltaRounds + fallbackRounds == 0 -> null
            fallbackRounds == 0 -> "generation delta in every round"
            deltaRounds == 0 -> "delta refused, full-scan fallback in every round"
            else -> "delta in $deltaRounds rounds, full-scan fallback in $fallbackRounds"
        }
        return r.copy(note = listOfNotNull(r.note, how).joinToString("; ").ifEmpty { null },
            fallback = firstFallback)
    }
}

/**
 * A Find similar state that is not a result: (skip reason, failure) for the
 * report, or null for [FindSimilarState.Results]. Fixed problem names only.
 */
internal fun findSimilarOutcome(state: FindSimilarState): Pair<String, String?>? = when (state) {
    is FindSimilarState.Results -> null
    is FindSimilarState.NotSearchable -> "find similar unavailable: ${state.problem.name}" to null
    FindSimilarState.VersionMismatch -> "find similar unavailable: index built by another model version" to null
    FindSimilarState.Revoked -> "find similar unavailable: photo access or People scope changed" to null
    FindSimilarState.Failed -> "find similar failed" to
        "Find similar ended in FindSimilarState.Failed (the session keeps no further cause)"
    FindSimilarState.Idle, FindSimilarState.Searching ->
        "find similar unavailable" to "Find similar ended in ${state::class.simpleName}"
}

internal object HeapEstimate {
    /** ART object header plus MediaRecord's primitive and reference fields, rounded up to 8 bytes. */
    const val RECORD_BYTES = 120L
    /** One face of the People review kept in memory, measured by PeopleHeapPeakProbe at 338,624 faces. */
    const val REVIEW_FACE_BYTES = 310L
    /** A String object with its array header, before its characters. */
    const val STRING_BYTES = 40L

    /**
     * Shallow estimate of the inventory: each record and its own name string
     * (Latin-1 strings use one byte per character). Folder and URI strings are
     * shared between rows and are left out, so this is a floor.
     */
    fun inventoryBytes(media: List<MediaRecord>): Long {
        var total = 0L
        for (r in media) total += RECORD_BYTES + STRING_BYTES + r.name.length
        return total
    }
}
