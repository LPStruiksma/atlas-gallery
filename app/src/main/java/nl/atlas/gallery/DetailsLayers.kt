package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

/**
 * KEEP-1 (#2181): whether places opened from Details may open and stay open.
 *
 * [currentEpoch] counts library publications; it is not the photo grant. A photo added,
 * favourited or deleted therefore rejects nothing. A changed or lost grant always does.
 * With a hand-picked photo selection Android reports the same flags after the user picks
 * other photos, so there a new publication may be a new grant: only the publication the
 * viewer was opened on is accepted.
 */
internal fun detailsAccessHolds(
    openedOn: GalleryMediaGrant?, openedEpoch: Long,
    current: GalleryMediaGrant, currentEpoch: Long, showable: Boolean
): Boolean = openedOn != null && openedOn == current && current.hasAny && showable &&
    openedEpoch >= 0L && currentEpoch >= openedEpoch &&
    (!current.selectionScoped || currentEpoch == openedEpoch)

/**
 * [items] without the ones that left [library]; the very same list when all are there,
 * so an open page or viewer is not rebuilt for an unrelated change. Off the main thread.
 */
internal fun stillInLibrary(
    items: List<MediaRecord>, library: List<MediaRecord>, checkpoint: () -> Unit = {}
): List<MediaRecord> {
    if (items === library) return items
    val missing = items.mapTo(HashSet(items.size * 2)) { it.uri }
    for ((index, record) in library.withIndex()) {
        if ((index and 511) == 0) checkpoint()
        if (missing.isEmpty()) break
        missing.remove(record.uri)
    }
    return if (missing.isEmpty()) items else items.filterNot { it.uri in missing }
}

/** [shown] itself when this list holds the same records, so grids keep their layout. */
internal fun List<MediaRecord>.sameOr(shown: List<MediaRecord>?): List<MediaRecord> =
    if (shown != null && shown == this) shown else this

/** The last loaded [value] of [scope] while the next one is still null. */
@Composable
internal fun <T : Any> rememberLastLoaded(scope: Any?, value: T?): T? {
    val last = remember(scope) { LastLoaded<T>() }
    SideEffect { if (value != null) last.value = value }
    return value ?: last.value
}

private class LastLoaded<T : Any> { var value: T? = null }

/**
 * A Details page's items across library changes: the shown list stays while [loaded] is
 * null, and stays the same object when the new one has the same records.
 */
@Composable
internal fun rememberSteadyPageItems(scope: Any?, loaded: List<MediaRecord>?): List<MediaRecord>? {
    var shown by remember(scope) {
        mutableStateOf(loaded, referentialEqualityPolicy())
    }
    LaunchedEffect(scope, loaded?.let(::CatalogSourceKey)) {
        val next = loaded ?: return@LaunchedEffect
        val before = shown
        if (next !== before) shown = withContext(Dispatchers.Default) { next.sameOr(before) }
    }
    return shown
}

/** What a nested photo layer shows: its items that are still in the library. */
internal class LiveDetailsPhotos(layer: DetailsLayer.Photo, checkFirst: Boolean) {
    class Shown(val items: List<MediaRecord>, val startUri: String)

    /** The photo on screen, reported by the viewer. */
    var focusedUri: String = layer.uri
    /** Null while a restored layer is still being checked, or once its photo is gone. */
    var shown by mutableStateOf(if (checkFirst) null else Shown(layer.items, layer.uri),
        referentialEqualityPolicy())
    var gone by mutableStateOf(false)
    var items: List<MediaRecord> = layer.items

    /** Applies a check of [items]: true when the photo on screen left the library. */
    fun apply(left: List<MediaRecord>): Boolean {
        if (left !== items && left.none { it.uri == focusedUri }) {
            gone = true
            shown = null
        } else if (left !== items || shown == null) {
            items = left
            shown = Shown(left, focusedUri)
        }
        return gone
    }

    /** #1966: a photo was moved out of the folder page this viewer was opened from; true when none is left. */
    fun leave(left: Pair<List<MediaRecord>, String>?): Boolean {
        if (left == null) {
            gone = true
            shown = null
        } else if (left.first !== items) {
            items = left.first
            focusedUri = left.second
            // A restored layer still waits for its first check.
            if (shown != null) shown = Shown(left.first, left.second)
        }
        return gone
    }
}

/**
 * KEEP-1 (#2181): follows [library] for a photo opened from a Details place. A neighbour
 * that was deleted leaves the pager; when the photo on screen is gone, [onGone] steps
 * back one layer. [checkFirst] draws nothing before the first check (a restored layer).
 */
@Composable
internal fun rememberLiveDetailsPhotos(
    layer: DetailsLayer.Photo, library: List<MediaRecord>, checkFirst: Boolean, onGone: () -> Unit
): LiveDetailsPhotos {
    val live = remember { LiveDetailsPhotos(layer, checkFirst) }
    val ended by rememberUpdatedState(onGone)
    LaunchedEffect(CatalogSourceKey(library)) {
        if (live.gone) return@LaunchedEffect
        val left = withContext(Dispatchers.Default) {
            val job = currentCoroutineContext()
            stillInLibrary(live.items, library) { job.ensureActive() }
        }
        if (live.apply(left)) ended()
    }
    return live
}
