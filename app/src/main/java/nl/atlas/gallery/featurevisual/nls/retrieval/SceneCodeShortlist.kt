package nl.atlas.gallery.featurevisual.nls.retrieval

import java.util.PriorityQueue
import java.util.stream.IntStream
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.store.ResidentCodes
import nl.atlas.gallery.featurevisual.store.VisualCodeSnapshot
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

    /** The best `limit + MARGIN` rows under [WORST_FIRST], whatever order they come in. */
    private class Collector(limit: Int) {
        private val keep = limit + MARGIN
        private val heap = PriorityQueue<Scored>(keep + 1, WORST_FIRST)

        /** False only when a row of [score] can never enter: no need to build it. */
        fun wants(score: Double): Boolean = heap.size < keep || score >= heap.peek().score

        fun offer(scored: Scored) {
            if (heap.size < keep) heap.add(scored)
            else if (WORST_FIRST.compare(scored, heap.peek()) > 0) {
                heap.poll()
                heap.add(scored)
            }
        }

        fun best(): List<VisualVectorCode> = heap.sortedWith(WORST_FIRST.reversed()).map { it.code }
    }

    private fun validIdentity(media: nl.atlas.gallery.featurevisual.store.VisualMedia) =
        media.key.isNotBlank() && media.revision.isNotBlank() && (media.frameMs == null || media.frameMs >= 0L)

    /** `q·codes / |codes|`, or the same failure decode() gives on all-zero codes. */
    private fun score(q: DoubleArray, codes: ByteArray, dimension: Int): Double {
        var dot = 0.0
        var squared = 0L
        for (i in 0 until dimension) {
            val c = codes[i].toInt()
            dot += q[i] * c
            squared += (c * c).toLong()
        }
        require(squared > 0L) { "Invalid stored vector" }
        return dot / sqrt(squared.toDouble())
    }

    /**
     * [score] of the rows of a copy, worked out a stretch ahead of the one thread that goes through
     * them: nearly all the time of a search is this product, so it is spread over the processor's cores.
     * What is done with a row, and in which order, stays with that one thread.
     */
    private class Scores(private val q: DoubleArray, private val snapshot: VisualCodeSnapshot) {
        private val ahead = DoubleArray(minOf(snapshot.count, STRETCH))
        private var from = 0
        private var until = 0

        /** Call for every row in turn. Rows that [skip] names are not worked out; it is asked from any thread. */
        fun ready(row: Int, skip: (Int) -> Boolean) {
            if (row < until) return
            from = row
            until = minOf(row + STRETCH, snapshot.count)
            IntStream.range(0, (until - from + BLOCK - 1) / BLOCK).parallel().forEach { block ->
                val view = snapshot.codesView()
                val codes = ByteArray(q.size)
                for (i in from + block * BLOCK until minOf(from + (block + 1) * BLOCK, until)) {
                    if (skip(i)) continue
                    view.position(snapshot.codesOffset(i))
                    view.get(codes)
                    var dot = 0.0
                    for (d in q.indices) dot += q[d] * codes[d]
                    ahead[i - from] = dot / sqrt(snapshot.squared(i).toDouble())
                }
            }
        }

        operator fun get(row: Int): Double {
            require(snapshot.squared(row) > 0L) { "Invalid stored vector" }
            return ahead[row - from]
        }

        private companion object {
            /** Rows one core does before it takes more. */
            const val BLOCK = 1_024
            /** Rows worked out at once: a search nobody waits for any more does at most this many for nothing. */
            const val STRETCH = 32 * BLOCK
        }
    }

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
        val best = Collector(limit)
        var scanned = 0
        var invalid = 0
        while (rows.hasNext()) {
            if (isCancelled()) break
            val row = rows.next()
            scanned++
            val media = row.media
            if (media.key in excludedMediaKeys) continue
            if (!validIdentity(media) || row.codes.size != dimension) {
                invalid++
                continue
            }
            best.offer(Scored(row, score(q, row.codes, dimension)))
        }
        return Result(best.best(), scanned, invalid)
    }

    /**
     * #2322 slice 2: [select] over a resident copy of the index
     * ([ResidentCodes]): the same rows, filters and counts as the paged scan
     * of the same store. Rows of a key changed since the copy was made come
     * from [ResidentCodes.delta] instead. [allowedMediaKeys] limits the scan
     * as the paged scan does before [select] sees a row. [pageStopped] runs
     * every [checkEvery] rows, as the paged scan checks the grant per page;
     * [isCancelled] runs per row.
     */
    fun selectResident(
        query: FloatArray,
        resident: ResidentCodes,
        limit: Int,
        excludedMediaKeys: Set<String>,
        allowedMediaKeys: Set<String>?,
        isCancelled: () -> Boolean = { false },
        pageStopped: () -> Boolean = { false },
        checkEvery: Int = 512
    ): Result {
        require(limit in 1..SceneCandidateRanking.MAX_TOP_K) { "top-K must be 1..${SceneCandidateRanking.MAX_TOP_K}" }
        require(checkEvery > 0)
        val dimension = query.size
        val q = DoubleArray(dimension) { query[it].toDouble() }
        val best = Collector(limit)
        var scanned = 0
        var invalid = 0
        val snapshot = resident.snapshot
        val changed = snapshot.rowsOf(resident.delta.keys)
        val allowed = allowedMediaKeys?.let { snapshot.rowsOf(it) }
        val excluded = snapshot.rowsOf(excludedMediaKeys)
        val sameShape = snapshot.dimension == dimension
        val scores = Scores(q, snapshot)
        var stopped = false
        for (i in 0 until snapshot.count) {
            if (i % checkEvery == 0 && pageStopped()) { stopped = true; break }
            if (isCancelled()) { stopped = true; break }
            if (sameShape) scores.ready(i) { changed[it] || allowed != null && !allowed[it] || excluded[it] }
            if (changed[i]) continue
            if (allowed != null && !allowed[i]) continue
            scanned++
            if (excluded[i]) continue
            if (snapshot.invalid(i) || !sameShape) {
                invalid++
                continue
            }
            val score = scores[i]
            if (best.wants(score)) best.offer(Scored(snapshot.code(i, resident.epoch), score))
        }
        if (!stopped) for (row in resident.delta.rows) {
            if (isCancelled()) break
            val media = row.media
            if (allowedMediaKeys != null && media.key !in allowedMediaKeys) continue
            scanned++
            if (media.key in excludedMediaKeys) continue
            if (!validIdentity(media) || row.codes.size != dimension) {
                invalid++
                continue
            }
            best.offer(Scored(row, score(q, row.codes, dimension)))
        }
        return Result(best.best(), scanned, invalid)
    }

    /**
     * Every row of [resident] whose code score is [floor] or more, in the order of the copy and then
     * the changed rows: rows of one video always follow each other. Returns how many rows
     * [allowedMediaKeys] let through, or null when [stopped] ended it, asked every [checkEvery] rows.
     */
    fun scoresOver(
        query: FloatArray, resident: ResidentCodes, floor: Double, allowedMediaKeys: Set<String>?,
        checkEvery: Int, stopped: () -> Boolean, found: (VisualVectorCode) -> Unit
    ): Int? {
        val dimension = query.size
        val q = DoubleArray(dimension) { query[it].toDouble() }
        val snapshot = resident.snapshot
        val skipped = snapshot.rowsOf(resident.delta.keys)
        if (allowedMediaKeys != null) skipped.or(snapshot.rowsOf(allowedMediaKeys).apply { flip(0, snapshot.count) })
        val scores = Scores(q, snapshot)
        var scanned = 0
        for (i in 0 until snapshot.count) {
            if (i % checkEvery == 0 && stopped()) return null
            scores.ready(i) { skipped[it] }
            if (skipped[i]) continue
            scanned++
            if (scores[i] >= floor) found(snapshot.code(i, resident.epoch))
        }
        for (row in resident.delta.rows) {
            if (scanned % checkEvery == 0 && stopped()) return null
            if (allowedMediaKeys != null && row.media.key !in allowedMediaKeys) continue
            scanned++
            if (score(q, row.codes, dimension) >= floor) found(row)
        }
        return scanned
    }
}
