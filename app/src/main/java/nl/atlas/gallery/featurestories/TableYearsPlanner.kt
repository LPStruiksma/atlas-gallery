package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Only named faces confirmed by the owner or accepted above the engine floor reach the planner. */
data class TableFace(val personKey: String, val name: String, val face: YearsFace, val quality: Float?)

data class TableCandidate(
    val key: String,
    val takenAtMillis: Long,
    val faces: List<TableFace>,
    val isHidden: Boolean = false,
    val isTrashed: Boolean = false
)

data class TablePerson(val key: String, val name: String)
data class TableShot(val key: String, val face: YearsFace)
/** [year] is the year in which the gathering began: 1 January 2021 beside 31 December is a row of 2020. */
data class TableRow(val year: Int, val cells: List<TableShot?>)
data class TableGathering(val titleDate: MonthDay, val people: List<TablePerson>, val rows: List<TableRow>)
data class TableYearsPlan(val gatherings: List<TableGathering>, val tooFewYears: Int, val tooFewPeople: Int) {
    val found: Int get() = gatherings.size
}

object TableYearsPlanner {
    private const val HOUR = 3_600_000L
    private const val MIN_YEARS = 3
    private const val MIN_PEOPLE = 3

    private class Appearance(val name: String, val first: Long, var best: TableShot, var quality: Float)
    private class Evening(val date: LocalDate, val start: Long) {
        val people = mutableMapOf<String, Appearance>()

        fun add(photo: TableCandidate) {
            for (face in photo.faces) {
                val previous = people[face.personKey]
                val quality = face.quality ?: -1f
                if (previous == null) {
                    people[face.personKey] = Appearance(face.name, photo.takenAtMillis,
                        TableShot(photo.key, face.face), quality)
                } else if (quality > previous.quality) {
                    previous.best = TableShot(photo.key, face.face)
                    previous.quality = quality
                }
            }
        }
    }

    /** An evening in the seven days that are looked at; past 1 January it still belongs to the [year] the days began in. */
    private data class Turn(val year: Int, val evening: Evening)

    fun plan(candidates: List<TableCandidate>, zone: ZoneId, checkpoint: () -> Unit = {}): TableYearsPlan {
        val events = evenings(candidates, zone, checkpoint)
        val dates = events.groupBy { MonthDay.from(it.date) }.toSortedMap()
        val days = dates.keys.toList()
        val matches = mutableSetOf<List<Turn>>()
        var tooFewYears = 0
        var tooFewPeople = 0

        // Count each maximal seven-day span once. A chain of weekends cannot extend a span.
        for ((i, first) in days.withIndex()) {
            checkpoint()
            val span = days.size
            var end = i
            while (end + 1 < i + span && distance(first, days[(end + 1) % span]) <= 7) end++
            val last = days[end % span]
            val previous = days[(i + span - 1) % span]
            if (previous != last && distance(previous, last) <= 7) continue
            val window = (i..end).flatMap { at ->
                dates.getValue(days[at % span]).map { Turn(if (at < span) it.date.year else it.date.year - 1, it) }
            }
            if (window.map { it.year }.distinct().size < MIN_YEARS) {
                tooFewYears++
                continue
            }
            val eligible = window.filter { it.evening.people.size >= MIN_PEOPLE }
            if (!findGroups(eligible, null, MIN_PEOPLE, matches, checkpoint)) tooFewPeople++
        }

        // Two groups overlap only when they use the same evening, not just the same week.
        val used = mutableSetOf<Evening>()
        val gatherings = mutableListOf<TableGathering>()
        for (group in matches.sortedByDescending { it.size }) {
            checkpoint()
            if (group.any { it.evening in used }) continue
            group.mapTo(used) { it.evening }
            gatherings += table(group)
        }
        return TableYearsPlan(gatherings, tooFewYears, tooFewPeople)
    }

    private fun evenings(input: List<TableCandidate>, zone: ZoneId, checkpoint: () -> Unit): List<Evening> {
        val blocked = hashSetOf<String>()
        input.forEachIndexed { index, photo ->
            if (index % 1024 == 0) checkpoint()
            if (photo.isHidden || photo.isTrashed) blocked += photo.key
        }
        val ordered = input.filter { it.key !in blocked && it.faces.isNotEmpty() }
            .sortedWith(compareBy({ it.takenAtMillis }, { it.key }))
        val result = mutableListOf<Evening>()
        var previous = 0L
        ordered.forEachIndexed { index, photo ->
            if (index % 1024 == 0) checkpoint()
            val time = photo.takenAtMillis
            // EventSegmenter's three-hour gap, but allow midnight. A continuous stream of
            // photos must not join dinner to the next day's events indefinitely.
            if (result.isEmpty() || time - previous > 3 * HOUR || time - result.last().start > 12 * HOUR) {
                result += Evening(Instant.ofEpochMilli(time).atZone(zone).toLocalDate(), time)
            }
            result.last().add(photo)
            previous = time
        }
        return result
    }

    private fun distance(from: MonthDay, to: MonthDay): Long {
        // Use an ordinary year unless a boundary itself is 29 February.
        val year = if (from.isValidYear(2001) && to.isValidYear(2001)) 2001 else 2000
        val start = from.atYear(year)
        return ChronoUnit.DAYS.between(start, to.atYear(if (to < from) year + 1 else year))
    }

    /**
     * Narrow the evenings by one shared person at a time. Identical attendance lists need
     * only the first key at this depth, since the remaining keys can still follow it.
     */
    private fun findGroups(
        events: List<Turn>, after: String?, needed: Int,
        matches: MutableSet<List<Turn>>, checkpoint: () -> Unit
    ): Boolean {
        checkpoint()
        if (events.map { it.year }.distinct().size < MIN_YEARS) return false
        if (needed == 0) {
            // One event per year. Prefer the fullest group, then the earliest event.
            matches += events.groupBy { it.year }.toSortedMap().values.map { year ->
                year.minWith(compareByDescending<Turn> { it.evening.people.size }.thenBy { it.evening.start })
            }
            return true
        }
        val attendance = sortedMapOf<String, MutableList<Turn>>()
        for (event in events) {
            for (key in event.evening.people.keys) {
                if (after == null || key > after) attendance.getOrPut(key) { mutableListOf() }.add(event)
            }
        }
        var found = false
        val seen = hashSetOf<List<Turn>>()
        for ((key, own) in attendance) {
            if (own.size >= MIN_YEARS && seen.add(own) &&
                findGroups(own, key, needed - 1, matches, checkpoint)) found = true
        }
        return found
    }

    private fun table(turns: List<Turn>): TableGathering {
        val group = turns.map { it.evening }
        val appearances = group.flatMap { it.people.keys }.groupingBy { it }.eachCount()
        val first = mutableMapOf<String, Appearance>()
        for (event in group) for ((key, person) in event.people) first.putIfAbsent(key, person)
        val people = first.map { (key, person) -> TablePerson(key, person.name) }
            .sortedWith(compareByDescending<TablePerson> { appearances.getValue(it.key) }
                .thenBy { first.getValue(it.key).first }.thenBy { it.name }.thenBy { it.key })
        val rows = turns.map { turn ->
            TableRow(turn.year, people.map { turn.evening.people[it.key]?.best })
        }
        val dates = group.map { MonthDay.from(it.date) }
        val start = dates.first { day -> dates.all { distance(day, it) <= 7 } }
        return TableGathering(dates.sortedBy { distance(start, it) }[dates.size / 2], people, rows)
    }
}
