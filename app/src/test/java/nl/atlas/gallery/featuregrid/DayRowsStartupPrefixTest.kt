package nl.atlas.gallery.featuregrid

import org.junit.Assert.*
import org.junit.Test

class DayRowsStartupPrefixTest {
    @Test fun firstViewportUsesExactFullPlanRowsAndDoesNotReadEntireCatalogue() {
        for (stop in listOf(GalleryZoomStop.ORIGINAL, GalleryZoomStop.LARGE, GalleryZoomStop.MEDIUM)) {
            var reads = 0
            val media = object : AbstractList<DayMedia>() {
                override val size = 150_000
                override fun get(index: Int): DayMedia {
                    reads++
                    return DayMedia("synthetic:$index",
                        listOf(.75f, 1.33f, 4.5f, 1f, 1.78f)[index % 5], (index / 17).toLong())
                }
            }
            val opts = dayLayoutOptions(stop, 1080, 2340, 2.8125f, 120)
            val prefix = planDayRowsFirstViewport(media, opts)
            assertTrue(prefix.contentHeightPx >= opts.viewportHeightPx)
            assertTrue(prefix.mediaCount in 1 until media.size)
            assertTrue("Read only rows needed for first viewport, got $reads", reads < 1000)
            val full = planDayRows(media, opts)
            assertEquals(full.rows.take(prefix.rows.size), prefix.rows)
            assertEquals(prefix.mediaCount, prefix.rows.sumOf { it.mediaCount })
        }
    }

    @Test fun tinyAndEmptyCataloguesReturnCompletePlan() {
        val opts = dayLayoutOptions(GalleryZoomStop.MEDIUM, 1080, 2340, 2.8125f, 120)
        for (media in listOf(emptyList(), listOf(DayMedia("a", .75f, 1L)))) {
            val prefix = planDayRowsFirstViewport(media, opts)
            val full = planDayRows(media, opts)
            assertEquals(full.rows, prefix.rows)
            assertEquals(full.mediaCount, prefix.mediaCount)
            assertEquals(full.contentHeightPx, prefix.contentHeightPx)
        }
    }
}
