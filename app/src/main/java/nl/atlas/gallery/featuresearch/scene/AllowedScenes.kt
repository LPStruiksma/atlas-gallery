package nl.atlas.gallery.featuresearch.scene

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.GalleryRowsByKey
import nl.atlas.gallery.featurevisual.store.VisualKeySet

/** The photos and videos one scene query may find, and the gallery's own row of each. */
interface AllowedScenes {
    /** Their keys in the visual index. */
    val keys: Set<String>

    /** The row [key] names; the first one when [keys] names it twice. */
    fun record(key: String): MediaRecord?
}

/** One key per record, kept for the query: what a small set or a test needs. */
internal class HashedAllowedScenes(
    records: List<MediaRecord>, checkpoint: () -> Unit, keyOf: (MediaRecord) -> String?
) : AllowedScenes {
    private val byKey = HashMap<String, MediaRecord>(records.size * 2).also { byKey ->
        records.forEachIndexed { index, record ->
            if ((index and 1023) == 0) checkpoint()
            keyOf(record)?.let { byKey.putIfAbsent(it, record) }
        }
    }
    override val keys: Set<String> get() = byKey.keys
    override fun record(key: String): MediaRecord? = byKey[key]
}

/**
 * #2322: the same answer without a key for every record. A key is a digest: making one for each of
 * 272k records took the first scene search on the owner's phone 10.5 s, and keeping them took 35 MB.
 * Here the question goes the other way: [library] knows which gallery row a key of the index names,
 * and [records] only has to say whether that row is among them, by volume, kind and MediaStore id.
 *
 * [library] tells rows by a part of the digest, so a hit still goes through the port's
 * authorizedUri, which compares the whole key and revision, before it is shown.
 */
internal class IndexedAllowedScenes(
    private val records: List<MediaRecord>,
    private val library: GalleryRowsByKey,
    checkpoint: () -> Unit,
    private val keyOf: (MediaRecord) -> String?
) : AllowedScenes {
    /** Open addressing: places in [records] plus one, 0 is free. */
    private val slots = IntArray(slotCount(records.size)).also { slots ->
        records.forEachIndexed { index, record ->
            if ((index and 4095) == 0) checkpoint()
            var slot = slotOf(record, slots.size)
            while (slots[slot] != 0) {
                if (same(records[slots[slot] - 1], record)) return@forEachIndexed
                slot = (slot + 1) and (slots.size - 1)
            }
            slots[slot] = index + 1
        }
    }

    private fun chosen(row: MediaRecord): MediaRecord? {
        var slot = slotOf(row, slots.size)
        while (slots[slot] != 0) {
            val record = records[slots[slot] - 1]
            if (same(record, row)) return record
            slot = (slot + 1) and (slots.size - 1)
        }
        return null
    }

    override fun record(key: String): MediaRecord? = library.row(key)?.let(::chosen)

    override val keys: Set<String> = object : AbstractSet<String>(), VisualKeySet {
        /** Of [records], also the few without a key in any index. */
        override val size: Int get() = records.size
        override fun holds(key: CharSequence): Boolean = library.row(key)?.let(::chosen) != null
        override fun contains(element: String): Boolean = holds(element)
        /** Makes the keys: only for a caller that really wants them all. */
        override fun iterator(): Iterator<String> = records.asSequence().mapNotNull(keyOf).iterator()
    }

    private companion object {
        fun same(a: MediaRecord, b: MediaRecord) =
            a.id == b.id && a.isVideo == b.isVideo && a.volumeName == b.volumeName

        /** At most half full. */
        fun slotCount(records: Int): Int {
            var size = 16
            while (size < records * 2) size = size shl 1
            return size
        }

        fun slotOf(record: MediaRecord, slots: Int): Int {
            // MediaStore ids follow each other; the multiplication spreads them.
            val mixed = (record.id * 2 + (if (record.isVideo) 1 else 0)) * -0x61c8864680b583ebL
            return (mixed ushr 40).toInt() and (slots - 1)
        }
    }
}
