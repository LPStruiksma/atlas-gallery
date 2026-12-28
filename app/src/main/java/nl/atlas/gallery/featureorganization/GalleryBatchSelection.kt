package nl.atlas.gallery.featureorganization

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord

/**
 * Host-owned multi-selection, bound to ONE immutable gallery list reference and
 * ONE permission publication epoch. It lives only in memory (never saved state,
 * never a file) and holds only the selected media keys. A new list, grant or
 * epoch makes it stale, and the bar then fails closed ("select again").
 */
class GalleryBatchSelection private constructor(
    val source: List<MediaRecord>,
    val epoch: Long,
    val uris: Set<String>
) {
    val count: Int get() = uris.size

    fun contains(media: MediaRecord): Boolean = media.uri in uris

    /** O(1): reference identity and epoch, never a 150k structural equals. */
    fun isCurrentFor(current: List<MediaRecord>, currentEpoch: Long, accessOk: Boolean): Boolean =
        accessOk && source === current && epoch == currentEpoch

    /** Removing the last item ends selection mode (null). */
    fun toggled(media: MediaRecord): GalleryBatchSelection? {
        if (media.uri.isBlank()) return this
        val next = if (media.uri in uris) uris - media.uri else uris + media.uri
        return if (next.isEmpty()) null else GalleryBatchSelection(source, epoch, next)
    }

    fun uiState(
        current: List<MediaRecord>,
        currentEpoch: Long,
        accessOk: Boolean,
        operating: Boolean
    ): BatchSelectionUiState = BatchSelectionUiState(
        selectedCount = uris.size,
        eligibleCount = current.size,
        sourceCurrent = isCurrentFor(current, currentEpoch, accessOk),
        isOperating = operating,
        mode = BatchSelectionMode.LIBRARY
    )

    /**
     * Samsung Photos selection (#556): a drag, a date header or "All" replaces
     * the whole set. Unlike [toggled], an empty set keeps selection mode open
     * ("Select items"); only Back or the scope changing ends it.
     */
    fun replaced(next: Set<String>): GalleryBatchSelection = when {
        next === uris -> this
        // PERF-31 (#332): drag and select-all results are immutable and
        // blank-free by construction. Adopt them as they are: no O(selection)
        // equals or copy on every drag step.
        next is SelectionOverlay || next is PositionKeySet ->
            GalleryBatchSelection(source, epoch, next)
        next == uris -> this
        else -> GalleryBatchSelection(source, epoch, next.filterTo(HashSet()) { it.isNotBlank() })
    }

    /**
     * Samsung GRID:S4: after a library reload of the same view, keep only the
     * URIs still present in the newly published [current] list (one pass,
     * worker side). An empty result keeps selection mode open.
     */
    fun rebasedOnto(
        current: List<MediaRecord>,
        currentEpoch: Long,
        cancellationCheckpoint: () -> Unit = {}
    ): GalleryBatchSelection {
        val kept = HashSet<String>(uris.size * 2)
        current.forEachIndexed { index, media ->
            if ((index and 511) == 0) cancellationCheckpoint()
            if (media.uri in uris) kept.add(media.uri)
        }
        return GalleryBatchSelection(current, currentEpoch, kept)
    }

    /**
     * #1196: what stays selected when a batch ends, only ever a subset of this
     * selection. Worker side: one pass over [remaining]. Null when nothing is left.
     */
    fun narrowedTo(remaining: Collection<String>): GalleryBatchSelection? {
        val kept = remaining.filterTo(HashSet(remaining.size * 2)) { it in uris }
        return if (kept.isEmpty()) null else GalleryBatchSelection(source, epoch, kept)
    }

    /** The same choice on another list of the same page; nothing is checked, so [rebasedOnto] has to follow. */
    internal fun movedTo(other: List<MediaRecord>, otherEpoch: Long): GalleryBatchSelection =
        GalleryBatchSelection(other, otherEpoch, uris)

    /**
     * #2317: the same choice on the newest library, without the photos that are gone, for an action that is
     * tapped before the page has brought its selection over. [newest] is asked again after each pass, so
     * what comes back never belongs to a library that was replaced meanwhile.
     */
    internal suspend fun onNewest(newest: () -> Pair<List<MediaRecord>, Long>): GalleryBatchSelection {
        while (true) {
            val (items, now) = newest()
            val moved = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                rebasedOnto(items, now) { worker.ensureActive() }
            }
            val (after, epochAfter) = newest()
            if (after === items && epochAfter == now) return moved
        }
    }

    /** Tap in Photos selection mode: toggles one item and never leaves the mode. */
    fun toggledKeepingMode(media: MediaRecord): GalleryBatchSelection {
        if (media.uri.isBlank()) return this
        return GalleryBatchSelection(source, epoch,
            if (media.uri in uris) uris - media.uri else uris + media.uri)
    }

    companion object {
        /** Explicit empty-mode restoration after a previously verified save. */
        internal fun empty(source: List<MediaRecord>, epoch: Long): GalleryBatchSelection? =
            if (epoch < 0L) null else GalleryBatchSelection(source, epoch, emptySet())

        /** Starts from a full set (a long-press drag). Empty or blank-only sets do not start. */
        fun of(source: List<MediaRecord>, epoch: Long, selected: Set<String>): GalleryBatchSelection? {
            val clean = selected.filterTo(HashSet()) { it.isNotBlank() }
            return if (source.isEmpty() || clean.isEmpty() || epoch < 0L) null
            else GalleryBatchSelection(source, epoch, clean)
        }

        /** A long press starts selection with exactly that item. */
        fun start(source: List<MediaRecord>, epoch: Long, first: MediaRecord): GalleryBatchSelection? =
            if (source.isEmpty() || first.uri.isBlank() || epoch < 0L) null
            else GalleryBatchSelection(source, epoch, setOf(first.uri))
    }
}

/**
 * Worker-side resolution right before an operation: one pass over the current
 * list, records returned in gallery order. Fails closed (null) when the list is
 * not the selection's own source or any selected item is no longer in it.
 */
fun resolveBatchSelection(
    selection: GalleryBatchSelection,
    current: List<MediaRecord>,
    cancellationCheckpoint: () -> Unit = {}
): List<MediaRecord>? {
    if (selection.source !== current || selection.uris.isEmpty()) return null
    val found = HashSet<String>(selection.uris.size * 2)
    val out = ArrayList<MediaRecord>(selection.uris.size)
    current.forEachIndexed { index, media ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (media.uri in selection.uris && found.add(media.uri)) out.add(media)
    }
    return if (found.size == selection.uris.size) out else null
}
