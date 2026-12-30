package nl.atlas.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One flat table of existing record references. No URI keys or per-entry objects. */
internal class MediaMembershipIndex(
    private val source: List<MediaRecord>,
    checkpoint: () -> Unit = {}
) {
    private val slots = arrayOfNulls<MediaRecord>(source.size + source.size / 2 + 1)
    val slotCount: Int get() = slots.size

    // Spread consecutive decimal suffixes before linear probing.
    private fun start(hash: Int): Int {
        val mixed = hash * -1640531527
        return ((mixed xor (mixed ushr 16)) and Int.MAX_VALUE) % slots.size
    }

    private fun next(slot: Int) = if (slot == slots.lastIndex) 0 else slot + 1

    init {
        source.forEachIndexed { index, record ->
            if (index and 511 == 0) checkpoint()
            var slot = start(record.uriHashCodeWithoutAllocation())
            while (true) {
                val prior = slots[slot]
                if (prior == null) {
                    slots[slot] = record
                    break
                }
                // Keep the first match, plus the first still if a video came first.
                if ((!prior.isVideo || record.isVideo) && prior.hasSameUri(record)) break
                slot = next(slot)
            }
        }
    }

    fun currentOrNull(items: List<MediaRecord>) = takeIf { source === items }

    fun firstWithUri(uri: String, stillOnly: Boolean = false): MediaRecord? {
        val address = MediaAddress(uri)
        var slot = start(uri.hashCode())
        while (true) {
            val record = slots[slot] ?: return null
            if ((!stillOnly || !record.isVideo) && record.hasUri(address)) return record
            slot = next(slot)
        }
    }

    fun holdsUri(uri: String) = firstWithUri(uri) != null
}

internal fun membershipSources(library: List<MediaRecord>, selection: List<MediaRecord>?) =
    if (selection == null || selection === library) listOf(library) else listOf(library, selection)

internal suspend fun buildMediaMembership(source: List<MediaRecord>) = withContext(Dispatchers.Default) {
    MediaMembershipIndex(source) { ensureActive() }
}
