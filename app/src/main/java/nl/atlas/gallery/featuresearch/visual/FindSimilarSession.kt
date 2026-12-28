package nl.atlas.gallery.featuresearch.visual

import androidx.compose.foundation.lazy.grid.LazyGridState
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.ResultsFilter
import nl.atlas.gallery.featuresearch.SCOPE_RESTARTS
import nl.atlas.gallery.featuresearch.SearchFailure
import nl.atlas.gallery.featuresearch.awaitLiveScope
import nl.atlas.gallery.featuresearch.indexKeyOrNull
import nl.atlas.gallery.featuresearch.sameContentAs
import nl.atlas.gallery.featuresearch.screenKeys
import nl.atlas.gallery.featuresearch.screenPlaces
import nl.atlas.gallery.featurevisual.search.OnlyTheseMedia
import nl.atlas.gallery.featurevisual.search.VisualHit
import nl.atlas.gallery.featurevisual.search.VisualPoseState
import nl.atlas.gallery.featurevisual.search.VisualQuery
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualQueryResult
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.search.VisualReference
import nl.atlas.gallery.featurevisual.search.VisualSearchUiState
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualMedia

/** What "Find similar" starts from: a gallery item, at [frameMs] in a video. */
data class FindSimilarReference(val record: MediaRecord, val frameMs: Long? = null) {
    init {
        require(frameMs == null || (record.isVideo && frameMs >= 0)) { "A frame time needs a video" }
    }
}

/**
 * VS-S2b (#468): what "Find similar" needs from the app. Every method may
 * block: call it on a worker only. A scope is the live face-discovery epoch
 * the visual index rides on (VS-S1c); a revoked, replaced or never opted-in
 * scope answers null or false, never older data.
 */
interface FindSimilarPort {
    /** The SigLIP version [embed] produces; must equal the index's. */
    val modelVersion: String

    /** The live, granted scope, or null (discovery off, revoked, held). */
    fun liveScope(): String?

    /** True while [scope] is still the live, granted scope. */
    fun scopeCurrent(scope: String): Boolean

    /**
     * KEEP-2 (#2266): the photo access that results on screen depend on, while face discovery is on;
     * null once either is gone. Equal answers mean the same access: a newer library, which starts
     * another scope, does not change it. By default the scope itself, so any new one ends the results.
     */
    fun access(): Any? = liveScope()

    /** Read-only vectors of [scope]'s published visual index; null while it is off. */
    fun source(scope: String): VisualVectorSource?

    /** [record]'s library identity under [scope]'s grant (frame null), or null. */
    fun media(scope: String, record: MediaRecord): VisualMedia?

    /** [record]'s key in the index, whether or not it is indexed; null without a stable identity. */
    fun mediaKey(record: MediaRecord): String? = record.indexKeyOrNull()

    /** The current-grant URI of [media] (key and revision; frame ignored), or null. */
    fun authorizedUri(scope: String, media: VisualMedia): String?

    /**
     * A fresh SigLIP vector of [reference] (a photo, or a video frame). Null
     * or an exception means it could not be read. SecurityException: revoked.
     */
    fun embed(reference: FindSimilarReference): FloatArray?

    /** Pose descriptor of [reference]; null without a body. May throw (no pose model). */
    fun referencePose(reference: FindSimilarReference): FloatArray?

    /** Pose descriptor of a hit at its authorized [uri]; null without a body. */
    fun candidatePose(media: VisualMedia, uri: String): FloatArray?

    /** Frees the on-device models; the next call opens them again. */
    fun release() = Unit
}

/** One tile: the gallery's own row, and for a video the matching moment. */
data class SimilarHit(
    val record: MediaRecord,
    val frameMs: Long?,
    val hit: VisualHit,
    /** #181: this item's place in the screen's own order; -1 in a search of the whole library. */
    val at: Int = -1
)

/** Why a reference can't be searched yet; each has its own message (#478 follow-up). */
enum class FindSimilarProblem {
    /** Face discovery or the "Visual search index" opt-in (Library status & settings) is off. */
    INDEX_OFF,
    /** The index has no vectors yet, or it was being republished (twice). */
    INDEX_NOT_READY,
    /** The reference photo or video frame could not be decoded or embedded. */
    REFERENCE_UNREADABLE
}

/** Typed states of the Find similar route; none of them is an open-ended spinner. */
sealed interface FindSimilarState {
    data object Idle : FindSimilarState
    data object Searching : FindSimilarState
    data class NotSearchable(val problem: FindSimilarProblem) : FindSimilarState
    data object VersionMismatch : FindSimilarState
    /** Photo access changed or face discovery was turned off; results were dropped. */
    data object Revoked : FindSimilarState
    data object Failed : FindSimilarState
    data class Results(
        val scope: String,
        val reference: FindSimilarReference,
        /** Resolved tiles in the shown order (semantic, or pose re-ranked). All still in the library. */
        val hits: List<SimilarHit>,
        /** The semantic result over exactly [hits]' rows, in semantic order. */
        val semantic: VisualQueryResult,
        /** What the screen shows: [semantic], or its pose re-rank. */
        val shown: VisualQueryResult,
        val poseEnabled: Boolean,
        /** The photo access these were found on ([FindSimilarPort.access]). */
        val access: Any? = scope,
        /** All that was found: a photo that left the library returns to its place with Undo. */
        val found: Found = Found(hits, semantic, shown)
    ) : FindSimilarState {
        /** [hits], [semantic] and [shown] of a search, before the library changed under them. */
        data class Found(val hits: List<SimilarHit>, val semantic: VisualQueryResult, val shown: VisualQueryResult)

        /** What is left of [found] in the library's current [rows], by URI, with those rows. */
        internal fun showing(found: Found, rows: Map<String, MediaRecord>): Results {
            val left = found.hits.mapNotNull { hit ->
                rows[hit.record.uri]?.takeIf { it.sameContentAs(hit.record) }
                    ?.let { if (it == hit.record) hit else hit.copy(record = it) }
            }
            if (left.size == found.hits.size)
                return copy(hits = left, semantic = found.semantic, shown = found.shown, found = found)
            val media = left.mapTo(HashSet()) { it.hit.media }
            return copy(hits = left, semantic = found.semantic.only(media), shown = found.shown.only(media),
                found = found)
        }

        private fun VisualQueryResult.only(media: Set<VisualMedia>) = copy(hits = hits.filter { it.media in media })

        /** The viewer's list while the results stand as they were ranked: exactly the shown tiles. */
        val records: List<MediaRecord> = hits.map { it.record }

        /** Where each video hit starts playing: its best matching moment. */
        val startPositions: Map<String, Long> =
            hits.mapNotNull { h -> h.frameMs?.let { h.record.uri to it } }.toMap()

        fun hitFor(media: VisualMedia): SimilarHit? =
            hits.firstOrNull { it.hit.media == media }

        private val uris: Set<String> = records.mapTo(HashSet()) { it.uri }

        /** Whether [items] are all results, as in a sorted or narrowed viewer list. One lookup per item. */
        fun holds(items: List<MediaRecord>) = items.isNotEmpty() && items.all { it.uri in uris }
    }

    /** The stateless VisualSearchResultsScreen's state, or null for a typed problem. */
    fun ui(): VisualSearchUiState? = when (this) {
        Idle, Searching -> VisualSearchUiState.Loading
        VersionMismatch -> VisualSearchUiState.VersionMismatch
        Revoked -> VisualSearchUiState.Revoked
        is Results -> VisualSearchUiState.Results(shown)
        is NotSearchable, Failed -> null
    }
}

/**
 * One grant-scoped Find similar session over [VisualQueryEngine]. [search]
 * reads the index, embeds the reference when needed and resolves URIs on
 * [worker]; nothing blocks the caller's thread. A result is published only
 * while its scope is live, and a newer [search] or [clear] wins over an older
 * one. A snapshot superseded mid-query (STALE) is queried once more on the new
 * one. Holds no vectors or pixels between searches; only record references,
 * scores and the reason a search failed.
 *
 * KEEP-2 (#2266): results outlive the scope they were found in. [revalidate] drops them
 * as soon as the photo access changes or face discovery goes off; in a newer library they
 * stay, in their order, without the photos that left it.
 *
 * [records] maps authorized URIs to the gallery's own current rows (the
 * permission-gated, unhidden list the grid shows); a URI it does not know is left out.
 * [library] is another value whenever [records] may answer differently.
 */
class FindSimilarSession(
    private val port: FindSimilarPort,
    private val records: (Set<String>) -> Map<String, MediaRecord>,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
    private val library: () -> Any? = { Any() }
) {
    private val generation = AtomicLong()
    /** The results that were last compared with the library, and that library. */
    private var compared: Pair<FindSimilarState, Any?>? = null
    private val mutableState = MutableStateFlow<FindSimilarState>(FindSimilarState.Idle)
    val state: StateFlow<FindSimilarState> get() = mutableState

    /** Why the last search ended without an answer, in its own words; null after one that answered. */
    @Volatile
    var failure: String? = null
        private set

    /** Scroll place of the results grid, kept while a photo covers it (as for face results, #1884). */
    var resultsGrid = LazyGridState()
        private set

    /** What narrows these results; it goes with them. */
    var filter = ResultsFilter()
        private set

    /** A new Activity draws the results: the same place, without the old Activity's layout objects. */
    fun rehostResultsGrid() {
        resultsGrid = LazyGridState(resultsGrid.firstVisibleItemIndex, resultsGrid.firstVisibleItemScrollOffset)
    }

    /**
     * The search these results belong to (SORT-1R #177): another reference is another search, and
     * its results open on Relevance. The pose switch re-ranks the same search. Unique across
     * processes, because the chosen order is kept on disk.
     */
    var searchId = UUID.randomUUID().toString()
        private set

    /**
     * Searches the whole library, or only [inside]: the photos and videos of one
     * screen, in that screen's order (#181). The same engine then ranks only those,
     * so [limit] counts the screen's own items.
     */
    suspend fun search(
        reference: FindSimilarReference,
        limit: Int = VisualQuery.DEFAULT_LIMIT,
        inside: List<MediaRecord>? = null
    ) {
        val request = generation.incrementAndGet()
        resultsGrid = LazyGridState()
        filter = ResultsFilter()
        searchId = UUID.randomUUID().toString()
        mutableState.value = FindSimilarState.Searching
        val why = SearchFailure("find similar")
        val outcome = guarded(request, why) { inAnyScope(reference, limit, inside, why) }
        if (generation.get() != request) return
        publish(outcome, why)
    }

    /**
     * The "Emphasise pose" switch. On: re-ranks the semantic top 50 by body
     * pose (the screen shows "Matching body poses…" meanwhile); off: the
     * semantic order again, at once. Nothing happens without results.
     */
    suspend fun setPose(enabled: Boolean) {
        val current = mutableState.value as? FindSimilarState.Results ?: return
        if (current.poseEnabled == enabled) return
        val request = generation.incrementAndGet()
        val all = current.found
        val plain = FindSimilarState.Results.Found(reorder(all.hits, all.semantic), all.semantic, all.semantic)
        mutableState.value = current.showing(plain, current.rows()).copy(poseEnabled = enabled)
        if (!enabled) return
        val why = SearchFailure("emphasise pose")
        val outcome = guarded(request, why) {
            val byMedia = current.hits.associateBy { it.hit.media }
            val held = { port.access() == current.access }
            val engine = VisualQueryEngine(NoVectors(port.modelVersion), stillGranted = held)
            val ranked = engine.emphasisePose(all.semantic,
                referencePose = { port.referencePose(current.reference) },
                candidatePose = { media ->
                    byMedia[media]?.let { port.candidatePose(media, it.record.uri) }
                })
            // The library can have changed meanwhile: only what is left of the results is shown.
            val latest = mutableState.value as? FindSimilarState.Results ?: current
            when {
                ranked.status == VisualQueryStatus.REVOKED || !held() -> FindSimilarState.Revoked
                else -> latest.showing(FindSimilarState.Results.Found(
                    reorder(all.hits, ranked), all.semantic, ranked), latest.rows())
            }
        }
        if (generation.get() != request) return
        publish(outcome, why)
    }

    private suspend fun publish(outcome: FindSimilarState, why: SearchFailure) {
        // An answer has no reason: a first try that met a changing library is no failure then.
        failure = why.text.takeUnless { outcome is FindSimilarState.Results }
        mutableState.value = outcome
        // The library can have changed while the search ran.
        if (outcome is FindSimilarState.Results) withContext(worker) { revalidate() }
    }

    private fun FindSimilarState.Results.rows() = hits.associate { it.record.uri to it.record }

    /**
     * Blocking (call on a worker): false, and the results are gone, once the photo access they were
     * found on is not the current one. Otherwise they follow the library: a photo that left it, was
     * edited or was hidden leaves the results, and the others keep their place. Called on every host
     * change, gallery publication and change of the Hidden set, and before opening a result.
     */
    @Synchronized
    fun revalidate(): Boolean {
        val current = mutableState.value as? FindSimilarState.Results ?: return true
        return try {
            if (current.access == null || port.access() != current.access)
                throw SecurityException("photo access changed")
            val now = library()
            if (compared?.first !== current || compared?.second != now) {
                val left = current.showing(current.found,
                    records(current.found.hits.mapTo(HashSet()) { it.record.uri }))
                // Unless a new search or a closed page came first. Equal results stay the same object.
                if (mutableState.compareAndSet(current, left)) compared = mutableState.value to now
            }
            true
        } catch (_: SecurityException) {
            generation.incrementAndGet()
            failure = "Photo access changed, or People was turned off, after the search"
            mutableState.value = FindSimilarState.Revoked
            false
        }
    }

    /** Closed route or revoke: forget results and free the models; a late search cannot publish. */
    fun clear() {
        generation.incrementAndGet()
        resultsGrid = LazyGridState()
        filter = ResultsFilter()
        mutableState.value = FindSimilarState.Idle
        try { port.release() } catch (_: RuntimeException) { }
    }

    private suspend fun guarded(
        request: Long, why: SearchFailure, block: suspend () -> FindSimilarState
    ): FindSimilarState =
        try {
            withContext(worker) { block() }
        } catch (cancelled: CancellationException) {
            if (generation.get() == request) mutableState.value = FindSimilarState.Idle
            throw cancelled
        } catch (refused: SecurityException) {
            why.because(refused)
            FindSimilarState.Revoked
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            why.because(interrupted)
            FindSimilarState.Failed
        } catch (broken: Exception) {
            // A corrupt index or a broken query is a failure, never "nothing similar".
            why.because(broken)
            FindSimilarState.Failed
        }

    /** One search, once more when a newer library took its scope away halfway on the same access. */
    private suspend fun inAnyScope(
        reference: FindSimilarReference, limit: Int, inside: List<MediaRecord>?, why: SearchFailure
    ): FindSimilarState {
        repeat(SCOPE_RESTARTS) {
            val access = port.access()
            val scope = awaitLiveScope(port::liveScope, port::access)
                ?: return if (port.access() == null) indexOff(why) else notReady(why, "People has not read this library yet")
            val outcome = run(scope, access ?: scope, reference, limit, inside, why)
            if (outcome != FindSimilarState.Revoked || access == null || port.access() != access) return outcome
        }
        return FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_NOT_READY)
    }

    private fun indexOff(why: SearchFailure): FindSimilarState {
        why.because("The visual search index is off, or has not read this library yet")
        return FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_OFF)
    }

    private fun notReady(why: SearchFailure, reason: String): FindSimilarState {
        why.because(reason)
        return FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_NOT_READY)
    }

    private fun changedMeanwhile(why: SearchFailure): FindSimilarState {
        why.because("The library or photo access changed during the search")
        return FindSimilarState.Revoked
    }

    private suspend fun run(
        scope: String, access: Any, reference: FindSimilarReference, limit: Int, inside: List<MediaRecord>?,
        why: SearchFailure
    ): FindSimilarState {
        val own = port.media(scope, reference.record)
        val referenceMedia = own?.copy(frameMs = reference.frameMs)
        val worker = currentCoroutineContext()
        val keys = inside?.let { screenKeys(it, { worker.ensureActive() }, port::mediaKey) }
        var attempts = 0
        while (true) {
            val index = port.source(scope) ?: return if (port.scopeCurrent(scope)) indexOff(why) else changedMeanwhile(why)
            val source = if (keys == null) index else OnlyTheseMedia(index, keys) {
                worker.ensureActive()
                port.scopeCurrent(scope)
            }
            var unreadable = false
            val embed: () -> FloatArray? = {
                val vector = try { port.embed(reference) }
                    catch (revoked: SecurityException) { throw revoked }
                    catch (broken: RuntimeException) { unreadable = true; why.because(broken); null }
                if (vector == null && !unreadable) {
                    unreadable = true
                    why.because("The picture gave no image to compare")
                }
                vector
            }
            val engine = VisualQueryEngine(source) { port.scopeCurrent(scope) }
            val result = engine.search(VisualQuery(port.modelVersion,
                VisualReference(referenceMedia, embed), limit))
            when (result.status) {
                VisualQueryStatus.OK -> return resolve(scope, access, reference, own, result,
                    inside?.let { screenPlaces(it) { worker.ensureActive() } }) ?: changedMeanwhile(why)
                VisualQueryStatus.NOT_INDEXED -> return if (unreadable)
                    FindSimilarState.NotSearchable(FindSimilarProblem.REFERENCE_UNREADABLE)
                    else notReady(why, if (inside == null) "The visual search index is empty"
                        else "None of these ${inside.size} photos and videos is in the visual search index yet")
                VisualQueryStatus.MODEL_MISMATCH -> return FindSimilarState.VersionMismatch.also {
                    why.because("The picture is read with ${port.modelVersion}, the index with ${index.modelVersion}")
                }
                VisualQueryStatus.REVOKED -> return changedMeanwhile(why)
                // A rescan replaced the snapshot mid-query: once more on the new one.
                VisualQueryStatus.STALE -> if (++attempts > MAX_STALE_RETRIES)
                    return notReady(why, "The visual search index was rewritten twice during the search")
            }
        }
    }

    /** The tiles of [result], or null once [scope] is gone. */
    private fun resolve(
        scope: String, access: Any, reference: FindSimilarReference, own: VisualMedia?, result: VisualQueryResult,
        places: Map<String, Int>?
    ): FindSimilarState.Results? {
        // One tile per item (a video at its best moment), never the reference itself.
        val seen = HashSet<String>()
        own?.let { seen += it.key }
        val picked = ArrayList<Pair<VisualHit, String>>()
        for (hit in result.hits) {
            if (!seen.add(hit.media.key)) continue
            val uri = port.authorizedUri(scope, hit.media) ?: continue
            if (places != null && uri !in places) continue
            picked += hit to uri
        }
        if (reference.record.uri.isNotEmpty()) picked.removeAll { it.second == reference.record.uri }
        val rows = if (picked.isEmpty()) emptyMap() else records(picked.mapTo(HashSet()) { it.second })
        val hits = picked.mapNotNull { (hit, uri) ->
            val record = rows[uri] ?: return@mapNotNull null
            // A keyframe hit must land on a video row, an image hit on a photo.
            if (record.isVideo != (hit.media.frameMs != null)) return@mapNotNull null
            SimilarHit(record, hit.media.frameMs, hit, places?.get(uri) ?: -1)
        }
        if (!port.scopeCurrent(scope)) return null
        val semantic = result.copy(hits = hits.map { it.hit })
        return FindSimilarState.Results(scope, reference, hits, semantic, semantic, poseEnabled = false, access)
    }

    /** [hits] in [order]'s hit order, carrying [order]'s (pose) scores. */
    private fun reorder(hits: List<SimilarHit>, order: VisualQueryResult): List<SimilarHit> {
        val byMedia = hits.associateBy { it.hit.media }
        return order.hits.mapNotNull { h -> byMedia[h.media]?.copy(hit = h) }
    }

    /** emphasisePose reads no vectors; it only needs the grant check. */
    private class NoVectors(override val modelVersion: String) : VisualVectorSource {
        override fun page(after: nl.atlas.gallery.featurevisual.store.VisualVectorCursor?, limit: Int) =
            emptyList<nl.atlas.gallery.featurevisual.store.VisualIndexedVector>()
        override fun lookup(media: VisualMedia): FloatArray? = null
    }

    companion object {
        /** A snapshot superseded mid-query is retried this many times. */
        const val MAX_STALE_RETRIES = 1
    }
}

/** True while the shown result is still the semantic one and pose is on: re-ranking. */
val FindSimilarState.Results.poseRunning: Boolean
    get() = poseEnabled && shown.pose == VisualPoseState.OFF
