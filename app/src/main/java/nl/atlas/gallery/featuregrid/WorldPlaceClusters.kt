package nl.atlas.gallery.featuregrid

import kotlin.math.floor

data class GeoPoint(
    val mediaKey: String,
    val lat: Double,
    val lon: Double,
    val takenAtMillis: Long
)

data class WorldClusters(val pins: List<WorldPin>, val withoutGps: Int)

data class WorldPin(
    val centerLat: Double,
    val centerLon: Double,
    val count: Int,
    val latestMediaKeys: List<String>
)

/** Pure fixed-grid clustering for the World gallery level. */
object WorldPlaceClusters {
    fun cluster(points: List<GeoPoint>, cellDegrees: Double): WorldClusters {
        require(cellDegrees.isFinite() && cellDegrees > 0.0) {
            "cellDegrees must be positive and finite: $cellDegrees"
        }

        val cells = HashMap<Cell, Accumulator>()
        var withoutGps = 0
        for ((sourceIndex, point) in points.withIndex()) {
            if (!point.hasUsableCoordinates()) {
                withoutGps++
                continue
            }
            val cell = Cell(floor(point.lat / cellDegrees), floor(point.lon / cellDegrees))
            cells.getOrPut(cell, ::Accumulator).add(point, sourceIndex)
        }

        val pins = cells.values.map(Accumulator::toPin).sortedWith(
            compareByDescending<WorldPin> { it.count }
                .thenBy { it.centerLat }
                .thenBy { it.centerLon }
        )
        return WorldClusters(pins, withoutGps)
    }

    private fun GeoPoint.hasUsableCoordinates(): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(lat == 0.0 && lon == 0.0)

    private data class Cell(val latitude: Double, val longitude: Double)

    private data class Recent(val key: String, val takenAtMillis: Long, val sourceIndex: Int)

    private class Accumulator {
        private var latitudeSum = 0.0
        private var longitudeSum = 0.0
        private var count = 0
        private val latest = ArrayList<Recent>(5)

        fun add(point: GeoPoint, sourceIndex: Int) {
            latitudeSum += point.lat
            longitudeSum += point.lon
            count++
            latest += Recent(point.mediaKey, point.takenAtMillis, sourceIndex)
            latest.sortWith(compareByDescending<Recent> { it.takenAtMillis }.thenBy { it.sourceIndex })
            if (latest.size > MAX_LATEST_KEYS) latest.removeAt(latest.lastIndex)
        }

        fun toPin() = WorldPin(
            centerLat = latitudeSum / count,
            centerLon = longitudeSum / count,
            count = count,
            latestMediaKeys = latest.map { it.key }
        )
    }

    private const val MAX_LATEST_KEYS = 4
}
