package nl.atlas.gallery

import nl.atlas.gallery.ViewerVideoTouch.BACK
import nl.atlas.gallery.ViewerVideoTouch.FORWARD
import nl.atlas.gallery.ViewerVideoTouch.HOLD
import nl.atlas.gallery.ViewerVideoTouch.NONE
import nl.atlas.gallery.ViewerVideoTouch.RELEASE
import nl.atlas.gallery.ViewerVideoTouch.TAP
import nl.atlas.gallery.ViewerVideoTouch.ZOOM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** VIDEO-1 (#580): every rule of docs/design/video-580-target/behavior.md about who gets the touch. */
class ViewerVideoGesturesTest {
    private companion object {
        const val PAIR = 300L
        const val BOUNCE = 40L
        const val HOLD_MS = 400L
        const val SLOP = 20f
        // 1000 px between the edges at 100 and 1100: back to 450, forward from 750.
        val ZONES = ViewerVideoZones(100f, 50f, 1_100f, 1_950f)
        const val LEFT = 200f
        const val MIDDLE = 600f
        const val RIGHT = 1_000f
        const val Y = 900f
    }

    private var now = ViewerVideoMoment(item = "a", settled = true, enabled = true, holdable = true, seekable = true, marked = false)
    private val touch = ViewerVideoGestures(PAIR, BOUNCE, HOLD_MS, SLOP, 250f, { ZONES }) { now }

    private fun tap(at: Long, x: Float, y: Float = Y): ViewerVideoTouch {
        val first = touch.down(at, x, y)
        val second = touch.up(at + 50)
        assertTrue("one result per tap: $first, $second", first == NONE || second == NONE)
        return if (first != NONE) first else second
    }
    private fun doubleTap(at: Long, x: Float): ViewerVideoTouch { assertEquals(NONE, tap(at, x)); return tap(at + 200, x) }

    // ---- places -------------------------------------------------------------------

    @Test fun zonesAreThirtyFiveThirtyThirtyFiveInsideTheEdges() {
        assertEquals(ViewerVideoZone.BACK, ZONES.at(101f, Y))
        assertEquals(ViewerVideoZone.BACK, ZONES.at(449f, Y))
        assertEquals(ViewerVideoZone.MIDDLE, ZONES.at(451f, Y))
        assertEquals(ViewerVideoZone.MIDDLE, ZONES.at(749f, Y))
        assertEquals(ViewerVideoZone.FORWARD, ZONES.at(751f, Y))
        assertEquals(ViewerVideoZone.FORWARD, ZONES.at(1_099f, Y))
        assertNull("the Back swipe's edge", ZONES.at(60f, Y))
        assertNull(ZONES.at(1_120f, Y))
        assertNull("under the top row", ZONES.at(MIDDLE, 20f))
        assertNull("nothing measured yet", ViewerVideoZones(0f, 0f, 0f, 0f).at(0f, 0f))
    }

    @Test fun tenSecondsStopAtTheStartAndAtTheEnd() {
        assertEquals(30_000L, viewerVideoSeekTarget(20_000L, 60_000L, forward = true))
        assertEquals(10_000L, viewerVideoSeekTarget(20_000L, 60_000L, forward = false))
        assertEquals("clamped at 0", 0L, viewerVideoSeekTarget(4_000L, 60_000L, forward = false))
        assertEquals(0L, viewerVideoSeekTarget(0L, 60_000L, forward = false))
        assertEquals("clamped at the end", 60_000L, viewerVideoSeekTarget(55_000L, 60_000L, forward = true))
        assertEquals(60_000L, viewerVideoSeekTarget(60_000L, 60_000L, forward = true))
        assertEquals("shorter than one step", 6_000L, viewerVideoSeekTarget(1_000L, 6_000L, forward = true))
    }

    // ---- the four results ---------------------------------------------------------

    @Test fun doubleTapsActByPlace() {
        assertEquals(BACK, doubleTap(0, LEFT))
        assertEquals(ZOOM, doubleTap(2_000, MIDDLE))
        assertEquals(FORWARD, doubleTap(4_000, RIGHT))
    }

    @Test fun aSingleTapWaitsOnlyForTheSecondOne() {
        assertEquals(NONE, tap(0, MIDDLE))
        assertEquals("50 ms up, then 300", 350L, touch.deadline())
        assertEquals(NONE, touch.passed(349))
        assertEquals(TAP, touch.passed(350))
        assertNull(touch.deadline())
    }

    @Test fun aSingleTapDoesNotWaitWhereNoDoubleTapCanHappen() {
        assertEquals("on the Back edge", TAP, tap(0, 60f))
        now = now.copy(seekable = false)
        assertEquals("the sides wait for the player", TAP, tap(2_000, LEFT))
        assertEquals("the middle can always zoom", NONE, tap(4_000, MIDDLE))
    }

    @Test fun holdingAPlayingVideoIsTwoTimesUntilRelease() {
        assertEquals(NONE, touch.down(0, LEFT, Y))
        assertEquals(HOLD_MS, touch.deadline())
        assertEquals(HOLD, touch.passed(HOLD_MS))
        assertTrue(touch.holding)
        assertEquals("moving neither ends it nor swipes", NONE, touch.move(LEFT + 400f, Y + 300f))
        assertNull(touch.deadline())
        assertEquals(RELEASE, touch.up(5_000))
        assertFalse(touch.holding)
        assertNull("a hold leaves no tap behind", touch.deadline())
    }

    @Test fun holdingAPausedVideoDoesNothingAtAll() {
        now = now.copy(holdable = false)
        touch.down(0, MIDDLE, Y)
        assertEquals(NONE, touch.passed(HOLD_MS))
        assertNull(touch.deadline())
        assertEquals("also no tap on release", NONE, touch.up(900))
        assertNull(touch.deadline())
    }

    @Test fun theSecondTapNeverBecomesAHold() {
        tap(0, MIDDLE)
        assertEquals(NONE, touch.down(200, MIDDLE, Y))
        assertNull("no hold is timed", touch.deadline())
        assertEquals(NONE, touch.passed(900))
        assertFalse(touch.holding)
        assertEquals(NONE, touch.up(1_000))
    }

    // ---- precedence ---------------------------------------------------------------

    @Test fun aMoveBeforeTheHoldBelongsToTheSwipe() {
        touch.down(0, LEFT, Y)
        assertEquals("inside the slop", NONE, touch.move(LEFT + SLOP - 1, Y))
        assertTrue(touch.undecided)
        assertEquals(NONE, touch.move(LEFT + SLOP + 1, Y))
        assertFalse(touch.undecided)
        assertNull("no hold any more", touch.deadline())
        assertEquals(NONE, touch.up(300))
        assertNull("and no tap", touch.deadline())
    }

    @Test fun aSwipeBetweenTheTapsLeavesOnlyTheFirstTap() {
        tap(0, LEFT)
        assertEquals(NONE, touch.down(200, LEFT, Y))
        assertEquals("the finished tap counts as itself", TAP, touch.move(LEFT + 80f, Y))
        assertEquals("never a seek", NONE, touch.up(400))
    }

    @Test fun aSecondFingerEndsEverythingForThePinch() {
        touch.down(0, LEFT, Y)
        touch.passed(HOLD_MS)
        assertEquals(RELEASE, touch.secondFinger())
        assertEquals(NONE, touch.up(900))
        touch.lifted()
        touch.down(2_000, LEFT, Y)
        assertEquals(NONE, touch.secondFinger())
        assertNull(touch.deadline())
        assertEquals("a pinch is no tap", NONE, touch.up(2_100))
        assertNull(touch.deadline())
    }

    @Test fun twoTapsFarApartAreTwoTaps() {
        tap(0, LEFT)
        assertEquals("the first one at once", TAP, touch.down(200, RIGHT, Y))
        assertEquals(NONE, touch.up(250))
        assertEquals(TAP, touch.passed(550))
    }

    @Test fun twoTapsFarApartInTimeAreTwoTaps() {
        tap(0, LEFT)
        assertEquals(TAP, touch.down(351, LEFT, Y))
        assertEquals(NONE, touch.up(400))
        assertEquals(TAP, touch.passed(700))
    }

    @Test fun aContactBounceIsNoSecondTap() {
        tap(0, LEFT)
        assertEquals(NONE, touch.down(60, LEFT, Y))
        assertEquals(NONE, touch.up(70))
        assertEquals("the first tap still stands", TAP, touch.passed(350))
    }

    // ---- a cancelled touch ----------------------------------------------------------

    @Test fun aCancelledTouchNeverCounts() {
        touch.down(0, LEFT, Y)
        assertEquals(NONE, touch.cancel())
        assertNull(touch.deadline())
        touch.lifted()
        tap(1_000, LEFT)
        touch.down(1_200, LEFT, Y)
        assertEquals("no seek; the finished first tap is a single one", TAP, touch.cancel())
        touch.lifted()
        touch.down(3_000, LEFT, Y)
        touch.passed(3_400)
        assertEquals("the hold ends", RELEASE, touch.cancel())
        assertEquals(NONE, touch.up(3_600))
    }

    // ---- the item rule --------------------------------------------------------------

    @Test fun nothingButASingleTapWorksBeforeTheItemHasSettled() {
        now = now.copy(settled = false)
        assertEquals("at once", TAP, tap(0, LEFT))
        assertEquals("the second quick tap does nothing", NONE, tap(120, LEFT))
        assertNull(touch.deadline())
        // The settle ends between the taps: still no double-tap from the first.
        touch.lifted()
        assertEquals(TAP, tap(1_000, RIGHT))
        now = now.copy(settled = true)
        assertEquals(NONE, tap(1_150, RIGHT))
        assertNull(touch.deadline())
        assertEquals("then it works as ever", FORWARD, doubleTap(3_000, RIGHT))
    }

    @Test fun aHoldBeforeTheSettleHoldsNothing() {
        now = now.copy(settled = false)
        touch.down(0, LEFT, Y)
        assertEquals(NONE, touch.passed(HOLD_MS))
        now = now.copy(settled = true)
        assertNull(touch.deadline())
        assertEquals(NONE, touch.up(900))
    }

    @Test fun aTouchNeverPassesToTheNextItem() {
        touch.down(0, LEFT, Y)
        now = now.copy(item = "b")
        assertEquals("the hold", NONE, touch.passed(HOLD_MS))
        assertEquals(NONE, touch.up(500))
        now = now.copy(item = "a")
        tap(1_000, LEFT)
        now = now.copy(item = "b")
        assertEquals("the waiting tap", NONE, touch.passed(1_350))
        now = now.copy(item = "a")
        tap(2_000, LEFT)
        now = now.copy(item = "b")
        assertEquals("the second tap begins afresh", NONE, touch.down(2_200, LEFT, Y))
        assertEquals(NONE, touch.up(2_250))
        assertEquals("one single tap of its own", TAP, touch.passed(2_550))
        now = now.copy(item = "a")
        tap(3_000, LEFT)
        touch.down(3_200, LEFT, Y)
        now = now.copy(item = "b")
        assertEquals("changed under the second tap", NONE, touch.up(3_250))
    }

    @Test fun whatEverEndsAHoldTheFingerDoesNothingMore() {
        // Item change, a sheet, the end of the video, a pause, the app leaving: all call interrupt().
        for (then in listOf<(ViewerVideoMoment) -> ViewerVideoMoment>(
            { it.copy(item = "b") }, { it.copy(enabled = false) }, { it.copy(holdable = false) })) {
            now = now.copy(item = "a", enabled = true, holdable = true)
            touch.down(0, LEFT, Y)
            assertEquals(HOLD, touch.passed(HOLD_MS))
            now = then(now)
            assertEquals(RELEASE, touch.interrupt())
            assertEquals("ended once", NONE, touch.interrupt())
            assertNull("no second hold by the same finger", touch.deadline())
            assertEquals(NONE, touch.move(LEFT + 500f, Y))
            assertEquals(NONE, touch.up(3_000))
            touch.lifted()
            assertNull(touch.deadline())
        }
    }

    @Test fun anInterruptAlsoForgetsATapThatWaits() {
        tap(0, MIDDLE)
        assertEquals(NONE, touch.interrupt())
        assertNull(touch.deadline())
        assertEquals("the next touch is a first one", NONE, touch.down(200, MIDDLE, Y))
        assertEquals(NONE, touch.up(250))
        assertEquals(TAP, touch.passed(550))
    }

    @Test fun anOpenSheetAndTalkBackTakeHoldsAndDoubleTaps() {
        now = now.copy(enabled = false)
        touch.down(0, LEFT, Y)
        assertEquals(NONE, touch.passed(HOLD_MS))
        assertEquals(NONE, touch.up(500))
        assertEquals("a plain tap has nothing to wait for", TAP, tap(1_000, LEFT))
    }

    // ---- while a mark shows -----------------------------------------------------------

    @Test fun aThirdQuickTapDoesNotFlashTheControlsAndMayStartTheNextTen() {
        assertEquals(BACK, doubleTap(0, LEFT))
        now = now.copy(marked = true)
        assertEquals(NONE, tap(400, LEFT))
        assertEquals("a pair again", BACK, tap(600, LEFT))
        assertEquals(NONE, tap(800, LEFT))
        now = now.copy(marked = false)
        assertEquals("the mark has gone meanwhile; still nothing", NONE, touch.passed(1_150))
        assertEquals("the edge too while a mark shows", NONE, run { now = now.copy(marked = true); tap(3_000, 60f) })
    }

    // ---- on a photo (#583) -----------------------------------------------------------

    private var still = ViewerVideoMoment(item = "p", settled = true, enabled = true, holdable = true, seekable = false, marked = false)
    private val photo = ViewerVideoGestures(PAIR, BOUNCE, HOLD_MS, SLOP, Float.POSITIVE_INFINITY,
        { ViewerVideoZones(0f, 0f, 1_200f, 2_000f, sides = 0f) }, slowTaps = true) { still }

    @Test fun aPhotoZoomsWhereverItIsTappedTwice() {
        var at = 0L
        for (x in listOf(0f, LEFT, MIDDLE, RIGHT, 1_200f)) {
            assertEquals(NONE, photo.down(at, x, Y)); assertEquals(NONE, photo.up(at + 50))
            assertEquals(NONE, photo.down(at + 200, 1_200f - x, 10f))
            assertEquals("at $x", ZOOM, photo.up(at + 250))
            at += 2_000
        }
    }

    @Test fun aHoldOnAMotionPhotoIsNoTapAndEndsOnce() {
        photo.down(0, LEFT, Y)
        assertEquals(HOLD_MS, photo.deadline())
        assertEquals(HOLD, photo.passed(HOLD_MS))
        assertEquals("the finger may wander", NONE, photo.move(RIGHT, Y))
        assertEquals(RELEASE, photo.up(3_000))
        assertNull("no tap left over", photo.deadline())
        photo.lifted()
        photo.down(3_100, LEFT, Y)
        assertEquals("a second hold right after", HOLD, photo.passed(3_100 + HOLD_MS))
    }

    @Test fun aLongPressOnAPhotoWithoutAClipIsTheTapItAlwaysWas() {
        still = still.copy(holdable = false)
        photo.down(0, LEFT, Y)
        assertEquals(NONE, photo.passed(HOLD_MS))
        assertEquals("waits for a second tap like any other", NONE, photo.up(1_500))
        assertEquals(TAP, photo.passed(1_500 + PAIR))
        photo.down(3_000, LEFT, Y); photo.up(3_050)
        photo.down(3_200, LEFT, Y)
        assertEquals("slow second tap", ZOOM, photo.up(4_500))
    }

    @Test fun aSwipeOrASecondFingerOnAPhotoIsNoHold() {
        photo.down(0, LEFT, Y)
        assertEquals(NONE, photo.move(LEFT, Y + SLOP + 1f))
        assertNull(photo.deadline())
        assertEquals(NONE, photo.up(900)); photo.lifted()
        photo.down(2_000, LEFT, Y)
        assertEquals(NONE, photo.secondFinger())
        assertNull(photo.deadline())
        assertEquals(NONE, photo.up(2_900))
    }
}
