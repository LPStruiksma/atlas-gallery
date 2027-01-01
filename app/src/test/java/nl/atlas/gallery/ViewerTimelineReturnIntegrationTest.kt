package nl.atlas.gallery

import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import nl.atlas.gallery.featuregrid.TimelineMedia
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.buildGridTimelineIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class ViewerTimelineReturnIntegrationTest {
    private val grant = GalleryMediaGrant(images = true, videos = true, selected = false)

    private fun media(i: Int, time: Long) =
        MediaRecord(i.toLong(), "content://media/$i", "fake-$i.jpg", "DCIM/",
            5L, time, false)

    private fun index(items: List<MediaRecord>, density: GridDensity = GridDensity.MEDIUM) =
        buildGridTimelineIndex(items.map { TimelineMedia(it.uri, it.takenAtMillis) },
            TimelineSort.NEWEST, density, ZoneId.of("Europe/Amsterdam"), Locale.ROOT)

    @Test fun headerIsNotAnImageReturnTarget() {
        val first = media(1, 1728000000000L)
        val second = media(2, 1727913600000L)
        val list = listOf(first, second)
        val timeline = index(list)
        val pending = PendingViewerReturn(list, second.uri, 0, grant, "photos")
        val slot = admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", second.uri, 1,
            timeline, timeline.slots.size)
        assertEquals(timeline.entryForMedia(1), slot)
        assertEquals(3, slot)
    }

    @Test fun staleAndPartiallyMountedTimelineAreRefused() {
        val list = listOf(media(1, 1728000000000L), media(2, 1727913600000L))
        val timeline = index(list)
        val pending = PendingViewerReturn(list, list[1].uri, 0, grant, "photos")
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, false, grant, "photos", list[1].uri, 1,
            timeline, timeline.slots.size))
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant.copy(selected = true), "photos", list[1].uri, 1,
            timeline, timeline.slots.size))
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", list[1].uri, 1,
            timeline, timeline.slots.size - 1))
        // VIEW-R1 (#1184): a new publication of the same items is not stale;
        // the return follows the URI, not the list instance.
        assertEquals(timeline.entryForMedia(1), admittedTimelineReturnSlotOrNull(
            pending, list.toMutableList(), 0, true, grant, "photos", list[1].uri, 1,
            timeline, timeline.slots.size))
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 1, true, grant, "photos", list[1].uri, 1,
            timeline, timeline.slots.size))
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "other-scope", list[1].uri, 1,
            timeline, timeline.slots.size))
    }

    @Test fun mediaUriAndSlotIdentityCannotBeSubstituted() {
        val list = listOf(media(1, 1728000000000L), media(2, 1727913600000L))
        val timeline = index(list)
        val pending = PendingViewerReturn(list, list.last().uri, 0, grant, "photos")
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", list[0].uri, 1,
            timeline, timeline.slots.size))
    }

    @Test fun largestOrUnknownDatesUseCorrectUngroupedPosition() {
        val list = listOf(media(1, 0L), media(2, 0L))
        val timeline = buildGridTimelineIndex(
            list.map { TimelineMedia(it.uri, it.takenAtMillis) },
            TimelineSort.LARGEST, GridDensity.SMALL, ZoneId.of("UTC"), Locale.ROOT)
        val pending = PendingViewerReturn(list, list[1].uri, 0, grant, "photos")
        assertEquals(1, admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", list[1].uri, 1,
            timeline, timeline.slots.size))
    }

    @Test fun largeInventedPhotoCatalogueMapsWithoutHeaderDrift() {
        val list = (0 until 150_000).map { i -> media(i, 1728000000000L) }
        val timeline = index(list)
        val pending = PendingViewerReturn(list, list.last().uri, 0, grant, "photos")
        assertEquals(timeline.entryForMedia(list.lastIndex),
            admittedTimelineReturnSlotOrNull(
                pending, list, 0, true, grant, "photos", list.last().uri, list.lastIndex,
                timeline, timeline.slots.size))
        assertNull(admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", list.last().uri, list.lastIndex,
            timeline, list.size))
    }

    @Test fun elevenHundredDistinctDateHeadersDoNotShiftMediaReturn() {
        val list = (0 until 1_100).map { i ->
            media(i, 1728000000000L - i * 86_400_000L)
        }
        val timeline = index(list)
        val pending = PendingViewerReturn(list, list.last().uri, 0, grant, "photos")
        assertEquals(2_199, admittedTimelineReturnSlotOrNull(
            pending, list, 0, true, grant, "photos", list.last().uri, list.lastIndex,
            timeline, timeline.slots.size))
    }

    /** #2592: the grid's own slots are used only for exactly this list, size and sort: a pinch shows the old ones first. */
    @Test fun theSlotsOnScreenCountOnlyForThisListSizeAndSort() {
        val list = listOf(media(1, 1728000000000L), media(2, 1727913600000L))
        val timeline = index(list)
        val shown = TimelineDisplayedSlots(list, 7L, timeline, GridDensity.MEDIUM, TimelineSort.NEWEST)
        assertSame(timeline, shown.slotsOf(list, 7L, GridDensity.MEDIUM, TimelineSort.NEWEST))
        assertNull(shown.slotsOf(list.toMutableList(), 7L, GridDensity.MEDIUM, TimelineSort.NEWEST))
        assertNull(shown.slotsOf(list, 8L, GridDensity.MEDIUM, TimelineSort.NEWEST))
        assertNull(shown.slotsOf(list, 7L, GridDensity.YEAR, TimelineSort.NEWEST))
        assertNull(shown.slotsOf(list, 7L, GridDensity.MEDIUM, TimelineSort.RANDOM))
        assertNull(null.slotsOf(list, 7L, GridDensity.MEDIUM, TimelineSort.NEWEST))
        assertTrue(shown.standsOn(list, 7L))
        assertFalse(shown.standsOn(list, 8L) || shown.standsOn(list.toMutableList(), 7L) || null.standsOn(list, 7L))
    }
}
