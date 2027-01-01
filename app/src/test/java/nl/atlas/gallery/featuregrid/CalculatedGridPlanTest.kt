package nl.atlas.gallery.featuregrid

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * PERF-MEM-1 (#2580): a square stop's plan keeps only its headers. Every slot, row and position
 * that follows from them is the one the stored plan held.
 */
class CalculatedGridPlanTest {
    private fun calculated(stored: StoredGridTimeline) =
        GridTimelineIndex(stored.mediaCount, stored.headers, stored.grouped) { TimelineSlot.Media("media:$it", it) }

    private fun assertSamePlan(name: String, stored: StoredGridTimeline) {
        val index = calculated(stored)
        assertEquals(name, stored.slots, index.slots)
        assertEquals(name, stored.slots.size, index.slotCount)
        assertArrayEquals(name, stored.mediaEntryPositions, index.entries())
        for (slot in -2..stored.slots.size + 1) {
            assertEquals("$name header at $slot", stored.slots.getOrNull(slot) is TimelineSlot.Header, index.isHeader(slot))
            assertEquals("$name bubble at $slot", stored.bubbleForEntry(slot), index.bubbleForEntry(slot))
            assertEquals("$name media at $slot", stored.mediaIndexAtOrBeforeSlot(slot), index.mediaIndexAtOrBeforeSlot(slot))
        }
        for (columns in listOf(1, 3, 7, 12, 28)) {
            val viewport = GridViewportGeometry(1080, 2340, 3, 3, stored.mediaCount)
            val rows = stored.rows(columns, viewport, 126)
            val plan = planTimelineVisualRows(index, columns, viewport, 126)
            assertEquals("$name rows, $columns columns", rows.rows, plan.rows)
            assertEquals("$name height, $columns columns", rows.heightPx, plan.heightPx)
            for (slot in stored.slots.indices)
                assertEquals("$name row of slot $slot, $columns columns", rows.rows[rows.slotToRow[slot]], plan.rowForSlot(slot))
            for (media in 0 until stored.mediaCount) {
                val entry = stored.mediaEntryPositions[media]
                assertEquals("$name column of $media, $columns columns",
                    entry - rows.rows[rows.slotToRow[entry]].firstSlotIndex, plan.columnOfMedia(media))
            }
        }
    }

    @Test fun everySlotRowAndPositionIsTheStoredOne() {
        assertSamePlan("empty", StoredGridTimeline.of(0, emptyList()))
        assertSamePlan("no headers", StoredGridTimeline.of(85, emptyList()))
        assertSamePlan("one photo", StoredGridTimeline.of(0, listOf(1)))
        assertSamePlan("full and nearly full rows", StoredGridTimeline.of(0, listOf(28, 27, 29, 12, 13, 11, 7, 1)))
        assertSamePlan("photos above the first header", StoredGridTimeline.of(9, listOf(3, 30)))
        assertSamePlan("a group without photos", StoredGridTimeline.of(0, listOf(4, 0, 0, 9, 0)))
        val random = Random(2580)
        repeat(40) { round ->
            assertSamePlan("round $round", StoredGridTimeline.of(if (random.nextInt(4) == 0) random.nextInt(40) else 0,
                List(random.nextInt(30)) { random.nextInt(if (random.nextBoolean()) 6 else 90) }))
        }
    }

    @Test fun aSlotRowOrPhotoThatIsNotThereIsRefused() {
        val index = calculated(StoredGridTimeline.of(0, listOf(5, 5)))
        val plan = planTimelineVisualRows(index, 3, GridViewportGeometry(1080, 2340, 3, 3, 10), 126)
        for (wrong in listOf<() -> Any?>({ index.slots[-1] }, { index.slots[12] }, { index.entryForMedia(-1) },
            { index.entryForMedia(10) }, { plan.rows[-1] }, { plan.rows[plan.rows.size] },
            { plan.rowForSlot(-1) }, { plan.rowForSlot(12) }))
            assertThrows(IndexOutOfBoundsException::class.java) { wrong() }
        val header = TimelineSlot.Header("header", "Group", 0, 1)
        for (entries in listOf(listOf(-1), listOf(3, 3), listOf(4, 2), listOf(0, 12))) {
            assertThrows("$entries", IllegalArgumentException::class.java) {
                GridTimelineIndex(10, entries.map { TimelineHeaderPosition(it, header) }, true) { TimelineSlot.Media("$it", it) }
            }
        }
    }

    /** What the plan of one stop holds does not grow with the photos, only with the headers. */
    @Test fun aLargeLibrarysPlanIsSmall() {
        fun used(): Long {
            val runtime = Runtime.getRuntime()
            repeat(4) { System.gc(); Thread.sleep(40) }
            return runtime.totalMemory() - runtime.freeMemory()
        }
        val count = 272_000
        val newest = 1_795_000_000_000L
        val viewport = GridViewportGeometry(1080, 2340, 3, 3, count)
        val before = used()
        val plan = planTimelineVisualRows(buildGridTimelineIndex(count, { newest - it * 1_200_000L }, { "content://$it" },
            TimelineSort.NEWEST, GridDensity.MONTH, java.time.ZoneId.of("Europe/Amsterdam"), java.util.Locale.UK),
            12, viewport, 126)
        val perPhoto = (used() - before).toDouble() / count
        println("PERF-MEM-1 plan of the month stop, $count photos, ${plan.timeline.headers.size} headers: " +
            "%.2f bytes per photo (JVM)".format(perPhoto))
        assertEquals(count, plan.timeline.mediaCount)
        assertTrue("$perPhoto bytes per photo", perPhoto < 4.0)
    }
}
