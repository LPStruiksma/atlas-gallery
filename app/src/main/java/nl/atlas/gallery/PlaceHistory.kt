package nl.atlas.gallery

/**
 * NAV-1 (#1808): one app-wide history of jumps between places.
 *
 * Atlas decides the page from its route flags. A jump from one place to
 * another (a face result to its person, "Search whole library" from an album,
 * a person page or Declutter, Find similar) used to throw the origin away, so
 * Back landed on a tab root (owner report 2026-12-10, incident autodev#2282).
 * Samsung keeps one stack of location keys and Back pops to the page under the
 * current one (`PredictiveBackDelegate`, `debug://locationKeyStack`).
 *
 * Every such jump is pushed here as a [PlaceJump]: the place it left and, once
 * the jump has drawn, the place it landed on. Back on the landing place, with
 * nothing open above it, returns to the origin. Back anywhere deeper is the
 * page's own, as before, until it comes back to the landing place. A tap on
 * the navigation slab starts over (Samsung: a tab tap returns to its root), so
 * the history is cleared there. Viewer-born jumps (Details → person, folder,
 * day) stay [DetailsLayer]s above the viewer, which is mounted underneath.
 *
 * [P] is the saved place (route flags), compared by value. [E] carries
 * in-memory state of the origin that is not a route flag (face results,
 * Declutter's session), restored with it.
 */
internal data class PlaceJump<P, E>(val origin: P, val landing: P?, val extras: E?)

internal fun <P, E> List<PlaceJump<P, E>>.pushJump(origin: P, extras: E? = null): List<PlaceJump<P, E>> =
    this + PlaceJump(origin, landing = null, extras = extras)

/** Records where the newest jump landed, the first time it is drawn. */
internal fun <P, E> List<PlaceJump<P, E>>.settleLanding(current: P): List<PlaceJump<P, E>> {
    val top = lastOrNull() ?: return this
    if (top.landing != null) return this
    // A jump that did not move (the origin was already the target) is no jump.
    if (top.origin == current) return dropLast(1)
    return dropLast(1) + top.copy(landing = current)
}

/**
 * Back on [current]: the jump to undo, when [current] is where the newest
 * jump landed, with the history after it; else null and Back is the page's own.
 */
internal fun <P, E> List<PlaceJump<P, E>>.backFrom(current: P): Pair<PlaceJump<P, E>, List<PlaceJump<P, E>>>? {
    val top = lastOrNull() ?: return null
    if (top.landing == null || top.landing != current) return null
    return top to dropLast(1)
}

/**
 * The route flags that decide which page MainActivity shows, outside the
 * overlays (viewer, Details layers, selection, Settings, face and similar
 * search, Declutter). The person page is compared by its opening, so a
 * merge or a first name on that page is still the same place.
 */
internal data class SavedPlace(
    val tab: Int,
    val collectionsLandingOpen: Boolean,
    val storiesOpen: Boolean,
    val photoDnaOpen: Boolean,
    val hideAlbumsOpen: Boolean,
    val album: String?,
    val albumVolume: String?,
    val albumReturnToAlbums: Boolean,
    val insightsReturn: Boolean,
    val personFilter: Long?,
    val personOpening: Long?,
    val hiddenPeopleOpen: Boolean,
    val needsSplittingOpen: Boolean,
    val hiddenNeedsSplittingOpen: Boolean,
    val peopleReviewOpen: Boolean
)

/**
 * In-memory state of the origin that is not a route flag, restored with it:
 * the open person page, face results ("Find this person"), Find similar
 * results and a Declutter deck. Their sessions are kept, not cleared, while a
 * jump that can return to them is in the history.
 */
internal data class OriginExtras(
    val person: NativePersonAlbumRequest? = null,
    val face: FaceReturn? = null,
    val similar: SimilarReturn? = null,
    val declutter: DeclutterReturn? = null
)

internal data class FaceReturn(
    val step: nl.atlas.gallery.featuresearch.face.FaceSearchStep,
    val origin: Pair<List<MediaRecord>, String>?
)

internal data class SimilarReturn(
    val step: nl.atlas.gallery.featuresearch.visual.FindSimilarStep,
    val origin: Pair<List<MediaRecord>, String>?
)

internal data class DeclutterReturn(
    val folder: String,
    val source: List<MediaRecord>?,
    val items: List<MediaRecord>?,
    val sourceKind: String?,
    val sourceId: String?,
    val sourceFilter: String,
    val sourceSort: String,
    val persistentScope: String?
)

internal typealias PlaceHistory = List<PlaceJump<SavedPlace, OriginExtras>>
