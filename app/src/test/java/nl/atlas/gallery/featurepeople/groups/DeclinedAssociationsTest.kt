package nl.atlas.gallery.featurepeople.groups

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** PEOPLE-GROUPS-2 (#2548): a no is kept over a restart, for that person only. */
class DeclinedAssociationsTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "people/declined.txt")
    private val logged = ArrayList<String>()
    private fun open() = DeclinedAssociations(file) { what, _ -> logged += what }

    @Test fun aNoIsKeptUntilThePersonIsGone() {
        open().apply { add("cas", listOf("Rowing", "Université")); add("dee", listOf("Work")); add("eve", emptyList()) }
        assertEquals(setOf("rowing", "universite"), open().of("cas"))
        assertEquals(emptySet<String>(), open().of("eve"))
        open().follow(gone = setOf("cas", "nobody"), new = emptySet(), merged = null, undoId = null)
        assertEquals(emptySet<String>(), open().of("cas"))
        assertEquals(setOf("work"), open().of("dee"))
        assertTrue("$logged", logged.isEmpty())
    }

    @Test fun aNewNameUnderAKeyThatWasUsedBeforeStartsWithoutOne() {
        open().add("cas", listOf("Rowing"))
        open().follow(emptySet(), setOf("cas"), null, "name")
        assertEquals(emptySet<String>(), open().of("cas"))
    }

    /** Every step after a restart, as the Undo of People is there after one too. */
    @Test fun aNoGoesAlongInAMergeAndItsUndoGivesEverybodyTheirOwnBack() {
        open().apply { add("cas", listOf("Rowing")); add("dee", listOf("Work")) }
        open().follow(setOf("cas"), emptySet(), PersonGroupLifecycle.Merge("cas", "dee"), "merge")
        assertEquals(emptySet<String>(), open().of("cas"))
        assertEquals("the same person, so the same answer", setOf("rowing", "work"), open().of("dee"))
        open().add("dee", listOf("Family"))

        open().undo("another change", setOf("cas", "dee"))
        assertEquals(emptySet<String>(), open().of("cas"))
        open().undo("merge", setOf("cas", "dee"))
        assertEquals(setOf("rowing"), open().of("cas"))
        assertEquals("with what was said since", setOf("family", "work"), open().of("dee"))
        open().add("cas", listOf("Work"))
        open().undo("merge", setOf("cas", "dee"))
        assertEquals("once", setOf("rowing", "work"), open().of("cas"))
        assertTrue("$logged", logged.isEmpty())
    }

    @Test fun aNameTakenAwayAndGivenBackKeepsItsNo() {
        open().add("cas", listOf("Rowing"))
        open().follow(setOf("cas"), emptySet(), null, "remove")
        assertEquals(emptySet<String>(), open().of("cas"))
        open().undo("remove", setOf("cas"))
        assertEquals(setOf("rowing"), open().of("cas"))
    }

    @Test fun aFileThatCannotBeReadIsSaidAndStartsAgain() {
        file.parentFile!!.mkdirs()
        file.writeText("something else\n")
        val declined = open()
        assertEquals(emptySet<String>(), declined.of("cas"))
        assertEquals(1, logged.size)
        declined.add("cas", listOf("Rowing"))
        assertEquals(setOf("rowing"), open().of("cas"))
    }
}
