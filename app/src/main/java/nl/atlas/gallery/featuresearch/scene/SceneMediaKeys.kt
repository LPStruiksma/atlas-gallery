package nl.atlas.gallery.featuresearch.scene

import java.util.IdentityHashMap
import nl.atlas.gallery.MediaRecord

/**
 * #2322: canonical index keys of library records, kept between scene queries.
 * Every query needs the key of every allowed record (all 272k on the owner's
 * phone), and computing one parses its URI and hashes it, about 18 µs: 4.9 s
 * per query. A [MediaRecord] is immutable and the library scan reuses the same
 * record objects while a photo is unchanged, so a key is stored per record
 * object: a library refresh with the same photos keeps them all, and a changed
 * photo is a new record that gets a new key.
 *
 * Used for [AppSceneSearchPort]'s one projection only, so keys of different
 * projections never mix. Bounded: past [MAX_RECORDS] it starts again, so old
 * record objects from earlier libraries cannot pile up.
 */
internal class SceneMediaKeys(
    private val compute: (MediaRecord) -> String?,
    private val maxRecords: Int = MAX_RECORDS
) {
    private val keys = IdentityHashMap<MediaRecord, String>()

    fun keyOf(record: MediaRecord): String? {
        synchronized(keys) { keys[record] }?.let { return it.takeUnless { it === NO_KEY } }
        val key = compute(record)
        synchronized(keys) {
            if (keys.size >= maxRecords) keys.clear()
            keys[record] = key ?: NO_KEY
        }
        return key
    }

    fun clear() = synchronized(keys) { keys.clear() }

    internal fun size(): Int = synchronized(keys) { keys.size }

    companion object {
        const val MAX_RECORDS = 600_000
        // Marks "this record has no durable key"; compared by identity only.
        private val NO_KEY = String(CharArray(0))
    }
}
