package nl.atlas.gallery.testkit

/**
 * Waits until no other thread is inside the app's stores. A page that is gone starts no new read,
 * but the one it had started still runs; closing the store under it fails whichever test is next.
 */
internal fun awaitStoreReaders(timeoutMillis: Long = 10_000) {
    val until = System.nanoTime() + timeoutMillis * 1_000_000
    while (true) {
        val reading = Thread.getAllStackTraces().filter { (thread, frames) ->
            thread !== Thread.currentThread() && frames.any { it.className.startsWith("nl.atlas.gallery.featurepersistence.") }
        }
        if (reading.isEmpty()) return
        check(System.nanoTime() < until) {
            "still reading: " + reading.entries.joinToString("\n") { (thread, frames) ->
                thread.name + "\n  " + frames.joinToString("\n  ")
            }
        }
        Thread.sleep(5)
    }
}
