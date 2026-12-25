package nl.atlas.gallery

/**
 * One immutable MediaStore publication: the authorization-validation epoch
 * belongs to these exact records, never to a separately observed StateFlow.
 *
 * Epoch precedes items in the generated data-class equality method, so a
 * newer epoch never traverses a 150k-photo album merely to publish new data.
 * The authoritative UI consumes only this paired snapshot.
 */
internal data class GalleryPublishedInventory(
    val epoch: Long,
    val items: List<MediaRecord>,
    /** Permission bits captured at the beginning of this exact query. */
    val observedGrant: GalleryMediaGrant? = null,
    /** True for the on-disk snapshot shown at cold start before the first scan. */
    val fromCache: Boolean = false,
    /** True only for a grant-matched incremental observer publication. */
    val incremental: Boolean = false,
    /** Stable layout generation; [epoch] remains the authoritative publication ticket. */
    val catalogueEpoch: Long = epoch
) {
    init {
        require(epoch >= 0L) { "Invalid gallery inventory epoch" }
        require(catalogueEpoch in 0L..epoch) { "Invalid catalogue epoch" }
    }

    /** An unchanged, grant-identical scan confirms records without resetting layout. */
    fun refreshedWith(ticket: Long, refreshedItems: List<MediaRecord>,
                      grant: GalleryMediaGrant): GalleryPublishedInventory =
        GalleryPublishedInventory(ticket, refreshedItems, grant,
            catalogueEpoch = if (refreshedItems === items && observedGrant == grant &&
                grant.hasAny) catalogueEpoch else ticket)

    /**
     * The grant a real scan was bound to; null for the cold-start cache so
     * the normal resume/permission flow always queues a fresh scan for it.
     */
    val scanBoundGrant: GalleryMediaGrant? get() = if (fromCache) null else observedGrant

    fun satisfies(grantRequest: Long): Boolean =
        grantRequest >= 0L && epoch >= grantRequest

    /**
     * A recreated Activity may see full grants despite the retained ViewModel
     * still carrying records from a narrower, previously selected grant.
     * An unbound (legacy or initial) snapshot is never trusted for display.
     */
    fun matchesGrantedScope(grant: GalleryMediaGrant): Boolean =
        !fromCache && grant.hasAny && observedGrant != null && observedGrant == grant

    /**
     * #2280: whether this catalogue may stay on screen, epoch and all, when a full
     * scan under [grant] found exactly its rows. Not the disk cache (no scan stands
     * behind it), not after a failed scan (the page may wait for a newer epoch), and
     * not hand-picked photos: each of their publications drops the decoded pictures
     * ([DecodedImageFence]).
     */
    fun staysAfterUnchangedScan(grant: GalleryMediaGrant, failedEpoch: Long): Boolean =
        matchesGrantedScope(grant) && !grant.selectionScoped && epoch > failedEpoch

    /**
     * #505: the gallery opens straight into the last published (or cached)
     * catalogue whenever Android grants any media access, and a background
     * scan swaps in the fresh inventory. Android itself enforces the access
     * boundary: MediaStore only returns permitted rows, and opening a revoked
     * URI fails (an empty tile), so a stale catalogue never exposes pixels the
     * app can no longer read. Only a snapshot that came from a granted scan
     * (or the cache of one) is shown; the empty post-revocation and initial
     * placeholders are not.
     */
    fun showable(grant: GalleryMediaGrant): Boolean =
        grant.hasAny && observedGrant?.hasAny == true

    /** Items for display and derived catalogs (sort, albums, search). O(1). */
    fun displayItems(grant: GalleryMediaGrant): List<MediaRecord> =
        if (showable(grant)) items else emptyList()

    /**
     * Strict accessor: both the grant bits and completed request epoch must
     * match. Kept for checks that want an exact, fresh publication.
     */
    fun authorizedItems(grant: GalleryMediaGrant, requiredEpoch: Long): List<MediaRecord> =
        if (matchesGrantedScope(grant) && satisfies(requiredEpoch)) items else emptyList()
}
