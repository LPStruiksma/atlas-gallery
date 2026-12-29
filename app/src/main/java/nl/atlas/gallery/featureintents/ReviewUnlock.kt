package nl.atlas.gallery.featureintents

import kotlinx.coroutines.delay

/**
 * Asks Android to open the lock screen for a review that may not be shown above it.
 *
 * ATLAS has just given up its place above the lock screen, and Android can take the request while
 * it is still moving ATLAS away. It then waits up to three seconds for a page that is no longer
 * drawn, gives up, and tells nobody (#2464): the lock screen stays. So when the phone is still
 * locked after that, ATLAS asks again.
 *
 * Only a swipe lock is asked again. With a PIN, pattern or password the first request opens the
 * page to type it on, and a second one could clear what the person is typing.
 */
internal object ReviewUnlock {
    /** Just past the three seconds that Android itself waits. */
    const val ASK_AGAIN_MILLIS = 3_500L
    const val MOST_REQUESTS = 3

    suspend fun ask(
        locked: () -> Boolean,
        needsCredential: () -> Boolean,
        screenOn: () -> Boolean,
        request: (attempt: Int) -> Unit
    ) {
        for (attempt in 1..MOST_REQUESTS) {
            if (!locked()) return
            // Someone who switched the screen off since then has locked the phone on purpose.
            if (attempt > 1 && (needsCredential() || !screenOn())) return
            request(attempt)
            if (attempt < MOST_REQUESTS) delay(ASK_AGAIN_MILLIS)
        }
    }
}
