package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeopleui.NativePeopleCollectionProjection
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.buildNativePeopleCollectionProjection
import nl.atlas.gallery.featurepeopleui.currentNativePeopleCollectionRowsOrNull
import nl.atlas.gallery.featurepeopleui.displayedNativePeopleCollectionRowsOrNull
import nl.atlas.gallery.featurepeopleui.sameRosterGeneration

/**
 * COLL-LOAD-1 (#1798): a load either publishes rows or reports that its roster
 * or scope moved on while it ran. A moved-on roster is not a failure: the next
 * roster (or a lost scope) arrives through the People status, so Collections
 * keeps People in its loading state. Only an exception is a failure.
 */
internal sealed interface NativePeopleCollectionsLoad {
    class Ready(val projection: NativePeopleCollectionProjection) : NativePeopleCollectionsLoad
    /** Why the result was dropped, for the raw diagnostic log line. */
    class Stale(val reason: String) : NativePeopleCollectionsLoad
}

/**
 * IO worker only: the existing indexed person-album read resolves each
 * membership through the live authorized directory. A changed roster
 * generation or scope discards the entire result, rather than publishing
 * mixed generations. The caller must additionally fence the gallery
 * inventory publication.
 */
internal fun PeopleDiscoveryHost.loadNativePeopleCollections(
    source: List<MediaRecord>,
    roster: PeopleHomeSummary,
    galleryGrant: String,
    hiddenAlbums: Set<AlbumBucketKey>,
    cancellationCheckpoint: () -> Unit = {},
    /** PEOPLE-OPEN-1 (#1805): fenced partial results, largest people first. */
    onPartial: ((NativePeopleCollectionProjection) -> Unit)? = null
): NativePeopleCollectionsLoad {
    fun rosterCurrent() = homeGenerationCurrent(roster)
    if (!rosterCurrent()) return NativePeopleCollectionsLoad.Stale("roster generation moved before load")
    var membershipGone = false
    val projection = buildNativePeopleCollectionProjection(
        source, roster, galleryGrant, hiddenAlbums,
        authorizedUris = { person ->
            if (!rosterCurrent()) null
            else personAlbumUris(galleryGrant, person).also { if (it == null) membershipGone = true }
        },
        cancellationCheckpoint = cancellationCheckpoint,
        onPartial = onPartial?.let { publish -> { partial ->
            if (rosterCurrent()) publish(partial)
        } }
    ) ?: return NativePeopleCollectionsLoad.Stale(
        if (membershipGone) "person membership scope unavailable during load"
        else "roster generation moved during load")
    return if (rosterCurrent()) NativePeopleCollectionsLoad.Ready(projection)
    else NativePeopleCollectionsLoad.Stale("roster generation moved after load")
}

/**
 * Main-thread publication/action guard; never reuse an old hidden roster.
 * Generation-checked, not object-checked: an evicted and rebuilt home cache
 * of the same review generation holds the same names and hidden people.
 */
internal fun PeopleDiscoveryHost.currentNativeCollectionsRows(
    projection: NativePeopleCollectionProjection?,
    source: List<MediaRecord>,
    roster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
) = currentNativePeopleCollectionRowsOrNull(
    projection, source,
    roster?.takeIf { scopeCurrent(it.permissionEpoch) &&
        sameRosterGeneration(liveHomePeople(it.permissionEpoch), it) },
    galleryGrant, hiddenAlbums
)

/**
 * COLL-LOAD-1 rev 2 (#1798): rows to show and act on. Keeps the last good
 * projection on screen while a newer one loads (see
 * [displayedNativePeopleCollectionRowsOrNull]); [roster] is the roster the
 * People status shows now, and its scope must still be current.
 */
internal fun PeopleDiscoveryHost.displayedNativeCollectionsRows(
    projection: NativePeopleCollectionProjection?,
    roster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
) = displayedNativePeopleCollectionRowsOrNull(
    projection, roster?.takeIf { scopeCurrent(it.permissionEpoch) }, galleryGrant, hiddenAlbums)
