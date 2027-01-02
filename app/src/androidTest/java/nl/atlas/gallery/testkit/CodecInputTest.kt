package nl.atlas.gallery.testkit

import android.media.MediaCodec
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** #2248: a test clip encoder that never frees an input buffer fails its own test in time. */
@RunWith(AndroidJUnit4::class)
class CodecInputTest {
    @Test fun aStalledEncoderFailsWithinItsLimitAndSaysWhere() {
        val start = SystemClock.elapsedRealtime()
        val failure = runCatching {
            awaitCodecInput("invented.encoder", "frame 7", limitMs = 300L, dequeue = {
                SystemClock.sleep(20)
                MediaCodec.INFO_TRY_AGAIN_LATER
            }, drain = {})
        }.exceptionOrNull()
        val waited = SystemClock.elapsedRealtime() - start
        val message = failure?.message.orEmpty()
        assertTrue("waited $waited ms for a 300 ms limit", waited in 300L..5_000L)
        assertTrue(message, message.startsWith("invented.encoder gave no input buffer at frame 7"))
        assertTrue(message, message.endsWith("last dequeueInputBuffer=${MediaCodec.INFO_TRY_AGAIN_LATER}"))
    }

    @Test fun aSlowEncoderIsDrainedUntilItFreesABuffer() {
        val answers = ArrayDeque(listOf(-1, -1, 3))
        var drains = 0
        assertEquals(3, awaitCodecInput("invented.encoder", "end of stream", limitMs = 5_000L,
            dequeue = { answers.removeFirst() }, drain = { drains++ }))
        assertEquals(2, drains)
    }
}
