package nl.atlas.gallery.featureplaces

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/*
 * EDITORIAL-1 (#2569): where a day was, for "Sunday, Santorini". One photo is never named from the nearest
 * point (PLACES-1); a day is, when nearly all of its positions say the same. The rule, and how often it is
 * right: docs/product/PLACE_SEARCH.md.
 */

/** A day is named from this many positions or more. */
private const val LEAST = 3
/** This share of a day's positions has to agree. */
internal const val DAY_PLACE_SHARE = .8
/** On an island a village of fewer people than this goes by the name of the island. */
private const val ISLAND_TOWN = 10_000
/** Photos from a place on this many days of the year around: it is where somebody lives or works. */
private const val ORDINARY_DAYS = 30
private const val HALF_A_YEAR = 182L

/** What nearly all positions of one day share: a town or small island, a region, a country. */
internal class DayShares(val place: Int?, val region: Int?, val country: Int?)

internal fun PlaceAtlas.dayShares(spots: List<PlaceAtlas.Spot?>, share: Double = DAY_PLACE_SHARE): DayShares {
    fun shared(of: (PlaceAtlas.Spot) -> Int?): Int? = spots.mapNotNull { it?.let(of) }.groupingBy { it }.eachCount()
        .maxByOrNull { it.value }?.takeIf { it.value >= share * spots.size }?.key
    val island = shared { it.island }
    // A day in the town and in a village of it is a day in the town when most of it was.
    val town = shared { it.town } ?: shared { it.main }?.takeIf { main -> spots.count { it?.town == main } * 2 > spots.size }
    return DayShares(if (island != null && (town == null || people(town) < ISLAND_TOWN)) island else town,
        shared { it.region }, shared { it.country })
}

/**
 * The places that name [days] (the positions of each, by epoch day): the town or small island, else the
 * region, else the country. An ordinary day has no name: one in a place with photos from [ORDINARY_DAYS]
 * days of the year around it.
 */
internal fun PlaceAtlas.dayPlaces(days: Map<Long, List<PlaceAtlas.Spot?>>, checkpoint: () -> Unit = {}): Map<Long, Int> {
    val shares = days.toSortedMap().mapValues { (_, spots) -> checkpoint(); dayShares(spots) }
    val daysOf = HashMap<Int, ArrayList<Long>>()
    shares.forEach { (day, at) -> setOfNotNull(at.place, at.region, at.country).forEach { daysOf.getOrPut(it) { ArrayList() }.add(day) } }
    fun ordinary(place: Int, day: Long): Boolean {
        val there = daysOf.getValue(place)
        fun before(limit: Long) = there.binarySearch(limit).let { if (it < 0) -it - 1 else it }
        return before(day + HALF_A_YEAR + 1) - before(day - HALF_A_YEAR) >= ORDINARY_DAYS
    }
    val out = HashMap<Long, Int>()
    shares.forEach { (day, at) ->
        if (days.getValue(day).size < LEAST) return@forEach
        val place = at.place ?: at.region ?: at.country ?: return@forEach
        if (!ordinary(place, day)) out[day] = place
    }
    return out
}

/** The names of days, by epoch day; [stamp] is another one when a position or a day is. */
internal class DayPlaceTable(val stamp: Long, val names: Map<Long, String>) {
    fun of(epochDay: Long): String? = names[epochDay]
}

/**
 * The names the days of Pictures have ([nl.atlas.gallery.KeepDayPlaces] finds them, in the background).
 * They are kept for the next start of the app, in a file of the app's own that is never backed up.
 */
internal class DayPlaces(private val file: File) {
    private var loaded = false
    /** Null before [load], and without any name. */
    var table: DayPlaceTable? by mutableStateOf(null)
        private set

    /** Blocking; not on the main thread. */
    @Synchronized fun load(): DayPlaceTable? {
        if (!loaded) { table = read(); loaded = true }
        return table
    }

    @Synchronized fun keep(next: DayPlaceTable) {
        loaded = true
        table = next
        write(next)
    }

    /** Android no longer shows Atlas where photos were taken. */
    @Synchronized fun clear() {
        loaded = true
        table = null
        AtomicFile(file).delete()
    }

    private fun read(): DayPlaceTable? = try {
        val lines = AtomicFile(file).readFully().toString(Charsets.UTF_8).split('\n')
        val (version, stamp) = lines.first().split(' ', limit = 2)
        if (version != VERSION) throw IOException("version $version")
        DayPlaceTable(stamp.toLong(), lines.drop(1).filter { it.isNotEmpty() }.associate { line ->
            val (day, name) = line.split('\t', limit = 2)
            day.toLong() to name
        })
    } catch (_: FileNotFoundException) {
        null
    } catch (failure: IOException) {
        unread(failure)
    } catch (failure: IllegalArgumentException) {
        unread(failure)
    } catch (failure: IndexOutOfBoundsException) {
        unread(failure)
    }

    private fun unread(failure: Exception): DayPlaceTable? {
        Log.w(TAG, "the names of the days are not readable and are found again", failure)
        return null
    }

    private fun write(table: DayPlaceTable) {
        val target = AtomicFile(file)
        try {
            val stream = target.startWrite()
            try {
                stream.write(buildString {
                    append(VERSION).append(' ').append(table.stamp).append('\n')
                    table.names.forEach { (day, name) -> append(day).append('\t').append(name).append('\n') }
                }.toByteArray())
                target.finishWrite(stream)
            } catch (failure: IOException) {
                target.failWrite(stream)
                throw failure
            }
        } catch (failure: IOException) {
            Log.w(TAG, "the names of the days could not be kept", failure)
        }
    }

    companion object {
        private const val TAG = "AtlasDayPlaces"
        /** Another one when [dayPlaces] names days in another way or the file looks different. */
        private const val VERSION = "1"
        private var app: Pair<Context, DayPlaces>? = null

        /** One for the process. */
        @Synchronized fun forApp(context: Context): DayPlaces {
            val owner = context.applicationContext
            app?.takeIf { it.first === owner }?.let { return it.second }
            return DayPlaces(File(owner.noBackupFilesDir, "day-places")).also { app = owner to it }
        }

        /** Tests: what a new start of the app does. */
        @Synchronized fun forget() { app = null }
    }
}
