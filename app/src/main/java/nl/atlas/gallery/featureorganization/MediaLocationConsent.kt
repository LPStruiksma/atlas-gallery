package nl.atlas.gallery.featureorganization

/**
 * Optional location consent is contextual, never a prerequisite to copying.
 * Under partial photo access (READ_MEDIA_VISUAL_USER_SELECTED only) Android
 * shows its dialog but always refuses ACCESS_MEDIA_LOCATION (probe, run
 * 48362194305 shard 0: "partial callback: result=false"), so ATLAS never asks there.
 */
internal fun shouldOfferMediaLocation(
    mode: AlbumTransferMode,
    containsPhoto: Boolean,
    alreadyAsked: Boolean,
    granted: Boolean,
    fullPhotoAccess: Boolean = true
): Boolean = mode == AlbumTransferMode.COPY && containsPhoto && !alreadyAsked && !granted && fullPhotoAccess

/** A previous denial with no rationale can make an explicit retry non-requestable. */
internal fun shouldOpenMediaLocationSettings(
    previouslyDenied: Boolean,
    shouldShowRationale: Boolean,
    granted: Boolean
): Boolean = previouslyDenied && !shouldShowRationale && !granted
