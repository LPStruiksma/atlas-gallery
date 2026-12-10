package nl.atlas.gallery.featuredesign

/** One source that feeds the Collections landing. */
internal enum class CollectionSourceState { LOADING, READY, FAILED }

/**
 * COLL-LOAD-1 (#1798): the page state plus each source's own state. The page
 * only fails when every source failed, and only waits when nothing is ready
 * yet; otherwise it shows what it has and each late or failed source says so
 * in its own line.
 */
internal data class CollectionsLoadView(
    val page: CollectionLoad,
    val albums: CollectionSourceState,
    val people: CollectionSourceState
)

/**
 * [inventory] is the grant-bound library publication every source needs
 * (LOADING or FAILED stops the whole page). [reviewedPeople] and
 * [nativePeople] are the two People membership sources; People is FAILED
 * when either failed (the other's members still show), LOADING while either
 * still loads. A native result dropped because its roster moved on is
 * LOADING, never FAILED.
 */
internal fun collectionsLoadView(
    inventory: CollectionLoad,
    albums: CollectionSourceState,
    reviewedPeople: CollectionSourceState,
    nativePeople: CollectionSourceState
): CollectionsLoadView {
    val people = when {
        reviewedPeople == CollectionSourceState.FAILED ||
            nativePeople == CollectionSourceState.FAILED -> CollectionSourceState.FAILED
        reviewedPeople == CollectionSourceState.LOADING ||
            nativePeople == CollectionSourceState.LOADING -> CollectionSourceState.LOADING
        else -> CollectionSourceState.READY
    }
    val page = when {
        inventory != CollectionLoad.READY -> inventory
        albums == CollectionSourceState.FAILED && people == CollectionSourceState.FAILED ->
            CollectionLoad.FAILED
        albums != CollectionSourceState.READY && people != CollectionSourceState.READY ->
            CollectionLoad.LOADING
        else -> CollectionLoad.READY
    }
    return CollectionsLoadView(page, albums, people)
}
