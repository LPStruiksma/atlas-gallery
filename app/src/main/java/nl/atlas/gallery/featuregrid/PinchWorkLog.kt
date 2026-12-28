package nl.atlas.gallery.featuregrid

import java.util.Locale

/**
 * What the main thread did for the pinch layers while [during] ran, by kind
 * (geometry, bitmaps, draw, pose), so a slow pinch in the speed test says where
 * its time went (#1912). Off, and free, outside [during].
 */
internal class PinchWorkLog {
    private class Kind { var count = 0; var total = 0L; var longest = 0L }
    private val kinds = LinkedHashMap<String, Kind>()

    suspend fun <T> during(block: suspend () -> T): T {
        val before = PinchCrossTiming.sink
        PinchCrossTiming.sink = { kind, wall, cpu ->
            before?.invoke(kind, wall, cpu)
            synchronized(kinds) {
                kinds.getOrPut(kind) { Kind() }.apply {
                    count++
                    total += wall
                    longest = maxOf(longest, wall)
                }
            }
        }
        try { return block() } finally { PinchCrossTiming.sink = before }
    }

    /** "pinch layers: draw 6x 21.4 ms (longest 9.8), …", the most expensive first; null when nothing ran. */
    fun summary(): String? = synchronized(kinds) {
        fun ms(nanos: Long) = String.format(Locale.US, "%.1f", nanos / 1e6)
        kinds.entries.sortedByDescending { it.value.total }
            .joinToString(", ") { (kind, k) -> "$kind ${k.count}x ${ms(k.total)} ms (longest ${ms(k.longest)})" }
            .ifEmpty { null }?.let { "pinch layers: $it" }
    }
}
