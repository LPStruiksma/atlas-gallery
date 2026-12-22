package nl.atlas.gallery.featurepersistence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** HIDE-1 (#585): the live set a recreated screen starts from never goes back to a stale read. */
class HiddenLiveSetTest {
    @Test fun unknownUntilARead() {
        val live = HiddenLiveSet()
        assertNull(live.keys.value)
        live.seedFromDisk(null)
        assertNull(live.keys.value)
        live.seedFromDisk(setOf("external/1"))
        assertEquals(setOf("external/1"), live.keys.value)
    }

    @Test fun hideThenRecreateKeepsTheItemHidden() {
        val live = HiddenLiveSet()
        live.seedFromDisk(setOf("external/A")) // cold-start prefetch {A}
        live.committed(setOf("external/A", "external/B")) // user hides B
        // Recreation: a new composition seeds from the live set, and a late disk
        // read (possibly taken before the commit) must not replace it.
        live.seedFromDisk(setOf("external/A"))
        assertEquals(setOf("external/A", "external/B"), live.keys.value)
    }

    @Test fun unhideThenRecreateKeepsTheItemVisible() {
        val live = HiddenLiveSet()
        live.seedFromDisk(setOf("external/A", "external/B"))
        live.committed(setOf("external/A"))
        live.seedFromDisk(setOf("external/A", "external/B"))
        assertEquals(setOf("external/A"), live.keys.value)
    }
}
