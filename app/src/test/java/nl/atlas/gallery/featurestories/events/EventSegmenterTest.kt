package nl.atlas.gallery.featurestories.events

import nl.atlas.gallery.featurestories.TripCoordinate
import nl.atlas.gallery.featurestories.events.EventSegmenter.Capture
import nl.atlas.gallery.featurestories.events.EventSegmenter.Evidence
import nl.atlas.gallery.featurestories.events.EventSegmenter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EventSegmenterTest {
    private val hour = 3_600_000L
    private val home = TripCoordinate.of(52.01, 5.01)!!
    private val away = TripCoordinate.of(50.01, 3.01)!!

    private fun shot(key: String, day: Int, h: Int) =
        Capture(key, (20_000L + day) * 24 * hour + h * hour, away, 20.0)

    private val nights = (0..5).map { shot("n$it", it * 4, 23).copy(point = home) }
    private val weekend = listOf(shot("a", 25, 12), shot("b", 25, 23), shot("c", 26, 8), shot("d", 26, 14))

    private fun segment(items: List<Capture>) = EventSegmenter.segment(items, offsetMinutes = 0)

    @Test fun weekendRequiresAnOvernightAndRepeatedHomeEvidence() {
        val items = nights + weekend
        val trip = segment(items).single()
        assertEquals(Kind.TRIP, trip.kind)
        assertEquals(listOf("a", "b", "c", "d"), trip.keys)
        assertTrue(Evidence.AWAY_OVERNIGHT in trip.evidence)
        assertTrue(trip.uncertainty.isNotBlank())
        assertFalse(trip.toString().contains("52.01"))
        assertEquals(listOf(trip), segment(items.shuffled(Random(670))))
        assertTrue(segment(weekend + nights.take(3)).none { it.kind == Kind.TRIP })
        assertTrue(segment(weekend + nights.map { it.copy(hidden = true) }).isEmpty())
        assertTrue(segment(nights + weekend.filterNot { it.key == "b" }).isEmpty())
    }

    @Test fun gatheringNeedsSharedEvidenceAndCannotBridgeLongGaps() {
        val burst = listOf("c", "a", "b").map { shot(it, 1, 10).copy(point = null) }
        assertTrue(segment(burst.map { it.copy(confirmedPeople = setOf(it.key)) }).isEmpty())
        val friends = burst.map { it.copy(confirmedPeople = setOf("friend")) }
        val event = segment(friends + friends.map { it.copy(key = it.key + "2", timeMs = it.timeMs!! + 7 * hour) })
        assertEquals(2, event.size)
        assertEquals(listOf("a", "b", "c"), event.first().keys)
        assertEquals(setOf(Evidence.SHARED_PERSON), event.first().evidence)
        assertFalse(event.toString().contains("friend"))
        val scenes = burst.map { it.copy(visualCluster = "v") }
        assertEquals(setOf(Evidence.SIMILAR_SCENE), segment(scenes).single().evidence)
        assertEquals(3, segment(scenes + scenes).single().keys.size)
        assertTrue(segment(scenes + scenes.first().copy(visualCluster = "other")).isEmpty())
    }

    @Test fun vetoAppliesAcrossCopiesBeforeOrdering() {
        val burst = (1..3).map { shot("x$it", 2, it) }
        assertEquals(Kind.EVENT, segment(burst).single().kind)
        val x = burst.first()
        for (excluded in listOf(
            x.copy(hidden = true), x.copy(trashed = true), x.copy(screenshot = true),
            x.copy(download = true), x.copy(source = EventSegmenter.Source.DOWNLOAD),
            x.copy(source = EventSegmenter.Source.SCREENSHOT), x.copy(timeTrusted = false),
        )) {
            assertTrue(segment(burst.drop(1) + excluded).isEmpty())
            assertTrue(segment(listOf(excluded) + burst).isEmpty())
            assertTrue(segment(burst + excluded).isEmpty())
        }
        for (time in listOf(null, 0L, -1L, Long.MAX_VALUE)) {
            assertTrue(segment(burst.drop(1) + x.copy(timeMs = time)).isEmpty())
        }
    }

    @Test fun commuteJitterAndBadFixesAreNotTrips() {
        val workdays = (24..30).flatMap {
            listOf(shot("in$it", it, 9), shot("out$it", it, 17), shot("back$it", it, 22).copy(point = home))
        }
        assertTrue(segment(nights + workdays).isEmpty())
        assertTrue(segment(nights + workdays.filter { it.point == away }).isEmpty())
        val jitter = weekend.mapIndexed { i, it -> it.copy(point = home.copy(latitude = 52.01 + i * 0.0001)) }
        assertTrue(segment(nights + jitter).isEmpty())
        for (point in listOf(null, away.copy(latitude = Double.NaN), away.copy(longitude = 181.0))) {
            assertTrue(segment(nights + weekend.map { it.copy(point = point) }).isEmpty())
        }
        for (accuracy in listOf(null, -1.0, Double.NaN, 5000.0)) {
            assertTrue(segment(nights + weekend.map { it.copy(accuracyM = accuracy) }).isEmpty())
        }
        assertTrue(segment(nights + weekend + shot("return", 26, 1).copy(point = home)).isEmpty())
    }

    @Test fun nighttimeBurstsAndTiedBasesDoNotEstablishHome() {
        val burst = (1..10).map { nights.first().copy(key = "burst$it") }
        val tied = nights.dropLast(1) + (0..3).map { shot("away$it", it * 4 + 1, 23) }
        assertTrue(segment(burst + weekend).none { it.kind == Kind.TRIP })
        assertTrue(segment(tied + weekend).none { it.kind == Kind.TRIP })
        assertTrue(EventSegmenter.segment(nights + weekend, offsetMinutes = 180).none { it.kind == Kind.TRIP })
    }

    @Test fun similarityCannotJoinDistantFixesOrSeparateWeekends() {
        val burst = (1..3).map { shot("x$it", 2, it).copy(visualCluster = "v") }
        assertTrue(segment(burst.dropLast(1) + burst.last().copy(point = home)).isEmpty())
        val later = weekend.map { it.copy(key = it.key + "2", timeMs = it.timeMs!! + 7 * 24 * hour) }
        val trips = segment(nights + weekend + later)
        assertEquals(listOf(Kind.TRIP, Kind.TRIP), trips.map { it.kind })
    }

    private fun timeline(seed: Int): List<Capture> {
        val random = Random(seed)
        return List(150_000) { i ->
            val slot = i % 30
            val day = i / 30
            val item = shot("k$i", day, if (slot == 0) 23 else slot / 2 + 9)
            item.copy(
                timeMs = item.timeMs!! + random.nextInt(3_600_000),
                point = if (day % 7 < 5) home else away,
                screenshot = slot == 1,
                download = slot == 2,
                visualCluster = "scene$day",
            )
        }.shuffled(random)
    }

    @Test fun benchmark150k() {
        val items = timeline(670)
        segment(items)
        val start = System.nanoTime()
        val result = segment(items)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        val keys = result.sumOf { it.keys.size }
        println("EVENTS_0 items=${items.size} elapsed_ms=$elapsedMs candidates=${result.size} keys=$keys")
        assertEquals(714, result.count { it.kind == Kind.TRIP })
        assertEquals(3_572, result.count { it.kind == Kind.EVENT })
        assertEquals(140_000, keys)
        assertEquals(keys, result.flatMap { it.keys }.toSet().size)
    }
}
