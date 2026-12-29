package nl.atlas.gallery.testkit

import android.media.MediaCodec
import android.os.SystemClock

/**
 * The next free input buffer of a test clip encoder. The emulator's software
 * encoder sometimes never hands one out; an unlimited loop then holds the whole
 * shard until the job limit (#2248). After [limitMs] this fails the test and
 * says which codec stopped, where, and what its last answer was.
 *
 * [at] names the place in the clip. [drain] takes finished output between tries,
 * so an encoder that only waits for that can go on.
 */
internal fun MediaCodec.awaitInputBuffer(
    at: String, limitMs: Long = ENCODER_INPUT_LIMIT_MS, drain: () -> Unit
): Int = awaitCodecInput(name, at, limitMs, ::dequeueInputBuffer, drain)

/** [awaitInputBuffer] without a real codec, so a stall can be tested. */
internal fun awaitCodecInput(
    codec: String, at: String, limitMs: Long, dequeue: (Long) -> Int, drain: () -> Unit
): Int {
    val start = SystemClock.elapsedRealtime()
    while (true) {
        val slot = dequeue(100_000L)
        if (slot >= 0) return slot
        val waited = SystemClock.elapsedRealtime() - start
        check(waited < limitMs) {
            "$codec gave no input buffer at $at: waited $waited ms (limit $limitMs ms), " +
                "last dequeueInputBuffer=$slot"
        }
        drain()
    }
}

private const val ENCODER_INPUT_LIMIT_MS = 30_000L
