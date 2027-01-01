package nl.atlas.gallery

/** #2575: who asked for a look at the library, as the diagnostics name it. */
internal enum class GalleryScanAsk(val code: String) {
    /** Atlas came to the front, or has just started. */
    RESUME("resume"),
    /** A page after a change of its own, such as Move to trash. */
    PAGE("page"),
    /** The Refresh photos button. */
    BUTTON("button"),
    /** Android said that the library changed. */
    NOTICE("notice"),
    /** The delta after such a notice gave up. */
    DELTA("delta_gave_up"),
    ACCESS("access"),
    RETRY("retry")
}

/** Why a look reads every photo in full instead of starting from a checkpoint. */
internal enum class GalleryFullRead(val words: String) {
    BUTTON("Refresh photos was pressed"),
    ACCESS("no full access to photos and videos"),
    FIRST("nothing read before"),
    OTHER_ACCESS("the access changed"),
    OTHER_LIST("the list on screen changed meanwhile"),
    NOT_SAVED("no checkpoint saved with the list"),
    NO_CHECKPOINT("no checkpoint for the list on screen")
}

/**
 * #2575: where a look for changes starts. With a [checkpoint] it reads which photos
 * there are and only the changed ones in full; without one it reads every photo in
 * full, for [full].
 */
internal data class GalleryScanStart(val checkpoint: GalleryMediaCheckpoint?, val full: GalleryFullRead?)

/**
 * The checkpoint of exactly the list on screen: [saved] belongs to the list from the
 * disk cache, [published] to the last scan or delta. [everything] is the way out for
 * a user who presses Refresh photos: it trusts no checkpoint.
 */
internal fun galleryScanStart(
    shown: GalleryPublishedInventory, items: List<MediaRecord>, grant: GalleryMediaGrant,
    saved: GalleryMediaCheckpoint?, published: GalleryMediaCheckpoint?, everything: Boolean
): GalleryScanStart {
    val checkpoint = if (shown.fromCache) saved else published
    val full = when {
        everything -> GalleryFullRead.BUTTON
        !galleryDeltaEligible(grant) -> GalleryFullRead.ACCESS
        shown.observedGrant == null -> GalleryFullRead.FIRST
        shown.observedGrant != grant -> GalleryFullRead.OTHER_ACCESS
        shown.items !== items -> GalleryFullRead.OTHER_LIST
        checkpoint != null -> null
        shown.fromCache -> GalleryFullRead.NOT_SAVED
        else -> GalleryFullRead.NO_CHECKPOINT
    }
    return GalleryScanStart(checkpoint.takeIf { full == null }, full)
}
