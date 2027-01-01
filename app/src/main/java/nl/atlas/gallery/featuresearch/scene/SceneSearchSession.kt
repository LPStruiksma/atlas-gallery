package nl.atlas.gallery.featuresearch.scene

import android.util.Log
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.SCOPE_RESTARTS
import nl.atlas.gallery.featuresearch.awaitLiveScope
import nl.atlas.gallery.featuresearch.sameContentAs
import nl.atlas.gallery.featurevisual.nls.ScenePhaseTimings
import nl.atlas.gallery.featurevisual.nls.SceneSearchResult
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.query.SceneQueryNormalizer
import nl.atlas.gallery.featurevisual.search.SceneObservedCounts
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualMedia

/**
 * NLS-3C (#248): what scene search needs from the app. Every method may block:
 * call it on a worker only. The scope is the live face-discovery epoch the
 * visual index rides on (VS-S1c), exactly as for Find similar; a revoked,
 * replaced or never opted-in scope answers null or false, never older data.
 */
interface SceneSearchPort {
    /** The live, granted scope, or null (discovery or the visual index off). */
    fun liveScope(): String?

    /** True while [scope] is still the live, granted scope. */
    fun scopeCurrent(scope: String): Boolean

    /** KEEP-2 (#2266): the photo access that found scenes depend on, as for Find similar. */
    fun access(): Any? = liveScope()

    /** Read-only vectors of [scope]'s published visual index; null while it is off. */
    fun source(scope: String): VisualVectorSource?

    /** The canonical index key of [record], or null when it has no durable key. Pure. */
    fun mediaKey(record: MediaRecord): String?

    /** The current-grant URI of [media] (key and revision; frame ignored), or null. */
    fun authorizedUri(scope: String, media: VisualMedia): String?

    /** True when the verified tokenizer file is on the device. Never downloads. */
    fun tokenizerReady(): Boolean

    /** The offline text tower; it throws when the tokenizer is missing. */
    val encoder: SceneTextEncoder

    /** Observed face/person counts for the count rerank; unknown stays null. */
    fun observedCounts(media: VisualMedia): SceneObservedCounts = SceneObservedCounts()
}

/** Why a scene query cannot run yet; each has its own panel in Search. */
enum class SceneSearchProblem {
    /** Face discovery or the "Visual search index" opt-in is off. */
    INDEX_OFF,
    /** The index has no vectors for the shown photos yet. */
    INDEX_NOT_READY,
    /** The 4 MB language (tokenizer) file has not been downloaded. */
    NEEDS_LANGUAGE_FILE,
    /** The index was built by another image model: it must be rebuilt. */
    MODEL_MISMATCH
}

/** One scene tile: the gallery's own row, and for a video the matching moment. */
data class SceneTile(val record: MediaRecord, val frameMs: Long?, val cosine: Float)

/** Typed states; none is an open-ended spinner and none hides its reason. */
sealed interface SceneSearchState {
    data object Idle : SceneSearchState
    data class Searching(val query: String) : SceneSearchState
    data class Unavailable(val query: String, val problem: SceneSearchProblem) : SceneSearchState
    /** The normalizer refused the text (blank or too long); its own reason. */
    data class Rejected(val query: String, val reason: SceneQueryNormalizer.RejectionReason) : SceneSearchState
    /** The engine stopped: REVOKED, STALE, MODEL_MISMATCH or CANCELLED, verbatim. */
    data class Stopped(val query: String, val reason: String) : SceneSearchState
    /** A failure keeps the original throwable (type, message, cause, stack). */
    data class Failed(val query: String, val cause: Throwable) : SceneSearchState
    data class Results(
        val scope: String,
        val query: String,
        /** Ranked best first; one tile per item (a video at its best moment). */
        val tiles: List<SceneTile>,
        /** Index rows read inside the chip-filtered set. */
        val scanned: Int,
        /** The photo access these were found on ([SceneSearchPort.access]). */
        val access: Any? = scope
    ) : SceneSearchState {
        /** Where each video hit starts playing: its best matching moment. */
        val startPositions: Map<String, Long> =
            tiles.mapNotNull { t -> t.frameMs?.let { t.record.uri to it } }.toMap()
    }

    val queryOrNull: String?
        get() = when (this) {
            Idle -> null
            is Searching -> query
            is Unavailable -> query
            is Rejected -> query
            is Stopped -> query
            is Failed -> query
            is Results -> query
        }

    /** This is what a search for [query] ended with; another photo access ([Stopped]) is not an answer. */
    fun answers(query: String): Boolean = queryOrNull == query &&
        (this is Results || this is Unavailable || this is Failed || this is Rejected)
}

/**
 * NLS-3C (#248): one grant-scoped scene search over [VisualQueryEngine.searchScene].
 * The query runs inside [allowed] (the Search tab's chip-filtered, Hidden-free
 * catalogue), so the top K is ranked within the chosen people, dates and albums.
 * A newer [search] or [clear] wins over an older one; a result publishes only
 * while its scope is live. Holds no vectors between searches.
 *
 * KEEP-2 (#2266): found scenes outlive that scope while the photo access is the same.
 * The host shows only the ones its current library still has.
 */
class SceneSearchSession(
    private val port: SceneSearchPort,
    private val worker: CoroutineDispatcher = Dispatchers.IO
) {
    private val generation = AtomicLong()
    private val mutableState = MutableStateFlow<SceneSearchState>(SceneSearchState.Idle)
    val state: StateFlow<SceneSearchState> get() = mutableState

    /**
     * [keepShown], the same question to a newer library: the answer on screen stays until there is a new one,
     * and found scenes stay for good when there are none. "Looking for" in its place moved the photos under it.
     */
    suspend fun search(query: String, locale: Locale, allowed: List<MediaRecord>,
                       limit: Int = DEFAULT_LIMIT, keepShown: Boolean = false) {
        val request = generation.incrementAndGet()
        val shown = mutableState.value.takeIf { keepShown && it.answers(query) }
        if (shown == null) mutableState.value = SceneSearchState.Searching(query)
        val outcome = try {
            withContext(worker) {
                ScenePhaseTimings.timed(ScenePhaseTimings.TOTAL) { inAnyScope(request, query, locale, allowed, limit) }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (generation.get() == request && shown == null) mutableState.value = SceneSearchState.Idle
            throw cancelled
        } catch (revoked: SecurityException) {
            SceneSearchState.Stopped(query, "REVOKED: ${revoked.message}")
        } catch (failure: Exception) {
            SceneSearchState.Failed(query, failure)
        } catch (broken: LinkageError) {
            // ExceptionInInitializerError and friends: show the raw reason instead of
            // leaving "Looking for…" up forever (#2083 emulator run).
            SceneSearchState.Failed(query, broken)
        }
        if (generation.get() != request) return
        if (shown !is SceneSearchState.Results || outcome is SceneSearchState.Results) mutableState.value = outcome
        // Face discovery turned off is no answer either, but it does end the scenes on screen.
        else withContext(worker) { revalidate() }
    }

    /**
     * #2322: while the words are being typed, load the text model that a search for them would wait for. Not
     * where such a search has nothing to do, and nothing on screen changes. What goes wrong here goes
     * wrong again in the search, which shows it; the log has it for a search that never comes.
     */
    suspend fun prepare() = withContext(worker) {
        val context = currentCoroutineContext()
        try {
            val scope = port.liveScope()
            if (scope != null && port.tokenizerReady() && port.source(scope) != null)
                port.encoder.prepare { !context.isActive }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "The text model was not loaded ahead of a search", failure)
        } catch (broken: LinkageError) {
            Log.w(TAG, "The text model was not loaded ahead of a search", broken)
        }
        Unit
    }

    /** Blocking (call on a worker): drop results once their photo access is not the current one. */
    fun revalidate(): Boolean {
        val current = mutableState.value as? SceneSearchState.Results ?: return true
        val holds = try { current.access != null && port.access() == current.access }
            catch (_: SecurityException) { false }
        if (!holds) {
            generation.incrementAndGet()
            mutableState.value = SceneSearchState.Stopped(current.query, "REVOKED")
        }
        return holds
    }

    /** New text, closed Search or revoke: forget results; a late search cannot publish. */
    fun clear() {
        generation.incrementAndGet()
        mutableState.value = SceneSearchState.Idle
    }

    /** One search, once more when a newer library took its scope away halfway on the same access. */
    private suspend fun inAnyScope(request: Long, query: String, locale: Locale,
                                   allowed: List<MediaRecord>, limit: Int): SceneSearchState {
        var last: SceneSearchState = SceneSearchState.Searching(query)
        repeat(SCOPE_RESTARTS) {
            val access = port.access()
            last = run(request, query, locale, allowed, limit)
            if (last != SceneSearchState.Stopped(query, "REVOKED") || access == null || port.access() != access)
                return last
        }
        return last
    }

    private suspend fun run(request: Long, query: String, locale: Locale,
                            allowed: List<MediaRecord>, limit: Int): SceneSearchState {
        when (val normalized = SceneQueryNormalizer.normalize(query, locale)) {
            is SceneQueryNormalizer.Outcome.Rejected ->
                return SceneSearchState.Rejected(query, normalized.reason)
            is SceneQueryNormalizer.Outcome.Accepted -> Unit
        }
        val access = port.access()
        val scope = awaitLiveScope(port::liveScope, port::access)
            ?: return SceneSearchState.Unavailable(query, if (port.access() == null) SceneSearchProblem.INDEX_OFF
                else SceneSearchProblem.INDEX_NOT_READY)
        if (!port.tokenizerReady()) {
            return SceneSearchState.Unavailable(query, SceneSearchProblem.NEEDS_LANGUAGE_FILE)
        }
        val context = currentCoroutineContext()
        val cancelled = { !context.isActive || generation.get() != request }
        // Records by canonical key: the allowed set for ranking and the
        // resolution table back to the gallery's own rows.
        val byKey = ScenePhaseTimings.timed(ScenePhaseTimings.ALLOWED) {
            HashMap<String, MediaRecord>(allowed.size * 2).also { byKey ->
                allowed.forEachIndexed { index, record ->
                    if ((index and 1023) == 0 && cancelled()) throw CancellationException("Scene search superseded")
                    port.mediaKey(record)?.let { byKey.putIfAbsent(it, record) }
                }
            }
        }
        var attempts = 0
        while (true) {
            val source = port.source(scope)
                ?: return if (port.scopeCurrent(scope))
                    SceneSearchState.Unavailable(query, SceneSearchProblem.INDEX_OFF)
                    else SceneSearchState.Stopped(query, "REVOKED")
            val engine = VisualQueryEngine(source, excludedMediaKeys = { emptySet() },
                stillGranted = { port.scopeCurrent(scope) })
            val result = engine.searchScene(query, locale, port.encoder,
                observedCounts = port::observedCounts,
                limit = SCENE_TOP_K, isCancelled = cancelled,
                allowedMediaKeys = byKey.keys)
            when (result) {
                is SceneSearchResult.Rejected -> return SceneSearchState.Rejected(query, result.reason)
                is SceneSearchResult.Stopped -> when (result.reason) {
                    "CANCELLED" -> throw CancellationException("Scene search superseded")
                    "MODEL_MISMATCH" -> return SceneSearchState.Unavailable(query,
                        SceneSearchProblem.MODEL_MISMATCH)
                    // A rescan replaced the snapshot mid-query: once more on the new one.
                    "STALE" -> if (++attempts > MAX_STALE_RETRIES)
                        return SceneSearchState.Stopped(query, result.reason)
                    else -> return SceneSearchState.Stopped(query, result.reason)
                }
                is SceneSearchResult.Ranked -> {
                    if (result.scanned == 0) {
                        return SceneSearchState.Unavailable(query, SceneSearchProblem.INDEX_NOT_READY)
                    }
                    val tiles = resolve(scope, result, byKey, limit)
                    if (!port.scopeCurrent(scope)) return SceneSearchState.Stopped(query, "REVOKED")
                    return SceneSearchState.Results(scope, query, tiles, result.scanned, access ?: scope)
                }
            }
        }
    }

    private fun resolve(scope: String, result: SceneSearchResult.Ranked,
                        byKey: Map<String, MediaRecord>, limit: Int): List<SceneTile> {
        val seen = HashSet<String>()
        val tiles = ArrayList<SceneTile>()
        for (hit in result.hits) {
            if (tiles.size >= limit) break
            // Moments arrive per frame; the first one of a video is its best.
            if (!seen.add(hit.media.key)) continue
            val record = byKey[hit.media.key] ?: continue
            // A keyframe hit must land on a video row, an image hit on a photo.
            if (record.isVideo != (hit.media.frameMs != null)) continue
            val uri = port.authorizedUri(scope, hit.media) ?: continue
            if (uri != record.uri) continue
            tiles += SceneTile(record, hit.media.frameMs, hit.cosine)
        }
        return tiles
    }

    companion object {
        /** Tiles shown; the engine ranks its full top K inside the allowed set first. */
        const val DEFAULT_LIMIT = 60
        private const val TAG = "ATLAS_SCENE_SEARCH"
        private const val SCENE_TOP_K = 100
        const val MAX_STALE_RETRIES = 1
    }
}

/**
 * [tiles] as the [library] has them now, best first: without a photo that left it, was hidden or was
 * edited since the search ran. KEEP-2 (#2266): a newer library asks no scene search again.
 */
internal fun currentScenes(
    tiles: List<SceneTile>, library: List<MediaRecord>, checkpoint: () -> Unit = {}
): List<SceneTile> {
    if (tiles.isEmpty()) return tiles
    val wanted = tiles.mapTo(HashSet()) { it.record.uri }
    val now = HashMap<String, MediaRecord>()
    for ((index, record) in library.withIndex()) {
        if ((index and 511) == 0) checkpoint()
        if (now.size == wanted.size) break
        val uri = record.uri
        if (uri in wanted) now.putIfAbsent(uri, record)
    }
    return tiles.mapNotNull { tile ->
        now[tile.record.uri]?.takeIf { it.sameContentAs(tile.record) }?.let { tile.copy(record = it) }
    }
}

/**
 * Lexical first (exact file, album, date and name words), then scene-ranked
 * items not already shown. Lexical search stays the fallback: without scene
 * results the list is exactly [lexical].
 */
fun mergeSceneResults(lexical: List<MediaRecord>, scene: List<SceneTile>): List<MediaRecord> {
    if (scene.isEmpty()) return lexical
    val shown = HashSet<String>(lexical.size + scene.size)
    val out = ArrayList<MediaRecord>(lexical.size + scene.size)
    for (record in lexical) if (shown.add(record.uri)) out += record
    for (tile in scene) if (shown.add(tile.record.uri)) out += tile.record
    return out
}
