package nl.atlas.gallery.featureplaces

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * PLACE-SEARCH (#2553): the towns, villages, islands, regions and countries of the world, on the phone.
 *
 * It answers one question: in and around which places does a position lie? Search asks it the other way
 * round, "which photos are from Paris". It is not for writing a town's name under a photo: PLACES-1
 * (docs/product/PLACES_1_CONTAINMENT.md) says what that needs, and near a border this may name both sides.
 *
 * A position belongs to the municipality of the nearest place, to that place, and to every town it is close
 * enough to for that town's size. How often that is right: docs/product/PLACE_SEARCH.md.
 *
 * Data: GeoNames (CC BY 4.0, geonames.org) and Natural Earth (public domain), made by
 * tools/maps/make_places_bin.py, which describes the file. It takes some 15 MB while it is open, so whoever
 * reads it keeps the answer and lets it go.
 */
class PlaceAtlas private constructor(
    /** Areas first, then the points: each kind of value under its number. */
    private val areaKinds: ByteArray, private val areaCountries: ByteArray, private val areaIds: IntArray,
    private val lat: IntArray, private val lon: IntArray, private val ids: IntArray,
    private val region: IntArray, private val district: IntArray, private val island: IntArray,
    private val size: ByteArray, private val part: ByteArray, private val head: IntArray,
    private val names: ByteArray, private val nameStarts: IntArray,
    /** Spellings that are ordinary words too ("nice"), folded. */
    val ordinaryWords: Set<String>
) {
    enum class Kind { TOWN, COUNTRY, REGION, DISTRICT, ISLAND }

    private val areas = areaKinds.size
    val places: Int get() = lat.size
    private val countryArea = HashMap<Int, Int>().apply {
        for (i in 0 until areas) if (areaKinds[i].toInt() == Kind.COUNTRY.ordinal) put(areaCountries[i].toInt() and 255, i)
    }
    /** The first point of each half-degree cell, and one more. */
    private val cells = IntArray(ROWS * COLUMNS + 1).also { starts ->
        var next = 0
        for (cell in 0 until ROWS * COLUMNS) {
            while (next < lat.size && cellOf(lat[next], lon[next]) < cell) next++
            starts[cell] = next
        }
        starts[ROWS * COLUMNS] = lat.size
    }
    private val large = lat.indices.filter { reach(it) > NEAR_KM && part[it].toInt() == 0 }.toIntArray()

    // A place is a number: an area's own, or a point's after them.

    fun kind(place: Int): Kind = if (place < areas) Kind.entries[areaKinds[place].toInt()] else Kind.TOWN

    /** A part of a town, such as a neighbourhood. */
    fun isPart(place: Int): Boolean = place >= areas && part[place - areas].toInt() != 0

    /** What it is called in GeoNames, whatever its name is in another language. */
    fun id(place: Int): Int = if (place < areas) areaIds[place] else ids[place - areas]

    /** Its spellings, the English one first where there is one. */
    fun names(place: Int): List<String> {
        val line = if (place < areas) lat.size + place else place - areas
        return String(names, nameStarts[line], nameStarts[line + 1] - 1 - nameStarts[line], Charsets.UTF_8).split('\t')
    }

    /** The country a place lies in; null for a country and where nobody's. */
    fun country(place: Int): Int? = when {
        place >= areas -> countryOfPoint(place - areas)
        kind(place) == Kind.COUNTRY -> null
        else -> countryArea[areaCountries[place].toInt() and 255]
    }

    /** The region or province of a town. */
    fun region(place: Int): Int? = if (place < areas) null else region[place - areas].takeIf { it > 0 }?.let { it - 1 }

    private fun countryOfPoint(point: Int): Int? = region[point].let {
        if (it > 0) countryArea[areaCountries[it - 1].toInt() and 255] else countryArea[-it] }

    /** Roughly how many people live in a town; 0 for an area. */
    fun people(place: Int): Int = if (place < areas) 0 else inTown(place - areas).toInt()

    private fun inTown(point: Int): Double = 2.0.pow((size[point].toInt() and 255) / 10.0) - 1

    /** How far from its middle a town of this size is still that town, in km. */
    private fun reach(point: Int): Double = maxOf(LEAST_KM, .015 * inTown(point).pow(.45))

    /** The places at this position, those that were found to hold it; none far out at sea. */
    fun at(latitude: Double, longitude: Double): IntArray {
        var nearest = -1
        var away = Double.MAX_VALUE
        val close = ArrayList<Int>()
        fun look(within: Double) = around(latitude, longitude, within) { point, km ->
            if (km < away || km == away && point < nearest) { away = km; nearest = point }
            if (within == NEAR_KM && km <= reach(point) && part[point].toInt() == 0) close.add(point)
        }
        look(NEAR_KM)
        if (nearest < 0) look(FAR_KM)
        if (nearest < 0) return IntArray(0)
        for (point in large) if (abs(lat[point] / 1e4 - latitude) < 1 && km(latitude, longitude, point) <= reach(point)) close.add(point)

        val found = LinkedHashSet<Int>()
        if (away <= TOWN_KM) {
            val main = head[nearest]
            if (main >= 0) found.add(areas + main)
            found.add(areas + nearest)
            // A town reaches past its own municipality, but not over a neighbour of its own size.
            val mainPeople = if (main >= 0) inTown(main) else 0.0
            close.forEach { if (main < 0 || it == main || mainPeople < inTown(it) / 3) found.add(areas + it) }
        }
        countryOfPoint(nearest)?.let(found::add)
        if (region[nearest] > 0) found.add(region[nearest] - 1)
        if (district[nearest] > 0) found.add(district[nearest] - 1)
        if (island[nearest] > 0) found.add(island[nearest] - 1)
        return found.toIntArray()
    }

    /**
     * What one position lies in, a place at most of each kind: [town] is the main town of the municipality
     * where the position is close enough to it for its size, else the village or town nearest by; [main] is
     * that main town however far it is. For a name that many positions have to agree on (#2569), never for
     * the name of one photo.
     */
    data class Spot(val town: Int?, val main: Int?, val island: Int?, val region: Int?, val country: Int?)

    fun spot(latitude: Double, longitude: Double): Spot? {
        var nearest = -1
        var away = Double.MAX_VALUE
        var village = -1
        var villageAway = Double.MAX_VALUE
        fun look(within: Double) = around(latitude, longitude, within) { point, km ->
            if (km < away || km == away && point < nearest) { away = km; nearest = point }
            if (part[point].toInt() == 0 && inTown(point) >= VILLAGE &&
                (km < villageAway || km == villageAway && point < village)) { villageAway = km; village = point }
        }
        look(NEAR_KM)
        if (nearest < 0) look(FAR_KM)
        if (nearest < 0) return null
        val main = head[nearest]
        val town = when {
            main >= 0 && (main == nearest || km(latitude, longitude, main) <= reach(main)) -> main
            village >= 0 && villageAway <= VILLAGE_KM && head[village] == main -> village
            else -> main
        }.takeIf { it >= 0 && km(latitude, longitude, it) <= TOWN_KM }
        return Spot(town?.let { areas + it }, main.takeIf { it >= 0 }?.let { areas + it },
            (island[nearest] - 1).takeIf { it >= 0 }, (region[nearest] - 1).takeIf { it >= 0 }, countryOfPoint(nearest))
    }

    private fun km(latitude: Double, longitude: Double, point: Int): Double {
        var east = abs(lon[point] / 1e4 - longitude)
        if (east > 180) east = 360 - east
        val x = east * cos(Math.toRadians((latitude + lat[point] / 1e4) / 2))
        val y = lat[point] / 1e4 - latitude
        return sqrt(x * x + y * y) * KM_PER_DEGREE
    }

    private inline fun around(latitude: Double, longitude: Double, within: Double, each: (Int, Double) -> Unit) {
        val up = within / KM_PER_DEGREE
        val wide = up / cos(Math.toRadians(minOf(89.0, abs(latitude) + up)))
        val firstRow = row(((latitude - up) * 1e4).toInt())
        val lastRow = row(((latitude + up) * 1e4).toInt())
        val firstColumn = floor((longitude - wide + 180) * 2).toInt()
        val lastColumn = minOf(floor((longitude + wide + 180) * 2).toInt(), firstColumn + AROUND - 1)
        for (row in firstRow..lastRow) for (c in firstColumn..lastColumn) {
            val cell = row * COLUMNS + c.mod(AROUND)
            for (point in cells[cell] until cells[cell + 1]) {
                val km = km(latitude, longitude, point)
                if (km <= within) each(point, km)
            }
        }
    }

    companion object {
        const val ASSET = "maps/places.bin"
        /** Shown in Settings with the other credits; the licence asks for it. */
        const val CREDIT = "Place names: GeoNames, geonames.org, CC BY 4.0"
        private const val MAGIC = 0x41504C31
        private const val ROWS = 361
        private const val COLUMNS = 721
        /** Half degrees round the world; the last column only holds what stands at 180 exactly. */
        private const val AROUND = 720
        private const val NO_HEAD = 1 shl 20
        private const val KM_PER_DEGREE = 111.195
        /** A town is not called for by a photo further from any place than this. */
        private const val TOWN_KM = 15.0
        private const val NEAR_KM = 10.0
        /** A village gives its name to what is this near; of fewer people than this nobody knows its name. */
        private const val VILLAGE_KM = 3.0
        private const val VILLAGE = 1_000
        /** On a ferry or in the mountains the nearest village is far, and it is still that country. */
        private const val FAR_KM = 60.0
        private const val LEAST_KM = 1.0

        private fun row(tenths: Int): Int = Math.floorDiv(tenths + 900_000, 5000).coerceIn(0, ROWS - 1)
        private fun cellOf(lat: Int, lon: Int): Int = row(lat) * COLUMNS + Math.floorDiv(lon + 1_800_000, 5000)

        fun decode(input: InputStream): PlaceAtlas {
            val data = DataInputStream(InflaterInputStream(input).buffered(1 shl 16))
            val magic = data.readInt()
            if (magic != MAGIC) throw IOException("place asset: bad magic 0x" + Integer.toHexString(magic))
            val areas = data.readInt()
            val points = data.readInt()
            if (areas !in 0..1_000_000 || points !in 0..10_000_000) throw IOException("place asset: $areas areas, $points points")
            val kinds = ByteArray(areas)
            val countries = ByteArray(areas)
            val areaIds = IntArray(areas)
            for (i in 0 until areas) { kinds[i] = data.readByte(); countries[i] = data.readByte(); areaIds[i] = data.readInt() }
            fun column(): ByteArray {
                val length = data.readInt()
                if (length !in 0..100_000_000) throw IOException("place asset: column of $length bytes")
                return ByteArray(length).also(data::readFully)
            }
            fun numbers(steps: Boolean = true): IntArray {
                val bytes = column()
                var at = 0
                var last = 0
                return IntArray(points) {
                    var value = 0
                    var shift = 0
                    while (true) {
                        val byte = bytes[at++].toInt()
                        value = value or ((byte and 127) shl shift)
                        if (byte >= 0) break
                        shift += 7
                    }
                    value = (value ushr 1) xor -(value and 1)
                    if (steps) { last += value; last } else value
                }
            }
            val lat = numbers()
            val lon = numbers()
            val ids = numbers()
            val region = numbers()
            val district = numbers()
            val island = numbers()
            val size = column()
            val part = column()
            val head = numbers(steps = false)
            for (i in head.indices) head[i] = if (head[i] == NO_HEAD) -1 else i + head[i]
            val names = column()
            val starts = IntArray(points + areas + 1)
            var line = 0
            for (i in names.indices) if (names[i] == '\n'.code.toByte()) starts[++line] = i + 1
            if (line != points + areas) throw IOException("place asset: $line names for ${points + areas} places")
            val ordinary = String(column(), Charsets.UTF_8).split('\n').filterTo(HashSet()) { it.isNotEmpty() }
            return PlaceAtlas(kinds, countries, areaIds, lat, lon, ids, region, district, island, size, part, head, names, starts, ordinary)
        }
    }
}
