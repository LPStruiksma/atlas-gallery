package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TableYearsPlannerTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val box = YearsFace(.1f, .2f, .4f, .6f)
    private val trio = listOf("Zoe", "Ben", "Ada")
    private val years = 2021..2023

    private fun photo(
        year: Int, day: Int = 25, month: Int = 12, hour: Int = 20,
        names: List<String> = trio, quality: Float = .5f
    ): TableCandidate {
        val time = LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        return TableCandidate("p$time-$quality", time, names.map { TableFace("id-$it", it, box, quality) })
    }

    private fun plan(input: List<TableCandidate>) = TableYearsPlanner.plan(input, zone)

    @Test fun threeYearsAndThreePeopleWithAWeekendThatMoves() {
        val input = listOf(photo(2022, 31), photo(2021, 25), photo(2023, 24))
        val result = plan(input)
        assertEquals(1, result.found)
        assertEquals(0, result.tooFewYears)
        assertEquals(0, result.tooFewPeople)
        val table = result.gatherings.single()
        assertEquals(years.toList(), table.rows.map { it.year })
        assertEquals(MonthDay.of(12, 25), table.titleDate)
        assertEquals(listOf("Ada", "Ben", "Zoe"), table.people.map { it.name })
        assertEquals(result, plan(input.reversed()))
        assertEquals(0, plan(input.take(2) + photo(2023, 23)).found)
    }

    @Test fun countsRejectedCandidatesAndRequiresTheSameThreeAcrossYears() {
        assertEquals(1, plan(years.take(2).map { photo(it) }).tooFewYears)
        val pair = trio.take(2)
        assertEquals(1, plan(years.map { photo(it, names = pair) }).tooFewPeople)
        val changing = plan(years.map { photo(it, names = pair + "Guest$it") })
        assertEquals(0, changing.found)
        assertEquals(1, changing.tooFewPeople)
    }

    @Test fun datesWrapAtNewYearAndTheMedianIsCircular() {
        val table = plan(listOf(photo(2019, 30), photo(2021, 1, 1), photo(2022, 3, 1))).gatherings.single()
        assertEquals(MonthDay.of(1, 1), table.titleDate)
    }

    @Test fun oneTurnOfTheYearIsOneYearAndTwoInOneCalendarYearAreTwo() {
        // Dinner on 31 December and lunch the next day, two turns of the year: not three years.
        val twice = listOf(photo(2021, 31), photo(2022, 1, 1), photo(2022, 31), photo(2023, 1, 1))
        assertEquals(0, plan(twice).found)
        assertEquals(1, plan(twice + photo(2023, 31)).found)
        // 1 January 2021 and 31 December 2021 stand in one calendar year, but are two times.
        val table = plan(listOf(photo(2021, 1, 1), photo(2021, 31), photo(2023, 1, 1))).gatherings.single()
        assertEquals(listOf(2020, 2021, 2022), table.rows.map { it.year })
    }

    @Test fun separatePhotosAcrossMidnightMakeOneEveningButBreakfastIsSeparate() {
        val input = years.flatMap {
            listOf(photo(it, 31, hour = 23, names = trio.take(2)),
                photo(it + 1, 1, 1, 1, trio.takeLast(1)))
        }
        val table = plan(input).gatherings.single()
        assertEquals(years.toList(), table.rows.map { it.year })
        // Everybody came every year, so who was there first stands first: Ada only came after midnight.
        assertEquals(listOf("Ben", "Zoe", "Ada"), table.people.map { it.name })
        assertEquals(listOf(input[0].key, input[0].key, input[1].key), table.rows.first().cells.map { it?.key })
        assertEquals(0, plan(input.mapIndexed { i, p ->
            if (i % 2 == 0) p else p.copy(takenAtMillis = p.takenAtMillis + 8 * 3_600_000L)
        }).found)
    }

    @Test fun bestFacePerPersonAndReplanningAfterRemoval() {
        val base = years.map { photo(it) }
        val better = photo(2021, hour = 21, names = listOf("Ben"), quality = .9f)
        val input = base + better
        val row = plan(input).gatherings.single().rows.first()
        assertEquals(listOf(base.first().key, better.key, base.first().key), row.cells.map { it?.key })
        assertEquals(box, row.cells[1]?.face)
        assertEquals(base.first().key, plan(input - better).gatherings.single().rows.first().cells[1]?.key)
        for (blocked in listOf(better.copy(isHidden = true), better.copy(isTrashed = true))) {
            assertEquals(plan(base), plan(input + blocked))
        }
        assertEquals(0, plan(base.drop(1) + base.first().copy(isHidden = true)).found)
        assertEquals(0, plan(base.drop(1) + base.first().copy(isTrashed = true)).found)
    }

    @Test fun columnsUseYearCountThenFirstAppearanceThenNameAndKeepOneTimeGuests() {
        val table = plan(listOf(
            photo(2021, names = trio + listOf("Sam", "Piet")),
            photo(2022, names = trio + listOf("Piet", "Mei")),
            photo(2023, names = trio + listOf("Mei", "Ann"))
        )).gatherings.single()
        assertEquals(listOf("Ada", "Ben", "Zoe", "Piet", "Mei", "Sam", "Ann"), table.people.map { it.name })
        assertNull(table.rows.first().cells.last())
        assertNull(table.rows.last().cells[5])
    }

    @Test fun longerOverlapWinsAndUnrelatedEventsInTheWindowStaySeparate() {
        val dates = listOf(17, 22, 23, 28, 29)
        val input = dates.mapIndexed { i, d -> photo(2018 + i, d) } +
            years.map { photo(it, 24, names = listOf("A", "B", "C")) }
        val result = plan(input)
        assertEquals(2, result.found)
        assertEquals((2019..2022).toList(), result.gatherings.first().rows.map { it.year })
    }

    @Test fun checkpointCanStopWork() {
        var calls = 0
        try {
            TableYearsPlanner.plan(List(5000) { photo(2021) }, zone) {
                if (++calls == 3) throw CancellationException()
            }
            fail("Expected cancellation")
        } catch (e: CancellationException) {
            assertEquals(3, calls)
        }
    }

    @Test fun syntheticLibraryRetainsUnderTenMegabytesBeyondInput() {
        val start = photo(2010, 1, 1).takenAtMillis
        val faces = photo(2010).faces
        // Fifty photos each evening over 5,300 days. Vary quality throughout each burst.
        val input = List(265_000) { i ->
            val time = start + (i / 50) * 86_400_000L + (i % 50) * 60_000L
            val people = List(if (i < 73_000) 2 else 1) { j ->
                faces[(i + j) % 3].copy(quality = (i % 50) / 50f)
            }
            TableCandidate("p$i", time, people)
        }
        fun used(): Long {
            val runtime = Runtime.getRuntime()
            runtime.gc()
            return runtime.totalMemory() - runtime.freeMemory()
        }
        val before = used()
        val then = System.nanoTime()
        val result = plan(input)
        val millis = (System.nanoTime() - then) / 1_000_000
        val held = used() - before
        val count = input.sumOf { it.faces.size }
        println("TableYearsPlanner photos=${input.size} faces=$count timeMs=$millis heldBytes=$held found=${result.found}")
        assertEquals(338_000, count)
        assertTrue(result.found > 0)
        assertTrue("heldBytes=$held", held < 10_000_000L)
    }
}
