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

    /** What a review change that can be undone took from the people it touched; only the last one can be. */
    private class Taken(val undoId: String, val before: Map<String, PersonGroups?>, val after: Map<String, PersonGroups?>)
    private var taken: Taken? = null

    /** Reads the file, unless that is done. */
    fun load() { synchronized(lock) { if (held.value !is PersonGroupsRead.Ready) read() } }

    /** Reads the file again: something else (a restored backup) wrote it. */
    fun reload() { synchronized(lock) { if (store != null) read() } }

    private fun read(): PersonGroupState? = try {
        checkNotNull(store).read().also { held.value = PersonGroupsRead.Ready(it) }
    } catch (error: Exception) {
        log("Roles and associations cannot be read; the file is kept", error)
        held.value = PersonGroupsRead.Unreadable(error)
        null
    }

    private fun current(): PersonGroupState? = (held.value as? PersonGroupsRead.Ready)?.groups ?: read()

    private fun write(next: PersonGroupState) {
        store?.write(next)
        held.value = PersonGroupsRead.Ready(next)
    }

    /**
     * The sheet's Save: [replacement] in place of [opened], which is what the sheet opened with.
     * [people] is everybody who has a name now: nobody else gets a label.
     */
    fun edit(person: String, opened: PersonGroups, replacement: PersonGroups, people: Set<String>): PersonGroupsEdit =
        synchronized(lock) {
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
     * A People change that the store accepted: [before] and [after] are who had a name.
     * [mergedInto] is where the one who left went, if they were merged. Whoever is gone keeps
     * nothing, and a new name starts empty, also under a key that was used before.
     * [undoId] is the change's Undo, if it has one.
     */
    fun afterReview(before: Set<String>, after: Set<String>, merged: PersonGroupLifecycle.Merge?, undoId: String?) {
        val gone = before - after
        val new = after - before
        synchronized(lock) {
            taken = null
            if (gone.isEmpty() && new.isEmpty()) return
            val now = current() ?: return
            var next = now
            for (person in new) next = next.delete(person)
            if (merged != null && merged.sourceKey in gone && merged.targetKey in after)
                next = next.afterCommittedLifecycle(merged)
            for (person in gone) next = next.delete(person)
            if (undoId != null) {
                val touched = gone + new + listOfNotNull(merged?.targetKey)
                taken = Taken(undoId, touched.associateWith { now.members[it] }, touched.associateWith { next.members[it] })
            }
            follow(next, now)
        }
    }

    /** The Undo [undoId] of such a change was accepted: everybody has their own labels again. */
    fun afterReviewUndo(undoId: String, before: Set<String>, after: Set<String>) {
        synchronized(lock) {
            val given = taken?.takeIf { it.undoId == undoId }
            taken = null
            val now = current() ?: return
            var next = now
            for ((person, labels) in given?.before.orEmpty()) {
                // Labels typed after the change stay as they were typed.
                if (person in after && now.members[person] == given?.after?.get(person))
                    next = next.edit(person, labels ?: PersonGroups()).after
            }
            for (person in before - after) next = next.delete(person)
            follow(next, now)
        }
    }

    /** The review change itself is committed, so it stands whether or not this can be written. */
    private fun follow(next: PersonGroupState, now: PersonGroupState) {
        if (next == now) return
        try { write(next) } catch (error: Exception) {
            log("Roles and associations did not follow a change in People", error)
            // On screen they do; the next write brings the file up to date.
            held.value = PersonGroupsRead.Ready(next)
        }
    }
}
