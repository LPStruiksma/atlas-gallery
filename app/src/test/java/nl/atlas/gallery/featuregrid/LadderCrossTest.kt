package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** PINCH-FLOW-1 (#1912): one ladder over real-shape rows and squares; invented records only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LadderCrossTest {
    private val width = 1080
    private val height = 2200
    private val header = 300
    private val bar = 200
    private val density = 2.8125f
    private val gap = (SQUARE_GAP_DP * density).toInt()
    private val ratios = floatArrayOf(1.5f, 0.75f, 1f, 1.33f, 0.56f, 1.78f, 0.8f, 2.4f)
    private val items = List(12_000) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/ladder/$i", "Ladder $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - (i / 11) * 86_400_000L, isVideo = false,
            providerVersion = "synthetic-1912", generationModified = 1L,
            widthPixels = (1000 * ratios[i % ratios.size]).toInt(), heightPixels = 1000)
    }
    private val bounds = GridViewportGeometry(width, height, gap, gap, items.size)

    private fun rows(stop: GalleryZoomStop) = planDayRows(items.map {
        DayMedia(it.uri, it.widthPixels!! / it.heightPixels!!.toFloat(), it.takenAtMillis / 86_400_000L)
    }, dayLayoutOptions(stop, width, height, density, 150))

    private fun squares(level: GridDensity) = planSquareStop(items, TimelineSort.NEWEST, MediaSort.default, level,
        level.columns, bounds, (SQUARE_HEADING_DP * density).toInt(), ZoneOffset.UTC, Locale.ENGLISH) { }

    private val plans: Map<GalleryZoomStop, (Int, Float) -> LadderGhost?> = GalleryZoomStop.entries.associateWith { stop ->
        if (stop.isDayStop()) rows(stop).let { p -> { i, y -> p.ladderGhost(i, .5f, y, header, bar) } }
        else squares(stop.squareDensityOrNull()!!).let { p -> { i, y -> p.ladderGhost(i, .5f, y, header, bar) } }
    }

    private fun ghost(level: Int, index: Int, focusY: Float) = plans.getValue(GalleryZoomStop.entries[level])(index, focusY)!!

    @Test fun everyStopKeepsThePinchedPhotoUnderTheFingers() {
        for (level in 0..5) for (index in listOf(5_000, 5_007, 6_140)) {
            val ghost = ghost(level, index, 1200f)
            assertEquals("stop $level photo $index", 1200f, ghost.anchor.center.y, 1f)
            assertTrue("it is one of the drawn photos", ghost.cells.any { !it.header &&
                ghost.mediaIndexAt(it.slotIndex) == index && it.left.toFloat() == ghost.anchor.left &&
                it.top.toFloat() == ghost.anchor.top })
        }
    }

    /** From every column, the photo glides sideways to its place in the next stop and never leaves the screen. */
    @Test fun thePhotoGlidesToItsPlaceAcrossTheWholeLadder() {
        for (index in 5_000 until 5_000 + 28) {
            val rest = List(6) { ghost(it, index, 1200f).anchor }
            var before: Rect? = null
            for (step in 0..500) {
                val v = step / 100f
                val at = crossAnchorAt(dayCrossFrame(v, 5), rest::get, Offset(540f, 1200f))
                assertTrue("photo $index at $v is on screen: $at", at.left >= -1f && at.right <= width + 1f)
                assertEquals("photo $index at $v stays at the fingers", 1200f, at.center.y, 1.5f)
                before?.let {
                    assertTrue("photo $index at $v jumps: $it to $at", abs(it.center.x - at.center.x) < 25f)
                    assertTrue("photo $index at $v resizes at once", abs(it.width - at.width) < 25f)
                }
                before = at
            }
        }
    }

    @Test fun arrivingOnAStopPreparesNothingBehindIt() {
        val pair = CrossPair()
        fun at(v: Float) = pair.at(dayCrossFrame(v, 5))
        assertEquals("a pinch starts on its own stop", 2 to 3, at(2f))
        assertEquals(1 to 2, at(1.8f))
        assertEquals(2 to 3, at(2.4f))
        assertEquals("settled on 3", 2 to 3, at(3f))
        assertEquals("on past it", 3 to 4, at(3.1f))
        assertEquals("and back", 3 to 4, at(3f))
        assertEquals(4 to 5, at(4.9f))
        assertEquals("on the last stop", 4 to 5, at(5f))
        assertNull(pair.at(null))
    }

    @Test fun somethingIsAlwaysDrawnAndADateNeverTwice() {
        val planned: List<(Int) -> Boolean> = listOf({ true }, { it != 3 }, { it != 2 }, { it == 2 })
        for (ready in planned) for (step in -40..560) {
            val frame = dayCrossFrame(step / 100f, 5)
            val base = 2
            val drawable = { level: Int -> level == base || ready(level) }
            val looks = (0..5).associateWith { ladderLook(it, base, frame, drawable) }
            assertTrue("a full layer or two at ${step / 100f}", looks.values.any { (it?.alpha ?: 0f) >= .999f })
            val dates = (0..5).filter { looks[it] != null && ladderHeadingAlpha(it, frame, drawable) > 0f }
            assertTrue("dates of $dates at ${step / 100f}", dates.size <= 1)
        }
    }

    @Test fun theSquaresAreLaidOutAsTheirOwnScreenDoes() {
        val plan = squares(GridDensity.SMALL)
        val ghost = plan.ladderGhost(6_400, .5f, 1200f, header, bar)!!
        val target = (ghost.plan as StopPlan.Squares).target
        // The list opens on this slot at this offset, below the open header.
        val first = ghost.cells.first { it.slotIndex == target.firstSlotIndex }
        assertEquals(header - target.firstSlotScrollOffsetPx, first.top)
        assertEquals(bounds.horizontalInsetPx, first.left)
        assertNull("no such photo", plan.ladderGhost(items.size, .5f, 1200f, header, bar))
        assertNull(plan.ladderGhost(1, .5f, Float.NaN, header, bar))
    }

    /** #2722: a plan serves every height of the page: its layer is the one a plan for that height would draw. */
    @Test fun oneLayoutForEveryHeight() {
        for (level in listOf(GridDensity.SMALL, GridDensity.YEAR)) for (now in listOf(900, height, 2_600)) {
            val kept = squares(level)
            val own = planTimelineVisualRows(kept.timeline, kept.columns, bounds.copy(heightPx = now), (SQUARE_HEADING_DP * density).toInt())
            for (index in listOf(3, 6_400, items.lastIndex)) {
                val expected = own.ladderGhost(index, .5f, now / 2f, header, bar)!!
                val drawn = kept.ladderGhost(index, .5f, now / 2f, header, bar, now)!!
                assertEquals("$level photo $index at $now", (expected.plan as StopPlan.Squares).target, (drawn.plan as StopPlan.Squares).target)
                assertEquals("$level photo $index at $now", expected.cells, drawn.cells)
                assertEquals(expected.anchor, drawn.anchor)
            }
        }
    }

    @Test fun bothEndsClampLikeTheLists() {
        assertEquals("the first row rests under the header", header, ghost(2, 0, 2000f).cells.first().top)
        assertEquals("so do the squares", header, ghost(3, 0, 2000f).cells.first().top)
        // The list ends above the bar at the bottom, so a photo there keeps its place too (#1681).
        for (level in 0..5) {
            assertEquals("the end of stop $level", height - bar, ghost(level, items.lastIndex, 0f).cells.maxOf { it.top + it.height })
            val last = ghost(level, items.lastIndex, 0f).anchor.center.y
            assertEquals("the last photo of stop $level", last, ghost(level, items.lastIndex, last).anchor.center.y, 1f)
        }
    }

    @After fun nothingWaits() { LadderHandoff.take(true, items, 1L); LadderHandoff.take(false, items, 1L) }

    private fun landing(stop: GalleryZoomStop, at: Long = 1_000L) = StopLanding(items, 7L, stop,
        ghost(stop.ordinal, 6_400, 1200f).plan, header, 6_400, items[6_400].uri, .5f, 1200f, intArrayOf(256), at)

    @Test fun aLandingIsTakenOnceByTheScreenItIsFor() {
        val landing = landing(GalleryZoomStop.SMALL)
        LadderHandoff.offer(landing)
        assertNull("the rows are not its screen", LadderHandoff.take(true, items, 7L, 1_100L))
        assertSame(landing, LadderHandoff.take(false, items, 7L, 1_100L))
        assertNull("once", LadderHandoff.take(false, items, 7L, 1_100L))
    }

    @Test fun aStaleLandingNeverOpensAScreen() {
        val refused = listOf<(StopLanding) -> StopLanding?>(
            { LadderHandoff.take(true, items.toList(), 7L, 1_100L) }, // another catalogue
            { LadderHandoff.take(true, items, 8L, 1_100L) }, // access or library changed
            { LadderHandoff.take(true, items, 7L, 1_000L + LadderHandoff.MAX_AGE_MS + 1) },
            { LadderHandoff.withdraw(it); LadderHandoff.take(true, items, 7L, 1_100L) }
        )
        for (attempt in refused) {
            val landing = landing(GalleryZoomStop.MEDIUM)
            LadderHandoff.offer(landing)
            assertNull(attempt(landing))
            assertNull("and it is gone", LadderHandoff.take(true, items, 7L, 1_100L))
        }
    }

    /** The page was left just then: the list and the plan of a landing nobody takes do not stay in memory. */
    @Test fun aLandingNobodyTakesIsLetGo() {
        val main = shadowOf(Looper.getMainLooper())
        LadderHandoff.offer(landing(GalleryZoomStop.SMALL))
        main.idleFor(Duration.ofMillis(LadderHandoff.MAX_AGE_MS / 2))
        assertTrue("its screen can still come", LadderHandoff.waiting)
        val later = landing(GalleryZoomStop.MEDIUM)
        LadderHandoff.offer(later)
        main.idleFor(Duration.ofMillis(LadderHandoff.MAX_AGE_MS / 2 + 10))
        assertTrue("the first one's time does not count for the next", LadderHandoff.waiting)
        main.idleFor(Duration.ofMillis(LadderHandoff.MAX_AGE_MS / 2 + 10))
        assertFalse(LadderHandoff.waiting)
    }

    @Test fun aLayersPhotosAreWarmedAndLookedUpAtTheSizeItsScreenAsksFor() {
        for (level in 1..5) {
            val ghost = ghost(level, 6_400, 1200f)
            val photos = ghost.cells.filter { !it.header }
            val targets = LinkedHashMap<Int, Int>().also(ghost::warmTargets)
            assertEquals(photos.map { ghost.mediaIndexAt(it.slotIndex) }.toSet(), targets.keys)
            for (cell in photos) assertEquals(gridPreviewRequestPixels(cell.width, cell.height),
                targets[ghost.mediaIndexAt(cell.slotIndex)])
            // Its own sizes first, largest first, then the sizes on the screen the pinch leaves.
            val sizes = ladderCandidatePixels(ghost.cells, intArrayOf(900, 96)).toList()
            assertEquals(targets.values.distinct().sortedDescending(), sizes.take(targets.values.distinct().size))
            assertTrue(sizes.containsAll(listOf(900, 96)) && sizes.distinct() == sizes)
        }
    }
}
