package nl.atlas.gallery.featuresearch.scene

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #2322: a record's index key is computed once per record object, not once per query. */
class SceneMediaKeysTest {
    private fun record(id: Long) = MediaRecord(id, "content://media/external_primary/images/media/$id",
        "synthetic-$id.jpg", "DCIM/", 1L, 1L, false)

    @Test fun keyIsComputedOncePerRecordAndNoKeyIsRememberedToo() {
        var calls = 0
        val keys = SceneMediaKeys({ r -> calls++; if (r.id % 2L == 0L) null else "key-${r.id}" })
        val records = (1L..10L).map(::record)
        repeat(3) { records.forEach { keys.keyOf(it) } }
        assertEquals(10, calls)
        assertEquals("key-3", keys.keyOf(records[2]))
        assertNull(keys.keyOf(records[1]))
    }

    @Test fun aChangedPhotoIsANewRecordAndGetsItsOwnKey() {
        var calls = 0
        val keys = SceneMediaKeys({ r -> calls++; "key-${r.id}-${r.sizeBytes}" })
        keys.keyOf(record(1))
        val changed = MediaRecord(1, "content://media/external_primary/images/media/1", "synthetic-1.jpg", "DCIM/", 2L, 1L, false)
        assertEquals("key-1-2", keys.keyOf(changed))
        assertEquals(2, calls)
    }

    @Test fun boundedSoOldLibrariesDoNotPileUp() {
        val keys = SceneMediaKeys({ "k" }, maxRecords = 100)
        (1L..250L).forEach { keys.keyOf(record(it)) }
        assertEquals(true, keys.size() <= 100)
        keys.clear()
        assertEquals(0, keys.size())
    }
}
