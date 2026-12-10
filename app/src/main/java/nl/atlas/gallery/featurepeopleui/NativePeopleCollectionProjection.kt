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
    val rows: List<NativePersonCollectionRow>
)

fun currentNativePeopleCollectionRowsOrNull(
    projection: NativePeopleCollectionProjection?,
    source: List<MediaRecord>,
    liveRoster: PeopleHomeSummary?,
    galleryGrant: String?,
    hiddenAlbums: Set<AlbumBucketKey>
): List<NativePersonCollectionRow>? = projection?.takeIf {
    !galleryGrant.isNullOrBlank() && it.galleryGrant == galleryGrant &&
        it.source === source && it.roster === liveRoster &&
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
    cancellationCheckpoint: () -> Unit = {}
): NativePeopleCollectionProjection? {
    require(galleryGrant.isNotBlank())
    val records = HashMap<String, MediaRecord>()
    val excluded = HashSet<String>()
    val newestFirst = compareByDescending<MediaRecord> { it.takenAtMillis }
        .thenByDescending { it.id }.thenBy { it.uri }
    source.forEachIndexed { index, photo ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (photo.isVideo || AlbumBucketKey(photo.volumeName, photo.relativePath) in hiddenAlbums) {
            excluded.add(photo.uri)
            records.remove(photo.uri)
        } else if (photo.uri !in excluded) {
            val previous = records[photo.uri]
            if (previous == null || newestFirst.compare(photo, previous) < 0)
                records[photo.uri] = photo
        }
    }
    val rows = ArrayList<NativePersonCollectionRow>(roster.people.size)
    for ((person, entry) in roster.people) {
        cancellationCheckpoint()
        val uris = authorizedUris(person) ?: return null
        val strip = ArrayList<MediaRecord>(4)
        var count = 0
        var latest: Long? = null
        uris.forEachIndexed { index, uri ->
            if ((index and 511) == 0) cancellationCheckpoint()
            val photo = records[uri] ?: return@forEachIndexed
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
    }
    cancellationCheckpoint()
    return NativePeopleCollectionProjection(source, roster, galleryGrant, hiddenAlbums.toSet(), rows)
}
