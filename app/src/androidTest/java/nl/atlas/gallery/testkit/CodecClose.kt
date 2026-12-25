package nl.atlas.gallery.testkit

import android.media.MediaCodec
import android.media.MediaMuxer
import android.util.Log
import kotlin.concurrent.thread

/**
 * Closes a test clip and the encoder that made it. The file is complete once the
 * muxer has stopped, so a muxer that cannot stop still fails the test. The
 * encoder is let go of either way.
 */
internal fun closeTestClip(
    muxer: MediaMuxer, muxerStarted: Boolean, encoder: MediaCodec, encoderStarted: Boolean
) {
    try {
        try {
            if (muxerStarted) muxer.stop()
        } finally {
            muxer.release()
        }
    } finally {
        encoder.stopAndRelease(encoderStarted)
    }
}

/**
 * Stops and releases a test clip encoder. The emulator's software encoder sometimes
 * does not stop in time (#2369). That says nothing about the clip or the app, so it
 * is logged and does not fail the test. The release always happens here: an encoder
 * left to the garbage collector takes over 10 s there, and Android then ends the
 * process with every remaining test of the shard.
 */
internal fun MediaCodec.stopAndRelease(started: Boolean) {
    val codec = name
    closeCodec(codec, stop = { if (started) stop() }, release = ::release)
}

/** [stopAndRelease] without a real codec, so a stuck one can be tested. */
internal fun closeCodec(
    codec: String, limitMs: Long = ENCODER_RELEASE_LIMIT_MS, stop: () -> Unit, release: () -> Unit
) {
    runCatching(stop).onFailure { Log.w(BASELINE_LOG_TAG, "$codec did not stop (#2369)", it) }
    // On its own thread: that keeps a stuck codec referenced, so the garbage collector
    // never gets to it, while the test goes on.
    val releasing = thread(isDaemon = true, name = "release $codec") {
        runCatching(release).onFailure { Log.w(BASELINE_LOG_TAG, "$codec was not released (#2369)", it) }
    }
    releasing.join(limitMs)
    if (releasing.isAlive) {
        Log.w(BASELINE_LOG_TAG, "$codec is still being released after $limitMs ms (#2369); the test goes on")
    }
}

private const val ENCODER_RELEASE_LIMIT_MS = 30_000L
