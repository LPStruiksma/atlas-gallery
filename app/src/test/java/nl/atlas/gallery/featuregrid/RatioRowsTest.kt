package nl.atlas.gallery.featuregrid

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** PERF-MEM-1 (#2580): the packed rows of a day stop say what the rows put in say. */
class RatioRowsTest {
    private fun assertSameRows(name: String, rows: List<RatioRow>) {
        val packed = RatioRows.of(rows)
        assertEquals(name, rows, packed)
        rows.forEachIndexed { index, row ->
            assertEquals("$name first of $index", row.firstMediaIndex, packed.first(index))
            assertEquals("$name end of $index", row.firstMediaIndex + row.mediaCount, packed.end(index))
            assertEquals("$name top of $index", row.topPx, packed.topPx(index))
            assertEquals("$name bottom of $index", row.cellsTopPx + row.heightPx, packed.bottomPx(index))
            assertEquals("$name day start at $index", row.startsDayGroup, packed.startsDayGroup(index))
        }
        assertEquals("$name heroes", rows.indices.filter { rows[it].isHero }, packed.heroRows.toList())
        assertSame("$name is not packed twice", packed, RatioRows.of(packed))
    }

    private fun randomRows(random: Random): List<RatioRow> {
        val rows = ArrayList<RatioRow>()
        var place = if (random.nextInt(4) == 0) random.nextInt(100) else 0
        var top = 0L
        var hero = -1
        repeat(random.nextInt(120)) { at ->
            val starts = at == 0 || random.nextInt(4) == 0
            if (starts) hero = if (random.nextInt(3) == 0) place + random.nextInt(9) else -1
            val count = if (starts && hero >= 0) 1 else 1 + random.nextInt(6)
            val header = if (starts && random.nextInt(5) != 0) 225 else 0
            val height = 1 + random.nextInt(4000)
            rows += RatioRow(place, count, top, height, List(count) { 1 + random.nextInt(1080) }, random.nextBoolean(),
                header, if (random.nextInt(6) == 0) random.nextInt(500) else 0, starts,
                if (header > 0) DayGroup(random.nextInt(90), random.nextInt(9), random.nextBoolean()) else null, hero)
            place += count
            top += header + height + 6L
        }
        return rows
    }

    @Test fun everyRowComesBackAsItWasPutIn() {
        assertSameRows("none", emptyList())
        val random = Random(2580)
        repeat(300) { assertSameRows("round $it", randomRows(random)) }
    }

    @Test fun rowsThatDoNotFollowEachOtherOrDoNotFitAreRefused() {
        fun row(first: Int, width: Int = 10) = RatioRow(first, 2, 0, 10, listOf(width, 1), true)
        for (rows in listOf(listOf(row(0), row(3)), listOf(row(0), row(1)), listOf(row(0, 70_000))))
            assertThrows("$rows", IllegalArgumentException::class.java) { RatioRows.of(rows) }
        val packed = RatioRows.of(listOf(row(0), row(2)))
        for (wrong in listOf(-1, 2)) assertThrows(IndexOutOfBoundsException::class.java) { packed[wrong] }
    }

    /** One photo per row is the largest plan: a row for every photo in the library. */
    @Test fun aLargeLibrarysDayPlansAreSmall() {
        fun used(): Long {
            val runtime = Runtime.getRuntime()
            repeat(4) { System.gc(); Thread.sleep(40) }
            return runtime.totalMemory() - runtime.freeMemory()
        }
        // Just under what makes the desktop collector give each table more room than it asks for.
        val count = 262_000
        // Days of 1 to 60 photos, as shapes of a phone's camera.
        val items = object : AbstractList<DayMedia>() {
            override val size = count
            override fun get(index: Int) = DayMedia("content://$index", if (index % 5 == 0) 1.33f else .75f,
                20_000L - index / 60 * 2 - (if (index % 60 > 37) 1 else 0))
        }
        for ((stop, limit) in listOf(GalleryZoomStop.ORIGINAL to 28.0, GalleryZoomStop.LARGE to 18.0, GalleryZoomStop.MEDIUM to 14.0)) {
            val options = dayLayoutOptions(stop, 1080, 2340, 2.8125f, 225)
            repeat(2) { planDayRows(items, options) } // What the first use loads is not the plan's.
            val before = used()
            val layout = planDayRows(items, options)
            val perPhoto = (used() - before).toDouble() / count
            val stored = layout.rows.toTypedArray()
            val perPhotoStored = (used() - before).toDouble() / count - perPhoto
            println("PERF-MEM-1 day plan $stop, $count photos in ${stored.size} rows: " +
                "%.1f bytes per photo, as row objects %.1f (JVM)".format(perPhoto, perPhotoStored))
            assertEquals(count, layout.mediaCount)
            assertTrue("$stop: $perPhoto bytes per photo", perPhoto < limit)
        }
    }
}
