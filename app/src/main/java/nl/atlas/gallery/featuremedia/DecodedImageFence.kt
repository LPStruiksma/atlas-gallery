package nl.atlas.gallery

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * PERF-KEY-1 (#1209): which pictures decoded earlier may still be shown.
 *
 * Grid tiles, viewer pages, covers and micro thumbnails of photos with a known
 * provider revision are keyed on [generation]. The number moves only when a
 * photo may have left the app's reach, and then the memory caches are emptied
 * too, whatever key a picture has:
 * - a live read of the grant shows less access than the read before it;
 * - all access is lost;
 * - a catalogue is published while Android shares hand-picked photos. The user
 *   can pick other photos without any permission bit changing, so each of
 *   those publications may be a new pick.
 *
 * A new photo, a favourite, a move or a cold start under the same access moves
 * nothing, so every unchanged photo keeps its decoded picture. (The key used to
 * carry the catalogue's publication counter, which threw all of them away on
 * every library change.) An edited file still gets its own key from its
 * provider version, generation, size and date.
 *
 * Emptying the caches is not enough by itself: a decode that started under the
 * old access can finish later and store its picture. It does so under the old
 * number, which nothing asks for again. (Pictures under Coil's own key, of a
 * photo without a known revision, a story or a just edited photo, lack that
 * second lock, as before: the next catalogue no longer lists a lost photo.)
 */
internal class DecodedImageFence {
    private val _generation = MutableStateFlow(0L)
    val generation: StateFlow<Long> = _generation.asStateFlow()

    /** The newest live read of the grant; null before the first one. */
    @Volatile var lastGrant: GalleryMediaGrant? = null
        private set
    private val caches = CopyOnWriteArrayList<() -> Unit>()

    /** Registers a memory cache of decoded photos; [clear] may run on any thread. */
    fun emptyOnLoss(clear: () -> Unit) { caches += clear }

    /** Called with every live read of Android's media grant, on any thread. */
    fun observe(grant: GalleryMediaGrant) {
        if (grant == lastGrant) return
        synchronized(this) {
            val previous = lastGrant
            lastGrant = grant
            if (previous != null && mayLosePhotos(previous, grant)) close()
        }
    }

    /** Called right before a catalogue read under [grant] is shown. */
    fun publishing(grant: GalleryMediaGrant) {
        observe(grant)
        if (grant.selectionScoped) synchronized(this) { close() }
    }

    private fun close() {
        _generation.value += 1L
        for (clear in caches) clear()
    }
}

/** One per process, like Coil's image loader and the micro thumbnails it guards. */
internal val decodedImageFence = DecodedImageFence()

/** True when a photo readable under [previous] may be unreadable under [current]. */
internal fun mayLosePhotos(previous: GalleryMediaGrant, current: GalleryMediaGrant): Boolean = when {
    !previous.hasAny || (current.images && current.videos) -> false
    // Hand-picked photos: which ones they were is not in the permission bits.
    previous.selectionScoped -> previous != current
    else -> (previous.images && !current.images) || (previous.videos && !current.videos)
}
