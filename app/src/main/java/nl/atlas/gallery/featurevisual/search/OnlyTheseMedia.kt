package nl.atlas.gallery.featurevisual.search

import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor

/**
 * FIND-2 (#181): the index as if it held only the media [keys] of one screen.
 * The engine then ranks inside that screen, so none of its items can fall
 * outside the result limit because the library has better ones elsewhere.
 *
 * The engine takes a short page for the last one: a page is therefore filled up
 * from the pages behind it. [current] stops that at a revoke, as the engine does
 * between its own pages.
 */
internal class OnlyTheseMedia(
    private val source: VisualVectorSource,
    private val keys: Set<String>,
    private val current: () -> Boolean
) : VisualVectorSource {
    override val modelVersion: String get() = source.modelVersion

    override fun page(after: VisualVectorCursor?, limit: Int): List<VisualIndexedVector> {
        val page = ArrayList<VisualIndexedVector>()
        var from = after
        while (current()) {
            val read = source.page(from, limit)
            for (row in read) {
                if (row.media.key !in keys) continue
                page += row
                if (page.size == limit) return page
            }
            if (read.size < limit) return page
            from = read.last().cursor
        }
        return emptyList()
    }

    override fun lookup(media: VisualMedia): FloatArray? = source.lookup(media)

    override fun isCurrent(): Boolean = source.isCurrent()
}
