package nl.atlas.gallery.featurevisual.search

import android.graphics.Bitmap
import java.util.Locale
import java.util.concurrent.CancellationException
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneHit
import nl.atlas.gallery.featurevisual.nls.ScenePhaseTimings
import nl.atlas.gallery.featurevisual.nls.SceneSearchResult
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.query.SceneQueryNormalizer
import nl.atlas.gallery.featurevisual.nls.retrieval.SceneCandidateRanking
import nl.atlas.gallery.featurevisual.nls.retrieval.SceneCodeShortlist
import nl.atlas.gallery.featurevisual.nls.rerank.SceneCountNegationRerank
import java.util.PriorityQueue
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.pose.OnnxPoseEstimator
import nl.atlas.gallery.featurevisual.pose.PoseDescriptor
import nl.atlas.gallery.featurevisual.pose.PoseRerank
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCode
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor

/**
 * Previously observed detector counts for exactly the requested media revision
 * and frame. A host without a complete observation must supply null, not zero.
 * No detection or image decoding is initiated by scene search.
 */
data class SceneObservedCounts(val faceCount: Int? = null, val personCount: Int? = null)

/**
 * VS-S2a (#468): semantic "find similar". An exact brute-force cosine of the
 * reference's SigLIP 2 vector against every active, version-matched vector of
 * the index, streamed page by page (never 150k × 768 floats at once), keeping
 * only the best [VisualQuery.limit] above [VisualQueryBands.FLOOR]. No ANN.
 *
 * [stillGranted] is the host's Android grant check. It runs before the query,
 * between pages and after the last page; any false discards everything read
 * and returns [VisualQueryStatus.REVOKED]. Blocking: call from a worker thread.
 *
 * VS-S2c: a superseded snapshot reads as an empty page, which alone would end
 * the scan early with partial hits. So once anything was read, the engine asks
 * [VisualVectorSource.isCurrent] after the last page and returns
 * [VisualQueryStatus.STALE] (nothing shown) when the snapshot it paged through
 * is no longer the published one. A source is bound to one epoch, so the host
 * re-queries with a source for the new epoch; the engine never mixes epochs.
 *
 * VS-V2: video moments are scored like photos, then collapsed per video to its
 * best moment ([collapseMoments]); a video takes one result slot.
 */
class VisualQueryEngine(
    private val source: VisualVectorSource,
    /**
     * HIDE-1 (#585): canonical keys of the current persisted Hidden set, read per
     * scene search. Null means the set is not read yet, so scene ranking publishes
     * nothing. No production host calls [searchScene] yet; the host that wires it
     * must pass its live Hidden set here (the default only serves host-less tests).
     */
    private val excludedMediaKeys: () -> Set<String>? = { emptySet() },
    private val stillGranted: () -> Boolean = { true }
) {
    /**
     * NLS-1F: offline cross-modal top-K over the same grant/epoch-fenced index.
     * The host supplies its current authorization predicate and cancellation callback.
     * No image-to-image similarity bands apply. Every result retains its exact
     * media revision and frame timestamp; the caller must recheck grants at publication.
     */
    fun searchScene(
        query: String,
        locale: Locale,
        encoder: SceneTextEncoder,
        limit: Int = SceneCandidateRanking.MAX_TOP_K,
        isCancelled: () -> Boolean = { false }
    ): SceneSearchResult = searchScene(query, locale, encoder,
        observedCounts = { SceneObservedCounts() }, limit = limit, isCancelled = isCancelled)

    /**
     * NLS-2B: the optional count reader must use already-observed, grant-valid
     * data for the exact [VisualMedia] identity; unknown is neutral. The
     * negative clause uses the same offline text encoder and only the stored
     * vectors of the selected head, never new image inference.
     * Returned list order is authoritative; SceneHit.cosine remains the original
     * cross-modal cosine, not the adjusted (potentially non-cosine) score.
     */
    fun searchScene(
        query: String,
        locale: Locale,
        encoder: SceneTextEncoder,
        observedCounts: (VisualMedia) -> SceneObservedCounts,
        limit: Int = SceneCandidateRanking.MAX_TOP_K,
        isCancelled: () -> Boolean = { false },
        /**
         * NLS-3C (#248): canonical media keys of the chip-filtered set (people,
         * dates, albums). Null ranks the whole index; a set ranks only its rows,
         * so the top K is taken inside the filtered set, never cut down after.
         */
        allowedMediaKeys: Set<String>? = null
    ): SceneSearchResult {
        require(limit in 1..SceneCandidateRanking.MAX_TOP_K) { "Invalid scene limit $limit" }
        var stop: String? = null
        // PERF-SEARCH-1 (#2155): the Android grant check (three permission reads
        // behind it) runs at every stage boundary and once per vector page, as for
        // Find similar, not once or twice per vector row. Per row only the cheap
        // cancel/interrupt check runs; revocation found at the next page or at the
        // final check still discards everything read.
        fun stopped(checkGrant: Boolean = true): Boolean {
            if (stop == null) stop = when {
                isCancelled() || Thread.currentThread().isInterrupted -> "CANCELLED"
                checkGrant && !stillGranted() -> "REVOKED"
                source.modelVersion != OfflineSceneTextEncoder.IMAGE_MODEL_VERSION -> "MODEL_MISMATCH"
                else -> null
            }
            return stop != null
        }
        fun rowStopped(): Boolean = stopped(checkGrant = false)
        fun aborted() = SceneSearchResult.Stopped(checkNotNull(stop) { "Scene ranking aborted without a stop reason" })
        if (stopped()) return aborted()
        val normalized = when (val input = SceneQueryNormalizer.normalize(query, locale)) {
            is SceneQueryNormalizer.Outcome.Rejected -> return SceneSearchResult.Rejected(input.reason)
            is SceneQueryNormalizer.Outcome.Accepted -> input.normalizedQuery
        }
        fun encodeText(text: String): FloatArray? = try {
            encoder.encode(text, ::stopped)
        } catch (e: CancellationException) {
            if (stopped()) null else throw e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            if (stopped()) null else throw e
        }
        val embedding = encodeText(normalized) ?: return aborted()
        if (stopped()) return aborted()
        val semantics = SceneCountNegationRerank.parse(normalized)
        val hasCue = semantics.count != null || semantics.negatedClause != null
        // One pass over the index in (key, frame) order, with every fence of the
        // stored pages: grant per page, snapshot, model, epoch and order per row.
        fun <R> pagedRows(
            read: (VisualVectorCursor?) -> List<R>, cursorOf: (R) -> VisualVectorCursor,
            mediaOf: (R) -> VisualMedia, modelOf: (R) -> String
        ): Sequence<R> = sequence {
            var after: VisualVectorCursor? = null
            while (!stopped()) {
                val page = read(after)
                check(page.size <= PAGE_SIZE) { "Oversized visual vector page: ${page.size}" }
                if (stopped()) break
                // An initially empty source has no hits; a nonempty snapshot that
                // disappears during pagination must never publish partial hits.
                if ((after != null || page.isNotEmpty()) && !source.isCurrent()) {
                    stop = "STALE"
                    break
                }
                for (row in page) {
                    if (rowStopped()) break
                    val cursor = cursorOf(row)
                    val media = mediaOf(row)
                    val model = modelOf(row)
                    if (model != OfflineSceneTextEncoder.IMAGE_MODEL_VERSION ||
                        cursor.modelVersion != model) {
                        stop = "MODEL_MISMATCH"
                        break
                    }
                    val previous = after
                    if (previous != null && previous.permissionEpoch != cursor.permissionEpoch) {
                        stop = "STALE"
                        break
                    }
                    check(previous == null || isAfter(cursor, previous)) { "Visual pages out of order" }
                    check(cursor.mediaKey == media.key && cursor.frameMs == media.frameMs) {
                        "Visual cursor and media identity differ"
                    }
                    after = cursor
                    if (allowedMediaKeys != null && media.key !in allowedMediaKeys) continue
                    yield(row)
                }
                if (page.size < PAGE_SIZE) break
            }
        }
        val rankLimit = if (hasCue) SceneCountNegationRerank.TOP_K else limit
        val excluded = excludedMediaKeys()
        val codeSource = source as? VisualVectorCodeSource
        var shortlisted: SceneCodeShortlist.Result? = null
        val ranked = ScenePhaseTimings.timed(ScenePhaseTimings.SCAN) {
            // #2322 slice 2: the resident copy, when the store can serve this epoch from it.
            val resident = if (excluded == null) null else (source as? VisualResidentCodeSource)
                ?.let { ScenePhaseTimings.timed(ScenePhaseTimings.RESIDENT) {
                    it.residentCodes { stillGranted() && !Thread.currentThread().isInterrupted }
                } }
            val candidates: Iterator<SceneCandidateRanking.Candidate> = if (resident != null && excluded != null) {
                // The fences of the paged scan: a non-empty snapshot must still be
                // the published one, the grant is checked per 512 rows, cancel per row.
                if (!resident.isEmpty && !source.isCurrent()) stop = "STALE"
                val list = if (stop != null) SceneCodeShortlist.Result(emptyList(), 0, 0)
                    else SceneCodeShortlist.selectResident(embedding, resident, rankLimit, excluded,
                        allowedMediaKeys, isCancelled = { rowStopped() }, pageStopped = { stopped() },
                        checkEvery = PAGE_SIZE)
                shortlisted = list
                list.codes.asSequence().map {
                    SceneCandidateRanking.Candidate(it.media.key, it.media.revision, it.media.frameMs, it.decode())
                }.iterator()
            } else if (codeSource != null && excluded != null) {
                // #2322: rank every row on its stored int8 codes, then decode only a
                // shortlist and give it to the exact ranking below, which scores
                // those rows exactly as before.
                val rows = pagedRows({ codeSource.codePage(it, PAGE_SIZE) }, { it.cursor },
                    { it.media }, { it.modelVersion }).iterator()
                val list = SceneCodeShortlist.select(embedding, rows, rankLimit, excluded,
                    isCancelled = { rowStopped() })
                shortlisted = list
                list.codes.asSequence().map {
                    SceneCandidateRanking.Candidate(it.media.key, it.media.revision, it.media.frameMs, it.decode())
                }.iterator()
            } else {
                pagedRows({ source.page(it, PAGE_SIZE) }, { it.cursor }, { it.media }, { it.modelVersion })
                    .map { SceneCandidateRanking.Candidate(it.media.key, it.media.revision, it.media.frameMs, it.vector) }
                    .iterator()
            }
            val exact = SceneCandidateRanking.rank(
                embedding, candidates, rankLimit,
                stillAuthorized = { !rowStopped() }, isCancelled = { rowStopped() },
                excludedMediaKeys = excluded
            )
            val list = shortlisted
            // The counts stay those of the whole scan, not of the shortlist.
            if (list != null && exact is SceneCandidateRanking.Result.Ranked) {
                exact.copy(scanned = list.scanned, skippedInvalid = list.skippedInvalid + exact.skippedInvalid)
            } else exact
        }
        if (stopped()) return aborted()
        if (ranked is SceneCandidateRanking.Result.Aborted) {
            // Ranking can observe a thread interruption directly.
            return SceneSearchResult.Stopped("CANCELLED")
        }
        ranked as SceneCandidateRanking.Result.Ranked
        if (ranked.scanned > 0 && !source.isCurrent()) {
            return SceneSearchResult.Stopped("STALE")
        }
        if (stopped()) return aborted()
        val hits = ranked.hits.map { SceneHit(VisualMedia(it.mediaKey, it.revision, it.frameMs), it.cosine) }
        if (!hasCue || hits.size < 2) {
            return SceneSearchResult.Ranked(hits.take(limit), ranked.scanned, ranked.skippedInvalid)
        }

        // Only the semantic top 100 reach this stage, even when the caller
        // requests fewer displayed hits. Do not truncate before reranking.
        // Reuse the existing ranking implementation for exact normalized
        // negative-clause cosines, looking up each selected revision/frame once.
        val negativeScores = mutableMapOf<VisualMedia, Float>()
        val clause = semantics.negatedClause
        if (clause != null) {
            val negativeEmbedding = encodeText(clause) ?: return aborted()
            if (stopped()) return aborted()
            if (!source.isCurrent()) return SceneSearchResult.Stopped("STALE")
            val negativeCandidates = sequence {
                for (hit in hits) {
                    if (rowStopped()) break
                    val vector = source.lookup(hit.media)
                    if (rowStopped()) break
                    if (vector != null) yield(SceneCandidateRanking.Candidate(
                        hit.media.key, hit.media.revision, hit.media.frameMs, vector))
                }
            }.iterator()
            val negative = SceneCandidateRanking.rank(negativeEmbedding, negativeCandidates,
                stillAuthorized = { !rowStopped() }, isCancelled = { rowStopped() },
                excludedMediaKeys = excludedMediaKeys())
            if (stopped()) return aborted()
            if (negative is SceneCandidateRanking.Result.Aborted) return SceneSearchResult.Stopped("CANCELLED")
            negative as SceneCandidateRanking.Result.Ranked
            for (hit in negative.hits) {
                negativeScores[VisualMedia(hit.mediaKey, hit.revision, hit.frameMs)] = hit.cosine
            }
        }
        if (!source.isCurrent()) return SceneSearchResult.Stopped("STALE")
        val evidence = hits.mapIndexed { index, hit ->
            if (rowStopped()) return aborted()
            // A padded ordinal preserves the existing stable semantic tie order
            // without ambiguous concatenation of media keys and frame timestamps.
            val counts = if (semantics.count != null) observedCounts(hit.media) else SceneObservedCounts()
            if (rowStopped()) return aborted()
            SceneCountNegationRerank.Candidate(index.toString().padStart(3, '0'), hit.cosine,
                counts.faceCount, counts.personCount, negativeScores[hit.media])
        }
        val ordered = SceneCountNegationRerank.rerank(semantics, evidence)
            .take(limit).map { hits[it.id.toInt()] }
        if (stopped()) return aborted()
        if (!source.isCurrent()) return SceneSearchResult.Stopped("STALE")
        if (stopped()) return aborted()
        return SceneSearchResult.Ranked(ordered, ranked.scanned, ranked.skippedInvalid)
    }

    /**
     * [allowedMediaKeys]: FIND-2 (#181), the media of one screen. The index counts as if it held only
     * those, so none of them can fall outside the limit because the library has better ones elsewhere.
     * [checkpoint] throws once nobody waits for the answer. It is asked with the grant, but not while a
     * resident copy is made: the next search uses that.
     */
    fun search(query: VisualQuery, allowedMediaKeys: Set<String>? = null,
               checkpoint: () -> Unit = {}): VisualQueryResult {
        if (!stillGranted()) return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
        if (query.modelVersion != source.modelVersion) {
            return VisualQueryResult.empty(VisualQueryStatus.MODEL_MISMATCH)
        }
        val reference = query.reference
        val stored = reference.media?.let(source::lookup)
        val raw = stored ?: reference.embed?.invoke()
            ?: return VisualQueryResult.empty(VisualQueryStatus.NOT_INDEXED)
        val probe = unit(raw)
        val referenceKey = reference.media

        val best = PriorityQueue<VisualHit>(query.limit + 1, WORST_FIRST)
        var passed = 0
        var nearDuplicates = 0
        var scanned = 0
        var after: VisualVectorCursor? = null
        // VS-V2: a video's moments arrive together (key order); collect them
        // and rank the video once, by its best moment.
        val moments = ArrayList<VisualHit>()
        fun offer(hit: VisualHit) {
            passed++
            best += hit
            if (best.size > query.limit) best.poll()
        }
        fun flushMoments() {
            if (moments.isEmpty()) return
            offer(collapseMoments(moments))
            moments.clear()
        }
        fun consider(media: VisualMedia, cosine: Float) {
            if (cosine >= VisualQueryBands.NEAR_DUPLICATE) { nearDuplicates++; return }
            val band = VisualQueryBands.bandOf(cosine) ?: return
            val hit = VisualHit(media, cosine, band)
            if (moments.isNotEmpty() && moments[0].media.key != media.key) flushMoments()
            if (media.frameMs != null) moments += hit else offer(hit)
        }
        fun isReference(media: VisualMedia) = referenceKey != null && media.key == referenceKey.key &&
            media.frameMs == referenceKey.frameMs
        // #2322: the resident copy, when the store can serve this epoch from it.
        val resident = (source as? VisualResidentCodeSource)
            ?.residentCodes { stillGranted() && !Thread.currentThread().isInterrupted }
        if (resident != null) {
            // The fences of the paged scan: the published snapshot, the model, the grant per page of rows.
            if (!resident.isEmpty && !source.isCurrent()) return VisualQueryResult.empty(VisualQueryStatus.STALE)
            if (!resident.isEmpty && resident.snapshot.dimension != probe.size)
                return VisualQueryResult.empty(VisualQueryStatus.MODEL_MISMATCH)
            check(resident.snapshot.count + resident.delta.rows.size <= VisualIndexStore.MAX_MEDIA) {
                "Visual index larger than its cap"
            }
            scanned = SceneCodeShortlist.scoresOver(probe, resident, VisualQueryBands.FLOOR - CODE_TOLERANCE,
                allowedMediaKeys, checkEvery = PAGE_SIZE, stopped = { checkpoint(); !stillGranted() }) { row ->
                if (!isReference(row.media)) consider(row.media, dot(probe, row.decode()))
            } ?: return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
        } else while (true) {
            checkpoint()
            if (!stillGranted()) return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
            val page = source.page(after, PAGE_SIZE)
            check(page.size <= PAGE_SIZE) { "Oversized visual vector page" }
            for (row in page) {
                if (row.modelVersion != source.modelVersion || row.vector.size != probe.size) {
                    return VisualQueryResult.empty(VisualQueryStatus.MODEL_MISMATCH, scanned)
                }
                check(after == null || isAfter(row.cursor, after)) { "Visual pages out of order" }
                after = row.cursor
                if (allowedMediaKeys != null && row.media.key !in allowedMediaKeys) continue
                scanned++
                check(scanned <= VisualIndexStore.MAX_MEDIA) { "Visual index larger than its cap" }
                if (!isReference(row.media)) consider(row.media, dot(probe, row.vector))
            }
            if (page.size < PAGE_SIZE) break
        }
        flushMoments()
        if (!stillGranted()) return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
        if (scanned == 0) return VisualQueryResult.empty(VisualQueryStatus.NOT_INDEXED)
        if (!source.isCurrent()) return VisualQueryResult.empty(VisualQueryStatus.STALE, scanned)
        val hits = best.sortedWith(BEST_FIRST)
        return VisualQueryResult(VisualQueryStatus.OK, hits, nearDuplicates, scanned,
            truncated = passed > query.limit, reusedStoredVector = stored != null)
    }

    /**
     * The "emphasise pose" control over a semantic [result]: describes the
     * reference ([referencePose]) and the semantic top [PoseRerank.TOP_K]
     * ([candidatePose]), then applies [PoseRerank]. Bitmaps must be downscaled
     * first ([VisualPoseInput]). A reference without a body keeps the semantic
     * order ([VisualPoseState.NO_BODY]); a failing pose model keeps it too
     * ([VisualPoseState.UNAVAILABLE]); a candidate that fails counts as no body.
     */
    fun emphasisePose(
        result: VisualQueryResult,
        referencePose: () -> FloatArray?,
        candidatePose: (VisualMedia) -> FloatArray?
    ): VisualQueryResult {
        if (result.status != VisualQueryStatus.OK) return result
        require(result.pose == VisualPoseState.OFF) { "Pose emphasis needs the semantic result" }
        if (result.hits.isEmpty()) return result.copy(pose = VisualPoseState.APPLIED)
        val query = try {
            referencePose()
        } catch (e: Exception) {
            return result.copy(pose = VisualPoseState.UNAVAILABLE)
        } ?: return result.copy(pose = VisualPoseState.NO_BODY)
        val descriptors = arrayOfNulls<FloatArray>(result.hits.size)
        for (i in 0 until minOf(PoseRerank.TOP_K, result.hits.size)) {
            if (!stillGranted()) return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
            descriptors[i] = try { candidatePose(result.hits[i].media) } catch (e: Exception) { null }
        }
        if (!stillGranted()) return VisualQueryResult.empty(VisualQueryStatus.REVOKED)
        val candidates = result.hits.mapIndexed { i, hit ->
            PoseRerank.Candidate(i.toLong(), hit.semantic, descriptors[i])
        }
        val ranked = PoseRerank.rerank(query, candidates)
        val hits = ranked.map { r ->
            val i = r.id.toInt()
            val pose = descriptors[i]?.let { PoseDescriptor.similarity(query, it) }
            result.hits[i].copy(score = r.score, pose = pose)
        }
        return result.copy(hits = hits, pose = VisualPoseState.APPLIED)
    }

    companion object {
        /** VisualIndexStore.loadActiveVectors' largest page. */
        const val PAGE_SIZE = 512

        /**
         * A row's cosine from its stored codes and from its decoded vector differ by float rounding only
         * (about 1e-7 per component). Rows this close under the floor are still scored exactly.
         */
        private const val CODE_TOLERANCE = 1e-3

        /** Higher score first; ties by media key, then image before keyframes, then frame. */
        val BEST_FIRST: Comparator<VisualHit> = compareByDescending<VisualHit> { it.score }
            .thenBy { it.media.key }.thenBy { it.media.frameMs ?: -1L }
        private val WORST_FIRST: Comparator<VisualHit> = BEST_FIRST.reversed()

        /**
         * VS-V2: one video's surviving moments as one hit: the best moment,
         * with up to [VisualHit.MAX_SECONDARY_MOMENTS] next-best as secondary.
         */
        internal fun collapseMoments(moments: List<VisualHit>): VisualHit {
            require(moments.isNotEmpty() && moments.all { it.media.key == moments[0].media.key })
            val ranked = moments.sortedWith(BEST_FIRST)
            return ranked[0].copy(secondary = ranked.subList(1,
                minOf(ranked.size, 1 + VisualHit.MAX_SECONDARY_MOMENTS)).toList())
        }

        internal fun unit(vector: FloatArray): FloatArray {
            require(vector.isNotEmpty() && vector.all { it.isFinite() }) { "Invalid reference vector" }
            var squared = 0.0
            for (value in vector) squared += value.toDouble() * value
            require(squared > 0.0 && squared.isFinite()) { "Zero reference vector" }
            val inverse = (1.0 / sqrt(squared)).toFloat()
            return FloatArray(vector.size) { vector[it] * inverse }
        }

        /**
         * PERF-15 (#222): the exact same left-to-right float sum as a plain
         * loop (bit-identical result: one accumulator, same order), unrolled
         * by four with one up-front bound so the JIT drops per-element range
         * checks on [b]. Never reassociate this into several accumulators:
         * that changes the low bits and so tie order and band edges.
         */
        internal fun dot(a: FloatArray, b: FloatArray): Float {
            val n = a.size
            if (b.size < n) throw IndexOutOfBoundsException("dot: ${b.size} < $n")
            var sum = 0f
            var k = 0
            val unrolled = n - (n and 3)
            while (k < unrolled) {
                sum += a[k] * b[k]
                sum += a[k + 1] * b[k + 1]
                sum += a[k + 2] * b[k + 2]
                sum += a[k + 3] * b[k + 3]
                k += 4
            }
            while (k < n) {
                sum += a[k] * b[k]
                k++
            }
            return sum
        }

        private fun isAfter(next: VisualVectorCursor, previous: VisualVectorCursor): Boolean {
            val byKey = next.mediaKey.compareTo(previous.mediaKey)
            return byKey > 0 || (byKey == 0 && (next.frameMs ?: -1L) > (previous.frameMs ?: -1L))
        }
    }
}

/**
 * [VisualVectorSource] over [VisualIndexStore]'s read API for one published
 * [epoch] and embedder [modelVersion]. [lookup] is a one-row keyset page that
 * starts just before [VisualMedia]'s (key, frame) position, so it needs no new
 * store API; it returns the vector only when key, frame and revision all match.
 *
 * [isCurrent] probes the first row of [epoch]: the store answers nothing for a
 * superseded or revoked epoch, and within one published epoch processed rows
 * are only added, never removed, so an empty probe after a non-empty scan means
 * the snapshot was replaced.
 */
class StoreVisualVectorSource(
    private val store: VisualIndexStore,
    private val epoch: String,
    override val modelVersion: String
) : VisualResidentCodeSource {
    override fun residentCodes(keepGoing: () -> Boolean): nl.atlas.gallery.featurevisual.store.ResidentCodes? =
        store.codeSnapshots.resident(epoch, modelVersion, keepGoing)

    override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> =
        store.loadActiveVectors(epoch, modelVersion, after, limit)

    override fun codePage(after: VisualVectorCursor?, limit: Int): List<VisualVectorCode> =
        store.loadActiveVectorCodes(epoch, modelVersion, after, limit)

    override fun lookup(media: VisualMedia): FloatArray? {
        // The store keeps an image at frame -1 and a keyframe at its frame_ms (>= 0).
        val before = (media.frameMs ?: -1L) - 1L
        val row = store.loadActiveVectors(epoch, modelVersion,
            VisualVectorCursor(epoch, modelVersion, media.key, before), 1).firstOrNull()
        return row?.takeIf { it.media == media }?.vector
    }

    override fun isCurrent(): Boolean =
        store.loadActiveVectors(epoch, modelVersion, null, 1).isNotEmpty()
}

/** Android inputs for a query: embedding and pose description of bitmaps. */
object VisualPoseInput {
    /**
     * Longest side handed to the pose estimator. The person detector sees
     * 224 px and the landmark crop 256 px of the body box, so this keeps a body
     * covering a third of the frame near crop resolution, at about 2 MB of
     * ARGB instead of 48 MB for a 12 MP photo (the #477 review note).
     */
    const val MAX_SIDE = 768

    /** Target size for [width] × [height]: unchanged when already small enough. */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Bad bitmap size" }
        val longest = max(width, height)
        if (longest <= MAX_SIDE) return width to height
        val scale = MAX_SIDE.toDouble() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /** Pose descriptor of an upright [bitmap], downscaled first. The caller owns [bitmap]. */
    fun describe(estimator: OnnxPoseEstimator, bitmap: Bitmap): FloatArray? {
        val (w, h) = targetSize(bitmap.width, bitmap.height)
        val small = if (w == bitmap.width && h == bitmap.height) bitmap
            else Bitmap.createScaledBitmap(bitmap, w, h, true)
        try {
            return estimator.describe(small)
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /**
     * A reference for a library item or a picked image: reuses the stored
     * vector when indexed, else decodes ([decode], a fresh bitmap this call
     * recycles) and embeds it with [embedder].
     */
    fun reference(
        media: VisualMedia?, embedder: SiglipImageEmbedder, decode: () -> Bitmap?
    ): VisualReference = VisualReference(media) {
        decode()?.let { bitmap ->
            try { embedder.embed(bitmap) } finally { bitmap.recycle() }
        }
    }
}
