package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featurealbums.AlbumBucketKey

/** Collections-only metadata, from the same authorized visible full-photo membership. */
data class ReviewedPersonCollectionRow(
    val personId: Long,
    val name: String,
    val accessiblePhotos: Int,
    val latestAtMillis: Long?,
    val photos: List<MediaRecord>
)

/**
 * Already-permitted input only. The caller must explicitly establish that the
 * row is from the primary emulated-storage identity domain of the imported list.
 * Do NOT pass a default true lambda: other volumes share display/path strings.
 */
class ReviewedPeopleProjection(
    val source: List<MediaRecord>,
    val people: List<PersonEntry>,
    val permissionEpoch: String,
    val profiles: List<PeopleProfileUi>,
    val ambiguousPathCount: Int,
    /** At most four distinct authorized full-photo records per reviewed person. */
    val recentPhotosByPersonId: Map<Long, List<MediaRecord>> = emptyMap(),
    val collectionRows: List<ReviewedPersonCollectionRow> = emptyList(),
    val collectionHiddenAlbums: Set<AlbumBucketKey> = emptySet()
) {
    init { require(permissionEpoch.isNotBlank()) }
}

fun currentReviewedPeopleProjectionOrNull(
    projection: ReviewedPeopleProjection?,
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    permissionEpoch: String?
): List<PeopleProfileUi>? = projection?.takeIf {
    !permissionEpoch.isNullOrBlank() &&
        it.permissionEpoch == permissionEpoch &&
        it.source === media && it.people === people
}?.profiles

/** The strip shares the same exact source, roster and grant publication fence. */
fun currentReviewedPeopleCollectionStripsOrNull(
    projection: ReviewedPeopleProjection?,
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    permissionEpoch: String?,
    hiddenAlbums: Set<AlbumBucketKey> = emptySet()
): Map<Long, List<MediaRecord>>? =
    projection?.takeIf {
        it.collectionHiddenAlbums == hiddenAlbums &&
            currentReviewedPeopleProjectionOrNull(it, media, people, permissionEpoch) != null
    }?.recentPhotosByPersonId

/** Never reuse a previous collection row after a hidden-set or grant change. */
fun currentReviewedPeopleCollectionRowsOrNull(
    projection: ReviewedPeopleProjection?,
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    permissionEpoch: String?,
    hiddenAlbums: Set<AlbumBucketKey>
): List<ReviewedPersonCollectionRow>? = projection?.takeIf {
    it.collectionHiddenAlbums == hiddenAlbums &&
        currentReviewedPeopleProjectionOrNull(it, media, people, permissionEpoch) != null
}?.collectionRows

/**
 * One inventory pass; restrict to the exact reviewed imported paths and current
 * primary-storage MediaStore images. Conflicting URI matches are dropped to
 * Unknown rather than picking an arbitrary cover or inflating photo counts.
 *
 * Run off the Compose thread and pass a coroutine cancellation checkpoint.
 * Original paths are never written/logged or uploaded by this pure function.
 */
fun buildReviewedPeopleProjection(
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    permissionEpoch: String,
    isAuthorizedPrimaryImage: (MediaRecord) -> Boolean,
    collectionHiddenAlbums: Set<AlbumBucketKey> = emptySet(),
    cancellationCheckpoint: () -> Unit = {}
): ReviewedPeopleProjection {
    require(permissionEpoch.isNotBlank())
    val wanted = HashSet<String>()
    val distinctPeopleIds = HashSet<Long>()
    people.forEachIndexed { index, person ->
        if ((index and 31) == 0) cancellationCheckpoint()
        // A corrupt list must not publish two different named cards
        // under the same stable ID. Search applies the same no-winner rule.
        if (!distinctPeopleIds.add(person.id)) return ReviewedPeopleProjection(
            source = media, people = people, permissionEpoch = permissionEpoch,
            profiles = emptyList(), ambiguousPathCount = 0,
            collectionHiddenAlbums = collectionHiddenAlbums.toSet()
        )
        wanted.addAll(person.imagePaths)
    }

    val unique = HashMap<String, MediaRecord>()
    val ambiguous = HashSet<String>()
    media.forEachIndexed { index, record ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (!isAuthorizedPrimaryImage(record) || record.isVideo ||
            !record.uri.startsWith("content://media/")) return@forEachIndexed
        val path = record.absolutePath
        if (path !in wanted || path in ambiguous) return@forEachIndexed
        val previous = unique.putIfAbsent(path, record)
        if (previous != null && previous.uri != record.uri) {
            unique.remove(path)
            ambiguous.add(path)
        }
    }
    cancellationCheckpoint()

    val recentPhotosByPersonId = HashMap<Long, List<MediaRecord>>(people.size)
    val collectionRows = ArrayList<ReviewedPersonCollectionRow>(people.size)
    val hiddenByVolume = collectionHiddenAlbums.groupBy({ it.volumeName }, { it.relativePath })
        .mapValues { (_, folders) -> folders.toHashSet() }
    val newestFirst = compareByDescending<MediaRecord> { it.takenAtMillis }
        .thenByDescending { it.id }.thenBy { it.uri }
    val profiles = people.mapIndexed { index, person ->
        if ((index and 31) == 0) cancellationCheckpoint()
        val matched = person.imagePaths.distinct().filter { it in unique }
        // Use the exact same path resolution as the existing reviewed profile.
        // Keep only four references while scanning, including duplicate-URI
        // aliases; never sort or retain a whole second per-person album.
        val strip = ArrayList<MediaRecord>(4)
        val distinctVisibleUris = HashSet<String>()
        var latestVisible: Long? = null
        matched.forEachIndexed { photoIndex, path ->
            if ((photoIndex and 511) == 0) cancellationCheckpoint()
            val photo = unique.getValue(path)
            // Resolve ambiguity against the entire authorized inventory first.
            // Removing hidden candidates before resolution could pick a false winner.
            if (hiddenByVolume[photo.volumeName]?.contains(photo.relativePath) == true)
                return@forEachIndexed
            distinctVisibleUris.add(photo.uri)
            if (photo.takenAtMillis > 0L)
                latestVisible = maxOf(latestVisible ?: 0L, photo.takenAtMillis)
            val duplicate = strip.indexOfFirst { it.hasSameUri(photo) }
            if (duplicate >= 0) {
                if (newestFirst.compare(photo, strip[duplicate]) >= 0) return@forEachIndexed
                strip.removeAt(duplicate)
            }
            val insertion = strip.indexOfFirst { newestFirst.compare(photo, it) < 0 }
                .let { if (it < 0) strip.size else it }
            if (insertion < 4) {
                if (strip.size == 4) strip.removeAt(3)
                strip.add(insertion, photo)
            }
        }
        val boundedPhotos = strip.toList()
        recentPhotosByPersonId[person.id] = boundedPhotos
        collectionRows.add(ReviewedPersonCollectionRow(person.id, person.name,
            distinctVisibleUris.size, latestVisible, boundedPhotos))
        PeopleProfileUi(
            personId = person.id,
            name = person.name,
            confirmedPhotoReferences = person.count,
            accessiblePhotos = matched.size,
            coverUri = matched.firstNotNullOfOrNull { unique[it]?.uri },
            firstAppearanceMs = matched.mapNotNull { unique[it]?.takenAtMillis?.takeIf { date -> date > 0L } }.minOrNull(),
            mostRecentAppearanceMs = matched.mapNotNull { unique[it]?.takenAtMillis?.takeIf { date -> date > 0L } }.maxOrNull()
        )
    }
    cancellationCheckpoint()
    return ReviewedPeopleProjection(
        source = media, people = people, permissionEpoch = permissionEpoch,
        profiles = profiles, ambiguousPathCount = ambiguous.size,
        recentPhotosByPersonId = recentPhotosByPersonId,
        collectionRows = collectionRows,
        collectionHiddenAlbums = collectionHiddenAlbums.toSet()
    )
}
