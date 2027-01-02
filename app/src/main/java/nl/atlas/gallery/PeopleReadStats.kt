package nl.atlas.gallery

/**
 * PERF-PEOPLE-READS-1 (#2157): where People reads spend their time, as
 * aggregate numbers only (counts and milliseconds; no key, name or URI).
 *
 * The owner's speed test v3 saw People status, Swap person and person open
 * take up to 5-7 s while background People work ran. Each of those reads goes
 * through the People home summary, which a face-quality backfill used to throw
 * away after every photo it scored, so the reads rebuilt the whole-library
 * summary over and over. These counters show, on the next run, how often the
 * home was served from memory versus rebuilt and how long a rebuild and the
 * visual-index counts take.
 */
/**
 * PERF-PEOPLE-READS-1 (#2157): how long a People home may keep the covers it
 * was built with while a face-quality backfill writes new scores. Membership,
 * names, counts and hidden items still move the home at once (they change the
 * review generation or the hidden set); only the cover choice, which a better
 * quality score can change, waits up to this long.
 */
internal const val HOME_COVER_REFRESH_MS = 60_000L

/**
 * True while a held People home may still be served: no quality-only write
 * landed since it was built ([coversStaleSinceMs] null), or the first one
 * landed less than [HOME_COVER_REFRESH_MS] ago.
 */
internal fun heldHomeCoversCurrent(coversStaleSinceMs: Long?, nowMs: Long): Boolean =
    coversStaleSinceMs == null || nowMs - coversStaleSinceMs < HOME_COVER_REFRESH_MS

internal class PeopleReadStats {
    data class Snapshot(
        val homeServed: Long, val homeBuilt: Long, val homeBuildMaxMs: Long, val homeBuildTotalMs: Long,
        val visualCounts: Long, val visualCountsMaxMs: Long, val visualCountsTotalMs: Long,
        /** #2389: whole reads of the review, and those that only took in the faces that came since. */
        val reviewsRead: Long = 0L, val reviewReadMaxMs: Long = 0L,
        val reviewsFollowed: Long = 0L, val reviewFollowMaxMs: Long = 0L,
        /** #2392: answers and Undos, from the tap until they are stored. */
        val answers: Long = 0L, val answerMaxMs: Long = 0L, val answerTotalMs: Long = 0L,
        /** #2389: of the whole reads, those from the packed copy, which keeping up took this long in all. */
        val reviewsCopied: Long = 0L, val reviewCopiedMaxMs: Long = 0L, val copyMs: Long = 0L,
        /** #2580: how often the review in memory was let go of because nobody used it. */
        val reviewsLetGo: Long = 0L,
        /** #2548: how often was read who is on a photo with whom, for the associations Atlas suggests. */
        val togethers: Long = 0L, val togetherMaxMs: Long = 0L
    ) {
        /** One line for diagnostics, numbers and fixed words only. */
        fun line(): String =
            "home served $homeServed, rebuilt $homeBuilt (max $homeBuildMaxMs ms, total $homeBuildTotalMs ms); " +
                "visual counts $visualCounts (max $visualCountsMaxMs ms, total $visualCountsTotalMs ms); " +
                "review read $reviewsRead (max $reviewReadMaxMs ms), $reviewsCopied from its copy (max $reviewCopiedMaxMs ms, " +
                "$copyMs ms to keep it), followed $reviewsFollowed (max $reviewFollowMaxMs ms), let go $reviewsLetGo; " +
                "answers $answers (max $answerMaxMs ms, total $answerTotalMs ms); " +
                "who is together $togethers (max $togetherMaxMs ms)"
    }

    private var homeServed = 0L
    private var homeBuilt = 0L
    private var homeBuildMaxMs = 0L
    private var homeBuildTotalMs = 0L
    private var visualCounts = 0L
    private var visualCountsMaxMs = 0L
    private var visualCountsTotalMs = 0L
    private var reviewsRead = 0L
    private var reviewReadMaxMs = 0L
    private var reviewsFollowed = 0L
    private var reviewFollowMaxMs = 0L
    private var reviewsCopied = 0L
    private var reviewCopiedMaxMs = 0L
    private var copyMs = 0L
    private var reviewsLetGo = 0L
    private var answers = 0L
    private var answerMaxMs = 0L
    private var answerTotalMs = 0L
    private var togethers = 0L
    private var togetherMaxMs = 0L

    @Synchronized fun homeServed() { homeServed++ }

    @Synchronized fun homeBuilt(ms: Long) {
        val d = ms.coerceAtLeast(0L)
        homeBuilt++
        homeBuildTotalMs += d
        if (d > homeBuildMaxMs) homeBuildMaxMs = d
    }

    @Synchronized fun visualCounts(ms: Long) {
        val d = ms.coerceAtLeast(0L)
        visualCounts++
        visualCountsTotalMs += d
        if (d > visualCountsMaxMs) visualCountsMaxMs = d
    }

    @Synchronized fun reviewRead(ms: Long, followed: Boolean, copied: Boolean = false) {
        val d = ms.coerceAtLeast(0L)
        if (followed) { reviewsFollowed++; reviewFollowMaxMs = maxOf(reviewFollowMaxMs, d) }
        else { reviewsRead++; reviewReadMaxMs = maxOf(reviewReadMaxMs, d) }
        if (copied) { reviewsCopied++; reviewCopiedMaxMs = maxOf(reviewCopiedMaxMs, d) }
    }

    @Synchronized fun copyKept(ms: Long) { copyMs += ms.coerceAtLeast(0L) }

    @Synchronized fun reviewLetGo() { reviewsLetGo++ }

    @Synchronized fun answered(ms: Long) {
        val d = ms.coerceAtLeast(0L)
        answers++
        answerTotalMs += d
        answerMaxMs = maxOf(answerMaxMs, d)
    }

    @Synchronized fun togetherRead(ms: Long) { togethers++; togetherMaxMs = maxOf(togetherMaxMs, ms) }

    @Synchronized fun snapshot(): Snapshot = Snapshot(homeServed, homeBuilt, homeBuildMaxMs, homeBuildTotalMs,
        visualCounts, visualCountsMaxMs, visualCountsTotalMs,
        reviewsRead, reviewReadMaxMs, reviewsFollowed, reviewFollowMaxMs,
        answers, answerMaxMs, answerTotalMs, reviewsCopied, reviewCopiedMaxMs, copyMs, reviewsLetGo,
        togethers, togetherMaxMs)
}
