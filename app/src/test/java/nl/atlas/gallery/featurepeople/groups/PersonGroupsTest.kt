package nl.atlas.gallery.featurepeople.groups

import org.junit.Assert.*
import org.junit.Test

class PersonGroupsTest {
    @Test fun staleEditorCannotOverwriteAnotherEditOrReviveDeletedPerson() {
        val opened = PersonGroups("Friend", setOf("University"))
        val original = PersonGroupState(mapOf("person" to opened))
        val replacement = PersonGroups("Partner")
        val edited = original.editIfUnchanged("person", opened, replacement, setOf("person"))
        assertEquals(replacement, edited?.after?.members?.get("person"))
        assertNull("stale edit", edited?.after?.editIfUnchanged(
            "person", opened, PersonGroups("Family"), setOf("person")))
        assertNull("revoked identity", original.editIfUnchanged(
            "person", opened, replacement, emptySet()))
        assertNull("deleted person", original.delete("person").editIfUnchanged(
            "person", opened, replacement, setOf("person")))
    }

    @Test fun editUndoAndDeletion() {
        val initial = PersonGroupState()
        val change = initial.edit("native-1", PersonGroups("Partner", setOf("University of Amsterdam")))
        assertEquals(setOf("native-1"), change.after.peopleIn("Partner", setOf("native-1")))
        assertEquals(initial, change.undo(change.after, setOf("native-1")))
        assertTrue(change.after.delete("native-1").members.isEmpty())
    }

    @Test fun undoOfOlderEditDoesNotOverwriteNewerMembership() {
        val first = PersonGroupState().edit("a", PersonGroups("Friend"))
        val newer = first.after.edit("a", PersonGroups("Partner"))
        assertEquals(PersonGroups("Partner"), first.undo(newer.after, setOf("a")).members["a"])
    }

    @Test fun undoOfOlderEditDoesNotEraseLaterDeleteOrMerge() {
        val original = PersonGroupState(mapOf("source" to PersonGroups("Friend")))
        val edit = original.edit("source", PersonGroups("Partner"))
        val deleted = edit.after.delete("source")
        assertEquals(deleted, edit.undo(deleted, emptySet()))

        val merged = edit.after.merge("source", "target")
        assertEquals(merged, edit.undo(merged, setOf("target")))
        assertFalse("source" in edit.undo(merged, setOf("target")).members)
    }

    @Test fun undoOfNewMembershipDoesNotEraseLaterIndependentEdit() {
        val added = PersonGroupState().edit("person", PersonGroups("Friend"))
        val later = added.after.edit("person", PersonGroups("Friend", setOf("Alumni")))
        assertEquals(later.after, added.undo(later.after, setOf("person")))
    }

    @Test fun undoOfGroupEditDoesNotRecreateSourceAfterMergeIntoAnotherPerson() {
        val original = PersonGroupState(mapOf(
            "source" to PersonGroups(groups = setOf("University")),
            "destination" to PersonGroups("Partner")
        ))
        val edit = original.edit("source", PersonGroups("Friend", setOf("University")))
        val merged = edit.after.afterCommittedLifecycle(
            PersonGroupLifecycle.Merge("source", "destination"))
        assertEquals(merged, edit.undo(merged, setOf("destination")))
        assertFalse("source" in edit.undo(merged, setOf("destination")).members)
        assertEquals(setOf("University", "Friend"),
            merged.members["destination"]?.groups)
    }

    @Test fun deleteAbsentMemberDoesNotCreateAnUndoEntry() {
        val original = PersonGroupState(mapOf("b" to PersonGroups("Family")))
        val changed = original.edit("a", PersonGroups("Friend"))
        val later = changed.after.delete("a")
        assertEquals(original, changed.undo(later, emptySet()))
    }

    @Test fun mergeUnionsAndPreservesBothDifferentRelationshipLabels() {
        val initial = PersonGroupState(mapOf(
            "from" to PersonGroups("Family", setOf("Alumni")),
            "to" to PersonGroups("Partner", setOf("Alumni", "Amsterdam"))
        ))
        val after = initial.merge("from", "to")
        assertFalse("from" in after.members)
        assertEquals("Partner", after.members["to"]?.relationship)
        assertEquals(setOf("Alumni", "Amsterdam", "Family"), after.members["to"]?.groups)
        assertEquals(setOf("to"), after.peopleIn("Family", setOf("to")))
    }

    @Test fun searchNeverIncludesUnauthorizedKeys() {
        val state = PersonGroupState(mapOf(
            "a" to PersonGroups(groups = setOf("University of Amsterdam")),
            "b" to PersonGroups(groups = setOf("University of Amsterdam"))
        ))
        assertEquals(setOf("a"), state.peopleIn("University of Amsterdam", setOf("a")))
        assertEquals(listOf("University of Amsterdam"), state.groupSuggestions("univ", setOf("a")))
        assertTrue(state.groupSuggestions("univ", emptySet()).isEmpty())
    }

    @Test fun groupMediaUnionDeduplicatesAndRespectsCurrentGrant() {
        val state = PersonGroupState(mapOf(
            "a" to PersonGroups(groups = setOf("University")),
            "b" to PersonGroups(groups = setOf("University")),
            "c" to PersonGroups(groups = setOf("Other"))
        ))
        val resolved = mapOf("a" to setOf("uri:shared", "uri:expired"),
            "b" to setOf("uri:shared", "uri:b"), "c" to setOf("uri:c"))
        assertEquals(setOf("uri:shared", "uri:b"), state.authorizedGroupMediaUris(
            "university", setOf("a", "b", "c"), resolved, setOf("uri:shared", "uri:b", "uri:c")))
        assertEquals(setOf("uri:b"), state.authorizedGroupMediaUris(
            "University", setOf("b"), resolved, setOf("uri:b")))
        assertTrue(state.authorizedGroupMediaUris("University", emptySet(), resolved,
            setOf("uri:shared", "uri:b")).isEmpty())
    }

    @Test fun groupMediaRequiresBothCurrentPersonAndCurrentMediaGrant() {
        val state = PersonGroupState(mapOf(
            "authorized" to PersonGroups(groups = setOf("University")),
            "revoked" to PersonGroups(groups = setOf("University"))
        ))
        val resolved = mapOf(
            "authorized" to setOf("uri:allowed", "uri:revoked-photo"),
            "revoked" to setOf("uri:someone-else")
        )
        assertEquals(setOf("uri:allowed"), state.authorizedGroupMediaUris(
            "University", setOf("authorized"), resolved, setOf("uri:allowed", "uri:someone-else")))
        assertTrue(state.authorizedGroupMediaUris(
            "University", setOf("authorized"), resolved, emptySet()).isEmpty())
    }

    @Test fun emptyOrDiacriticOnlyGroupQueryNeverSelectsPeople() {
        val state = PersonGroupState(mapOf(
            "a" to PersonGroups(groups = setOf("University")),
            "b" to PersonGroups("Family")
        ))
        assertTrue(state.peopleIn("", setOf("a", "b")).isEmpty())
        assertTrue(state.peopleIn("\u0301", setOf("a", "b")).isEmpty())
        assertEquals(setOf("a"), state.peopleIn("UNIVERSITY", setOf("a", "b")))
    }

    @Test fun mergeRemovesSourceEvenWhenItHasNoGroupEntry() {
        val original = PersonGroupState(mapOf(
            "destination" to PersonGroups(groups = setOf("Alumni"))
        ))
        val after = original.merge("source", "destination")
        assertEquals(original, after)
        assertFalse("source" in after.members)
    }

    @Test fun suggestionsDeduplicateCaseInsensitiveLabelsWithAuthorizedMembersOnly() {
        val state = PersonGroupState(mapOf(
            "a" to PersonGroups(groups = setOf("University")),
            "b" to PersonGroups(groups = setOf("university")),
            "c" to PersonGroups(groups = setOf("UNIVERSITY"))
        ))
        assertEquals(listOf("University"), state.groupSuggestions("uni", setOf("a", "b")))
        assertEquals(listOf("university"), state.groupSuggestions("uni", setOf("b")))
        assertEquals(listOf("UNIVERSITY"), state.groupSuggestions("uni", setOf("c")))
    }

    @Test fun renameDoesNotChangeIdentityMembershipAndInvalidLabelsReject() {
        val state = PersonGroupState().edit("opaque-person-key", PersonGroups("Friend")).after
        assertEquals(setOf("opaque-person-key"), state.peopleIn("friend", state.members.keys))
        try {
            PersonGroups(groups = setOf("bad\nlabel"))
            fail("control characters must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
    @Test fun currentGrantSelectionAndCommittedLifecycle() {
        val original = PersonGroupState(mapOf(
            "source" to PersonGroups("Family", setOf("University of Amsterdam")),
            "target" to PersonGroups("Partner")
        ))
        assertTrue(original.selectGroup("Family", setOf("target")).personKeys.isEmpty())
        assertEquals(setOf("source"),
            original.selectGroup("Family", setOf("source", "target")).personKeys)
        val merged = original.afterCommittedLifecycle(
            PersonGroupLifecycle.Merge("source", "target"))
        assertEquals(setOf("target"),
            merged.selectGroup("Family", setOf("target")).personKeys)
        assertFalse("source" in merged.members)
        val deleted = merged.afterCommittedLifecycle(PersonGroupLifecycle.Delete("target"))
        assertTrue(deleted.members.isEmpty())
        assertEquals(original,
            deleted.afterCommittedLifecycle(PersonGroupLifecycle.Restore(original)))
    }

    @Test fun accentAndCaseFoldingGroupsOneLabel() {
        val state = PersonGroupState(mapOf(
            "a" to PersonGroups(groups = setOf("Universit\u00e9 de Paris")),
            "b" to PersonGroups(groups = setOf("universite de paris"))
        ))
        assertEquals(setOf("a", "b"), state.peopleIn("UNIVERSITE de Paris", setOf("a", "b")))
        assertEquals(listOf("Universit\u00e9 de Paris"), state.groupSuggestions("univ", setOf("a")))
    }

    @Test fun mergeAndWithGroupKeepOneSpellingPerLabel() {
        val merged = PersonGroupState(mapOf(
            "from" to PersonGroups(groups = setOf("alumni", "Chess")),
            "to" to PersonGroups(groups = setOf("Alumni"))
        )).merge("from", "to")
        assertEquals(setOf("Alumni", "Chess"), merged.members["to"]?.groups)
        assertEquals(setOf("Alumni"), PersonGroups(groups = setOf("Alumni")).withGroup("ALUMNI").groups)
    }

    @Test fun undoOfLastMembershipRemovalDoesNotRecreateDeletedPerson() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups())
        // A later committed deletion has the same empty map representation as
        // removal of the final label. Undo must not resurrect that identity.
        val deleted = change.after.afterCommittedLifecycle(
            PersonGroupLifecycle.Delete("person"))
        assertEquals(deleted, change.undo(deleted))
        assertFalse("person" in change.undo(deleted).members)
    }

    @Test fun undoOfLastMembershipRemovalRestoresPriorValue() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups())
        assertFalse("empty membership should not be stored", "person" in change.after.members)
        assertEquals(change.after, change.undo(change.after))
    }

    @Test fun undoOfRelationshipOnlyEditRestoresPreviousMembership() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups(relationship = "Partner"))
        assertEquals(prior, change.undo(change.after, setOf("person")).members["person"])
    }

    @Test fun undoOfRelationshipOnlyEditDoesNotOverwriteLaterGroupAdd() {
        val prior = PersonGroups(relationship = "Friend")
        val first = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups(relationship = "Partner"))
        val later = first.after.edit("person",
            PersonGroups(relationship = "Partner", groups = setOf("University")))
        assertEquals(later.after, first.undo(later.after, setOf("person")))
    }

    @Test fun undoOfLastMembershipRemovalRequiresLiveIdentityAndPreservesOtherEdits() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups())
        val anotherEdit = change.after.edit("other", PersonGroups(groups = setOf("Alumni"))).after

        assertEquals(change.after, change.undo(change.after))
        val restored = change.undo(anotherEdit, setOf("person", "other"))
        assertEquals(prior, restored.members["person"])
        assertEquals(PersonGroups(groups = setOf("Alumni")), restored.members["other"])

        val deleted = anotherEdit.afterCommittedLifecycle(PersonGroupLifecycle.Delete("person"))
        assertEquals(deleted, change.undo(deleted, setOf("other")))
    }

    @Test fun undoOfLastMembershipRemovalDoesNotOverwriteNewMembership() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups())
        val newValue = PersonGroups(relationship = "Partner")
        val newer = change.after.edit("person", newValue).after

        assertEquals(newer, change.undo(newer, setOf("person")))
    }
    @Test fun undoOfLastMembershipRemovalRejectsARevokedIdentityEvenIfValueIsStillPresent() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups())
        // The current group map alone is not proof of a live, authorized
        // identity: a revoked person may have an old membership snapshot.
        val current = change.after.copy(members =
            change.after.members + ("person" to PersonGroups(relationship = "Partner")))
        assertEquals(current, change.undo(current, emptySet()))
        assertEquals(current, change.undo(current, setOf("person")))
    }

    @Test fun undoOfRelationshipEditRequiresCurrentAuthorizedIdentity() {
        val prior = PersonGroups(relationship = "Friend")
        val change = PersonGroupState(mapOf("person" to prior))
            .edit("person", PersonGroups(relationship = "Partner"))
        assertEquals(change.after, change.undo(change.after, emptySet()))
        assertEquals(prior, change.undo(change.after, setOf("person")).members["person"])
    }

    @Test fun mergeSameRelationshipDoesNotDuplicateIntoGroups() {
        val initial = PersonGroupState(mapOf(
            "from" to PersonGroups("family", setOf("Chess")),
            "to" to PersonGroups("Family", setOf("Alumni"))
        ))
        val merged = initial.merge("from", "to")
        assertFalse("from" in merged.members)
        assertEquals("Family", merged.members["to"]?.relationship)
        assertEquals(setOf("Alumni", "Chess"), merged.members["to"]?.groups)
    }

}

