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

    @Test fun scrubBeginsOnceAndEndsWhereTheFingerLeft() {
        val bridge = ViewerVideoScrubBridge()
        val c = FakeController()
        bridge.attach("content://media/a", c)
        bridge.begin(); bridge.begin()
        bridge.scrubTo(1_000L); bridge.scrubTo(2_000L)
        assertTrue(bridge.scrubbing)
        bridge.end(2_000L)
        assertFalse(bridge.scrubbing)
        assertEquals(2_000L, bridge.positionMs)
        assertEquals(listOf("begin", "to 1000", "to 2000", "end 2000"), c.calls)
        assertEquals(4_200L, bridge.livePositionMs())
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
