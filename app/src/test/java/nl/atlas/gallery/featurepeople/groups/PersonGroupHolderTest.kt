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

    /** A change in People as the host makes it: the labels first on paper, then the names, then the labels. */
    private fun PersonGroupHolder.review(before: Set<String>, after: Set<String>, merged: PersonGroupLifecycle.Merge?, undoId: String?) {
        assertEquals(null, beforeReview(before, after, merged, undoId))
        settle(after)
    }
    private fun PersonGroupHolder.undoReview(undoId: String, before: Set<String>, after: Set<String>) {
        assertEquals(null, beforeReviewUndo(undoId, before, after))
        settle(after)
    }
    private val benIntoAnn = PersonGroupLifecycle.Merge("ben", "ann")
    private val together = PersonGroups("Mother", setOf("Family", "Rowing", "Friend"))
    /** The labels cannot be written while a folder stands where their file was; the rest of the disk works. */
    private fun blockTheFile() { file.delete(); File(file, "in the way").mkdirs() }
    private fun freeTheFile(labels: PersonGroupState) { file.deleteRecursively(); PersonGroupFileStore(file).write(labels) }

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
        holder.review(everybody, everybody - "ben", PersonGroupLifecycle.Merge("ben", "ann"), "undo-1")
        assertEquals(setOf("ann"), holder.now().keys)
        assertEquals("Mother", holder.now().getValue("ann").relationship)
        assertEquals(setOf("Family", "Rowing", "Friend"), holder.now().getValue("ann").groups)
        assertEquals("also on disk", holder.now(), holder().now())
        holder.undoReview("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to mother, "ben" to friend), holder.now())
        assertEquals(holder.now(), holder().now())
    }

    @Test fun whatWasTypedAfterAMergeSurvivesItsUndo() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.review(everybody, everybody - "ben", PersonGroupLifecycle.Merge("ben", "ann"), "undo-1")
        val later = PersonGroups("Aunt")
        holder.set("ann", later, from = holder.now().getValue("ann"))
        holder.undoReview("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to later, "ben" to friend), holder.now())
    }

    @Test fun whoIsGoneKeepsNothingAndTheirKeyStartsEmpty() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.review(everybody, everybody - "ann", null, null)
        assertEquals(mapOf("ben" to friend), holder().now())
        // Left behind by a crash between the change in People and this file: a new person never inherits it.
        PersonGroupFileStore(file).write(PersonGroupState(mapOf("ann" to mother, "ben" to friend)))
        holder.reload()
        holder.review(everybody - "ann", everybody, null, "undo-2")
        assertEquals(mapOf("ben" to friend), holder().now())
        assertEquals("a rename or a photo more changes nothing", Unit, holder.review(everybody, everybody, null, "undo-3"))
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
        holder.review(everybody, everybody - "ann", null, null)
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

    @Test fun theUndoOfAMergeStillKnowsWhoseTheyWereAfterARestart() {
        holder().apply { set("ann", mother); set("ben", friend) }.review(everybody, everybody - "ben", benIntoAnn, "undo-1")
        val restarted = holder()
        restarted.settle(everybody - "ben")
        assertEquals(mapOf("ann" to together), restarted.now())
        restarted.undoReview("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to mother, "ben" to friend), holder().now())
        // Another change came after it: its own Undo gives nothing of this one back.
        val other = holder()
        other.review(everybody, everybody - "ben", benIntoAnn, "undo-2")
        other.undoReview("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to together), holder().now())
    }

    @Test fun aCrashBetweenTheNamesAndTheLabelsIsMadeGood() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        assertEquals(null, holder.beforeReview(everybody, everybody - "ben", benIntoAnn, "undo-1"))
        assertEquals("nothing moves before the names do", mapOf("ann" to mother, "ben" to friend), holder().now())
        // The names were committed, and Atlas was gone.
        val merged = holder().also { it.settle(everybody - "ben") }
        assertEquals(mapOf("ann" to together), merged.now())
        assertEquals(merged.now(), holder().now())
        assertEquals(null, merged.beforeReviewUndo("undo-1", everybody - "ben", everybody))
        val undone = holder().also { it.settle(everybody) }
        assertEquals(mapOf("ann" to mother, "ben" to friend), undone.now())
        assertEquals(undone.now(), holder().now())
    }

    @Test fun aChangeThatWasNotMadeMovesNothing() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.review(everybody, everybody - "ben", benIntoAnn, "undo-1")
        assertEquals(null, holder.beforeReviewUndo("undo-1", everybody - "ben", everybody))
        // People refused that Undo: the names are as they were, and it can be asked again.
        for (same in listOf(holder, holder())) {
            same.settle(everybody - "ben")
            assertEquals(mapOf("ann" to together), same.now())
        }
        holder().undoReview("undo-1", everybody - "ben", everybody)
        assertEquals(mapOf("ann" to mother, "ben" to friend), holder().now())
    }

    @Test fun labelsThatCannotBeWrittenAreOnScreenAndFollowAfterARestart() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        assertEquals(null, holder.beforeReview(everybody, everybody - "ben", benIntoAnn, "undo-1"))
        val onDisk = PersonGroupFileStore(file).read()
        blockTheFile()
        holder.settle(everybody - "ben")
        assertEquals("the change stands", mapOf("ann" to together), holder.now())
        assertEquals("and the reason is kept", 1, logged.size)
        // A second change would write over the only note of the first one.
        val refused = holder.beforeReview(everybody - "ben", everybody - "ben" - "ann", null, null)
        assertEquals(PersonGroupsEdit.NOT_SAVED, refused?.code)
        assertEquals(refused?.error.toString(), refused?.detail)
        freeTheFile(onDisk)
        assertEquals("what the disk had", onDisk.members, holder().now())
        assertEquals(mapOf("ann" to together), holder().also { it.settle(everybody - "ben") }.now())
        // Without a restart the next look does it.
        freeTheFile(onDisk)
        holder.settle(everybody - "ben")
        assertEquals(mapOf("ann" to together), holder().now())
    }

    @Test fun withoutAPlaceToWriteItDownTheChangeIsNotMade() {
        val holder = holder()
        holder.set("ann", mother)
        val journal = File(file.parentFile, "person-groups-v1-journal.txt")
        File(journal, "in the way").mkdirs()
        val refused = checkNotNull(holder.beforeReview(everybody, everybody - "ann", null, "undo-1"))
        assertEquals(PersonGroupsEdit.NOT_SAVED, refused.code)
        assertEquals(refused.error, logged.last())
        assertEquals("nobody's labels are at stake", null, holder.beforeReview(everybody, everybody - "cas", null, "undo-2"))
        assertEquals(mapOf("ann" to mother), holder.now())
    }

    @Test fun whatIsTypedLaterIsNotTakenAwayByAnOldNote() {
        val holder = holder()
        holder.set("ann", mother)
        holder.set("ben", friend)
        holder.beforeReview(everybody, everybody - "ben", benIntoAnn, "undo-1")
        holder.settle(everybody - "ben")
        val later = PersonGroups("Aunt", setOf("Chess"))
        holder.set("ann", later, from = together)
        val restarted = holder()
        restarted.settle(everybody - "ben")
        assertEquals(mapOf("ann" to later), restarted.now())
    }

    @Test fun theJournalIsReadAsItWasWritten() {
        val move = PersonGroupMove("undo-1", setOf("ben", "a,b\tc"), emptySet(), mapOf("ben" to friend), mapOf("ann" to mother))
        for (journal in listOf(PersonGroupJournal(), PersonGroupJournal(move), PersonGroupJournal(move, move.copy(undoId = null, new = setOf("cas")))))
            assertEquals(journal, PersonGroupJournalFile.decode(PersonGroupJournalFile.encode(journal)))
        holder().set("ann", mother)
        File(file.parentFile, "person-groups-v1-journal.txt").writeText("torn")
        holder().review(everybody, everybody - "ann", null, null)
        assertEquals("Unsupported person-group journal header", logged.single().message)
        assertEquals(emptyMap<String, PersonGroups>(), holder().now())
    }
}
