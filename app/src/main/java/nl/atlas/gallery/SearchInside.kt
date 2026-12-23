package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.face.FaceReference
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featurevisual.search.VisualMatchBand

/** The words for the screen a search stays in. */
internal data class SearchInsidePlace(
    /** Mid-sentence, as in "Matches in Harbour" or "Matches in these people". */
    val name: String,
    /** The screen's own order on the order line. */
    val orderName: String,
    /** The words or chips that already narrow the screen, e.g. “beach”; null without. */
    val narrowed: String? = null
) {
    /** The place as one phrase, with what narrows it, so no filter is left unsaid. */
    val phrase: String get() = if (narrowed == null) name else "$name with $narrowed"
}

/**
 * What the app has now, for working out again which photos a screen holds. A list
 * that is still being read is null, so it is never taken for an empty one.
 */
internal class SearchInsideSources(
    /** Every photo and video the app may show, in Pictures' order. */
    val library: List<MediaRecord>?,
    /** The same without the albums hidden from Pictures: what Pictures and the People list show. */
    val pictures: List<MediaRecord>?,
    val people: List<PersonEntry>,
    val named: ScopedNamedPeople,
    /** People's own version of who is on which photo. The names alone stay the same when a photo leaves a person. */
    val roster: String?,
    /** The gallery publication People is asked under; null without a readable library. */
    val grant: String?,
    val host: PeopleDiscoveryHost,
    val listAlbums: List<AlbumEntry>?
) {
    /** By identity: the library alone can hold 150,000 records. */
    fun sameAs(other: SearchInsideSources): Boolean = sameLibrary(other) && pictures === other.pictures &&
        people === other.people && named === other.named && roster == other.roster && listAlbums === other.listAlbums

    /** False once photos worked out from [other] can be of another library than this one. */
    fun sameLibrary(other: SearchInsideSources): Boolean = library === other.library && grant == other.grant
}

/** The order the results are shown in; both hold exactly the same items. */
internal enum class SearchInsideOrder { BEST, SCREEN }

/** Somebody named in Atlas to search for, with the face People shows for them. */
internal data class SearchInsidePerson(val key: PersonKey, val name: String, val cover: NativeFaceObservationId?)

/** One result: the item, whether the engine is sure of it, and in a video the matching moment. */
internal class SearchInsideTile(val record: MediaRecord, val sure: Boolean, val frameMs: Long?)

/** The results in one order. [records] is the very list the viewer pages through. */
internal class SearchInsideShown(val of: Any, val order: SearchInsideOrder, val tiles: List<SearchInsideTile>) {
    val records: List<MediaRecord> = tiles.map { it.record }
    val startPositions: Map<String, Long> =
        tiles.mapNotNull { tile -> tile.frameMs?.let { tile.record.uri to it } }.toMap()
}

/** What was last asked for, so the same question can be asked again of changed photos or of the whole library. */
internal sealed interface SearchInsideQuestion {
    /** The library's photo it was asked with; null for a person or a picture from the phone. */
    val source: MediaRecord?

    class Face(
        val reference: FaceReference, val name: String?, val crop: Bitmap?, val cover: NativeFaceObservationId?,
        override val source: MediaRecord?
    ) : SearchInsideQuestion

    class Picture(val reference: FindSimilarReference) : SearchInsideQuestion {
        override val source: MediaRecord? get() = reference.record.takeUnless { it.fromPhonePicker }
    }
}

private const val PHONE_PICTURE = -1L

/** A picture chosen in Android's own picker: something to compare with, never one of a screen's photos. */
internal fun phonePicture(uri: String): MediaRecord = MediaRecord(id = PHONE_PICTURE, uri = uri,
    name = "Picture from your phone", relativePath = "", sizeBytes = 0L, takenAtMillis = 0L, isVideo = false)

internal val MediaRecord.fromPhonePicker: Boolean get() = id == PHONE_PICTURE

/**
 * FIND-2 (#181): one search by face or with a picture inside one screen: an album
 * or folder, a person's page, Pictures, the People list or the Albums list.
 *
 * It rides on the back-stack entry it opened ([NavPageState.searchInside]), so Back
 * and a rotation find the picked picture, the order and the scroll place as they
 * were. In memory only: never in saved state, a file or a log.
 *
 * Which photos the screen holds comes from [route] (one of MainActivity's own
 * grids: its live list, words and chips on) or from [again], which works them out
 * from the library as it is now. [again] keeps data only, never a screen or an Activity.
 */
@Stable
class SearchInside internal constructor(
    internal val place: SearchInsidePlace,
    internal val route: String? = null,
    /** What the screen itself showed when it was left: only something to look at until [again] has answered. */
    internal var atFirst: List<MediaRecord>? = null,
    internal val again: (suspend (SearchInsideSources) -> List<MediaRecord>?)? = null
) {
    init { require((route == null) != (again == null)) { "A search inside a screen needs one way to its photos" } }

    /** The screen's photos as last read. The same object as long as they are the same photos. */
    internal var known: SearchInsidePhotos.Here? = null
    /** The photos the open results were looked for in. */
    internal var asked: SearchInsidePhotos.Here? = null
    /** What changed in the screen's photos after the search, once its results are dropped for it. */
    internal var changed: String? by mutableStateOf(null)

    /** The photo the search starts from: one of the screen's, or for a picture also one from the phone. */
    internal var photo: MediaRecord? by mutableStateOf(null)
    /** The picked one of the faces on [photo], or -1. */
    internal var faceIndex: Int by mutableIntStateOf(-1)
    internal var person: SearchInsidePerson? by mutableStateOf(null)
    internal var question: SearchInsideQuestion? by mutableStateOf(null)
    internal var order: SearchInsideOrder by mutableStateOf(SearchInsideOrder.BEST)

    /** Scroll places as plain numbers: a grid's own state would hold on to its Activity's layout. */
    internal var chooserAt: Pair<Int, Int> = 0 to 0
    internal var resultsAt: Pair<Int, Int> = 0 to 0

    internal fun pick(photo: MediaRecord) {
        this.photo = photo
        faceIndex = -1
        person = null
    }

    internal fun pick(person: SearchInsidePerson) {
        this.person = person
        photo = null
        faceIndex = -1
    }

    /** The picked photo is no longer in the library: there is nothing to search with. */
    internal fun dropPhoto() {
        photo = null
        faceIndex = -1
        question = null
    }

    /** A new question starts at its best matches, at the top. */
    internal fun ask(question: SearchInsideQuestion) {
        this.question = question
        changed = null
        order = SearchInsideOrder.BEST
        resultsAt = 0 to 0
    }

    private var arranged: SearchInsideShown? = null

    /**
     * The results of [state] in the chosen order, or null while there are none. The
     * same object while neither changes, so every reader has one list. Main thread.
     */
    internal fun shown(state: Any?): SearchInsideShown? {
        val order = order
        arranged?.let { if (it.of === state && it.order == order) return it }
        // The search itself has put its hits in both orders, on its own thread.
        val tiles = when (state) {
            is FaceSearchState.Results ->
                (if (order == SearchInsideOrder.BEST) state.hits else state.inPlaceOrder)
                    .map { SearchInsideTile(it.record, it.tier == FaceMatchTier.SAME_PERSON, it.frameMs) }
            is FindSimilarState.Results ->
                (if (order == SearchInsideOrder.BEST) state.hits else state.inPlaceOrder)
                    .map { SearchInsideTile(it.record, it.hit.band == VisualMatchBand.STRONG, it.frameMs) }
            else -> return null
        }
        return SearchInsideShown(state, order, tiles).also { arranged = it }
    }
}

/** The list behind the results page, which the viewer pages through; [plain] outside a search inside a screen. */
internal fun SearchInside?.records(state: Any?, plain: List<MediaRecord>?): List<MediaRecord> =
    (if (this == null) plain else shown(state)?.records).orEmpty()

/** Where each video of [items] starts playing, when [items] is the list of these results. */
internal fun SearchInside.startPositions(state: Any?, items: List<MediaRecord>): Map<String, Long>? =
    shown(state)?.takeIf { it.records === items }?.startPositions
