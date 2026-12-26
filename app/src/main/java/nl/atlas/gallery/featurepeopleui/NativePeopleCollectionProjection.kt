package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeople.cluster.PersonKey

data class NativePersonCollectionRow(
    val person: PersonKey,
    val name: String,
    val accessiblePhotos: Int,
    val latestAtMillis: Long?,
    val photos: List<MediaRecord>
)

class NativePeopleCollectionProjection internal constructor(
    internal val source: List<MediaRecord>,
    internal val roster: PeopleHomeSummary,
    internal val galleryGrant: String,
    internal val hiddenAlbums: Set<AlbumBucketKey>,
    val rows: List<NativePersonCollectionRow>,
    /**
     * PEOPLE-OPEN-1 (#1805): false for a progressive partial result (rows for
     * the people resolved so far). A partial result is display-only: it never
     * counts as current, so the load runs on to the complete one.
     */
    val complete: Boolean = true
)

/**
 * COLL-LOAD-1 (#1798): two home rosters are the same when they share the
 * permission epoch and the review generation. Names, hidden people and
 * published membership all move the generation; a cache rebuild does not.
 */
fun sameRosterGeneration(a: PeopleHomeSummary?, b: PeopleHomeSummary?): Boolean =
    a != null && b != null && a.permissionEpoch == b.permissionEpoch &&
        a.sourceGeneration == b.sourceGeneration

fun currentNativePeopleCollectionRowsOrNull(
    projection: NativePeopleCollectionProjection?,
    source: List<MediaRecord>,
    liveRoster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
): List<NativePersonCollectionRow>? = projection?.takeIf {
    !galleryGrant.isNullOrBlank() && it.galleryGrant == galleryGrant &&
        it.complete && it.source === source && sameRosterGeneration(it.roster, liveRoster) &&
        it.hiddenAlbums == hiddenAlbums
}?.rows

/**
 * Worker-only projection from the visible named People home roster and
 * host-resolved current-grant membership. The host must fence both inputs
 * again before publication and at action time. Null membership means that
 * the host scope is unavailable; never publish a partially resolved roster.
 * The catalogue is indexed once, not rescanned for each person.
 */
fun buildNativePeopleCollectionProjection(
    source: List<MediaRecord>,
    roster: PeopleHomeSummary,
    galleryGrant: String,
    hiddenAlbums: Set<AlbumBucketKey>,
    authorizedUris: (PersonKey) -> Set<String>?,
    cancellationCheckpoint: () -> Unit = {},
    /**
     * PEOPLE-OPEN-1 (#1805): called on the worker with a partial projection
     * after the first [partialEvery] people (largest first, so the rows on
     * screen fill first) and then every [partialEvery] more. The caller fences
     * it like a complete result before showing it.
     */
    onPartial: ((NativePeopleCollectionProjection) -> Unit)? = null,
    partialEvery: Int = 4
): NativePeopleCollectionProjection? {
    require(partialEvery >= 1)
    require(galleryGrant.isNotBlank())
    val newestFirst = compareByDescending<MediaRecord> { it.takenAtMillis }
        .thenByDescending { it.id }.thenBy { it.uri }
    val library = RecordsByUri(source, cancellationCheckpoint)
    /** The newest record of [uri]; none when any of its records is a video or in a hidden album. */
    fun shown(uri: String): MediaRecord? {
        var newest: MediaRecord? = null
        for (photo in library[uri]) {
            if (photo.isVideo || AlbumBucketKey(photo.volumeName, photo.relativePath) in hiddenAlbums) return null
            if (newest == null || newestFirst.compare(photo, newest) < 0) newest = photo
        }
        return newest
    }
    val rows = ArrayList<NativePersonCollectionRow>(roster.people.size)
    // Largest people first: they lead the People list and hold most photos.
    val order = if (onPartial == null) roster.people.entries.toList()
        else roster.people.entries.sortedByDescending { it.value.mediaCount }
    for ((person, entry) in order) {
        cancellationCheckpoint()
        val uris = authorizedUris(person) ?: return null
        val strip = ArrayList<MediaRecord>(4)
        var count = 0
        var latest: Long? = null
        uris.forEachIndexed { index, uri ->
            if ((index and 511) == 0) cancellationCheckpoint()
            val photo = shown(uri) ?: return@forEachIndexed
            count++
            if (photo.takenAtMillis > 0L)
                latest = maxOf(latest ?: 0L, photo.takenAtMillis)
            val slot = strip.indexOfFirst { newestFirst.compare(photo, it) < 0 }
                .let { if (it < 0) strip.size else it }
            if (slot < 4) {
                if (strip.size == 4) strip.removeAt(3)
                strip.add(slot, photo)
            }
        }
        rows.add(NativePersonCollectionRow(person, entry.name, count, latest, strip.toList()))
        if (onPartial != null && rows.size % partialEvery == 0 && rows.size < order.size) {
            onPartial(NativePeopleCollectionProjection(source, roster, galleryGrant,
                hiddenAlbums.toSet(), rows.toList(), complete = false))
        }
    }
    cancellationCheckpoint()
    // The complete result keeps the roster's own order.
    val rank = roster.people.keys.withIndex().associate { (i, k) -> k to i }
    val ordered = if (onPartial == null) rows else rows.sortedBy { rank.getValue(it.person) }
    return NativePeopleCollectionProjection(source, roster, galleryGrant, hiddenAlbums.toSet(), ordered)
}

/**
 * Finds the records of a URI. A map with every URI as its key took 35 MB for 272,000 photos, again for each
 * answer in People (#2349); this is one number per photo: the URI's hash, then the place in [source].
 */
private class RecordsByUri(private val source: List<MediaRecord>, checkpoint: () -> Unit) {
    private val places = LongArray(source.size).also { places ->
        source.forEachIndexed { at, photo ->
            if ((at and 511) == 0) checkpoint()
            places[at] = photo.uriHashCodeWithoutAllocation().toLong() shl 32 or at.toLong()
        }
        places.sort()
    }

    operator fun get(uri: String): List<MediaRecord> {
        val hash = uri.hashCode()
        var at = places.binarySearch(hash.toLong() shl 32).let { if (it < 0) -it - 1 else it }
        var found: List<MediaRecord> = emptyList()
        while (at < places.size && (places[at] shr 32).toInt() == hash) {
            val photo = source[places[at++].toInt()]
            if (photo.uri == uri) found = found + photo
        }
        return found
    }
}

/**
 * COLL-LOAD-1 rev 2 (#1798): the rows to keep on screen while a newer
 * projection loads, so People and Collections never blank to "No photo
 * previews" when the screen is left and reopened or the roster ticks during a
 * scan. The grant, the hidden albums and the permission epoch must still
 * match exactly; only people still in the current [displayedRoster] are kept,
 * under their current names, so a person hidden or removed since disappears
 * at once. The library source may be older: previews then show the last good
 * photos until the reload replaces them. Use [currentNativePeopleCollectionRowsOrNull]
 * to decide whether a reload is needed.
 */
fun displayedNativePeopleCollectionRowsOrNull(
    projection: NativePeopleCollectionProjection?,
    displayedRoster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
): List<NativePersonCollectionRow>? {
    val p = projection ?: return null
    val roster = displayedRoster ?: return null
    if (galleryGrant.isNullOrBlank() || p.galleryGrant != galleryGrant ||
        p.hiddenAlbums != hiddenAlbums || p.roster.permissionEpoch != roster.permissionEpoch)
        return null
    return p.rows.mapNotNull { row ->
        roster.people[row.person]?.let { row.copy(name = it.name) }
    }
}
