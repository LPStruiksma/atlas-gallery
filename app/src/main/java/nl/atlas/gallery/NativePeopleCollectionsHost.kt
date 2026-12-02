package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeopleui.NativePeopleCollectionProjection
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.buildNativePeopleCollectionProjection
import nl.atlas.gallery.featurepeopleui.currentNativePeopleCollectionRowsOrNull

/**
 * IO worker only: the existing indexed person-album read resolves each
 * membership through the live authorized directory. A changed roster or
 * scope discards the entire result, rather than publishing mixed generations.
 * The caller must additionally fence the gallery inventory publication.
 */
internal fun PeopleDiscoveryHost.loadNativePeopleCollections(
    source: List<MediaRecord>,
    roster: PeopleHomeSummary,
    galleryGrant: String,
    hiddenAlbums: Set<AlbumBucketKey>,
    cancellationCheckpoint: () -> Unit = {}
): NativePeopleCollectionProjection? {
    fun rosterCurrent() = scopeCurrent(roster.permissionEpoch) &&
        liveHomePeople(roster.permissionEpoch) === roster
    if (!rosterCurrent()) return null
    val projection = buildNativePeopleCollectionProjection(
        source, roster, galleryGrant, hiddenAlbums,
        authorizedUris = { person ->
            if (rosterCurrent()) personAlbumUris(galleryGrant, person) else null
        },
        cancellationCheckpoint = cancellationCheckpoint
    )
    return projection?.takeIf { rosterCurrent() }
}

/** Main-thread publication/action guard; never reuse an old hidden roster. */
internal fun PeopleDiscoveryHost.currentNativeCollectionsRows(
    projection: NativePeopleCollectionProjection?,
    source: List<MediaRecord>,
    roster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
) = currentNativePeopleCollectionRowsOrNull(
    projection, source,
    roster?.takeIf { scopeCurrent(it.permissionEpoch) &&
        liveHomePeople(it.permissionEpoch) === it },
    galleryGrant, hiddenAlbums
)
