package nl.atlas.gallery.testkit

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** #2369: an encoder that does not stop is still released, and neither fails nor holds the test. */
@RunWith(AndroidJUnit4::class)
class CodecCloseTest {
    @Test fun anEncoderThatCannotStopIsStillReleased() {
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        closeCodec("invented.encoder", stop = {
            calls += "stop"
            throw IllegalStateException("invented: stop exceeded its timeout")
        }, release = { calls += "release" })
        assertEquals(listOf("stop", "release"), calls.toList())
    }

    @Test fun aReleaseThatHangsDoesNotHoldTheTest() {
        val never = CountDownLatch(1)
        val start = SystemClock.elapsedRealtime()
        try {
            closeCodec("invented.encoder", limitMs = 300L, stop = {}, release = { never.await() })
        } finally {
            never.countDown()
        }
        val waited = SystemClock.elapsedRealtime() - start
        assertTrue("waited $waited ms for a 300 ms limit", waited in 300L..5_000L)
    }
}
