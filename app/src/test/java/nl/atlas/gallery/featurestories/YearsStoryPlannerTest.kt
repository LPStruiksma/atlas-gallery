package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YearsStoryPlannerTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = LocalDate.of(2026, 11, 21).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(year: Int, month: Int = 6, day: Int = 15) =
        LocalDate.of(year, month, day).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private var counter = 0
    private fun photos(year: Int, n: Int, quality: Float? = null) = (1..n).map {
        YearsCandidate("content://synthetic/${year}_${counter++}", at(year, 6, it), true, quality)
    }

    private fun plan(photos: List<YearsCandidate>, birthDate: LocalDate? = null, leftOut: Boolean = false) =
        YearsStoryPlanner.plan(photos, zone, now, birthDate, leftOut)

    @Test fun oneYearOfManyPhotosIsNoStory() = assertNull(plan(photos(2020, 20)))

    @Test fun twoYearsWithThreePhotosEachAreNoStory() = assertNull(plan(photos(2019, 3) + photos(2020, 3)))

    @Test fun manyYearsWithThreePhotosEachAreNoStory() =
        assertNull(plan((2010..2020).flatMap { photos(it, 3) }))

    @Test fun twoYearsWithFourPhotosEachAreAStoryOldestFirst() {
        val story = plan(photos(2020, 4) + photos(2019, 4))!!
        assertEquals(listOf(2019, 2019, 2019, 2020, 2020, 2020), story.frames.map { it.year })
        assertEquals(story.frames.map { it.takenAtMillis }.sorted(), story.frames.map { it.takenAtMillis })
        assertEquals(listOf(YearsStop(2019, 0, 3, story.frames[0]), YearsStop(2020, 3, 3, story.frames[3])),
            story.stops)
        assertEquals(listOf(0, 0, 0, 1, 1, 1), story.frames.indices.map(story::stopOf))
    }

    @Test fun aYearWithFewPhotosIsInItOnceThePersonQualifies() {
        val story = plan(photos(2015, 4) + photos(2017, 1) + photos(2024, 5))!!
        assertEquals(listOf(2015, 2017, 2024), story.stops.map { it.year })
        assertEquals(listOf(3, 1, 3), story.stops.map { it.count })
    }

    @Test fun moreYearsGiveFewerPhotosEach() {
        fun each(years: Int) = plan((2026 - years until 2026).flatMap { photos(it, 5) })!!.stops.map { it.count }
        assertEquals(List(4) { 3 }, each(4))
        assertEquals(List(8) { 2 }, each(8))
        assertEquals(List(20) { 1 }, each(20))
    }

    @Test fun theBestShotsWinThenConfirmedThenEarliest() {
        fun of(name: String, day: Int, confirmed: Boolean, quality: Float?, small: Boolean = false) =
            YearsCandidate("content://synthetic/$name", at(2019, 1, day), confirmed, quality, small)
        val year = listOf(
            of("low", 1, true, 0.2f), of("best", 5, false, 0.9f), of("tie-confirmed", 4, true, 0.5f),
            of("tie-added", 2, false, 0.5f), of("unscored", 3, true, null), of("tiny", 6, true, 1f, small = true))
        fun chosen(from: List<YearsCandidate>) = plan(from + photos(2020, 4))!!.frames.filter { it.year == 2019 }
        assertEquals(listOf("tie-added", "tie-confirmed", "best"), chosen(year).map { it.uri.substringAfterLast('/') })
        assertEquals(listOf(false, false, true), chosen(year).map { it.bestOfYear })
        // One place fewer: the confirmed face goes before the added one of the same quality.
        val eight = (2019..2026).flatMap { if (it == 2019) year else photos(it, 4) }
        assertEquals(listOf("tie-confirmed", "best"),
            plan(eight)!!.frames.filter { it.year == 2019 }.map { it.uri.substringAfterLast('/') })
    }

    @Test fun aBurstGivesOnePhotoWhileOtherDaysHaveOne() {
        val burst = (0..3).map { YearsCandidate("content://synthetic/burst$it", at(2019, 5, 1) + it, true, 0.9f) }
        val other = YearsCandidate("content://synthetic/other-day", at(2019, 9, 1), true, 0.3f)
        val chosen = plan(burst + other + photos(2020, 4))!!.frames.filter { it.year == 2019 }.map { it.uri }
        assertEquals(3, chosen.size)
        assertTrue(other.uri in chosen)
    }

    @Test fun hiddenTrashedVideosAndPhotosWithoutAUsableDateNeverCount() {
        val base = photos(2019, 5) + photos(2020, 4)
        val story = plan(base + base[0].copy(isHidden = true) +
            base[5].copy(uri = "content://synthetic/video", isVideo = true) +
            base[5].copy(uri = "content://synthetic/later", takenAtMillis = now + 1) +
            base[5].copy(uri = "content://synthetic/undated", takenAtMillis = 0) +
            base[5].copy(uri = "file:///synthetic"))!!
        val allowed = base.drop(1).map { it.uri }
        assertTrue(story.frames.all { it.uri in allowed })
        // They do not help a person qualify either.
        assertNotNull(plan(base.drop(1)))
        for (gone in listOf(base[1].copy(isHidden = true), base[1].copy(isTrashed = true), base[1].copy(isVideo = true)))
            assertNull(plan(base.drop(2) + gone))
    }

    @Test fun severalFacesInOnePhotoCountOnce() {
        val one = YearsCandidate("content://synthetic/dup", at(2019, 1, 1), true, 0.4f)
        assertNull(plan(List(10) { one } + photos(2020, 4)))
    }

    @Test fun aHiddenOrIgnoredPersonGetsNoStory() =
        assertNull(plan(photos(2019, 4) + photos(2020, 4), leftOut = true))

    @Test fun theSamePhotosAlwaysGiveTheSameStory() {
        val input = photos(2019, 6, 0.5f) + photos(2022, 6, 0.5f)
        assertEquals(plan(input), plan(input.reversed()))
    }

    @Test fun anAgeNeedsABirthDateAndNeverStartsBeforeIt() {
        val input = photos(2009, 4) + photos(2010, 4) + photos(2019, 4)
        assertEquals(setOf(null), plan(input)!!.frames.map { it.ageLabel }.toSet())
        val story = plan(input, LocalDate.of(2010, 1, 2))!!
        assertEquals(listOf(null, "Under 1", "Age 9"), story.stops.map { it.best.ageLabel })
    }

    @Test fun agesCountWholeYears() {
        val born = LocalDate.of(2010, 8, 20)
        assertEquals(8, YearsStoryPlanner.ageOn(LocalDate.of(2019, 8, 19), born))
        assertEquals(9, YearsStoryPlanner.ageOn(LocalDate.of(2019, 8, 20), born))
        assertEquals(0, YearsStoryPlanner.ageOn(born, born))
        assertNull(YearsStoryPlanner.ageOn(born.minusDays(1), born))
        val leap = LocalDate.of(2016, 2, 29)
        assertEquals(0, YearsStoryPlanner.ageOn(LocalDate.of(2017, 2, 28), leap))
        assertEquals(1, YearsStoryPlanner.ageOn(LocalDate.of(2017, 3, 1), leap))
        assertEquals(4, YearsStoryPlanner.ageOn(LocalDate.of(2020, 2, 29), leap))
    }

    @Test fun aBirthDateIsARealPastDay() {
        val today = LocalDate.of(2026, 11, 21)
        assertTrue(YearsStoryPlanner.validBirthDate(today, today))
        assertFalse(YearsStoryPlanner.validBirthDate(today.plusDays(1), today))
        assertFalse(YearsStoryPlanner.validBirthDate(null, today))
        assertFalse(YearsStoryPlanner.validBirthDate(LocalDate.of(1899, 12, 31), today))
    }

    @Test fun thePreviewRunsFromTheFirstPhotoToTheLast() {
        val short = plan(photos(2019, 4) + photos(2020, 4))!!
        assertEquals(short.frames, short.preview(6))
        val long = plan((2001..2020).flatMap { photos(it, 4) })!!
        val years = long.preview(6).map { it.year }
        assertEquals(6, years.distinct().size)
        assertEquals(2001 to 2020, years.first() to years.last())
        assertEquals(years.sorted(), years)
        // One photo for each year once there are enough years, and more of each while there are few.
        for (first in listOf(2015, 2016)) assertEquals((first..2020).toList(),
            plan((first..2020).flatMap { photos(it, 4) })!!.preview(6).map { it.year })
        assertEquals(listOf(2017, 2017, 2018, 2019, 2020, 2020),
            plan((2017..2020).flatMap { photos(it, 4) })!!.preview(6).map { it.year })
    }
}
