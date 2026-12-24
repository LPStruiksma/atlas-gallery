package nl.atlas.gallery.featuremedia

import androidx.compose.runtime.withFrameNanos

/**
 * #2323: spreads the change from micro to sharp over a few frames. While a grid flings fast its
 * tiles hold back their sharp layer. When it slows down they all asked for it in one frame: a
 * whole screen of image requests composed and started at once, 36 tiles at four columns and over
 * a hundred at seven, at the moment the eye starts to follow the photos.
 *
 * Main thread only, like the composition that waits here.
 */
internal object SharpTurns {
    /** At least this many tiles per frame, and an eighth of those that wait: a full screen takes 9 to 17 frames. */
    private const val PER_FRAME = 4
    private const val PART = 8

    private var frame = Long.MIN_VALUE
    private var left = 0
    private var waiting = 0

    /** Returns when it is this tile's turn, in the order they came. Cancellable. */
    suspend fun await() {
        waiting++
        try {
            while (true) {
                val now = withFrameNanos { it }
                if (now != frame) {
                    frame = now
                    left = turnsPerFrame(waiting)
                }
                if (left > 0) {
                    left--
                    return
                }
            }
        } finally {
            waiting--
        }
    }

    internal fun turnsPerFrame(waiting: Int): Int = maxOf(PER_FRAME, (waiting + PART - 1) / PART)
}
