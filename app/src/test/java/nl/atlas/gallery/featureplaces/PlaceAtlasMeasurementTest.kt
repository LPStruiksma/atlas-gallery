package nl.atlas.gallery.featureplaces

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * PLACE-SEARCH (#2553): how much of a town the shipped list finds, and how much of what it finds is right.
 * The numbers are in docs/product/PLACE_SEARCH.md. It needs GeoNames' country files, which are not in this
 * repository: download NL.zip, BE.zip and so on from download.geonames.org/export/dump, unpack each in its
 * own folder x-NL, x-BE, …, and set ATLAS_PLACES_POI to the folder around them. Without it nothing runs.
 *
 * Buildings (hotels, stations, museums, …) stand in for photos. GeoNames says of each which municipality it
 * lies in; a town of 50,000 or more is right for the buildings of its own municipality and for no others.
 */
class PlaceAtlasMeasurementTest {
    private class Building(val lat: Double, val lon: Double, val code: String)

    @Test fun townsOfFiftyThousandAndMore() {
        val folder = System.getenv("ATLAS_PLACES_POI").also { assumeNotNull(it) }
        val atlas = PlaceAtlasTest.atlas
        val all = ArrayList<Triple<Double, Double, Int>>()
        var home = 0
        var asked = 0
        for ((country, level) in LEVELS) {
            val rows = File(folder, "x-$country/$country.txt").useLines { lines -> lines.map { it.split('\t') }
                .filter { (it[6] == "P" || it[6] == "S") && it[9 + level].isNotEmpty() }.toList() }
            fun code(row: List<String>) = row.subList(10, 10 + level).joinToString("/")
            val buildings = rows.filter { it[6] == "S" && it[7] != "FRM" && it[7] != "FRMS" }
                .map { Building(it[4].toDouble(), it[5].toDouble(), code(it)) }
            val answers = buildings.map { b -> atlas.at(b.lat, b.lon).also { found ->
                asked++
                if (found.any { atlas.kind(it) == PlaceAtlas.Kind.COUNTRY && atlas.id(it) == COUNTRY_IDS[country] }) home++
            }.mapTo(HashSet()) { atlas.id(it) } }
            val towns = rows.filter { it[6] == "P" && it[7] !in NO_TOWN }.groupBy(::code)
                .mapValues { (_, places) -> places.maxBy { it[14].toLong() } }.filterValues { it[14].toLong() >= 50_000 }
            val inTown = buildings.indices.groupBy { buildings[it].code }
            val here = towns.mapNotNull { (code, town) ->
                val own = inTown[code].orEmpty()
                if (own.size < 15) return@mapNotNull null
                val id = town[0].toInt()
                val found = buildings.indices.filter { id in answers[it] }
                val right = found.count { buildings[it].code == code }.toDouble()
                Triple(right / own.size, if (found.isEmpty()) 0.0 else right / found.size, town[14].toInt())
            }
            println("PLACES $country ${line(here)}")
            all += here
        }
        println("PLACES all ${line(all)}; country right ${percent(home.toDouble() / asked)} of $asked")
        assertTrue(all.map { it.first }.average() > .85 && all.map { it.second }.average() > .9)
    }

    private fun line(towns: List<Triple<Double, Double, Int>>): String {
        val people = towns.sumOf { it.third.toDouble() }
        return "${towns.size} towns: found ${percent(towns.map { it.first }.average())}, right ${percent(towns.map { it.second }.average())}; " +
            "by inhabitants ${percent(towns.sumOf { it.first * it.third } / people)}, ${percent(towns.sumOf { it.second * it.third } / people)}"
    }
    private fun percent(share: Double) = "%.1f%%".format(java.util.Locale.ROOT, share * 100)

    private companion object {
        /** How many of GeoNames' levels name a municipality. */
        val LEVELS = mapOf("NL" to 2, "BE" to 4, "FR" to 4, "IT" to 3, "PT" to 2, "ES" to 3, "DE" to 4, "GB" to 2, "GR" to 3)
        val COUNTRY_IDS = mapOf("NL" to 2750405, "BE" to 2802361, "FR" to 3017382, "IT" to 3175395, "PT" to 2264397,
            "ES" to 2510769, "DE" to 2921044, "GB" to 2635167, "GR" to 390903)
        val NO_TOWN = setOf("PPLH", "PPLCH", "PPLQ", "PPLW", "PPLR", "PPLX", "STLMT")
    }
}
