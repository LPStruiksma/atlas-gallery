package nl.atlas.gallery

import nl.atlas.gallery.perf.threadAllocatedBytes
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * ZOOM-1 (#588): the quick-zoom state machine on synthetic pointer traces
 * (S24+ profile from the ZOOM-1E preflight: 2.8125 px/dp, 22.5 px slop,
 * 300 ms double-tap timeout, 40 ms minimum). No device, decoder or media.
 * The real Compose dispatch is covered by ViewerQuickScaleJourneyTest.
 */
class ViewerQuickScaleTest {
    private val pxPerDp = 2.8125f
    private val slop = 22.5f
    private fun tracker() = ViewerQuickScaleTracker(300L, 40L, slop)

    /** One still tap at (x, y), down at [t] and up 60 ms later. */
    private fun ViewerQuickScaleTracker.tap(t: Long, x: Float = 540f, y: Float = 1170f) {
        down(t, x, y)
        up(t + 60, x, y)
    }

    @Test fun secondDownInsideTheWindowIsOnlyACandidate() {
        val q = tracker()
        q.tap(0)
        assertTrue(q.down(200, 552f, 1182f))
        assertEquals(552f, q.pivotX)
        assertEquals(1182f, q.pivotY)
        // Held still, and moved inside slop: nothing claimed.
        assertEquals(ViewerQuickScaleStep.NONE, q.move(552f, 1182f, 1))
        assertEquals(ViewerQuickScaleStep.NONE, q.move(560f, 1170f, 1))
        assertFalse(q.scaling)
        assertTrue(q.pending)
    }

    @Test fun releasedInsideSlopIsTodaysDoubleTapUntouched() {
        val q = tracker()
        q.tap(0)
        assertTrue(q.down(200, 540f, 1170f))
        assertEquals(ViewerQuickScaleStep.NONE, q.move(548f, 1160f, 1))
        assertEquals(ViewerQuickScaleStep.NONE, q.up(320, 548f, 1160f))
        assertFalse(q.scaling)
        assertFalse(q.pending)
        // A third tap starts afresh: it is a first tap, not another candidate.
        assertFalse(q.down(400, 540f, 1170f))
    }

    @Test fun verticalDragPastSlopClaimsOnceThenScales() {
        for (direction in listOf(-1f, 1f)) {
            val q = tracker()
            q.tap(0)
            assertTrue(q.down(200, 540f, 1170f))
            assertEquals(ViewerQuickScaleStep.NONE, q.move(540f, 1170f + direction * 20f, 1))
            assertEquals(ViewerQuickScaleStep.CLAIM, q.move(545f, 1170f + direction * 23f, 1))
            assertTrue(q.scaling)
            assertFalse(q.pending)
            assertEquals(ViewerQuickScaleStep.SCALE, q.move(545f, 1170f + direction * 200f, 1))
            // Owns the gesture even if it later turns horizontal.
            assertEquals(ViewerQuickScaleStep.SCALE, q.move(900f, 1170f + direction * 200f, 1))
            assertEquals(ViewerQuickScaleStep.END, q.up(900, 900f, 1370f))
            assertFalse(q.scaling)
        }
    }

    @Test fun horizontalOrDiagonalDragNeverClaimsAndCannotLaterAcquire() {
        for ((dx, dy) in listOf(30f to 0f, 30f to 20f, -25f to 30f)) {
            val q = tracker()
            q.tap(0)
            assertTrue(q.down(200, 540f, 1170f))
            assertEquals("($dx,$dy)", ViewerQuickScaleStep.NONE, q.move(540f + dx, 1170f + dy, 1))
            assertFalse(q.pending)
            // Rejected for the rest of the gesture, however vertical it becomes.
            assertEquals(ViewerQuickScaleStep.NONE, q.move(540f + dx, 1170f + 600f, 1))
            assertFalse(q.scaling)
            assertEquals(ViewerQuickScaleStep.NONE, q.up(500, 540f + dx, 1770f))
        }
    }

    @Test fun exactDominanceBoundaryClaims() {
        val q = tracker()
        q.tap(0)
        q.down(200, 0f, 0f)
        assertEquals(ViewerQuickScaleStep.CLAIM, q.move(20f, 28f, 1)) // |dy| == 1.4 |dx|, >= slop
    }

    @Test fun plainVerticalDragWithoutSecondTapIsNeverQuickZoom() {
        // VIEW:V22 close and the Details drag keep a plain single-finger drag.
        val q = tracker()
        assertFalse(q.down(0, 540f, 1170f))
        assertEquals(ViewerQuickScaleStep.NONE, q.move(540f, 1400f, 1))
        assertEquals(ViewerQuickScaleStep.NONE, q.move(540f, 900f, 1))
        assertEquals(ViewerQuickScaleStep.NONE, q.up(400, 540f, 900f))
        // A drag is not a tap, so it does not arm the next down either.
        assertFalse(q.down(500, 540f, 1170f))
    }

    @Test fun doubleTapWindowMatchesThePlatformDetector() {
        for ((gap, armed) in listOf(39L to false, 40L to true, 300L to true, 301L to false)) {
            val q = tracker()
            q.down(0, 540f, 1170f)
            q.up(60, 540f, 1170f)
            assertEquals("gap $gap", armed, q.down(60 + gap, 540f, 1170f))
        }
        // A first "tap" that slid past slop never arms.
        val q = tracker()
        q.down(0, 540f, 1170f)
        q.move(540f, 1200f, 1)
        q.up(60, 540f, 1200f)
        assertFalse(q.down(160, 540f, 1170f))
    }

    @Test fun disabledWhileDetailsShowsOrMultiTouchFirstTap() {
        val q = tracker()
        q.tap(0)
        assertFalse(q.down(200, 540f, 1170f, enabled = false))
        assertEquals(ViewerQuickScaleStep.NONE, q.move(540f, 900f, 1))

        val pinchFirst = tracker()
        pinchFirst.down(0, 540f, 1170f)
        pinchFirst.move(540f, 1170f, 2)
        pinchFirst.up(60, 540f, 1170f)
        assertFalse(pinchFirst.down(200, 540f, 1170f))
    }

    @Test fun secondPointerHandsOverToPinchAndEndsOnce() {
        val q = tracker()
        q.tap(0)
        q.down(200, 540f, 1170f)
        assertEquals(ViewerQuickScaleStep.CLAIM, q.move(540f, 1140f, 1))
        assertEquals(ViewerQuickScaleStep.END, q.move(540f, 1130f, 2))
        assertFalse(q.scaling)
        assertFalse(q.pending)
        assertEquals(ViewerQuickScaleStep.NONE, q.move(540f, 1000f, 1))
        assertEquals(ViewerQuickScaleStep.NONE, q.up(600, 540f, 1000f))
    }

    @Test fun cancelEndsWithoutAPhantomTap() {
        val q = tracker()
        q.tap(0)
        q.down(200, 540f, 1170f)
        q.move(540f, 1100f, 1)
        assertEquals(ViewerQuickScaleStep.END, q.cancel())
        assertFalse(q.down(260, 540f, 1170f))
        val pending = tracker()
        pending.tap(0)
        assertEquals(ViewerQuickScaleStep.NONE, pending.cancel())
        assertFalse(pending.down(150, 540f, 1170f))
    }

    @Test fun rateIsOneDoublingPer240DpUpAndHalvingDown() {
        assertEquals(2f, viewerQuickScaleFor(1f, -675f, pxPerDp), 1e-4f)
        assertEquals(.5f, viewerQuickScaleFor(1f, 675f, pxPerDp), 1e-4f)
        assertEquals(2.5f, viewerQuickScaleFor(2.5f, 0f, pxPerDp), 0f)
        assertEquals(2f, viewerQuickScaleFor(Float.NaN, -675f, pxPerDp), 1e-4f) // bad start reads as 1x
        assertEquals(3f, viewerQuickScaleFor(3f, Float.POSITIVE_INFINITY, pxPerDp), 0f)
        assertEquals(3f, viewerQuickScaleFor(3f, 10f, 0f), 0f)
    }

    @Test fun targetScaleIsContinuousClampedAndReversesWithoutDeadBand() {
        val q = tracker()
        q.begin(1f, 1000f)
        val trace = (0..40).map { q.targetScale(1000f - it * 50f, pxPerDp, 1f, 5f) }
        assertTrue(trace.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(5f, trace.last(), 0f)
        // 2000 px up is far past 5x; the first step back down already zooms out.
        val back = q.targetScale(1000f - 2000f + 50f, pxPerDp, 1f, 5f)
        assertEquals(5f * viewerQuickScaleFor(1f, 50f, pxPerDp), back, 1e-4f)
        assertTrue(back < 5f)
        // Same at the fit end.
        val r = tracker()
        r.begin(1f, 1000f)
        assertEquals(1f, r.targetScale(1800f, pxPerDp, 1f, 5f), 0f)
        assertTrue(r.targetScale(1750f, pxPerDp, 1f, 5f) > 1f)
        // Tile limit, as for pinch: 16x reachable only when maxZoom says so.
        val t = tracker()
        t.begin(4f, 0f)
        assertEquals(16f, t.targetScale(-5000f, pxPerDp, 1f, 16f), 0f)
    }

    @Test fun claimStartsFromTheCurrentScaleWithoutAJump() {
        val q = tracker()
        q.begin(2.5f, 1147f)
        assertEquals(2.5f, q.targetScale(1147f, pxPerDp, 1f, 5f), 0f)
        assertTrue(abs(q.targetScale(1146f, pxPerDp, 1f, 5f) - 2.5f) < .005f)
    }

    @Test fun ownerClaimsAreCountedAndNeverReset() {
        val owner = ViewerQuickScaleOwner()
        val atDown = owner.claims
        owner.claim()
        assertTrue(owner.active)
        owner.active = false
        assertNotEquals(atDown, owner.claims)
        owner.claim()
        assertEquals(atDown + 2, owner.claims)
    }

    /**
     * Compare the quick SCALE branch's tracker + shared pose calculation
     * against the identical precomputed target sequence through pinch math.
     * This is a JVM comparison of the actual math calls, not a Compose/ART
     * pointer dispatch or frame trace.
     */
    @Test fun compareQuickScaleAndSharedPinchPoseAllocations() {
        val events = 10_000
        val q = tracker()
        fun start() {
            q.tap(0)
            q.down(200, 540f, 1170f)
            q.move(540f, 1140f, 1)
            q.begin(2f, 1140f)
        }
        fun y(i: Int) = 1140f + (i % 200) * 2f
        start()
        val targets = FloatArray(events) { i ->
            q.move(540f, y(i), 1)
            q.targetScale(y(i), pxPerDp, 1f, 5f)
        }
        q.up(10_000, 540f, 1140f)
        fun run(quick: Boolean, count: Int): ViewerZoomPosition {
            var pose = ViewerZoomPosition(scale = 2f)
            if (quick) start()
            for (i in 0 until count) {
                val target = if (quick) {
                    q.move(540f, y(i), 1)
                    q.targetScale(y(i), pxPerDp, 1f, 5f)
                } else targets[i]
                pose = viewerZoomGesture(pose, target / pose.scale, 0f, 0f,
                    540f, 1170f, 1080, 2340, 540, 1170, 5f)
            }
            if (quick) q.up(10_000, 540f, 1140f)
            return pose
        }
        assertEquals(run(false, events), run(true, events))
        run(false, events)
        run(true, events)
        threadAllocatedBytes() ?: return
        fun measure(quick: Boolean, count: Int): Long {
            val before = threadAllocatedBytes()!!
            val pose = run(quick, count)
            val bytes = threadAllocatedBytes()!! - before
            assertTrue(pose.scale >= 1f)
            return bytes
        }
        val pinch = measure(false, events) - measure(false, 0)
        val quick = measure(true, events) - measure(true, 0)
        println("ZOOM-1 JVM shared pose comparison: $events events, " +
            "pinch math $pinch bytes, quick tracker + pose math $quick bytes, " +
            "difference ${quick - pinch} bytes (not a device frame trace)")
    }

    /**
     * PERF-14 (#221): 10 000 synthetic move events through the quick-scale
     * tracker and targetScale only. This isolates added state/math overhead;
     * the shared viewerZoomGesture pose math and Compose dispatch are excluded.
     * JVM allocation counter (HotSpot), not an Android-device measurement.
     */
    @Test fun pointerPathAllocatesNothingOver10kEvents() {
        val q = tracker()
        fun run(events: Int): Float {
            var sink = 0f
            var t = 0L
            q.tap(t)
            q.down(t + 200, 540f, 1170f)
            q.move(540f, 1140f, 1)
            q.begin(1f, 1140f)
            for (i in 0 until events) {
                val y = 1140f - (i % 400) * 3f + (i / 400 % 2) * 7f
                if (q.move(540f + (i % 7), y, 1) == ViewerQuickScaleStep.SCALE) {
                    sink += q.targetScale(y, pxPerDp, 1f, 16f)
                }
            }
            q.up(t + 10_000, 540f, 1140f)
            return sink
        }
        run(10_000) // warm-up: class loading and JIT
        run(0)
        threadAllocatedBytes() ?: return // non-HotSpot: report n/a, as PERF-14 does
        // The counter's own reflection allocates; subtract an empty run's bytes.
        fun measured(events: Int): Pair<Long, Float> {
            val before = threadAllocatedBytes()!!
            val sink = run(events)
            return (threadAllocatedBytes()!! - before) to sink
        }
        val (empty, _) = measured(0)
        val (full, sink) = measured(10_000)
        val bytes = full - empty
        println("ZOOM-1 quick-scale tracker and targetScale: 10000 events, allocated $bytes bytes " +
            "beyond an empty run ($full total, $empty empty; sink $sink)")
        assertTrue(sink > 0f)
        // One object per event would be >= 160 000 bytes. CI (run 46292144790) caught a
        // boxed Float from takeIf that local C2 escape analysis hid; ART has none.
        assertTrue("allocated $bytes bytes over 10k events: a per-event object", bytes < 4_096)
    }
}
