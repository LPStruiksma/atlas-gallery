package nl.atlas.gallery.featureplaces

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.findDayPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** EDITORIAL-1 (#2569): "Sunday, Santorini". */
@RunWith(RobolectricTestRunner::class)
class DayPlaceTest {
    @get:Rule val folder = TemporaryFolder()
    private val first = LocalDate.of(2026, 6, 1)

    /** Photos of one day each, [days] after the first of June, at these positions. */
    private fun library(vararg days: Pair<Int, List<Pair<Double, Double>?>>): List<Pair<MediaRecord, SameSpotCoordinate?>> {
        var id = 0L
        return days.flatMap { (day, positions) -> positions.map { at ->
            id++
            MediaRecord(id, "content://synthetic/$id", "p$id", "DCIM/ATLAS-TEST/", 1L,
                first.plusDays(day.toLong()).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), isVideo = false) to
                at?.let { SameSpotCoordinate.of(it.first, it.second) }
        } }
    }

    private fun find(library: List<Pair<MediaRecord, SameSpotCoordinate?>>, stamp: Long? = null,
        open: () -> InputStream = { PlaceAtlasTest.file.inputStream() }): DayPlaceTable? = runBlocking {
        val at = library.associate { it.first.id to it.second }
        findDayPlaces(library.map { it.first }, ZoneOffset.UTC, stamp, { at[it.id] }, open)
    }

    private fun names(vararg days: Pair<Int, List<Pair<Double, Double>?>>): Map<Int, String> =
        find(library(*days))!!.names.mapKeys { (it.key - first.toEpochDay()).toInt() }

    @Test fun aDayIsCalledAfterTheTownNearlyAllOfItWasIn() = assertEquals(mapOf(
        0 to "Paris",
        1 to "Santorini",
        // One photo of five on the way there.
        2 to "Amsterdam",
        // Two towns of one region, and two countries.
        3 to "\u00cele-de-France"), names(
        0 to listOf(EIFFEL, LOUVRE, LOUVRE),
        1 to listOf(OIA, FIRA, OIA, FIRA),
        2 to listOf(AMSTERDAM, AMSTERDAM, AMSTERDAM, AMSTERDAM, UTRECHT),
        3 to listOf(EIFFEL, LOUVRE, VERSAILLES, VERSAILLES),
        4 to listOf(EIFFEL, EIFFEL, AMSTERDAM, AMSTERDAM),
        // Too few positions; the photos without one say nothing.
        5 to listOf(EIFFEL, EIFFEL, null, null),
        6 to listOf(null, null, null),
        // Nowhere near land.
        7 to listOf(40.0 to -40.0, 40.0 to -40.0, 40.0 to -40.0)))

    @Test fun whereSomebodyLivesIsNotSaid() {
        val home = (0 until 30).map { it * 3 to listOf(UTRECHT) }
        val trip = 100 to listOf(EIFFEL, EIFFEL, EIFFEL)
        val dayAtHome = 91 to listOf(UTRECHT, UTRECHT, UTRECHT)
        assertEquals("Paris only", mapOf(100 to "Paris"), names(*home.toTypedArray(), dayAtHome, trip))
        // Years later it is a place to go back to.
        val later = 91 + 400 to listOf(UTRECHT, UTRECHT, UTRECHT)
        assertEquals(mapOf(491 to "Utrecht"), names(*home.toTypedArray(), dayAtHome, later))
        assertEquals("29 days are not enough", mapOf(86 to "Utrecht"),
            names(*home.take(28).toTypedArray(), 86 to listOf(UTRECHT, UTRECHT, UTRECHT)))
    }

    @Test fun nothingIsReadAgainWhileNoPositionChanged() {
        val library = library(0 to listOf(EIFFEL, EIFFEL, EIFFEL))
        val known = find(library)!!
        assertNull(find(library, known.stamp) { throw AssertionError("the list of places was opened") })
        val moved = library(1 to listOf(EIFFEL, EIFFEL, EIFFEL))
        assertEquals(listOf("Paris"), find(moved, known.stamp)!!.names.values.toList())
        assertEquals("without any position it stays closed too", emptyMap<Long, String>(),
            find(library(0 to listOf(null)), known.stamp) { throw AssertionError("opened") }!!.names)
        assertThrows(IOException::class.java) { find(library) { ByteArrayInputStream(ByteArray(8)) } }
    }

    @Test fun theNamesAreKeptForTheNextStart() {
        val file = File(folder.root, "day-places")
        assertNull("nothing yet", DayPlaces(file).load())
        val names = mapOf(20_000L to "\u00cele-de-France", -3L to "'s-Hertogenbosch")
        DayPlaces(file).keep(DayPlaceTable(-7L, names))
        DayPlaces(file).load()!!.let {
            assertEquals(-7L, it.stamp)
            assertEquals(names, it.names)
            assertEquals("'s-Hertogenbosch", it.of(-3L))
        }
        for (broken in listOf("", "0 7\n1\tParis\n", "1 7\n1 Paris\n", "1\n", "1 x\n")) {
            file.writeText(broken)
            assertNull(broken, DayPlaces(file).load())
        }
        DayPlaces(file).run { keep(DayPlaceTable(1L, names)); clear(); assertNull(table) }
        assertNull("gone with the permission", DayPlaces(file).load())
    }

    private companion object {
        val EIFFEL = 48.8584 to 2.2945
        val LOUVRE = 48.8606 to 2.3376
        val VERSAILLES = 48.8049 to 2.1204
        val AMSTERDAM = 52.3600 to 4.8852
        val UTRECHT = 52.0907 to 5.1214
        val OIA = 36.4618 to 25.3753
        val FIRA = 36.4166 to 25.4321
    }
}
