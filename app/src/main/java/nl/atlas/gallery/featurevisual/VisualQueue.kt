package nl.atlas.gallery.featurevisual

import java.util.BitSet
import nl.atlas.gallery.featurevisual.store.VisualMedia

/**
 * #2608: what the visual scan still has to do, as places in the library its
 * catalogue was made from (place 0 is the newest item), at two bits an item.
 *
 * The store keeps its queue in the order of a digest. Read from the front, 64
 * at a time, the videos a step left for later stayed in front of it until they
 * filled the 64, and from then on a step did one photo instead of eight. Here
 * a video that is met steps aside, so a step finds the photos behind it.
 *
 * - The newest photos first. One video alone, only when no photo waits (VS-V2).
 * - What was tried leaves the list, whatever came of it. Once nothing waits,
 *   the store's queue is read again, so an item that held its step gets its
 *   next turn after all the others.
 * - Never authority: the host resolves each item through its current grant,
 *   and the store claims only what it still has queued.
 */
class VisualQueue {
    enum class Read { READY, /** The guard said no; the next read goes on here. */ STOPPED,
        /** The epoch is no longer active. */ GONE }

    private val waiting = BitSet()
    /** Met before a photo that waits; they have left [waiting]. */
    private val videos = BitSet()
    private var reading = false
    private var after: VisualMedia? = null

    /**
     * Nothing while something waits. Otherwise the whole queue, in pages:
     * [page] gives the items after one, none at the end and null when the
     * epoch is gone; [placeOf] is negative for what the library does not have.
     */
    @Synchronized fun read(
        canContinue: () -> Boolean,
        page: (after: VisualMedia?) -> List<VisualMedia>?,
        placeOf: (VisualMedia) -> Int
    ): Read {
        if (!reading) {
            if (!waiting.isEmpty || !videos.isEmpty) return Read.READY
            reading = true
            after = null
        }
        while (true) {
            if (!canContinue()) return Read.STOPPED
            val items = page(after) ?: return Read.GONE
            if (items.isEmpty()) {
                reading = false
                return Read.READY
            }
            for (item in items) {
                val place = placeOf(item)
                if (place >= 0) waiting.set(place)
            }
            after = items.last()
        }
    }

    /** Up to [limit] photos, or one video when no photo waits. They stay until [remove]. */
    @Synchronized fun next(limit: Int, isVideo: (place: Int) -> Boolean): List<Int> {
        require(limit >= 1)
        val photos = ArrayList<Int>(limit)
        var place = waiting.nextSetBit(0)
        while (place >= 0 && photos.size < limit) {
            if (isVideo(place)) {
                waiting.clear(place)
                videos.set(place)
            } else photos += place
            place = waiting.nextSetBit(place + 1)
        }
        if (photos.isNotEmpty()) return photos
        val video = videos.nextSetBit(0)
        return if (video < 0) emptyList() else listOf(video)
    }

    @Synchronized fun remove(places: Collection<Int>) {
        for (place in places) {
            waiting.clear(place)
            videos.clear(place)
        }
    }
}
