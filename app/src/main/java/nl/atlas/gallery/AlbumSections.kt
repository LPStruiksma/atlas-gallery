package nl.atlas.gallery

import java.text.Collator
import java.text.NumberFormat
import java.util.Locale
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featurealbums.albumStorageCaption
import nl.atlas.gallery.featuregrid.GridTimelineIndex
import nl.atlas.gallery.featuregrid.TimelineSection
import nl.atlas.gallery.featuregrid.buildSectionTimelineIndex

/*
 * PERSON-ALBUMS-1 (#2530): photos of several albums on one page, album by album. An album is a folder on one
 * storage, as everywhere in Atlas; two of one name stay two sections.
 */

private fun MediaRecord.isIn(album: AlbumBucketKey) =
    relativePath == album.relativePath && volumeName == album.volumeName

/** [items] album by album, A to Z or Z to A; the newest photo first in each, whichever way the albums go. */
internal fun sortByAlbum(
    items: List<MediaRecord>, direction: SortDirection, locale: Locale = Locale.getDefault(),
    cancellationCheckpoint: (() -> Unit)? = null
): List<MediaRecord> {
    val albums = HashMap<AlbumBucketKey, ArrayList<MediaRecord>>()
    var key: AlbumBucketKey? = null
    items.forEachIndexed { index, item ->
        if (index and 1023 == 0) cancellationCheckpoint?.invoke()
        // Photos of one album often follow each other: no key for each of 150,000.
        val album = key?.takeIf(item::isIn) ?: AlbumBucketKey(item.volumeName, item.relativePath).also { key = it }
        albums.getOrPut(album) { ArrayList() }.add(item)
    }
    val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
    val names = albums.keys.associateWith { albumDisplayName(it.relativePath) }
    val byName = Comparator<AlbumBucketKey> { a, b ->
        naturalNameCompare(names.getValue(a), names.getValue(b), collator)
    }
    val order = (if (direction == SortDirection.ASCENDING) byName else byName.reversed())
        .thenBy { it.relativePath }.thenBy { it.volumeName }
    val sorted = ArrayList<MediaRecord>(items.size)
    for (album in albums.keys.sortedWith(order))
        sorted += sortMedia(albums.getValue(album), MediaSort.default, 0L, locale, cancellationCheckpoint)
    return sorted
}

/** The sections of a grid whose [items] are [sortByAlbum]'s: the album's name, and how many photos and videos it has here. */
internal fun albumTimelineIndex(
    items: List<MediaRecord>, cancellationCheckpoint: (() -> Unit)? = null
): GridTimelineIndex {
    val albums = ArrayList<AlbumBucketKey>()
    val starts = ArrayList<Int>()
    items.forEachIndexed { index, item ->
        if (index and 1023 == 0) cancellationCheckpoint?.invoke()
        if (albums.isEmpty() || !item.isIn(albums.last())) {
            albums += AlbumBucketKey(item.volumeName, item.relativePath)
            starts += index
        }
    }
    val twins = albums.distinct().groupBy { albumDisplayName(it.relativePath).lowercase(Locale.ROOT) }
    val number = NumberFormat.getIntegerInstance()
    return buildSectionTimelineIndex(items.size, { items[it].uri }, albums.mapIndexed { at, album ->
        val count = (starts.getOrNull(at + 1) ?: items.size) - starts[at]
        val name = albumDisplayName(album.relativePath)
        val others = twins.getValue(name.lowercase(Locale.ROOT)) - album
        // Only what tells two albums of one name apart: the folder, the storage, or both.
        val apart = listOfNotNull(
            album.relativePath.trimEnd('/').takeIf { others.any { it.relativePath != album.relativePath } },
            albumStorageCaption(album.volumeName).takeIf { others.any { it.relativePath == album.relativePath } })
        TimelineSection("ALBUM:" + album.volumeName + ":" + album.relativePath,
            (listOf(name) + apart).joinToString(", "), number.format(count), starts[at], count)
    }, cancellationCheckpoint)
}
