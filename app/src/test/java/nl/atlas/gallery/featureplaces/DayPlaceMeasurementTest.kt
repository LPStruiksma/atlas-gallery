package nl.atlas.gallery.featureplaces

import java.io.File
import java.util.Random
import kotlin.math.cos
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * EDITORIAL-1 (#2569): how often the rule of [dayShares] names the town a day was in, and how often that is
 * right. The numbers are in docs/product/PLACE_SEARCH.md; what it needs is in [PlaceAtlasMeasurementTest].
 *
 * A day is 3 to 14 buildings within one or three kilometres of a building chosen at random. Its town is right
 * when more than half of them lie in the municipality of that town, as GeoNames says.
 */
class DayPlaceMeasurementTest {
    private class Building(val lat: Double, val lon: Double, val code: String)
    private class Day(val photos: List<Building>, val border: Boolean)

    @Test fun days() {
        val folder = System.getenv("ATLAS_PLACES_POI").also { assumeNotNull(it) }
        val atlas = PlaceAtlasTest.atlas
        val shares = ArrayList<Double>()
        for ((country, level) in LEVELS) {
            val rows = File(folder, "x-$country/$country.txt").useLines { lines -> lines.map { it.split('\t') }
                .filter { (it[6] == "P" || it[6] == "S") && it[9 + level].isNotEmpty() }.toList() }
            fun code(row: List<String>) = row.subList(10, 10 + level).joinToString("/")
            val codeOf = rows.filter { it[6] == "P" }.associate { it[0].toInt() to code(it) }
            val all = rows.filter { it[6] == "S" && it[7] != "FRM" && it[7] != "FRMS" }
                .map { Building(it[4].toDouble(), it[5].toDouble(), code(it)) }
            val cells = all.groupBy { (it.lat * 50).toInt() to (it.lon * 50).toInt() }
            fun near(b: Building, km: Double): List<Building> {
                val r = (b.lat * 50).toInt()
                val c = (b.lon * 50).toInt()
                return (r - 2..r + 2).flatMap { y -> (c - 3..c + 3).flatMap { x -> cells[y to x].orEmpty() } }.filter {
                    val y = (it.lat - b.lat) * 111.2
                    val x = (it.lon - b.lon) * 111.2 * cos(Math.toRadians(b.lat))
                    x * x + y * y <= km * km
                }
            }
            val random = Random(7)
            fun <T> List<T>.some(count: Int) = List(count) { this[random.nextInt(size)] }
            val spots = HashMap<Building, PlaceAtlas.Spot?>()
            fun place(photos: List<Building>): Int? = atlas.dayShares(photos.map { b ->
                spots.getOrPut(b) { atlas.spot(b.lat, b.lon) } }).let { it.place ?: it.region ?: it.country }

            // Half of the day in one town, half in its neighbour: neither name is right.
            val halves = generateSequence { val a = all.some(1).single(); a to near(a, 5.0).some(1).single() }
                .take(20_000).filter { (a, b) -> a.code != b.code }.take(2000).toList()
            val one = halves.count { (a, b) ->
                place(listOf(a, b).flatMap { half -> near(half, 1.0).filter { it.code == half.code }.some(5) })
                    ?.let { atlas.kind(it) == PlaceAtlas.Kind.TOWN } == true
            }
            println("DAYS $country in two towns: ${halves.size}, called after one of them ${percent(one, halves.size)}")

            for (km in listOf(1.0, 3.0)) {
                val days = generateSequence { near(all.some(1).single(), km) }.take(40_000).filter { it.size >= 3 }.take(4000)
                    .map { around -> Day(around.some(3 + random.nextInt(12)), around.mapTo(HashSet()) { it.code }.size > 1) }.toList()
                for (border in listOf(false, true)) {
                    val asked = days.filter { it.border || !border }
                    val named = asked.map { it to place(it.photos) }
                    fun of(kind: PlaceAtlas.Kind) = named.filter { (_, at) -> at != null && atlas.kind(at) == kind }
                    val towns = of(PlaceAtlas.Kind.TOWN)
                    val right = towns.count { (day, at) ->
                        day.photos.count { it.code == codeOf[atlas.id(at!!)] } * 2 > day.photos.size }
                    println("DAYS $country within $km km${if (border) ", at a border" else ""}: ${asked.size}, " +
                        "town ${percent(towns.size, asked.size)}, right ${percent(right, towns.size)}, " +
                        "island ${percent(of(PlaceAtlas.Kind.ISLAND).size, asked.size)}")
                    if (!border) shares.add(right.toDouble() / maxOf(1, towns.size))
                }
            }
        }
        assertTrue("$shares", shares.average() > .9)
    }

    private fun percent(part: Int, of: Int) = "%.1f%%".format(java.util.Locale.ROOT, 100.0 * part / maxOf(1, of))

    private companion object {
        /** How many of GeoNames' levels name a municipality. */
        val LEVELS = mapOf("NL" to 2, "BE" to 4, "FR" to 4, "IT" to 3, "PT" to 2, "ES" to 3, "DE" to 4, "GB" to 2, "GR" to 3)
    }
}
