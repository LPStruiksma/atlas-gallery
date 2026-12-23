package nl.atlas.gallery.featuregrid

import kotlin.system.measureTimeMillis
import org.junit.Assert.*
import org.junit.Test

class WorldPlaceClustersTest {
    private fun point(key: String, lat: Double, lon: Double, time: Long = 0L) =
        GeoPoint(key, lat, lon, time)

    @Test fun emptyInput() {
        assertEquals(WorldClusters(emptyList(), 0), WorldPlaceClusters.cluster(emptyList(), 1.0))
    }

    @Test fun allWithoutGps() {
        val result = WorldPlaceClusters.cluster(
            listOf(point("zero", 0.0, 0.0), point("nan", Double.NaN, 4.0)), 5.0)
        assertTrue(result.pins.isEmpty())
        assertEquals(2, result.withoutGps)
    }

    @Test fun oneClusterUsesMeanAndKeepsOnlyFourNewestKeys() {
        val result = WorldPlaceClusters.cluster(List(6) { i ->
            point("key$i", 10.0 + i / 10.0, 20.0 + i / 10.0, i.toLong())
        }, 1.0)
        val pin = result.pins.single()
        assertEquals(10.25, pin.centerLat, 0.000001)
        assertEquals(20.25, pin.centerLon, 0.000001)
        assertEquals(6, pin.count)
        assertEquals(listOf("key5", "key4", "key3", "key2"), pin.latestMediaKeys)
    }

    @Test fun twoClustersAreSortedByCount() {
        val result = WorldPlaceClusters.cluster(listOf(
            point("small", 20.0, 20.0), point("a", 10.0, 10.0), point("b", 10.2, 10.2)
        ), 1.0)
        assertEquals(listOf(2, 1), result.pins.map { it.count })
    }

    @Test fun countTiesSortByLatitudeThenLongitude() {
        val result = WorldPlaceClusters.cluster(listOf(
            point("east", 10.0, 20.0), point("south", -10.0, 30.0), point("west", 10.0, -20.0)
        ), 1.0)
        assertEquals(listOf("south", "west", "east"), result.pins.map { it.latestMediaKeys.single() })
    }

    @Test fun antimeridianCoordinatesClusterWithoutWrappingOrCrashing() {
        val result = WorldPlaceClusters.cluster(
            listOf(point("east", 1.0, 179.9), point("west", 1.0, -179.9)), 1.0)
        assertEquals(2, result.pins.size)
        assertEquals(setOf(179.9, -179.9), result.pins.map { it.centerLon }.toSet())
    }

    @Test fun invalidCoordinatesAreCountedWithoutGpsAndCellValueIsNamedOnFailure() {
        val invalid = listOf(
            point("north", 90.1, 0.0), point("south", -90.1, 0.0),
            point("east", 0.0, 180.1), point("west", 0.0, -180.1),
            point("nan-lat", Double.NaN, 1.0), point("nan-lon", 1.0, Double.NaN),
            point("infinite", Double.POSITIVE_INFINITY, 1.0), point("zero", -0.0, 0.0)
        )
        assertEquals(8, WorldPlaceClusters.cluster(invalid, 1.0).withoutGps)

        val error = assertThrows(IllegalArgumentException::class.java) {
            WorldPlaceClusters.cluster(emptyList(), 0.0)
        }
        assertTrue(error.message.orEmpty().contains("0.0"))
    }

    @Test fun clusters150ThousandPointsUnderTwoSeconds() {
        val points = List(150_000) { i ->
            point("media:$i", -80.0 + (i % 1600) / 10.0, -170.0 + (i % 3400) / 10.0, i.toLong())
        }
        lateinit var result: WorldClusters
        val elapsed = measureTimeMillis { result = WorldPlaceClusters.cluster(points, 1.0) }
        assertEquals(150_000, result.pins.sumOf { it.count })
        assertTrue("clustering took ${elapsed}ms", elapsed < 2_000)
    }
}
