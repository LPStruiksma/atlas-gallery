package nl.atlas.gallery.featurestories.events

import nl.atlas.gallery.featurestories.TripCoordinate
import nl.atlas.gallery.featurestories.tripDistanceMeters
import kotlin.math.floor

/** Offline suggestions over an authorized snapshot. See docs/product/EVENTS_0.md. */
object EventSegmenter {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private const val MAX_TIME = 253_402_300_799_999L
    private const val MAX_ACCURACY_M = 100.0
    private const val HOME_CELL_DEGREES = 0.05
    private const val HOME_NIGHTS = 5
    private const val HOME_SPAN_DAYS = 14
    private const val NIGHT_START = 22
    private const val NIGHT_END = 6
    private const val MORNING_END = 12
    private const val MIN_ITEMS = 3
    private const val EVENT_GAP = 3 * HOUR
    private const val EVENT_RADIUS_M = 1_000.0
    private const val LOCATION_BREAK_M = 10_000.0
    private const val AWAY_M = 80_000.0
    private const val TRIP_RADIUS_M = 50_000.0
    private const val TRIP_GAP = 24 * HOUR
    private const val MIN_TRIP = 18 * HOUR

    enum class Source { CAMERA, OTHER, SCREENSHOT, DOWNLOAD }

    /** visualCluster is an opaque caller-computed similarity group, never a caption. */
    data class Capture(
        val key: String,
        val timeMs: Long?,
        val point: TripCoordinate? = null,
        val accuracyM: Double? = null,
        val confirmedPeople: Set<String> = emptySet(),
        val visualCluster: String? = null,
        val source: Source = Source.CAMERA,
        val screenshot: Boolean = false,
        val download: Boolean = false,
        val hidden: Boolean = false,
        val trashed: Boolean = false,
        val timeTrusted: Boolean = true,
    )

    enum class Kind { EVENT, TRIP }
    enum class Evidence { NEARBY, SHARED_PERSON, SIMILAR_SCENE, AWAY_OVERNIGHT }

    data class Suggestion(
        val keys: List<String>,
        val kind: Kind,
        val evidence: Set<Evidence>,
        val uncertainty: String,
    )

    private class Sample(val capture: Capture, offsetMinutes: Int) {
        val time = requireNotNull(capture.timeMs)
        private val local = time + offsetMinutes * 60_000L
        val day = Math.floorDiv(local, DAY)
        val hour = (Math.floorMod(local, DAY) / HOUR).toInt()
        val night = if (hour < NIGHT_END) day - 1 else day
        val fix = capture.point?.let {
            val accuracy = capture.accuracyM
            if (accuracy != null && accuracy > 0 && accuracy <= MAX_ACCURACY_M) {
                TripCoordinate.of(it.latitude, it.longitude)
            } else null
        }
    }

    /** Use a caller-selected fixed offset so results never depend on the host time zone. */
    fun segment(items: List<Capture>, offsetMinutes: Int): List<Suggestion> {
        require(offsetMinutes in -1080..1080)
        // Keep a veto even if another visible copy arrives later.
        val unique = HashMap<String, Capture?>()
        for (item in items) {
            if (item.key.isBlank()) continue
            if (!unique.containsKey(item.key)) unique[item.key] = item
            else if (unique[item.key] != item) unique[item.key] = null
        }
        val samples = unique.values.filterNotNull().filter {
            !it.hidden && !it.trashed && !it.screenshot && !it.download &&
                it.source != Source.SCREENSHOT && it.source != Source.DOWNLOAD &&
                it.timeTrusted && it.timeMs != null && it.timeMs in 1L..MAX_TIME
        }.map { Sample(it, offsetMinutes) }.sortedWith(compareBy<Sample> { it.time }.thenBy { it.capture.key })

        val home = inferHome(samples)
        val result = mutableListOf<Suggestion>()
        var start = 0
        while (start < samples.size) {
            val origin = samples[start].fix
            val away = isAway(origin, home)
            var end = start + 1
            while (end < samples.size) {
                val next = samples[end]
                if (isAway(next.fix, home) != away) break
                if (away && next.time - samples[end - 1].time > TRIP_GAP) break
                if (away && origin != null && next.fix != null &&
                    tripDistanceMeters(origin, next.fix) > TRIP_RADIUS_M) break
                end++
            }
            val run = samples.subList(start, end)
            if (away && isTrip(run)) {
                result += Suggestion(
                    run.map { it.capture.key }, Kind.TRIP, setOf(Evidence.AWAY_OVERNIGHT),
                    "Possible trip. The nighttime base is inferred and an overnight stay is unverified.",
                )
            } else {
                events(run, result)
            }
            start = end
        }
        return result
    }

    private fun isAway(point: TripCoordinate?, home: TripCoordinate?) =
        point != null && home != null && tripDistanceMeters(home, point) >= AWAY_M

    private fun isTrip(run: List<Sample>): Boolean {
        if (run.size < MIN_ITEMS || run.last().time - run.first().time < MIN_TRIP) return false
        var evening: Long? = null
        for (sample in run) {
            if (sample.hour >= NIGHT_START) evening = sample.day
            if (sample.hour in NIGHT_END until MORNING_END && evening == sample.day - 1) return true
        }
        return false
    }

    private fun events(run: List<Sample>, result: MutableList<Suggestion>) {
        var start = 0
        while (start < run.size) {
            val first = run[start]
            val evidence = mutableSetOf<Evidence>()
            var end = start + 1
            while (end < run.size) {
                val next = run[end]
                if (next.day != first.day || next.time - run[end - 1].time > EVENT_GAP) break
                val distance = if (first.fix != null && next.fix != null) tripDistanceMeters(first.fix, next.fix) else null
                if (distance != null && distance > LOCATION_BREAK_M) break
                val nearby = distance != null && distance <= EVENT_RADIUS_M
                val shared = first.capture.confirmedPeople.any { it.isNotBlank() && it in next.capture.confirmedPeople }
                val visual = !first.capture.visualCluster.isNullOrBlank() &&
                    first.capture.visualCluster == next.capture.visualCluster
                if (!nearby && !shared && !visual) break
                if (nearby) evidence += Evidence.NEARBY
                if (shared) evidence += Evidence.SHARED_PERSON
                if (visual) evidence += Evidence.SIMILAR_SCENE
                end++
            }
            if (end - start >= MIN_ITEMS) {
                result += Suggestion(
                    run.subList(start, end).map { it.capture.key }, Kind.EVENT, evidence,
                    "Possible gathering. Related captures may still be routine or unrelated.",
                )
            }
            start = end
        }
    }

    private fun inferHome(samples: List<Sample>): TripCoordinate? {
        // One vote per local night prevents a single burst dominating the estimate.
        val nights = samples.filter { it.fix != null && (it.hour >= NIGHT_START || it.hour < NIGHT_END) }
            .distinctBy { it.night }
        val votes = nights.groupBy {
            val point = requireNotNull(it.fix)
            floor(point.latitude / HOME_CELL_DEGREES) to floor(point.longitude / HOME_CELL_DEGREES)
        }
        val winner = votes.values.maxByOrNull { it.size } ?: return null
        if (winner.size < HOME_NIGHTS || winner.size * 2 <= nights.size ||
            winner.last().night - winner.first().night < HOME_SPAN_DAYS) return null
        return winner.first().fix
    }
}
