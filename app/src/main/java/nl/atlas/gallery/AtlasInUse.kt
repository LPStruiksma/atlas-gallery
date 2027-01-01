package nl.atlas.gallery

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether someone is using Atlas right now. Background work that can wait asks this between two
 * items and stops for as long as it is true.
 *
 * On the owner's phone the face and scene scan ran beside everything done in the app while it was
 * charging: about every timed action took twice as long and the photo viewer missed its frames
 * (speed test of 0.49.15 against 0.48.5).
 *
 * "In use" is a touch, a key, a letter typed in a search, a dialog opening or closing, or Atlas
 * coming to the screen, less than [QUIET_MS] ago. A phone that lies on its charger with Atlas open
 * is not in use, and neither is one where Atlas left the screen.
 */
internal object AtlasInUse {
    /** Long enough to look at a photo and swipe on without the scan starting in between. */
    const val QUIET_MS = 10_000L

    private const val NEVER = Long.MIN_VALUE

    @Volatile private var lastUseMs = NEVER
    private val waiting = AtomicInteger()

    /** The user did something just now. Cheap: called for every movement of a finger. */
    fun touched(nowMs: Long = SystemClock.elapsedRealtime()) { lastUseMs = nowMs }

    /** Atlas left the screen. */
    fun left() { lastUseMs = NEVER }

    fun now(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        if (waiting.get() > 0) return true
        val last = lastUseMs
        return last != NEVER && nowMs - last < QUIET_MS
    }

    /** [block] is something a person waits for, however long it takes. */
    suspend fun <T> during(block: suspend () -> T): T {
        waiting.incrementAndGet()
        try {
            return block()
        } finally {
            waiting.decrementAndGet()
        }
    }
}
