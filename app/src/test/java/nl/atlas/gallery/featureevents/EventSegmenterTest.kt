package nl.atlas.gallery.featureevents

import nl.atlas.gallery.featureevents.EventSegmenter.Anchors
import nl.atlas.gallery.featureevents.EventSegmenter.Item
import nl.atlas.gallery.featureevents.EventSegmenter.Kind
import nl.atlas.gallery.featureevents.EventSegmenter.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EventSegmenterTest {
    @Test fun seededTimelineIsDeterministicAndConservative() {
        val home = Point(52.0, 5.0)
        val away = Point(48.85, 2.35)
        val items = listOf(
            Item("screen", 0, sourcePath = "Pictures/Screenshots/a.png"),
            Item("a", 1_000, home, setOf("p1"), setOf("birthday")),
            Item("b", 3_601_000, home, setOf("p1"), setOf("cake")),
            Item("hidden", 4_000, hidden = true),
            Item("c", 40L * 60 * 60 * 1000, away, visualLabels = setOf("hotel")),
            Item("d", 80L * 60 * 60 * 1000, away, visualLabels = setOf("landmark")),
            Item("e", 90L * 60 * 60 * 1000, away),
        )
        val first = EventSegmenter.segment(items.shuffled(Random(670)), Anchors(home = home))
        val second = EventSegmenter.segment(items.reversed(), Anchors(home = home))
        assertEquals(first, second)
        assertEquals(listOf("a", "b"), first[0].itemIds)
        assertEquals(Kind.EVENT, first[0].kind)
        assertEquals(Kind.TRIP, first[1].kind)
        assertTrue(first.all { it.explanation.startsWith("Inferred") && it.uncertainty.isNotBlank() })
    }

    @Test fun commuteRequiresBothExplicitAnchorsAndLocationEvidence() {
        val home = Point(52.0, 5.0); val work = Point(52.02, 5.04)
        val items = listOf(Item("home", 0, home), Item("work", 60 * 60 * 1000, work))
        assertEquals(Kind.EVENT, EventSegmenter.segment(items).single().kind)
        assertEquals(Kind.COMMUTE, EventSegmenter.segment(items, Anchors(home, work)).single().kind)
    }

    @Test fun exactTimestampOrderUsesStableIdTieBreak() {
        val result = EventSegmenter.segment(listOf(Item("z", 1), Item("a", 1)))
        assertEquals(listOf("a", "z"), result.single().itemIds)
    }

    @Test fun benchmark150kSyntheticItems() {
        val items = (0 until 150_000).map { index ->
            Item("item-$index", index * 60_000L, Point(52.0 + (index % 20) * 0.0001, 5.0),
                visualLabels = if (index % 100 == 0) setOf("landmark") else emptySet())
        }
        repeat(2) { EventSegmenter.segment(items) }
        val start = System.nanoTime()
        val result = EventSegmenter.segment(items)
        val elapsedMillis = (System.nanoTime() - start) / 1_000_000
        println("EVENTS_0_BENCHMARK items=150000 elapsed_ms=$elapsedMillis segments=${result.size}")
        assertEquals(150_000, result.sumOf { it.itemIds.size })
    }
}
