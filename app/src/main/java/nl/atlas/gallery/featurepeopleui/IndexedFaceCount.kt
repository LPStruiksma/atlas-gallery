package nl.atlas.gallery.featurepeopleui

/**
 * True/Unknown detected-face totals are observations of
 * one indexed snapshot, not proof that no undetected person is present.
 * 'Only these reviewed people' must be labeled accordingly.
 */
data class IndexedFaceCount(
    val totalIndexedFaces: Int?,
    val verified: Boolean,
    val sourceEpoch: String,
    /** I must revalidate this against the currently authorized inventory. */
    val permissionEpoch: String? = null,
    /** M's provider-version + volume/type + generation + editor invalidation key. */
    val mediaRevision: String? = null,
    /** URI of the independently revalidated MediaStore object. */
    val mediaUri: String? = null
) {
    /**
     * Untrusted totals MUST NOT leak through a URI-only map after regrant,
     * editing or a provider-version reset. No binding information = Unknown.
     */
    fun knownTotalFor(
        currentMediaUri: String?, currentPermissionEpoch: String?,
        currentMediaRevision: String?
    ): Int? {
        if (currentMediaUri.isNullOrBlank() || mediaUri != currentMediaUri ||
            currentPermissionEpoch.isNullOrBlank() || currentMediaRevision.isNullOrBlank() ||
            permissionEpoch != currentPermissionEpoch || mediaRevision != currentMediaRevision ||
            !verified || sourceEpoch.isBlank()
        ) return null
        return totalIndexedFaces?.takeIf { it >= 0 }
    }
}
