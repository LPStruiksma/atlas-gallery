package nl.atlas.gallery.featuresearch.face

import androidx.compose.foundation.lazy.grid.LazyGridState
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
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featureface.search.FaceQuery
import nl.atlas.gallery.featureface.search.FaceQueryEngine
import nl.atlas.gallery.featureface.search.FaceQueryStatus
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.SearchFailure
import nl.atlas.gallery.featuresearch.indexKeyOrNull
import nl.atlas.gallery.featuresearch.screenKeys
import nl.atlas.gallery.featuresearch.screenPlaces

/**
 * VS-F2b (#468): what search by face needs from the app's face-discovery
 * owner (PeopleDiscoveryHost). Every method may block: call it on IO only.
 * Every method answers for ONE face permission epoch; a revoked, replaced or
 * never opted-in scope answers null, false or zero, never older data.
 */
interface FaceSearchPort {
    /** The live, granted face-discovery epoch, or null (not opted in, revoked, held). */
    fun liveEpoch(): String?

    /** True while [epoch] is still the live, granted scope. */
    fun scopeCurrent(epoch: String): Boolean

    /** The read-only search corpus of [epoch]; null while revoked or never committed. */
    fun corpus(epoch: String): FaceSearchCorpus?

    /** [media]'s URI under the current grant at that exact revision, else null. */
    fun authorizedUri(epoch: String, media: IndexedMedia): String?

    /** [record]'s key in the index, whether or not it is indexed; null without a stable identity. */
    fun mediaKey(record: MediaRecord): String? = record.indexKeyOrNull()

    /** The reviewed name of [person] in [epoch]'s snapshot, or null. */
    fun personName(epoch: String, person: PersonKey): String?

    /**
     * Capture over the People scan's own detector/embedder and grant-gated
     * reader (VS-F2a). Null when [epoch] is no longer live.
     */
    fun queryCapture(epoch: String): QueryFaceCapture?

    /** The capture source for a gallery photo of [epoch], or null if not in its grant. */
    fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource?

    /** Indexed faces on [photo] at its current revision (0 when unknown or stale). */
    fun indexedFaceCount(epoch: String, photo: MediaRecord): Int
}

/** What a search by face starts from. */
sealed interface FaceReference {
    /** A face picked on a photo. */
    class Picked(val face: QueryFace) : FaceReference

    /**
     * Somebody named in Atlas (#181): the search starts from faces confirmed as
     * theirs, [cover] first. It never changes who anybody is.
     */
    class Person(val person: PersonKey, val cover: NativeFaceObservationId? = null) : FaceReference
}

/** One photo in the result grid, with the matched face boxes to highlight. */
data class FaceSearchHit(
    val record: MediaRecord,
    val tier: FaceMatchTier,
    val similarity: Float,
    /** Normalised (0..1) boxes of the faces that matched, best first. */
    val boxes: List<IndexedFaceBox>,
    /** #181: the moment of the best matching face in a video; null for a photo. */
    val frameMs: Long? = null,
    /** #181: this item's place in the screen's own order; -1 in a search of the whole library. */
    val at: Int = -1
)

/** Typed states of the result screen. Look-alikes are never part of any state. */
sealed interface FaceSearchState {
    data object Idle : FaceSearchState
    data object Searching : FaceSearchState
    /** Face discovery is off or has indexed no face yet: point to People's opt-in. */
    data object NotIndexed : FaceSearchState
    /** The query face came from another embedder version than the index. */
    data object VersionMismatch : FaceSearchState
    /** Photo access or the face scope was revoked or replaced; results were dropped. */
    data object Revoked : FaceSearchState
    /** The search exceeded available heap: results are discarded and a retry is possible. */
    data object Unavailable : FaceSearchState
    data object Failed : FaceSearchState
    data class Empty(val epoch: String) : FaceSearchState
    data class Results(
        val epoch: String,
        /** SAME_PERSON first, then PROBABLE, each by similarity; nothing else. */
        val hits: List<FaceSearchHit>,
        /** A confirmed person the top matches belong to, and their reviewed name. */
        val person: PersonKey?,
        val personName: String?,
        /** More media matched than the engine's media limit. */
        val truncated: Boolean
    ) : FaceSearchState {
        /** The viewer's list: exactly the ranked results, in result order. */
        val records: List<MediaRecord> = hits.map { it.record }
        /** The same hits in the order of the screen they were looked for in (#181). */
        val inPlaceOrder: List<FaceSearchHit> = if (hits.all { it.at < 0 }) hits else hits.sortedBy { it.at }
        val sure: List<FaceSearchHit> get() = hits.filter { it.tier == FaceMatchTier.SAME_PERSON }
        val possible: List<FaceSearchHit> get() = hits.filter { it.tier == FaceMatchTier.PROBABLE }
        /** Face boxes per result URI, for the viewer's highlight. */
        val boxesByUri: Map<String, List<IndexedFaceBox>> = hits.associate { it.record.uri to it.boxes }
    }
}

/**
 * One grant-scoped search-by-face session. [search] runs the corpus read and
 * URI resolution on [io] and the brute-force engine on [cpu]; nothing blocks
 * the caller's thread. A result is published only while its epoch is live,
 * a newer [search] or [clear] wins over an older one, and [revalidate] drops
 * results as soon as their scope is revoked or replaced. Holds no corpus,
 * vectors or pixels between searches; only record references, boxes and the
 * reason a search failed.
 *
 * [records] maps authorized URIs to the gallery's own current rows (the
 * permission-gated list the grid shows); a URI it does not know is left out.
 */
class FaceSearchSession(
    private val port: FaceSearchPort,
    private val records: (Set<String>) -> Map<String, MediaRecord>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val cpu: CoroutineDispatcher = Dispatchers.Default
) {
    private val generation = AtomicLong()
    private val mutableState = MutableStateFlow<FaceSearchState>(FaceSearchState.Idle)
    val state: StateFlow<FaceSearchState> get() = mutableState

    /** Why the last search ended without an answer, in its own words; null after one that answered. */
    @Volatile
    var failure: String? = null
        private set

    /** Scroll place of the results grid, kept while a photo or person page covers it (#1884). */
    var resultsGrid = LazyGridState()
        private set

    /**
     * A new Activity draws the results (rotation, #1944): the same scroll place, without the
     * layout objects of the Activity that is gone.
     */
    fun rehostResultsGrid() {
        resultsGrid = LazyGridState(resultsGrid.firstVisibleItemIndex, resultsGrid.firstVisibleItemScrollOffset)
    }

    suspend fun search(query: QueryFace, mediaLimit: Int = MEDIA_LIMIT) =
        search(FaceReference.Picked(query), mediaLimit = mediaLimit)

    /**
     * Searches the whole library, or only [inside]: the photos and videos of one
     * screen, in that screen's order (#181). The engine and its ranking are the
     * same; hits outside [inside] are left out before anything is cut, so a screen's
     * own matches are never lost to better ones elsewhere. Then [mediaLimit] counts them.
     */
    suspend fun search(
        reference: FaceReference, inside: List<MediaRecord>? = null, mediaLimit: Int = MEDIA_LIMIT
    ) {
        val request = generation.incrementAndGet()
        resultsGrid = LazyGridState()
        mutableState.value = FaceSearchState.Searching
        val why = SearchFailure("search by face")
        val outcome = try {
            withContext(io) { run(reference, inside, mediaLimit, why) }
        } catch (cancelled: CancellationException) {
            if (generation.get() == request) mutableState.value = FaceSearchState.Idle
            throw cancelled
        } catch (full: OutOfMemoryError) {
            // OOM is an Error, not an Exception. Keep it at the session
            // boundary so a large corpus cannot crash the whole gallery.
            // Discard the partial corpus; the next search starts fresh.
            why.because(full)
            FaceSearchState.Unavailable
        } catch (refused: SecurityException) {
            why.because(refused)
            FaceSearchState.Revoked
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            why.because(interrupted)
            FaceSearchState.Failed
        } catch (broken: Exception) {
            // A corrupt index or broken query is a failure, never "no matches".
            why.because(broken)
            FaceSearchState.Failed
        }
        if (generation.get() == request) {
            failure = why.text
            mutableState.value = outcome
        }
    }

    /**
     * Blocking (call on IO): drop results whose scope is gone. Called on
     * every host change and gallery publication, and before opening a result.
     */
    fun revalidate(): Boolean {
        val epoch = when (val current = mutableState.value) {
            is FaceSearchState.Results -> current.epoch
            is FaceSearchState.Empty -> current.epoch
            else -> return true
        }
        val live = try { port.scopeCurrent(epoch) && port.liveEpoch() == epoch }
            catch (_: SecurityException) { false }
        if (!live) {
            generation.incrementAndGet()
            failure = "The library or photo access changed after the search"
            mutableState.value = FaceSearchState.Revoked
        }
        return live
    }

    /** Closed route or revoke: forget results; a late search cannot publish. */
    fun clear() {
        generation.incrementAndGet()
        resultsGrid = LazyGridState()
        mutableState.value = FaceSearchState.Idle
    }

    private suspend fun run(
        reference: FaceReference, inside: List<MediaRecord>?, mediaLimit: Int, why: SearchFailure
    ): FaceSearchState {
        val epoch = port.liveEpoch()
            ?: return FaceSearchState.NotIndexed.also { why.because("People is off, or has not read this library yet") }
        val corpus = port.corpus(epoch)
            ?: return if (port.scopeCurrent(epoch))
                FaceSearchState.NotIndexed.also { why.because("People has not finished a first scan") }
                else FaceSearchState.Revoked.also { why.because("The library changed before the search began") }
        if (corpus.faceCount == 0)
            return FaceSearchState.NotIndexed.also { why.because("People has not found a face yet") }
        val worker = currentCoroutineContext()
        val places = inside?.let { screenPlaces(it) { worker.ensureActive() } }
        val keys = inside?.let { screenKeys(it, { worker.ensureActive() }, port::mediaKey) }
        // The whole library's grid shows photos only: videos get no share, so a library full of
        // matching video moments can never crowd photos out of the limit. Inside a screen
        // nothing is cut before the screen's own items are picked out.
        val photoLimit = if (inside == null) mediaLimit else FaceQuery.MAX_MEDIA_LIMIT
        val videoLimit = if (inside == null) 0 else FaceQuery.MAX_MEDIA_LIMIT
        val faceQuery = when (reference) {
            is FaceReference.Picked -> FaceQuery(reference.face.modelVersion, listOf(reference.face.embedding),
                mediaLimit = photoLimit, videoMediaLimit = videoLimit)
            is FaceReference.Person -> {
                val seeds = seedFaces(corpus, reference)
                if (seeds.isEmpty()) return FaceSearchState.Failed.also {
                    why.because("None of this person's confirmed faces is in the face index now")
                }
                FaceQuery(corpus.modelVersion, seedFaces = seeds,
                    mediaLimit = photoLimit, videoMediaLimit = videoLimit)
            }
        }
        val result = withContext(cpu) { FaceQueryEngine.search(corpus, faceQuery) }
        when (result.status) {
            FaceQueryStatus.MODEL_MISMATCH -> return FaceSearchState.VersionMismatch.also {
                why.because("The face was read with ${faceQuery.modelVersion}, the index with ${corpus.modelVersion}")
            }
            FaceQueryStatus.UNAVAILABLE ->
                return FaceSearchState.Revoked.also { why.because("The face index was replaced during the search") }
            FaceQueryStatus.OK -> Unit
        }
        if (!port.scopeCurrent(epoch)) return changedMeanwhile(why)
        // Only media that still resolve through the live grant at their exact
        // indexed revision; an edited, deleted or unpermitted photo is left out.
        // Asking the grant is the slow part, so only what can be shown is asked about: inside a
        // screen its own items, best first, up to the limit.
        val uris = LinkedHashMap<String, String>()
        var cut = result.truncated
        for (hit in result.hits) {
            if (hit.tier == FaceMatchTier.LOOKALIKE_EXCLUDED) continue
            if (keys != null && hit.media.key !in keys) continue
            if (keys != null && uris.size >= mediaLimit) {
                cut = true
                break
            }
            val uri = port.authorizedUri(epoch, hit.media) ?: continue
            if (places != null && uri !in places) continue
            uris[hit.media.key] = uri
        }
        val rows = if (uris.isEmpty()) emptyMap() else records(uris.values.toHashSet())
        val hits = result.hits.mapNotNull { hit ->
            if (hit.tier == FaceMatchTier.LOOKALIKE_EXCLUDED) return@mapNotNull null
            val uri = uris[hit.media.key] ?: return@mapNotNull null
            val record = rows[uri] ?: return@mapNotNull null
            if (record.isVideo != hit.isVideo || record.isVideo && places == null) return@mapNotNull null
            FaceSearchHit(record, hit.tier, hit.bestSimilarity,
                // A box belongs to one moment of a video: it would lie wrong over the rest of it.
                if (record.isVideo) emptyList()
                else hit.faces.filter { it.tier != FaceMatchTier.LOOKALIKE_EXCLUDED }.map { it.box },
                frameMs = hit.bestFrameMs.takeIf { record.isVideo }, at = places?.get(uri) ?: -1)
        }
        val name = result.resolvedPerson?.let { port.personName(epoch, it) }
        if (!port.scopeCurrent(epoch)) return changedMeanwhile(why)
        if (hits.isEmpty()) return FaceSearchState.Empty(epoch)
        return FaceSearchState.Results(epoch, hits,
            result.resolvedPerson.takeIf { name != null }, name, cut)
    }

    private fun changedMeanwhile(why: SearchFailure): FaceSearchState =
        FaceSearchState.Revoked.also { why.because("The library or photo access changed during the search") }

    /**
     * Up to the engine's own number of faces confirmed as [reference], its cover first. A cover
     * that has been given to somebody else since it was drawn is not theirs, and brings nobody.
     */
    private fun seedFaces(corpus: FaceSearchCorpus, reference: FaceReference.Person): Set<NativeFaceObservationId> {
        val seeds = LinkedHashSet<NativeFaceObservationId>()
        val theirs = corpus.confirmedFaces[reference.person].orEmpty().map { corpus.faceIds[it] }.sorted()
        reference.cover?.takeIf { it.localHex in theirs }?.let(seeds::add)
        theirs.forEach { if (seeds.size < FaceQuery.MAX_QUERY_FACES) seeds += NativeFaceObservationId(it) }
        return seeds
    }

    companion object {
        /** Results are a browsing grid, not an export: the first 5,000 photos. */
        const val MEDIA_LIMIT = FaceQuery.DEFAULT_MEDIA_LIMIT
    }
}

/** Why a reference photo cannot start a search yet (#478 follow-up). */
enum class FaceReferenceProblem {
    /** Face discovery is off, revoked or replaced. */
    NOT_INDEXED,
    /**
     * The photo is not (yet) in face discovery's catalogue: added after the
     * last scan, edited since, or outside the current grant.
     */
    NOT_IN_CATALOGUE,
    /** The face models are not loaded in this process yet (no scan ran). */
    MODELS_NOT_READY,
    /** Reading the face scope failed; nothing was changed. */
    FAILED
}

/** Preparing the picker for one reference photo; every outcome is final. */
sealed interface FaceReferencePreparation {
    data object Loading : FaceReferencePreparation
    class Ready(val source: QueryFaceSource, val capture: QueryFaceCapture) : FaceReferencePreparation
    data class Unavailable(val problem: FaceReferenceProblem) : FaceReferencePreparation {
        /** What failed, in its own words, when it was an error. */
        var reason: String? = null
            private set

        internal fun because(error: Throwable) = apply {
            reason = SearchFailure("face reference").also { it.because(error) }.text
        }
    }
}

/**
 * Blocking (IO): the picker's source and capture for [photo] under [epoch],
 * or the typed reason it can't be searched. Replaces the open-ended
 * "Preparing this photo…" spinner: a null answer is never "still loading".
 */
fun prepareFaceReference(port: FaceSearchPort, epoch: String?, photo: MediaRecord): FaceReferencePreparation {
    if (epoch == null) return FaceReferencePreparation.Unavailable(FaceReferenceProblem.NOT_INDEXED)
    return try {
        if (!port.scopeCurrent(epoch))
            return FaceReferencePreparation.Unavailable(FaceReferenceProblem.NOT_INDEXED)
        val source = port.querySource(epoch, photo)
            ?: return FaceReferencePreparation.Unavailable(
                if (port.scopeCurrent(epoch)) FaceReferenceProblem.NOT_IN_CATALOGUE
                else FaceReferenceProblem.NOT_INDEXED)
        val capture = port.queryCapture(epoch)
            ?: return FaceReferencePreparation.Unavailable(
                if (port.scopeCurrent(epoch)) FaceReferenceProblem.MODELS_NOT_READY
                else FaceReferenceProblem.NOT_INDEXED)
        FaceReferencePreparation.Ready(source, capture)
    } catch (refused: SecurityException) {
        FaceReferencePreparation.Unavailable(FaceReferenceProblem.NOT_INDEXED).because(refused)
    } catch (broken: RuntimeException) {
        FaceReferencePreparation.Unavailable(FaceReferenceProblem.FAILED).because(broken)
    }
}
