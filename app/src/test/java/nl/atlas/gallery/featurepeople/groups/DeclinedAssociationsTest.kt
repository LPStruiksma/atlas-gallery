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
        open().forget(setOf("cas", "nobody"))
        assertEquals(emptySet<String>(), open().of("cas"))
        assertEquals(setOf("work"), open().of("dee"))
        assertTrue("$logged", logged.isEmpty())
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
