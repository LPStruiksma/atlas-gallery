package nl.atlas.gallery.featuremedia

import java.io.File

/**
 * #1229: under which access the copies on disk were made, kept beside them. Access to photos or to
 * videos can be taken away while Atlas is not running; the copies made under it are then still
 * there at the next start, and the grant alone does not show that it is narrower than before.
 *
 * Empty files, one per kind, so a start with full access costs two looks and no read. A third one
 * stands from the moment the copies have to go until they are gone: a process that ends in between
 * empties the folders before it reads from them, also when access is back by then.
 */
internal class KeptCopiesAccess(folder: File, private val stores: List<File>) {
    private val photos = File(folder, "atlas-copies-photos")
    private val videos = File(folder, "atlas-copies-videos")
    private val emptying = File(folder, "atlas-copies-emptying")

    private var noted = UNREAD
    private var granted = 0
    private var asked = 0
    private var done = 0

    /**
     * Called with every read of the grant, as [PHOTOS] and [VIDEOS]. Something else than 0 when the
     * copies may show what is out of reach now: empty the stores and hand it to [emptied].
     */
    @Synchronized fun observe(kinds: Int): Int {
        val first = noted == UNREAD
        if (!first && kinds == granted) return 0
        var lost = false
        if (first) {
            noted = (if (photos.exists()) PHOTOS else 0) or (if (videos.exists()) VIDEOS else 0)
            // Copies of a version that did not note this may be of both.
            if (noted == 0 && stores.any { it.exists() }) noted = PHOTOS or VIDEOS
            lost = emptying.exists()
        }
        granted = kinds
        if (lost || noted and kinds.inv() != 0) {
            write(emptying, true)
            return ++asked
        }
        if (asked == done) note()
        return 0
    }

    /** The stores were emptied after [observe] had asked for it. */
    @Synchronized fun emptied(ticket: Int) {
        if (ticket != asked) return
        note()
        write(emptying, false)
        done = asked
    }

    private fun note() {
        write(photos, granted and PHOTOS != 0)
        write(videos, granted and VIDEOS != 0)
        noted = granted
    }

    private fun write(mark: File, there: Boolean) {
        if (there) runCatching { mark.createNewFile() } else mark.delete()
    }

    companion object {
        const val PHOTOS = 1
        const val VIDEOS = 2
        private const val UNREAD = -1
    }
}
