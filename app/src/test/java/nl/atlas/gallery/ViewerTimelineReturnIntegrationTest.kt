package nl.atlas.gallery

import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineMedia
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.buildGridTimelineIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun republishedTimelineKeepsTheSettledTilesHeightAcrossHeaderChanges() {
        val original = List(8) { media(it, 1728000000000L) }
        val ended = original[4]
        val pending = PendingViewerReturn(original, ended.uri, 0, grant, "photos",
            place = mapOf(original[0].uri to -23, ended.uri to 312))
        val inserted = media(9, 1728086400000L)
        for (current in listOf(listOf(inserted) + original, original.drop(1),
                original.map { if (it.id == 0L) media(0, inserted.takenAtMillis) else it })) {
            val timeline = index(current)
            val mediaIndex = requireNotNull(resolveViewerReturnIndexOrNull(
                pending, current, 0, grant, true, "photos"))
            val uri = current[mediaIndex].uri
            val slot = admittedTimelineReturnSlotOrNull(pending, current, 0, true, grant,
                "photos", uri, mediaIndex, timeline, timeline.slots.size)
            assertEquals(timeline.entryForMedia(current.indexOf(ended)), slot)
            assertEquals(-312, pending.timelineScrollOffset(uri, onScreen = true))
            assertEquals(-312, pending.timelineScrollOffset(uri, onScreen = false))
        }
    }

    @Test fun missingTileUsesTheSurvivingNeighboursOwnHeight() {
        val original = List(5) { media(it, 1728000000000L) }
        val pending = PendingViewerReturn(original, original[1].uri, 0, grant, "photos",
            place = mapOf(original[1].uri to 200, original[2].uri to -17))
        val current = original.drop(2)
        val found = requireNotNull(resolveViewerReturnIndexOrNull(
            pending, current, 0, grant, true, "photos"))
        assertEquals(17, pending.timelineScrollOffset(current[found].uri, onScreen = true))
        assertEquals(0, pending.timelineScrollOffset(original.last().uri, onScreen = false))
        assertNull(pending.timelineScrollOffset(original.last().uri, onScreen = true))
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
}
