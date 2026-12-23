package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** VIDEO-V2/V3 (#961): bridge ownership and saved-frame orientation. */
class ViewerVideoScrubberTest {
    private class FakeController : ViewerVideoScrubBridge.Controller {
        val calls = mutableListOf<String>()
        override fun currentPositionMs() = 4_200L
        override fun beginScrub() { calls += "begin" }
        override fun scrubTo(positionMs: Long) { calls += "to $positionMs" }
        override fun endScrub(positionMs: Long) { calls += "end $positionMs" }
        override fun togglePlay() { calls += "toggle" }
    }

    @Test fun olderPageDetachDoesNotClearNewerOwner() {
        val bridge = ViewerVideoScrubBridge()
        val a = FakeController()
        val b = FakeController()
        val tokenA = bridge.attach("content://media/a", a)
        val tokenB = bridge.attach("content://media/b", b)
        bridge.detach(tokenA)
        assertEquals("content://media/b", bridge.uri)
        assertTrue(bridge.isAttached(tokenB))
        assertFalse(bridge.isAttached(tokenA))
        bridge.detach(tokenB)
        assertNull(bridge.uri)
        assertEquals(0L, bridge.durationMs)
    }

    /** A display frame the test runs by hand. */
    private class Frames {
        val queued = mutableListOf<() -> Unit>()
        fun tick() { val now = queued.toList(); queued.clear(); now.forEach { it() } }
    }

    @Test fun scrubBeginsOnceAndEndsWhereTheFingerLeft() {
        val frames = Frames()
        val bridge = ViewerVideoScrubBridge { frames.queued += it }
        val c = FakeController()
        bridge.attach("content://media/a", c)
        bridge.begin(); bridge.begin()
        bridge.scrubTo(1_000L); frames.tick()
        bridge.scrubTo(2_000L); frames.tick()
        assertTrue(bridge.scrubbing)
        bridge.end(2_000L)
        assertFalse(bridge.scrubbing)
        assertEquals(2_000L, bridge.positionMs)
        assertEquals(listOf("begin", "to 1000", "to 2000", "end 2000"), c.calls)
        assertEquals(4_200L, bridge.livePositionMs())
    }

    // #961 rev 4: many finger positions in one frame reach the player as one seek.
    @Test fun seeksCoalesceToTheNewestPerFrameAndEndDropsAPendingOne() {
        val frames = Frames()
        val bridge = ViewerVideoScrubBridge { frames.queued += it }
        val c = FakeController()
        bridge.attach("content://media/a", c)
        bridge.begin()
        bridge.scrubTo(100L); bridge.scrubTo(200L); bridge.scrubTo(300L)
        assertEquals(1, frames.queued.size)
        assertEquals(300L, bridge.positionMs)
        frames.tick()
        bridge.scrubTo(400L)
        bridge.end(450L)
        frames.tick()
        assertEquals(listOf("begin", "to 300", "end 450"), c.calls)
    }

    // #961 rev 4: tap outside or Back folds the seeker for this video only.
    @Test fun foldIsPerVideoAndOnlyWhileTheSeekerIsOnScreen() {
        val bridge = ViewerVideoScrubBridge { }
        bridge.attach("content://media/a", FakeController())
        assertTrue(bridge.seekerOpen)
        assertFalse("nothing to fold when the seeker is not shown", bridge.foldSeeker())
        bridge.seekerOnScreen = true
        assertTrue(bridge.foldSeeker())
        assertFalse(bridge.seekerOpen)
        assertFalse("a second tap is not a fold", bridge.foldSeeker())
        bridge.openSeeker()
        assertTrue(bridge.seekerOpen)
        bridge.foldSeeker()
        bridge.attach("content://media/b", FakeController())
        assertTrue("a newly landed video opens", bridge.seekerOpen)
    }

    @Test fun detachedBridgeIgnoresGestures() {
        val bridge = ViewerVideoScrubBridge()
        bridge.begin(); bridge.scrubTo(5L); bridge.end(5L); bridge.togglePlay()
        assertFalse(bridge.scrubbing)
    }

    @Test fun rotatesOnlyFramesThatStillHaveTheCodedSize() {
        // Portrait phone video: coded 1920x1080, rotation 90.
        assertTrue(viewerFrameNeedsRotation(90, 1920, 1080, 1920, 1080))
        assertFalse(viewerFrameNeedsRotation(90, 1080, 1920, 1920, 1080))
        assertTrue(viewerFrameNeedsRotation(270, 1920, 1080, 1920, 1080))
        assertTrue(viewerFrameNeedsRotation(-90, 1920, 1080, 1920, 1080))
        assertFalse(viewerFrameNeedsRotation(0, 1920, 1080, 1920, 1080))
        assertTrue(viewerFrameNeedsRotation(180, 1920, 1080, 1920, 1080))
        assertFalse(viewerFrameNeedsRotation(90, 1080, 1080, 1080, 1080))
        assertFalse(viewerFrameNeedsRotation(90, 1920, 1080, 0, 0))
    }
}
