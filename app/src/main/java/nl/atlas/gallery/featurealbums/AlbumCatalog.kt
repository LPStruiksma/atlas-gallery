package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.MediaRecord
import java.text.Normalizer
import java.util.Locale

/** Exact MediaStore RELATIVE_PATH is the navigation key: similarly named folders never merge. */
data class AlbumSummary(
    val relativePath: String,
    val title: String,
    val mediaCount: Int,
    val photoCount: Int,
    val videoCount: Int,
    val coverUri: String?,
    val coverIsVideo: Boolean,
    val latestAtMillis: Long,
    val volumeName: String = "external",
    /** Current authorized source item, never a persisted or free-standing URI cache key. */
    val coverMedia: MediaRecord? = null,
    /** Shown only when otherwise identical album names need distinguishing. */
    val locationLabel: String? = null,
    /** Newest four distinct stills from the same authorized publication, not a saved cover. */
    val recentPhotos: List<MediaRecord> = emptyList(),
    /** What the album's accessible photos and videos take together, for the Size order. */
    val sizeBytes: Long = 0L
)

/** What Albums are ordered by, as the order line lists it. */
enum class AlbumSortKey { RECENT, NAME, COUNT, SIZE, RANDOM, CUSTOM }

/**
 * One order of the album list: a key and, except for Custom, its direction, as on every photo grid
 * (#2527). [descending] follows the shared order line: newest, most, largest and Z to A. The name is
 * what a phone keeps, so RECENT, NAME, COUNT and CUSTOM still mean what they meant before.
 */
enum class AlbumSort(val key: AlbumSortKey, val descending: Boolean) {
    RECENT(AlbumSortKey.RECENT, true), OLDEST(AlbumSortKey.RECENT, false),
    NAME(AlbumSortKey.NAME, false), NAME_REVERSED(AlbumSortKey.NAME, true),
    COUNT(AlbumSortKey.COUNT, true), FEWEST(AlbumSortKey.COUNT, false),
    LARGEST(AlbumSortKey.SIZE, true), SMALLEST(AlbumSortKey.SIZE, false),
    /** Two shuffles that each stay the same, as in People: a tap shows the other one. */
    SHUFFLED(AlbumSortKey.RANDOM, true), RESHUFFLED(AlbumSortKey.RANDOM, false),
    CUSTOM(AlbumSortKey.CUSTOM, true);

    /** The same key the other way around; Custom has one order. */
    fun turned(): AlbumSort = entries.firstOrNull { it.key == key && it.descending != descending } ?: this

    companion object {
        /** [key] in the direction it starts with: newest, A to Z, most, largest. */
        fun startingWith(key: AlbumSortKey): AlbumSort = entries.first { it.key == key }
    }
}

/** A user-visible type filter, never inferred from a folder title or filename. */
enum class AlbumMediaFilter {
    ALL, PHOTOS, VIDEOS;

    fun accepts(media: MediaRecord): Boolean = when (this) {
        ALL -> true
        PHOTOS -> !media.isVideo
        VIDEOS -> media.isVideo
    }
}

/**
 * Route identity includes the filter that produced a cover/count. The caller
 * must apply it when opening the exact-path album, including after Back.
 */
data class AlbumRoute(
    val relativePath: String,
    val mediaFilter: AlbumMediaFilter,
    val volumeName: String = "external"
)

/** The same folder on two mounted volumes is two distinct albums. */
data class AlbumBucketKey(val volumeName: String, val relativePath: String)

/**
 * A completed off-main-thread Albums projection. MediaStore permissions can
 * change while grouping 150k items; consumers must not show a result from
 * any older authorized inventory, sort/filter choice, or cover-preference
 * revision. Source reference identity is intentional, not structural equality.
 */
class AlbumProjectionSnapshot(
    val source: List<MediaRecord>,
    val sort: AlbumSort,
    val mediaFilter: AlbumMediaFilter,
    val coverRevision: Long,
    val albums: List<AlbumSummary>,
    val accessEpoch: Long = 0L,
    /** Monotonic presentation revision; compare in O(1) rather than comparing album paths. */
    val customOrderRevision: Long = 0L
)

/**
 * Constant-time reference identity for a completed Albums presentation.
 * Kotlin List.equals may compare tens of thousands of items on the UI thread;
 * equal-value lists can also be different permission/source publications.
 *
 * This temporary key stays in Compose memory only. The saveable LazyGrid keys
 * remain non-sensitive page-local integer slots.
 */
internal class AlbumPresentationListKey(private val list: List<AlbumSummary>) {
    override fun equals(other: Any?): Boolean =
        other is AlbumPresentationListKey && list === other.list

    override fun hashCode(): Int = System.identityHashCode(list)
}

/** Do not present stale thumbnails after a MediaStore permission change. */
fun currentAlbumProjectionOrNull(
    snapshot: AlbumProjectionSnapshot?,
    source: List<MediaRecord>,
    sort: AlbumSort,
    mediaFilter: AlbumMediaFilter,
    coverRevision: Long,
    accessEpoch: Long = 0L,
    customOrderRevision: Long = 0L
): List<AlbumSummary>? = snapshot?.takeIf {
    it.source === source && it.sort == sort &&
        it.mediaFilter == mediaFilter && it.coverRevision == coverRevision &&
        it.accessEpoch == accessEpoch &&
        it.customOrderRevision == customOrderRevision
}?.albums

private class Accumulator(val key: AlbumBucketKey) {
    var photos = 0
    var videos = 0
    var bytes = 0L
    var mostRecent: MediaRecord? = null
    var newestPhoto: MediaRecord? = null
    var requestedCover: MediaRecord? = null
    // Four references per bucket, regardless of library size. Allocate only for stills.
    private var recentPhotos: MutableList<MediaRecord>? = null

    private fun includeRecentPhoto(media: MediaRecord) {
        val photos = recentPhotos ?: ArrayList<MediaRecord>(4).also { recentPhotos = it }
        val duplicate = photos.indexOfFirst { it.uri == media.uri }
        if (duplicate >= 0) {
            if (!newer(media, photos[duplicate])) return
            photos.removeAt(duplicate)
        }
        val insertion = photos.indexOfFirst { newer(media, it) }
            .let { if (it < 0) photos.size else it }
        if (insertion >= 4) return
        if (photos.size == 4) photos.removeAt(3)
        photos.add(insertion, media)
    }

    fun include(media: MediaRecord, requestedUri: String?) {
        if (media.isVideo) videos++ else photos++
        bytes += media.sizeBytes.coerceAtLeast(0L)
        if (newer(media, mostRecent)) mostRecent = media
        if (!media.isVideo) {
            if (newer(media, newestPhoto)) newestPhoto = media
            includeRecentPhoto(media)
        }
        // A saved cover is only honoured while the exact item remains accessible
        // in this exact album. Never display stale/revoked content from a cache.
        if (requestedUri != null && requestedUri == media.uri &&
            newer(media, requestedCover)) requestedCover = media
    }

    fun snapshot(): AlbumSummary {
        val cover = requestedCover ?: newestPhoto ?: mostRecent
        return AlbumSummary(
            relativePath = key.relativePath,
            title = albumDisplayName(key.relativePath),
            mediaCount = photos + videos,
            photoCount = photos,
            videoCount = videos,
            coverUri = cover?.uri,
            coverIsVideo = cover?.isVideo == true,
            latestAtMillis = mostRecent?.takenAtMillis ?: 0L,
            volumeName = key.volumeName,
            coverMedia = cover,
            recentPhotos = recentPhotos?.toList().orEmpty(),
            sizeBytes = bytes
        )
    }
}

private fun newer(candidate: MediaRecord, current: MediaRecord?): Boolean =
    current == null || compareAlbumMediaPriority(candidate, current) > 0

/** Album names are presentation only; callbacks must use the exact relativePath. */
fun albumDisplayName(relativePath: String): String =
    relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "On device" }

/**
 * One catalogue pass with bounded cancellation checkpoints. The cover defaults
 * to the newest accessible photo, then video. An optional user-selected cover
 * is used ONLY when its URI is still present in the exact album.
 *
 * Does not read, copy, index, or modify any media. Call from a background
 * dispatcher at 150k scale; no Compose frame should rebuild this list.
 */
fun buildAlbumSummaries(
    items: List<MediaRecord>,
    sort: AlbumSort = AlbumSort.RECENT,
    preferredCoverByPath: Map<String, String> = emptyMap(),
    checkActive: (() -> Unit)? = null,
    mediaFilter: AlbumMediaFilter = AlbumMediaFilter.ALL,
    volumeOf: (MediaRecord) -> String = { "external" },
    preferredCoverByBucket: Map<AlbumBucketKey, String> = emptyMap(),
    customOrder: List<AlbumBucketKey> = emptyList()
): List<AlbumSummary> {
    val buckets = HashMap<AlbumBucketKey, Accumulator>()
    items.forEachIndexed { index, media ->
        if ((index and 511) == 0) checkActive?.invoke()
        if (mediaFilter.accepts(media)) {
            val key = AlbumBucketKey(volumeOf(media), media.relativePath)
            buckets.getOrPut(key) { Accumulator(key) }
                .include(media,
                    preferredCoverByBucket[key] ?: preferredCoverByPath[media.relativePath])
        }
    }
    checkActive?.invoke()
    // Normalize each album title exactly once. With thousands of folders,
    // normalizing inside every comparator call is O(albums log albums) Unicode
    // normalization/temporary allocations and causes unnecessary GC churn.
    var normalized = 0
    val entries = buckets.values.map { bucket ->
        if (((normalized++) and 511) == 0) checkActive?.invoke()
        val album = bucket.snapshot()
        SortableAlbum(album, normalizedAlbumKey(album.title))
    }
    checkActive?.invoke()
    // Sorting a hostile catalogue containing tens of thousands of distinct
    // directories must be cancellable too. A permission revocation or newer
    // inventory invalidates this expensive result before publication.
    var comparisons = 0
    val customRanks = customOrder.withIndex().associate { it.value to it.index }
    val byName = Comparator<SortableAlbum> { a, b ->
        compareNormalizedAlbumKeys(a.nameKey, b.nameKey).takeIf { it != 0 }
            ?: a.album.relativePath.compareTo(b.album.relativePath).takeIf { it != 0 }
            ?: a.album.volumeName.compareTo(b.album.volumeName)
    }
    // Equal albums stay A to Z whichever way the key runs.
    fun <T : Comparable<T>> by(value: (SortableAlbum) -> T) = Comparator<SortableAlbum> { a, b ->
        val order = value(a).compareTo(value(b))
        (if (sort.descending) -order else order).takeIf { it != 0 } ?: byName.compare(a, b)
    }
    val byKey: Comparator<SortableAlbum> = when (sort.key) {
        AlbumSortKey.RECENT -> by { it.album.latestAtMillis }
        AlbumSortKey.NAME -> if (sort.descending) byName.reversed() else byName
        AlbumSortKey.COUNT -> by { it.album.mediaCount }
        AlbumSortKey.SIZE -> by { it.album.sizeBytes }
        AlbumSortKey.RANDOM -> by { shuffleRank(it.album) }
        AlbumSortKey.CUSTOM -> compareBy<SortableAlbum> {
            customRanks[AlbumBucketKey(it.album.volumeName, it.album.relativePath)] ?: Int.MAX_VALUE
        }.then(byName)
    }
    // Check the *outer* comparison. Counting only name-tie comparisons would
    // never observe cancellation while sorting albums with unique dates/sizes.
    val ordered = entries.sortedWith(Comparator { a, b ->
        if (((++comparisons) and 1023) == 0) checkActive?.invoke()
        val pinnedA = albumPinRank(a.album.title)
        val pinnedB = albumPinRank(b.album.title)
        if (pinnedA != pinnedB) pinnedA.compareTo(pinnedB)
        else byKey.compare(a, b)
    })
    checkActive?.invoke()
    // Visually identical album names can refer to two distinct folders or
    // volumes. Resolve just the labels; never alter exact folder route keys.
    val nameCounts = HashMap<String, Int>()
    val pathCounts = HashMap<String, Int>()
    ordered.forEachIndexed { index, entry ->
        if ((index and 511) == 0) checkActive?.invoke()
        nameCounts[entry.nameKey] = (nameCounts[entry.nameKey] ?: 0) + 1
        val path = entry.album.relativePath
        pathCounts[path] = (pathCounts[path] ?: 0) + 1
    }
    checkActive?.invoke()
    val firstPass = ordered.mapIndexed { index, entry ->
        if ((index and 511) == 0) checkActive?.invoke()
        val album = entry.album
        if ((nameCounts[entry.nameKey] ?: 0) <= 1) album
        else album.copy(
            locationLabel = albumLocationContext(
                album.relativePath, album.volumeName,
                samePathAcrossVolumes = (pathCounts[album.relativePath] ?: 0) > 1
            )
        )
    }
    checkActive?.invoke()
    // Siblings differing only in capitalization can share the same parent
    // caption. Escalate ambiguous captions to exact folder+volume instead of
    // silently presenting two visually identical album cards.
    val locations = HashMap<Pair<String, String>, Int>()
    firstPass.forEachIndexed { index, album ->
        if ((index and 511) == 0) checkActive?.invoke()
        album.locationLabel?.let { label ->
            val key = ordered[index].nameKey to label
            locations[key] = (locations[key] ?: 0) + 1
        }
    }
    val snapshots = firstPass.mapIndexed { index, album ->
        if ((index and 511) == 0) checkActive?.invoke()
        val label = album.locationLabel
        if (label == null ||
            (locations[ordered[index].nameKey to label] ?: 0) <= 1) album
        else album.copy(
            locationLabel = album.relativePath.ifBlank { "Not in a folder" } +
                ", " + albumStorageCaption(album.volumeName)
        )
    }
    checkActive?.invoke()
    return snapshots
}

/** Samsung's first three albums keep their positions regardless of user sort. */
fun albumPinRank(title: String): Int = when (title.trim().lowercase(Locale.ROOT)) {
    "camera" -> 0
    "screenshots" -> 1
    "black and white" -> 2
    else -> 3
}

/**
 * Moves [from] to [to] among unpinned albums only. Returns [order] itself when
 * nothing changes (out of range, a pinned source or target, or the same slot).
 */
fun moveUnpinnedAlbum(order: List<AlbumSummary>, from: Int, to: Int): List<AlbumSummary> {
    if (from !in order.indices || to !in order.indices || from == to) return order
    if (albumPinRank(order[from].title) != 3 || albumPinRank(order[to].title) != 3) return order
    return order.toMutableList().apply { add(to, removeAt(from)) }
}

/** The persisted custom order: unpinned albums only, by exact bucket. */
fun customAlbumOrder(order: List<AlbumSummary>): List<AlbumBucketKey> =
    order.filter { albumPinRank(it.title) == 3 }.map { AlbumBucketKey(it.volumeName, it.relativePath) }

/** The same place on every start, and nothing to do with the name or the storage order. */
private fun shuffleRank(album: AlbumSummary): Int =
    ((album.volumeName + "\u0001" + album.relativePath).hashCode() * -0x61c88647).let { it xor (it ushr 15) }

private class SortableAlbum(val album: AlbumSummary, val nameKey: String)

/** Location is explanatory text only, never a lookup key or permission. */
private fun albumLocationContext(
    relativePath: String, volumeName: String, samePathAcrossVolumes: Boolean
): String {
    val parent = if (relativePath.isEmpty()) "Not in a folder"
        else relativePath.trimEnd('/').substringBeforeLast('/', "")
            .ifBlank { "Top-level folder" }
    return if (samePathAcrossVolumes)
        "$parent, ${albumStorageCaption(volumeName)}" else parent
}

internal fun albumStorageCaption(volumeName: String): String = when (volumeName) {
    "external_primary" -> "Device storage"
    "external" -> "Shared storage"
    else -> "Storage " + volumeName
}

/**
 * Context line for the chooser. Visible folder names can collide across
 * physical parents and mounted volumes, so an album title alone is not enough
 * for users to verify which folder they are editing.
 *
 * Presentation only: navigation still uses the exact route, never this label.
 * Derived solely from the same authorized folder/volume as the card.
 */
fun albumCoverRouteContext(route: AlbumRoute): String =
    albumDisplayName(route.relativePath) + ", " +
        albumLocationContext(
            route.relativePath, route.volumeName, samePathAcrossVolumes = false
        ) + ", " + albumStorageCaption(route.volumeName)

/** Locale-stable, accent-insensitive, case-insensitive natural sorting. */
fun naturalAlbumCompare(left: String, right: String): Int =
    compareNormalizedAlbumKeys(normalizedAlbumKey(left), normalizedAlbumKey(right))

/** Both keys must already be NFD-normalized, case-folded and accent-stripped. */
private fun compareNormalizedAlbumKeys(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val aDigit = a[i] in '0'..'9'
        val bDigit = b[j] in '0'..'9'
        if (aDigit && bDigit) {
            val ai = i
            val bj = j
            while (i < a.length && a[i] in '0'..'9') i++
            while (j < b.length && b[j] in '0'..'9') j++
            val an = a.substring(ai, i).trimStart('0')
            val bn = b.substring(bj, j).trimStart('0')
            // Length-first comparison avoids integer overflow for long filenames.
            if (an.length != bn.length) return an.length.compareTo(bn.length)
            val n = an.compareTo(bn)
            if (n != 0) return n
            val zeroTie = (i - ai).compareTo(j - bj)
            if (zeroTie != 0) return zeroTie
        } else {
            val d = a[i].compareTo(b[j])
            if (d != 0) return d
            i++
            j++
        }
    }
    return if (i == a.length && j == b.length) 0 else
        if (i == a.length) -1 else 1
}

private fun normalizedAlbumKey(s: String): String = buildString {
    for (char in Normalizer.normalize(s, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT)) {
        if (Character.getType(char) != Character.NON_SPACING_MARK.toInt() &&
            Character.getType(char) != Character.COMBINING_SPACING_MARK.toInt() &&
            Character.getType(char) != Character.ENCLOSING_MARK.toInt()) {
            append(char)
        }
    }
}

/**
 * FAV-1 (#1189): the one Favourites page. It has no volume, folder, own cover or folder actions.
 * The reserved path and volume hold a NUL, which no MediaStore path can, so this route never
 * equals a real folder called "Favourites".
 */
object FavouritesRoute {
    const val PATH = "\u0000favourites"
    const val VOLUME = "\u0000favourites"
    val album = AlbumRoute(PATH, AlbumMediaFilter.ALL, VOLUME)
}

/** A flag that the current provider actually supports and reported. */
fun MediaRecord.isKnownFavourite(): Boolean = favoriteKnown && isFavorite

/** What the Collections row says about the favourites of one publication. */
class FavouritesProjection(
    val source: List<MediaRecord>,
    val accessEpoch: Long,
    val photoCount: Int,
    val videoCount: Int,
    /** The newest favourites, photos and videos together, for the row's strip. */
    val recentMedia: List<MediaRecord>,
    val latestAtMillis: Long
) {
    val count: Int get() = photoCount + videoCount
}

/** Never reuse a previous publication's membership, strip or count. */
fun currentFavouritesProjectionOrNull(
    snapshot: FavouritesProjection?,
    source: List<MediaRecord>,
    accessEpoch: Long
): FavouritesProjection? = snapshot?.takeIf {
    it.source === source && it.accessEpoch == accessEpoch
}

/**
 * One pass over [source], off the main thread. The caller supplies the publication Pictures shows
 * (current grant, without hidden items and hidden albums): there is no provider lookup, no private
 * favourites list and no fallback to a wider inventory.
 */
fun buildFavouritesProjection(
    source: List<MediaRecord>,
    accessEpoch: Long,
    checkActive: () -> Unit = {}
): FavouritesProjection {
    val row = RowTally()
    source.forEachIndexed { index, media ->
        if ((index and 511) == 0) checkActive()
        if (media.isKnownFavourite()) row.add(media)
    }
    checkActive()
    return FavouritesProjection(source, accessEpoch, row.photoCount, row.videoCount, row.recent.toList(),
        row.recent.firstOrNull()?.takenAtMillis ?: 0L)
}

/** The counts and the newest items of one Collections row, filled in one pass over the library. */
internal class RowTally(
    private val ahead: (MediaRecord, MediaRecord) -> Boolean = ::newer
) {
    val recent = ArrayList<MediaRecord>(FAVOURITES_STRIP + 1)
    var photoCount = 0
        private set
    var videoCount = 0
        private set

    fun add(media: MediaRecord) {
        if (media.isVideo) videoCount++ else photoCount++
        val duplicate = recent.indexOfFirst { it.hasSameUri(media) }
        if (duplicate >= 0) {
            if (!ahead(media, recent[duplicate])) return
            recent.removeAt(duplicate)
        }
        val at = recent.indexOfFirst { ahead(media, it) }.let { if (it < 0) recent.size else it }
        if (at < FAVOURITES_STRIP) recent.add(at, media)
        if (recent.size > FAVOURITES_STRIP) recent.removeAt(FAVOURITES_STRIP)
    }
}

private const val FAVOURITES_STRIP = 4
