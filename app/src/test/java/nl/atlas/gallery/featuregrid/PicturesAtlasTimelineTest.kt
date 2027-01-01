package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class PicturesAtlasTimelineTest {
    @Test fun pullTracksOnlyAvailableDistanceAndSettlesBothWays() {
        val first = atlasPull(0f, 60f, 200f)
        assertEquals(.3f, first.fraction, .0001f)
        assertEquals(60f, first.consumed, .001f)
        assertFalse(atlasPullOpens(first.fraction))
        val second = atlasPull(first.fraction, 180f, 200f)
        assertEquals(1f, second.fraction, .0001f)
        assertEquals(140f, second.consumed, .001f)
        assertTrue(atlasPullOpens(second.fraction))
        val reverse = atlasPull(second.fraction, -120f, 200f)
        assertEquals(.4f, reverse.fraction, .0001f)
        assertEquals(-120f, reverse.consumed, .001f)
        assertFalse(atlasPullOpens(reverse.fraction))
        assertEquals(-80f, atlasPull(reverse.fraction, -180f, 200f).consumed, .001f)
        assertEquals(0f, atlasPull(0f, -50f, 200f).consumed, .001f)
    }

    @Test fun controllerDoesNotTreatCancelledOrRevokedPullAsUse() {
        var authorized = true
        var uses = 0
        val controller = PicturesAtlasPullController(200f, false, { authorized }, { uses++ })
        controller.startPointer()
        controller.drag(40f)
        controller.cancelPointer()
        assertEquals(0f, controller.fraction, .0001f)
        assertFalse(controller.used)
        controller.startPointer()
        controller.drag(120f)
        controller.onMultiTouch()
        assertEquals(0f, controller.fraction, .0001f)
        assertEquals(0f, controller.drag(200f), .0001f)
        assertFalse(controller.used)
        controller.startPointer()
        controller.drag(150f)
        authorized = false
        controller.settle()
        assertEquals(0f, controller.fraction, .0001f)
        assertFalse(controller.used)
        authorized = true
        controller.startPointer()
        controller.drag(150f)
        assertTrue(controller.consumeFling())
        assertEquals(1f, controller.fraction, .0001f)
        assertTrue(controller.used)
        assertEquals(1, uses)
        controller.close()
        controller.open()
        assertEquals(1, uses)
    }

    @Test fun monthTargetResolvesActualGroupedSlotNotMediaIndex() {
        val zone = ZoneId.of("UTC")
        val source = listOf(
            MediaRecord(1L, "fixture:1", "fixture.jpg", "Synthetic/", 1,
                Instant.parse("2026-08-03T12:00:00Z").toEpochMilli(), false),
            MediaRecord(2L, "fixture:2", "fixture.jpg", "Synthetic/", 1,
                Instant.parse("2026-07-04T12:00:00Z").toEpochMilli(), false)
        )
        val target = requireNotNull(buildAtlasMonths(source, 7L, YearMonth.of(2026, 8), zone)
            .months[6].target)
        val timeline = buildGridTimelineIndex(source.size, { source[it].takenAtMillis },
            { source[it].uri }, TimelineSort.NEWEST, GridDensity.SMALL, zone)
        val displayed = TimelineDisplayedSlots(source, 7L, timeline, GridDensity.SMALL, TimelineSort.NEWEST)
        val actual = timeline.entryForMedia(1)
        assertTrue(actual > 1)
        assertEquals(actual, resolveAtlasTimelineSlot(target, displayed, source, 7L, true, timeline.slots.size))
        assertNull(resolveAtlasTimelineSlot(target, displayed, source, 7L, false, timeline.slots.size))
        assertNull(resolveAtlasTimelineSlot(target, displayed, source, 8L, true, timeline.slots.size))
        assertNull(resolveAtlasTimelineSlot(target, displayed, source.toList(), 7L, true, timeline.slots.size))
        assertNull(resolveAtlasTimelineSlot(target, displayed, source, 7L, true, timeline.slots.size - 1))
        assertNull(resolveAtlasTimelineSlot(target, TimelineDisplayedSlots(source, 6L, timeline, GridDensity.SMALL, TimelineSort.NEWEST),
            source, 7L, true, timeline.slots.size))
    }
}
