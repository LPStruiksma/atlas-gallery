package nl.atlas.gallery.featuregrid

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields

data class YearRidge(
    val year: Int,
    val weeks: IntArray,
    val peaks: List<RidgePeak>,
)

data class RidgePeak(
    val week: Int,
    val count: Int,
    val label: String?,
    val monthIndex: Int,
)

/** Builds the calendar data used to draw a year's photo-density ridge. */
object YearRidgeModel {
    private const val WEEK_COUNT = 53

    fun build(
        takenAtMillis: LongArray,
        year: Int,
        zone: ZoneId,
        labels: Map<Int, String>,
    ): YearRidge {
        val weeks = IntArray(WEEK_COUNT)
        val monthByWeek = IntArray(WEEK_COUNT) { -1 }
        val yearHasWeek53 = LocalDate.of(year, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) == WEEK_COUNT

        for (millis in takenAtMillis) {
            val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
            if (date.year != year) continue

            val isoWeek = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            // Keep ISO week-year rollovers at the corresponding end of the calendar year.
            val week = when {
                isoWeek == WEEK_COUNT && !yearHasWeek53 -> 1
                isoWeek == 1 && date.monthValue == 12 -> if (yearHasWeek53) WEEK_COUNT else 52
                else -> isoWeek
            }
            weeks[week - 1]++
            if (monthByWeek[week - 1] == -1) monthByWeek[week - 1] = date.monthValue - 1
        }

        val nonZero = weeks.filter { it > 0 }.sorted()
        if (nonZero.isEmpty()) return YearRidge(year, weeks, emptyList())

        // Comparing doubled medians as integers avoids rounding an even-sized median.
        val twiceMedian = if (nonZero.size % 2 == 0) {
            nonZero[nonZero.size / 2 - 1] + nonZero[nonZero.size / 2]
        } else {
            nonZero[nonZero.size / 2] * 2
        }

        val peaks = weeks.indices
            .asSequence()
            .filter { index ->
                val count = weeks[index]
                val left = if (index == 0) 0 else weeks[index - 1]
                val right = if (index == weeks.lastIndex) 0 else weeks[index + 1]
                count >= 3 && count >= twiceMedian && count > left && count > right
            }
            .map { index ->
                val week = index + 1
                RidgePeak(week, weeks[index], labels[week], monthByWeek[index])
            }
            .sortedWith(compareByDescending<RidgePeak> { it.count }.thenBy { it.week })
            .take(8)
            .toList()

        return YearRidge(year, weeks, peaks)
    }
}
