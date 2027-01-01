package nl.atlas.gallery

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featureinsights.countText

/** ONE-7 (#1222): one album or month to go through, photo by photo. */
internal class CleanUpSource(
    /** The album's exact folder; null for a month. */
    val album: AlbumRoute?,
    /** The month's header in Pictures, so that a look begun there goes on here; null for an album. */
    val month: String?,
    val title: String,
    val count: String,
    val cover: MediaRecord? = null
) {
    val key: String get() = month ?: "${album?.volumeName}:${album?.relativePath}"
}

/** Every folder and every month that has something in it, each the newest first. */
internal class CleanUpSources(val albums: List<CleanUpSource>, val months: List<CleanUpSource>)

private const val MONTH_KEY = "header:MONTH:"

/** As Pictures names its month headers (TimelineIndex); a date that cannot be is "unknown" there too. */
private fun monthOf(record: MediaRecord, zone: ZoneId): LocalDate? =
    if (record.takenAtMillis == 0L) null else try {
        Instant.ofEpochMilli(record.takenAtMillis).atZone(zone).toLocalDate().withDayOfMonth(1)
    } catch (_: DateTimeException) { null }

private fun monthKey(month: LocalDate?): String = MONTH_KEY + (month?.toString()?.dropLast(3) ?: "unknown")

/** One pass over the library; call it off the main thread. [check] throws to stop. */
internal fun cleanUpSources(
    records: List<MediaRecord>, zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(), check: () -> Unit = {}
): CleanUpSources {
    val albums = buildAlbumSummaries(records, checkActive = check, volumeOf = { it.volumeName })
        .filter { it.relativePath.isNotBlank() && it.relativePath.endsWith('/') }
        .sortedByDescending { it.latestAtMillis }
        .map {
            CleanUpSource(AlbumRoute(it.relativePath, AlbumMediaFilter.ALL, it.volumeName), null, it.title,
                albumCountWords(it.photoCount, it.videoCount), it.coverMedia)
        }
    val counts = HashMap<LocalDate?, IntArray>()
    records.forEachIndexed { index, record ->
        if ((index and 1023) == 0) check()
        counts.getOrPut(monthOf(record, zone)) { IntArray(2) }[if (record.isVideo) 1 else 0]++
    }
    val name = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    val months = counts.entries.sortedWith(compareByDescending(nullsFirst<LocalDate>()) { it.key })
        .map { (month, count) ->
            val (photos, videos) = count
            CleanUpSource(null, monthKey(month), month?.format(name) ?: "Unknown date",
                if (photos > 0 && videos > 0) countText(photos + videos, "file", "files", locale)
                else albumCountWords(photos, videos))
        }
    return CleanUpSources(albums, months)
}

/** What a look needs: the same names and the same order as the album's or month's own button gives. */
internal class CleanUpDeck(
    val label: String, val source: List<MediaRecord>, val kind: String, val id: String,
    val filter: String, val sourceSort: String
)

/** [source]'s photos in the order in which they stand on their own page. Call it off the main thread. */
internal fun cleanUpDeck(
    source: CleanUpSource, records: List<MediaRecord>, order: MediaSort, seed: Long,
    zone: ZoneId = ZoneId.systemDefault(), check: () -> Unit = {}
): CleanUpDeck {
    val album = source.album
    val own = records.filterIndexed { index, record ->
        if ((index and 1023) == 0) check()
        if (album != null) record.volumeName == album.volumeName && record.relativePath == album.relativePath
        else monthKey(monthOf(record, zone)) == source.month
    }
    val sorted = sortMedia(own, order, seed, cancellationCheckpoint = check)
    val sortName = "${order.key.name}:${order.direction.name}"
    return if (album != null) CleanUpDeck(album.relativePath, sorted, "album", source.key, album.mediaFilter.name, sortName)
        else CleanUpDeck("Pictures · ${source.title}", sorted, "month", source.key, "pictures", sortName)
}

/** An album's own order; a month stands in Pictures' when that goes by date, else the newest first. */
internal fun PageSorts.orderOf(source: CleanUpSource): Pair<MediaSort, Long> {
    source.album?.let { route -> album(route)?.let { return it.shownSort to it.seed } }
    return (pictures.takeIf { it.key == MediaSortKey.DATE_CREATED } ?: MediaSort.default) to seed
}
