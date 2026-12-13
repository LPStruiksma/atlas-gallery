package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.MediaRecord
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.floor

/**
 * A jump is admitted only against the exact displayed catalogue and live
 * access epoch. The caller must supply its live grant check; an index is
 * never authorization. The result is a media index, NOT a LazyGrid slot.
 */
internal class AtlasCatalogueStamp(private val source: List<MediaRecord>, private val epoch: Long) {
    fun isCurrent(current: List<MediaRecord>, currentEpoch: Long, authorized: Boolean): Boolean =
        authorized && epoch == currentEpoch && source === current
}

internal class AtlasJumpTarget(
    private val stamp: AtlasCatalogueStamp,
    private val index: Int,
    private val record: MediaRecord
) {
    fun resolve(current: List<MediaRecord>, currentEpoch: Long, authorized: Boolean): Int? =
        index.takeIf {
            stamp.isCurrent(current, currentEpoch, authorized) &&
                current.getOrNull(index) === record
        }
}

internal data class AtlasMonth(val month: Int, val photoCount: Int, val target: AtlasJumpTarget?)
internal class AtlasMonths(
    val year: Int, val currentMonth: Int, val months: List<AtlasMonth>,
    private val stamp: AtlasCatalogueStamp
) {
    fun isCurrent(current: List<MediaRecord>, epoch: Long, authorized: Boolean): Boolean =
        stamp.isCurrent(current, epoch, authorized)
}

/**
 * The caller runs this off Main over its current ordered Pictures catalogue.
 * Counts are capture/timeline dates in the local calendar, not the current
 * sort's date-modified field. Unknown dates and videos are not photos.
 * The first target for each month respects the active display order.
 */
internal fun buildAtlasMonths(
    source: List<MediaRecord>,
    epoch: Long,
    now: YearMonth,
    zone: ZoneId,
    checkpoint: () -> Unit = {}
): AtlasMonths {
    val stamp = AtlasCatalogueStamp(source, epoch)
    val counts = IntArray(12)
    val targets = arrayOfNulls<AtlasJumpTarget>(12)
    source.forEachIndexed { index, record ->
        if ((index and 511) == 0) checkpoint()
        if (!record.isVideo && record.takenAtMillis > 0) {
            val date = Instant.ofEpochMilli(record.takenAtMillis).atZone(zone)
            if (date.year == now.year) {
                val slot = date.monthValue - 1
                counts[slot]++
                if (targets[slot] == null) targets[slot] = AtlasJumpTarget(stamp, index, record)
            }
        }
    }
    checkpoint()
    return AtlasMonths(now.year, now.monthValue,
        List(12) { AtlasMonth(it + 1, counts[it], targets[it]) }, stamp)
}

/** Only coordinates actually supplied by a local metadata reader are admitted. */
internal data class AtlasCoordinate(val latitude: Double, val longitude: Double)

/**
 * Approximate geographic grouping in one-tenth-degree cells, not a city
 * lookup or an assertion that all photos share a precise point. The map
 * renderer can cluster neighbouring dots further at small viewport sizes.
 * No raw coordinate needs to survive accumulation.
 */
internal data class AtlasPlaceCell private constructor(
    val latitudeBand: Int,
    val longitudeBand: Int
) {
    val mapX: Double get() = (longitudeBand + 0.5) / 3600.0
    val mapY: Double get() = 1.0 - (latitudeBand + 0.5) / 1800.0

    companion object {
        fun from(coordinate: AtlasCoordinate): AtlasPlaceCell? {
            val lat = coordinate.latitude
            val lon = coordinate.longitude
            if (!lat.isFinite() || !lon.isFinite() ||
                lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val wrappedLon = if (lon == 180.0) -180.0 else lon
            return AtlasPlaceCell(
                floor((lat + 90.0) * 10.0).toInt().coerceIn(0, 1799),
                floor((wrappedLon + 180.0) * 10.0).toInt().coerceIn(0, 3599)
            )
        }
    }
}

internal data class AtlasPlace(
    val cell: AtlasPlaceCell,
    val photoCount: Int,
    val target: AtlasJumpTarget
)
internal class AtlasPlaces(
    val photoCount: Int,
    /** Includes inaccessible/redacted/unsupported metadata, not just missing GPS. */
    val unlocatedPhotoCount: Int,
    val places: List<AtlasPlace>,
    private val stamp: AtlasCatalogueStamp
) {
    fun isCurrent(current: List<MediaRecord>, epoch: Long, authorized: Boolean): Boolean =
        stamp.isCurrent(current, epoch, authorized)
}

private class PlaceAccumulator(val target: AtlasJumpTarget, var count: Int = 0)

/**
 * Separate from the month index so future UI can show months immediately
 * while place metadata is loading. Call on an IO worker with a cancellation
 * checkpoint. Do not retain, log, serialize or send the result off-device.
 * The reader must return null for missing or unavailable coordinates; it must
 * propagate cancellation. Only exact source/epoch targets can subsequently jump.
 */
internal fun buildAtlasPlaces(
    source: List<MediaRecord>,
    epoch: Long,
    locationOf: (MediaRecord) -> AtlasCoordinate?,
    checkpoint: () -> Unit = {}
): AtlasPlaces {
    val stamp = AtlasCatalogueStamp(source, epoch)
    val counts = HashMap<AtlasPlaceCell, PlaceAccumulator>()
    var total = 0
    var unlocated = 0
    source.forEachIndexed { index, record ->
        checkpoint()
        if (!record.isVideo) {
            total++
            val cell = locationOf(record)?.let { AtlasPlaceCell.from(it) }
            if (cell == null) unlocated++
            else counts.getOrPut(cell) {
                PlaceAccumulator(AtlasJumpTarget(stamp, index, record))
            }.count++
        }
    }
    checkpoint()
    val places = counts.map { (cell, value) ->
        AtlasPlace(cell, value.count, value.target)
    }.sortedWith(compareByDescending<AtlasPlace> { it.photoCount }
        .thenBy { it.cell.latitudeBand }.thenBy { it.cell.longitudeBand })
    checkpoint()
    return AtlasPlaces(total, unlocated, places, stamp)
}
