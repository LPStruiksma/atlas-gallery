package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord

/**
 * The first photo in view and where its top is, for the rows a list stood at ([row], [offset]).
 * Its row number alone means other photos once the phone is turned or the library has changed.
 * Holds no address of the photo: this goes into the saved state of the screen.
 */
internal data class RowsMark(
    val mediaId: Long,
    val uriHash: Int,
    /** Its place in the library then; the nearest one left when the photo itself is gone. */
    val mediaIndex: Int,
    /** Part of the photo above the line, or minus the pixels of its day heading below it. */
    val part: Float,
    val row: Int,
    val offset: Int
) {
    fun offsetIn(row: RatioRow): Int =
        if (part < 0f) (row.headerPx + part).roundToInt().coerceAtLeast(0)
        else (row.headerPx + part * row.heightPx).roundToInt().coerceAtMost(row.headerPx + row.heightPx - 1)

    /** Where the photo is in [items] now. Off the main thread. */
    suspend fun findIn(items: List<MediaRecord>): Int? = withContext(Dispatchers.Default) {
        fun same(media: MediaRecord) = media.id == mediaId && media.uriHashCodeWithoutAllocation() == uriHash
        if (items.isEmpty()) return@withContext null
        if (items.getOrNull(mediaIndex)?.let(::same) == true) return@withContext mediaIndex
        for (i in items.indices) {
            if ((i and 511) == 0) ensureActive()
            if (same(items[i])) return@withContext i
        }
        mediaIndex.coerceIn(0, items.lastIndex)
    }
}

/**
 * Keeps the place of real-shape rows as a photo (#1641) while the rows themselves are planned
 * anew: after a rotation, another window width or a changed library. Nothing runs per scroll
 * frame; the place is read from [state] when it is needed.
 */
internal class RowsPlace(private val state: LazyListState, private var kept: RowsMark? = null) {
    private var rows: RatioLayout? = null
    private var items: List<MediaRecord> = emptyList()
    private var keptFor: RatioLayout? = null

    /** These rows are on screen now. */
    fun shown(layout: RatioLayout, media: List<MediaRecord>) {
        if (rows === layout) return
        rows = layout
        items = media
        if (keptFor !== layout) kept = null
    }

    /** The rows left the screen: keep the photo, not the plan. */
    fun gone() {
        kept = mark()
        keptFor = null
        rows = null
        items = emptyList()
    }

    /** The first photo in view; null at the very top, which stays the top. */
    fun mark(): RowsMark? {
        val row = state.firstVisibleItemIndex
        val offset = state.firstVisibleItemScrollOffset
        if (row == 0 && offset == 0) return null
        // Not scrolled since: still the same photo, so turning the phone back returns to it.
        kept?.takeIf { keptFor === rows && it.row == row && it.offset == offset }?.let { return it }
        val shown = rows?.rows?.getOrNull(row) ?: return null
        val media = items.getOrNull(shown.firstMediaIndex) ?: return null
        val into = offset - shown.headerPx
        return RowsMark(media.id, media.uriHashCodeWithoutAllocation(), shown.firstMediaIndex,
            if (into < 0) into.toFloat() else into.toFloat() / shown.heightPx, row, offset)
    }

    /** Opens [layout] with [mark]'s photo, now number [index], where it was. */
    fun open(layout: RatioLayout, mark: RowsMark, index: Int) {
        val row = layout.rowIndexOf(index)
        val offset = mark.offsetIn(layout.rows[row])
        kept = mark.copy(row = row, offset = offset)
        keptFor = layout
        state.requestScrollToItem(row, offset)
    }

    companion object {
        fun saver(state: LazyListState) = Saver<RowsPlace, ArrayList<Any>>(
            save = { place ->
                place.mark()?.let { arrayListOf(it.mediaId, it.uriHash, it.mediaIndex, it.part, it.row, it.offset) }
            },
            restore = { (id, hash, index, part, row, offset) ->
                RowsPlace(state, RowsMark(id as Long, hash as Int, index as Int, part as Float, row as Int, offset as Int))
            })

        private operator fun <T> List<T>.component6(): T = this[5]
    }
}

/** The place of the rows that scroll with [state]; outlives them and the Activity. */
@Composable
internal fun rememberRowsPlace(state: LazyListState): RowsPlace =
    rememberSaveable(state, saver = remember(state) { RowsPlace.saver(state) }) { RowsPlace(state) }

/** Pictures and an open album scroll on their own, and so keep their own place. */
@Composable
internal fun rememberRowsPlace(pictures: LazyListState, album: LazyListState, inPictures: Boolean): RowsPlace {
    val ofPictures = rememberRowsPlace(pictures)
    val ofAlbum = rememberRowsPlace(album)
    return if (inPictures) ofPictures else ofAlbum
}
