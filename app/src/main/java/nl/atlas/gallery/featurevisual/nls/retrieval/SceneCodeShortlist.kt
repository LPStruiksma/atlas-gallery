package nl.atlas.gallery.featurevisual.nls.retrieval

import java.util.PriorityQueue
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.store.VisualVectorCode

/**
 * #2322: the first pass of a scene query over the whole index. It scores
 * every stored row on its int8 codes without decoding it, and keeps the best
 * `limit + MARGIN` rows for [SceneCandidateRanking.rank], which decodes them
 * and scores them exactly as it always did.
 *
 * Why the exact top K is inside the shortlist: a stored vector is its codes
 * times one positive scale, normalized, so its cosine with the query is
 * `q·codes / |codes|` and the scale cancels. Both are computed here in double
 * from the exact integers. The exact pass differs only by float rounding of
 * the decoded vector (about 1e-7), far less than [MARGIN] rows of score gap.
 *
 * Rows the exact pass would skip are skipped here too: excluded keys, and
 * invalid identities ([skippedInvalid]). A row whose codes are all zero
 * fails as [nl.atlas.gallery.featurevisual.store.VisualVectorCodec.decode]
 * fails on it, so a broken store row still surfaces as before.
 */
object SceneCodeShortlist {
    /** Extra rows kept past the requested top K. */
    const val MARGIN = 64

    class Result(
        /** Best first by the code score. */
        val codes: List<VisualVectorCode>,
        /** Rows offered, excluded ones included, as [SceneCandidateRanking] counts them. */
        val scanned: Int,
        val skippedInvalid: Int
    )

    private class Scored(val code: VisualVectorCode, val score: Double)

    // Same tie order as SceneCandidateRanking: key, then frame, then revision.
    private val WORST_FIRST: Comparator<Scored> =
        compareBy<Scored> { it.score }
            .thenByDescending { it.code.media.key }
            .thenByDescending { it.code.media.frameMs ?: -1L }
            .thenByDescending { it.code.media.revision }

    fun select(
        query: FloatArray,
        rows: Iterator<VisualVectorCode>,
        limit: Int,
        excludedMediaKeys: Set<String>,
        isCancelled: () -> Boolean = { false }
    ): Result {
        require(limit in 1..SceneCandidateRanking.MAX_TOP_K) { "top-K must be 1..${SceneCandidateRanking.MAX_TOP_K}" }
        val dimension = query.size
        val q = DoubleArray(dimension) { query[it].toDouble() }
        val keep = limit + MARGIN
        val heap = PriorityQueue<Scored>(keep + 1, WORST_FIRST)
        var scanned = 0
        var invalid = 0
        while (rows.hasNext()) {
            if (isCancelled()) break
            val row = rows.next()
            scanned++
            val media = row.media
            if (media.key in excludedMediaKeys) continue
            if (media.key.isBlank() || media.revision.isBlank() ||
                (media.frameMs != null && media.frameMs < 0L) || row.codes.size != dimension) {
                invalid++
                continue
            }
            val codes = row.codes
            var dot = 0.0
            var squared = 0L
            for (i in 0 until dimension) {
                val c = codes[i].toInt()
                dot += q[i] * c
                squared += (c * c).toLong()
            }
            require(squared > 0L) { "Invalid stored vector" }
            val scored = Scored(row, dot / sqrt(squared.toDouble()))
            if (heap.size < keep) heap.add(scored)
            else if (WORST_FIRST.compare(scored, heap.peek()) > 0) {
                heap.poll()
                heap.add(scored)
            }
        }
        val best = heap.sortedWith(WORST_FIRST.reversed()).map { it.code }
        return Result(best, scanned, invalid)
    }
}
