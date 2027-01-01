package nl.atlas.gallery.testkit

/**
 * Waits until no other thread is inside the app's stores. A page that is gone starts no new read,
 * but the one it had started still runs; closing the store under it fails whichever test is next.
 * That one may still be on its way to the store, so one quiet look is not enough.
 * A read that is still in the People host counts too: its next step is the store.
 */
internal fun awaitStoreReaders(timeoutMillis: Long = 10_000) {
    val until = System.nanoTime() + timeoutMillis * 1_000_000
    var quiet = 0
    while (true) {
        val reading = Thread.getAllStackTraces().filter { (thread, frames) ->
            thread !== Thread.currentThread() && frames.any { frame -> READERS.any(frame.className::startsWith) }
        }
        if (reading.isEmpty()) {
            if (++quiet == 10) return
            Thread.sleep(5)
            continue
        }
        quiet = 0
        check(System.nanoTime() < until) {
            "still reading: " + reading.entries.joinToString("\n") { (thread, frames) ->
                thread.name + "\n  " + frames.joinToString("\n  ")
            }
        }
        Thread.sleep(5)
    }
}

private val READERS = listOf("nl.atlas.gallery.featurepersistence.", "nl.atlas.gallery.PeopleDiscoveryHost")
