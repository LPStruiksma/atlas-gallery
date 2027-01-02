package nl.atlas.gallery.featurepeople.groups

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What is known of the roles and associations the owner wrote down. */
sealed interface PersonGroupsRead {
    data object NotYet : PersonGroupsRead
    data class Ready(val groups: PersonGroupState) : PersonGroupsRead
    /** The file is there and is kept as it is. [error] is the whole reason. */
    data class Unreadable(val error: Exception) : PersonGroupsRead
}

/** What became of one Save or Undo. */
sealed interface PersonGroupsEdit {
    /** [change] takes it back; null when nothing was different. */
    data class Saved(val change: PersonGroupChange?) : PersonGroupsEdit
    data class Refused(val code: String, val detail: String, val error: Throwable? = null) : PersonGroupsEdit

    companion object {
        const val UNREADABLE = "GROUPS_UNREADABLE"
        const val CHANGED = "GROUPS_CHANGED"
        const val NOT_SAVED = "GROUPS_NOT_SAVED"
    }
}

/**
 * PEOPLE-GROUPS (#1756): the one place in the app that holds, reads and writes the roles and
 * associations of people. [state] is what the file says: it changes only after a write succeeded.
 * The one exception is a change in People that is committed while the disk refuses the labels: [settle].
 * A file that cannot be read is never written over; the next edit looks again first.
 *
 * Every function that reads or writes blocks: never on the main thread. [store] null keeps
 * everything in memory (tests of the host that are about something else).
 */
class PersonGroupHolder(
    private val store: PersonGroupFileStore?,
    private val log: (String, Throwable) -> Unit = { _, _ -> }
) {
    private val lock = Any()
    private val held = MutableStateFlow<PersonGroupsRead>(
        if (store == null) PersonGroupsRead.Ready(PersonGroupState()) else PersonGroupsRead.NotYet)
    val state: StateFlow<PersonGroupsRead> = held.asStateFlow()

    private var journal = PersonGroupJournal()
    private var journalRead = false
    /** Why the file does not have yet what [state] says, after a change in People. */
    private var behind: Exception? = null

    /** Reads the file, unless that is done. */
    fun load() { synchronized(lock) { if (held.value !is PersonGroupsRead.Ready) read() } }

    /** Reads the file again: something else (a restored backup) wrote it. */
    fun reload() { synchronized(lock) { if (store != null) read() } }

    private fun read(): PersonGroupState? = try {
        checkNotNull(store).read().also { held.value = PersonGroupsRead.Ready(it); behind = null }
    } catch (error: Exception) {
        log("Roles and associations cannot be read; the file is kept", error)
        held.value = PersonGroupsRead.Unreadable(error)
        null
    }

    private fun current(): PersonGroupState? = (held.value as? PersonGroupsRead.Ready)?.groups ?: read()

    private fun write(next: PersonGroupState) {
        store?.write(next)
        held.value = PersonGroupsRead.Ready(next)
        behind = null
    }

    /**
     * The sheet's Save: [replacement] in place of [opened], which is what the sheet opened with.
     * [people] is everybody who has a name now: nobody else gets a label.
     */
    fun edit(person: String, opened: PersonGroups, replacement: PersonGroups, people: Set<String>): PersonGroupsEdit =
        synchronized(lock) {
            settle(people)
            val now = current() ?: return unreadable()
            val before = now.members[person]
            if (person !in people || (before ?: PersonGroups()) != opened) return PersonGroupsEdit.Refused(
                PersonGroupsEdit.CHANGED, if (person !in people) "Nobody with this key has a name now"
                    else "The labels are others than the ones the sheet opened with")
            if (opened == replacement) return PersonGroupsEdit.Saved(null)
            val change = now.editIfUnchanged(person, before, replacement, people) ?: return PersonGroupsEdit.Refused(
                PersonGroupsEdit.CHANGED, "The labels changed while they were saved")
            saved(change.after) { PersonGroupsEdit.Saved(change) }
        }

    /** Undo of one Save, unless this person's labels changed since. */
    fun undo(change: PersonGroupChange, people: Set<String>): PersonGroupsEdit = synchronized(lock) {
        val now = current() ?: return unreadable()
        if (change.personKey !in people || now.members[change.personKey] != change.after.members[change.personKey])
            return PersonGroupsEdit.Refused(PersonGroupsEdit.CHANGED, "The labels or the person changed since the edit")
        saved(change.undo(now, people)) { PersonGroupsEdit.Saved(null) }
    }

    private fun unreadable(): PersonGroupsEdit.Refused {
        val error = (held.value as? PersonGroupsRead.Unreadable)?.error
        return PersonGroupsEdit.Refused(PersonGroupsEdit.UNREADABLE, error.toString(), error)
    }

    private inline fun saved(next: PersonGroupState, done: () -> PersonGroupsEdit): PersonGroupsEdit = try {
        write(next)
        done()
    } catch (error: Exception) {
        log("Roles and associations cannot be saved", error)
        PersonGroupsEdit.Refused(PersonGroupsEdit.NOT_SAVED, error.toString(), error)
    }

    /**
     * A change in People is about to be committed: [before] and [after] are who has a name. [merged] is
     * where the one who leaves goes, if they are merged. Whoever goes keeps nothing, and a new name starts
     * empty, also under a key that was used before. [undoId] is the change's Undo, if it has one.
     * What happens to the labels is written down first, and [settle] does it. An answer means that this
     * could not be written: labels would be lost, so the change must not be made.
     */
    fun beforeReview(before: Set<String>, after: Set<String>, merged: PersonGroupLifecycle.Merge?,
                     undoId: String?): PersonGroupsEdit.Refused? = prepare(before, after, undoId) { now ->
        var next = now
        for (person in after - before) next = next.delete(person)
        if (merged != null && merged.sourceKey in before - after && merged.targetKey in after)
            next = next.afterCommittedLifecycle(merged)
        for (person in before - after) next = next.delete(person)
        next
    }

    /** As [beforeReview], for the Undo [undoId] of such a change: everybody gets their own labels again. */
    fun beforeReviewUndo(undoId: String, before: Set<String>, after: Set<String>): PersonGroupsEdit.Refused? =
        prepare(before, after, null) { now ->
            var next = now
            val given = journal.done?.takeIf { it.undoId == undoId }
            for (person in given?.people.orEmpty()) {
                // Labels typed after the change stay as they were typed.
                if (person in after && now.members[person] == given?.after?.get(person))
                    next = next.edit(person, given?.before?.get(person) ?: PersonGroups()).after
            }
            for (person in before - after) next = next.delete(person)
            next
        }

    private inline fun prepare(before: Set<String>, after: Set<String>, undoId: String?,
                               plan: (PersonGroupState) -> PersonGroupState): PersonGroupsEdit.Refused? {
        if (before == after) return null
        synchronized(lock) {
            settle(before)
            val now = current() ?: return null
            // The change before this one still waits in the journal for its place on disk.
            behind?.let { return PersonGroupsEdit.Refused(PersonGroupsEdit.NOT_SAVED, it.toString(), it) }
            val next = plan(now)
            val differ = (now.members.keys + next.members.keys).filter { now.members[it] != next.members[it] }.toSet()
            if (differ.isEmpty()) return null
            val noted = journal.copy(open = PersonGroupMove(undoId, before - after, after - before,
                now.members.filterKeys { it in differ }, next.members.filterKeys { it in differ }))
            return try {
                store?.journal?.write(noted)
                journal = noted
                null
            } catch (error: Exception) {
                log("A change in People was not made: its roles and associations cannot be written down", error)
                PersonGroupsEdit.Refused(PersonGroupsEdit.NOT_SAVED, error.toString(), error)
            }
        }
    }

    /**
     * [names] is who has a name now. Lets the labels follow the last change in People, if that was
     * committed and they did not yet: right after it, and after a crash or a failed write.
     */
    fun settle(names: Set<String>) {
        synchronized(lock) {
            readJournal()
            val open = journal.open ?: return
            if (!open.committed(names)) return keep(journal.copy(open = null))
            val now = current() ?: return
            val next = open.applyTo(now)
            if (next != now || behind != null) try { write(next) } catch (error: Exception) {
                log("Roles and associations did not follow a change in People yet", error)
                // On screen they do. The journal has it until a write succeeds.
                held.value = PersonGroupsRead.Ready(next)
                behind = error
                return
            }
            keep(PersonGroupJournal(done = open.takeIf { it.undoId != null }))
        }
    }

    private fun readJournal() {
        if (journalRead) return
        journalRead = true
        try { store?.let { journal = it.journal.read() } } catch (error: Exception) {
            log("The journal of roles and associations cannot be read", error)
        }
    }

    /** When this cannot be written, the older journal says something that is done already: it changes nothing. */
    private fun keep(next: PersonGroupJournal) {
        journal = next
        try { store?.journal?.write(next) } catch (error: Exception) {
            log("The journal of roles and associations cannot be written", error)
        }
    }
}
