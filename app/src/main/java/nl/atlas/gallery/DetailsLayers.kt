package nl.atlas.gallery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurealbums.AlbumRoute

/**
 * DETAILS-TAPS rev 2 (#1653) and DETAILS-PEOPLE (#1802): a place opened from
 * the viewer's swipe-up Details. Each one is a layer ABOVE the viewer, which
 * stays mounted underneath, so Back returns to the same photo with Details as
 * it was (Samsung: DetailsItemCreatures opens the person list with
 * `from_viewer=true` and one location stack, so Back lands on the photo).
 *
 * The layers form one typed stack, never one flag per destination: a photo
 * opened from a layer, or a second person opened from that photo's Details,
 * is pushed on top, and Back pops one layer at a time. It never jumps to a tab.
 */
internal sealed interface DetailsLayer {
    /** The photo's folder ("Path" and "Album" rows): the same indexed album page. */
    data class Folder(val route: AlbumRoute) : DetailsLayer

    /** ORG-2 (#1568): an album (a list, never a folder) from the "In albums" row, by its stable uid. */
    data class ListAlbum(val uid: String) : DetailsLayer

    /** The capture day (date headline): every item taken that local day. */
    data class Day(val epochDay: Long) : DetailsLayer

    /** A person from the People row: that person's page. */
    data class Person(val request: NativePersonAlbumRequest) : DetailsLayer

    /**
     * A photo opened from a layer below, shown in its own viewer. With
     * [sameSpot] the items are the visits to one spot (SAME-SPOT #1774): that
     * viewer is labelled "Same spot" and never offers a further same-spot set.
     */
    data class Photo(val items: List<MediaRecord>, val uri: String, val sameSpot: Boolean = false) : DetailsLayer
}

/** Back from the top layer. */
internal fun List<DetailsLayer>.popDetailsLayer(): List<DetailsLayer> = dropLast(1)

/**
 * Opens [layer] above the current top. Opening the place that is already on
 * top (a double tap) changes nothing, so one Back always leaves it.
 */
internal fun List<DetailsLayer>.pushDetailsLayer(layer: DetailsLayer): List<DetailsLayer> {
    val top = lastOrNull()
    val same = top == layer || (top is DetailsLayer.Person && layer is DetailsLayer.Person &&
        top.request.target == layer.request.target)
    return if (same) this else this + layer
}

/** A merge or first name on the top person page follows the surviving person. */
internal fun List<DetailsLayer>.retargetTopPerson(request: NativePersonAlbumRequest): List<DetailsLayer> =
    if (lastOrNull() is DetailsLayer.Person) dropLast(1) + DetailsLayer.Person(request) else this

/** System bars: dark while a viewer is on top, else the phone's own setting. */
internal fun List<DetailsLayer>.detailsBarsDark(phoneDark: Boolean): Boolean =
    phoneDark || lastOrNull() is DetailsLayer.Photo

/**
 * The local day Pictures files [record] under, or null when it has no
 * capture time (such an item has no day to open).
 */
internal fun detailsCaptureDay(record: MediaRecord, zone: ZoneId = ZoneId.systemDefault()): Long? =
    record.takenAtMillis.takeIf { it > 0L }?.let {
        Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay()
    }

/** Items of [sorted] taken on [epochDay], in the gallery's own order. */
internal fun mediaOnDay(
    sorted: List<MediaRecord>, epochDay: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    cancellationCheckpoint: () -> Unit = {}
): List<MediaRecord> = sorted.filterIndexed { index, record ->
    if ((index and 511) == 0) cancellationCheckpoint()
    detailsCaptureDay(record, zone) == epochDay
}.also { cancellationCheckpoint() }

/** The Day page title, e.g. "Saturday, 6 December 2025". */
internal fun detailsDayTitle(epochDay: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String =
    LocalDate.ofEpochDay(epochDay).format(
        java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL)
            .withLocale(locale))

/**
 * Compose identity of a layer: a person page keeps its grid and zoom when a
 * merge or first name retargets it (same opening), every other layer is its value.
 */
internal val DetailsLayer.stableKey: Any
    get() = if (this is DetailsLayer.Person) "person-${request.opening}" else this

/** EDITORIAL §2 count line: "31 photos and 2 videos", "1 photo", "2 videos". */
internal fun detailsDayCountLine(items: List<MediaRecord>, locale: java.util.Locale = java.util.Locale.getDefault()): String {
    val videos = items.count { it.isVideo }
    val photos = items.size - videos
    val format = java.text.NumberFormat.getIntegerInstance(locale)
    fun part(n: Int, one: String, many: String) = "${format.format(n)} ${if (n == 1) one else many}"
    return when {
        photos > 0 && videos > 0 -> part(photos, "photo", "photos") + " and " + part(videos, "video", "videos")
        videos > 0 -> part(videos, "video", "videos")
        else -> part(photos, "photo", "photos")
    }
}

/** The day lede's parts for [epochDay]: day number, weekday line, month headline, year. */
internal data class DetailsDayParts(val number: String, val weekday: String, val month: String, val year: String)

internal fun detailsDayParts(epochDay: Long, locale: java.util.Locale = java.util.Locale.getDefault()): DetailsDayParts {
    val date = LocalDate.ofEpochDay(epochDay)
    return DetailsDayParts(
        number = date.dayOfMonth.toString(),
        weekday = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, locale),
        month = date.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale),
        year = date.year.toString())
}
