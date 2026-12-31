package nl.atlas.gallery.featurepeople.groups

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #1756: the file, the screens and the changes in People stay together. */
class PersonGroupHolderTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "people/person-groups-v1.txt") }
    private val logged = ArrayList<Throwable>()
    private val everybody = setOf("ann", "ben", "cas")
    private val mother = PersonGroups("Mother", setOf("Family"))
    private val friend = PersonGroups("Friend", setOf("Rowing"))

    /** As after a restart of the app. */
    private fun holder() = PersonGroupHolder(PersonGroupFileStore(file)) { _, error -> logged += error }.also { it.load() }
    private fun PersonGroupHolder.now() = (state.value as PersonGroupsRead.Ready).groups.members
    private fun PersonGroupHolder.set(person: String, to: PersonGroups, from: PersonGroups = PersonGroups()) =
        (edit(person, from, to, everybody) as PersonGroupsEdit.Saved).change

    @Test fun whatIsSavedIsThereAfterARestartAndUndoGivesBackWhatWasThere() {
        assertEquals(PersonGroupsRead.NotYet, PersonGroupHolder(PersonGroupFileStore(file)).state.value)
        val holder = holder()
        holder.set("ann", friend)
        val change = checkNotNull(holder.set("ann", mother, from = friend))
        assertEquals(mapOf("ann" to mother), holder().now())
        assertEquals(PersonGroupsEdit.Saved(null), holder.undo(change, everybody))
        assertEquals(mapOf("ann" to friend), holder.now())
        assertEquals(mapOf("ann" to friend), holder().now())
        assertEquals("nothing different is no change", null, holder.set("ann", friend, from = friend))
    }

    @Test fun aSaveFromAnOldSheetOrForSomebodyWhoIsGoneIsRefused() {
        val holder = holder()
        val change = checkNotNull(holder.set("ann", friend))
        for (refused in listOf(holder.edit("ann", PersonGroups(), mother, everybody), holder.edit("ann", friend, mother, setOf("ben"))))
            assertEquals(PersonGroupsEdit.CHANGED, (refused as PersonGroupsEdit.Refused).code)
        holder.set("ann", mother, from = friend)
        assertEquals("a later edit stays", PersonGroupsEdit.CHANGED, (holder.undo(change, everybody) as PersonGroupsEdit.Refused).code)
        assertEquals(mapOf("ann" to mother), holder().now())
    }

    @Test fun whoIsMergedTakesTheirLabelsAlongAndUndoGivesEverybodyTheirOwn() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.afterReview(everybody, everybody - "ben", PersonGroupLifecycle.Merge("ben", "ann"), "undo-1")
        assertEquals(setOf("ann"), holder.now().keys)
        assertEquals("Mother", holder.now().getValue("ann").relationship)
        assertEquals(setOf("Family", "Rowing", "Friend"), holder.now().getValue("ann").groups)
        assertEquals("also on disk", holder.now(), holder().now())
        holder.afterReviewUndo("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to mother, "ben" to friend), holder.now())
        assertEquals(holder.now(), holder().now())
    }

    @Test fun whatWasTypedAfterAMergeSurvivesItsUndo() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.afterReview(everybody, everybody - "ben", PersonGroupLifecycle.Merge("ben", "ann"), "undo-1")
        val later = PersonGroups("Aunt")
        holder.set("ann", later, from = holder.now().getValue("ann"))
        holder.afterReviewUndo("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to later, "ben" to friend), holder.now())
    }

    @Test fun whoIsGoneKeepsNothingAndTheirKeyStartsEmpty() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.afterReview(everybody, everybody - "ann", null, null)
        assertEquals(mapOf("ben" to friend), holder().now())
        // Left behind by a crash between the change in People and this file: a new person never inherits it.
        PersonGroupFileStore(file).write(PersonGroupState(mapOf("ann" to mother, "ben" to friend)))
        holder.reload()
        holder.afterReview(everybody - "ann", everybody, null, "undo-2")
        assertEquals(mapOf("ben" to friend), holder().now())
        assertEquals("a rename or a photo more changes nothing", Unit, holder.afterReview(everybody, everybody, null, "undo-3"))
        assertEquals(mapOf("ben" to friend), holder.now())
    }

    @Test fun aFileThatCannotBeReadIsKeptAndSaysWhy() {
        file.parentFile!!.mkdirs()
        file.writeText("something else\n")
        val holder = holder()
        val error = (holder.state.value as PersonGroupsRead.Unreadable).error
        assertEquals("Unsupported person-group file header", error.message)
        assertEquals(error, logged.first())
        val refused = holder.edit("ann", PersonGroups(), mother, everybody) as PersonGroupsEdit.Refused
        assertEquals(PersonGroupsEdit.UNREADABLE, refused.code)
        assertTrue(refused.detail, "Unsupported person-group file header" in refused.detail)
        holder.afterReview(everybody, everybody - "ann", null, null)
        assertEquals("something else\n", file.readText())
        // Put right by a restored backup: the next look finds it.
        PersonGroupFileStore(file).write(PersonGroupState(mapOf("ben" to friend)))
        holder.reload()
        assertEquals(mapOf("ben" to friend), holder.now())
    }

    @Test fun aWriteThatFailsChangesNothingOnScreen() {
        val holder = holder()
        holder.set("ann", friend)
        file.delete()
        file.parentFile!!.delete()
        file.parentFile!!.writeText("a file where the folder should be")
        val refused = holder.edit("ann", friend, mother, everybody) as PersonGroupsEdit.Refused
        assertEquals(PersonGroupsEdit.NOT_SAVED, refused.code)
        assertEquals(refused.error, logged.single())
        assertEquals(mapOf("ann" to friend), holder.now())
    }
}
