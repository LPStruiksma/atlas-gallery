package nl.atlas.gallery.featureorganization

/** Optional location consent is contextual, never a prerequisite to copying. */
internal fun shouldOfferMediaLocation(
    mode: AlbumTransferMode,
    containsPhoto: Boolean,
    alreadyAsked: Boolean,
    granted: Boolean
): Boolean = mode == AlbumTransferMode.COPY && containsPhoto && !alreadyAsked && !granted

/** A previous denial with no rationale can make an explicit retry non-requestable. */
internal fun shouldOpenMediaLocationSettings(
    previouslyDenied: Boolean,
    shouldShowRationale: Boolean,
    granted: Boolean
): Boolean = previouslyDenied && !shouldShowRationale && !granted
