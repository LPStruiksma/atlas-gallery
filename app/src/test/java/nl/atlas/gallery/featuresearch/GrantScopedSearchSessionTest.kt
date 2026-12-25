package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GrantScopedSearchSessionTest {
    private val typed = LocalSearchFacets(
        text = "Fictional Alice",
        confirmedPersonIds = setOf(3L, 9L),
        kind = SearchMediaKind.PHOTOS,
        albumLocations = setOf(SearchAlbumLocation("external_primary", "DCIM/Camera/")),
        onlyTheseIndexedFaces = true
    )

    private fun active(): GrantScopedSearchSession =
        GrantScopedSearchSession().enterScope("grant-A", "reviewed-people-1")

    @Test fun firstGrantStartsEmptyAndKnown() {
        val state = active()
        assertEquals("grant-A", state.photoScopeEpoch)
        assertEquals("reviewed-people-1", state.peopleGeneration)
        assertEquals(LocalSearchFacets(), state.facets)
        assertTrue(state.recent.terms.isEmpty())
        assertSame(state, state.enterScope("grant-A", "reviewed-people-1"))
    }

    @Test fun revokeErasesTextPersonIdsAlbumPathsAndRecentsAtOnce() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
            .submit("Fictional Alice", "grant-A", "reviewed-people-1",
                "grant-A", "reviewed-people-1")
        assertEquals(typed, s.facets)
        assertEquals(1, s.recent.terms.size)
        val revoked = s.enterScope(null, "reviewed-people-1")
        assertEquals(LocalSearchFacets(), revoked.facets)
        assertTrue(revoked.recent.terms.isEmpty())
        assertNull(revoked.currentOrNull(null, "reviewed-people-1"))
        assertNull(revoked.photoScopeEpoch)
    }

    @Test fun aNewGrantDoesNotRestorePreviousPrivateSearchSelection() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
            .submit("Fictional Alice", "grant-A", "reviewed-people-1",
                "grant-A", "reviewed-people-1")
        val changed = s.enterScope("grant-B", "reviewed-people-1")
        assertEquals(LocalSearchFacets(), changed.facets)
        assertTrue(changed.recent.terms.isEmpty())
        assertNull(s.currentOrNull("grant-B", "reviewed-people-1"))
        assertEquals("grant-B", changed.photoScopeEpoch)
        assertNull(changed.currentOrNull("grant-B", "reviewed-people-2"))
    }

    @Test fun confirmedPeopleReplaceInvalidatesOldSelectedIdsEvenOnSameGrant() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
        val changed = s.enterScope("grant-A", "reviewed-people-2")
        assertTrue(changed.facets.confirmedPersonIds.isEmpty())
        assertFalse("faces of a person who is gone", changed.facets.onlyTheseIndexedFaces)
        // KEEP-2 (#2266): the rest says nothing about People, so it stays.
        assertEquals(typed.copy(confirmedPersonIds = emptySet(), onlyTheseIndexedFaces = false), changed.facets)
        assertTrue(changed.recent.terms.isEmpty())
        assertNull(s.currentOrNull("grant-A", "reviewed-people-2"))
    }

    @Test fun aPersonWithTheSameIdAndNameInBothPeopleListsStaysChosen() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
        val one = s.enterScope("grant-A", "reviewed-people-2", samePeople = setOf(3L, 7L))
        assertEquals("nobody is chosen by a list", setOf(3L), one.facets.confirmedPersonIds)
        assertFalse("not the same people any more", one.facets.onlyTheseIndexedFaces)
        assertEquals(typed, s.enterScope("grant-A", "reviewed-people-2", samePeople = setOf(3L, 9L)).facets)
        assertEquals("another grant ends it whoever stayed", LocalSearchFacets(),
            s.enterScope("grant-B", "reviewed-people-2", samePeople = setOf(3L, 9L)).facets)
    }

    /** #2266: a tab that comes back asks for the scenes of these words again, and of no others. */
    @Test fun theWordsTheSearchKeyTookAreAskedUntilOthersAreTyped() {
        fun GrantScopedSearchSession.type(text: String) = changeFacets(facets.copy(text = text),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1")
        fun GrantScopedSearchSession.key(grant: String = "grant-A") = submit(facets.text,
            grant, "reviewed-people-1", "grant-A", "reviewed-people-1")
        val typed = active().type("beach at sunset")
        assertEquals("only typed", 0, typed.asked)
        val asked = typed.key()
        assertEquals(1, asked.asked)
        assertEquals("the key again looks again", 2, asked.key().asked)
        assertEquals("a chip only narrows it", 1, asked.changeFacets(asked.facets.copy(confirmedPersonIds = setOf(3L)),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1").asked)
        assertEquals("a space is no other word", 1, asked.type("beach at sunset ").asked)
        assertEquals("other words", 0, asked.type("beach").asked)
        assertEquals("typed again, not asked again", 0, asked.type("beach").type("beach at sunset").asked)
        assertEquals("another People list says nothing of the words", 1, asked.enterScope("grant-A", "reviewed-people-2").asked)
        assertEquals("another grant", 0, asked.enterScope("grant-B", "reviewed-people-1").asked)
        assertEquals("a key of an old grant", 0, typed.key(grant = "grant-0").asked)
        assertEquals("the key without words", 0, active().key().asked)
    }

    @Test fun oldImeAndFilterCallbacksCannotWriteIntoNewGrant() {
        val stale = active()
        val newGrant = stale.changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-B", "reviewed-people-1")
        assertEquals(LocalSearchFacets(), newGrant.facets)
        assertTrue(newGrant.recent.terms.isEmpty())
        assertEquals(LocalSearchFacets(), stale.submit(
            "Fictional Alice", "grant-A", "reviewed-people-1",
            "grant-B", "reviewed-people-1").facets)
        assertTrue(stale.submit("Fictional Alice", "grant-A", "reviewed-people-1",
            "grant-B", "reviewed-people-1").recent.terms.isEmpty())
    }

    @Test fun currentGrantAllowsEditingClearingAndDistinctAlbums() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
            .submit("Fictional Alice", "grant-A", "reviewed-people-1",
                "grant-A", "reviewed-people-1")
        assertEquals(typed, s.facets)
        assertEquals(listOf("Fictional Alice"), s.recent.terms)
        val clean = s.clearRecents("grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
        assertTrue(clean.recent.terms.isEmpty())
        assertEquals(typed, clean.facets)
        assertEquals("grant-A", clean.recent.permissionEpoch)
    }

    @Test fun staleUiEventCannotMutateAlreadyAdmittedNewGrant() {
        val newGrant = active().enterScope("grant-B", "reviewed-people-2")
        val oldClick = newGrant.changeFacets(
            typed, "grant-A", "reviewed-people-1", "grant-B", "reviewed-people-2"
        )
        assertEquals(LocalSearchFacets(), oldClick.facets)
        assertSame(newGrant, oldClick)
        val oldIme = newGrant.submit(
            "Fictional Alice", "grant-A", "reviewed-people-1",
            "grant-B", "reviewed-people-2"
        )
        assertTrue(oldIme.recent.terms.isEmpty())
        assertSame(newGrant, oldIme)
        val oldClear = newGrant.clearRecents(
            "grant-A", "reviewed-people-1", "grant-B", "reviewed-people-2"
        )
        assertSame(newGrant, oldClear)
    }

    @Test fun missingPeopleGenerationPreventsAdmissionEvenWhenPhotoGrantExists() {
        val s = active().changeFacets(typed, "grant-A", "reviewed-people-1",
            "grant-A", "reviewed-people-1")
        val missing = s.enterScope("grant-A", null)
        assertEquals(LocalSearchFacets(), missing.facets)
        assertNull(missing.currentOrNull("grant-A", null))
        assertNull(s.currentOrNull("grant-A", ""))
    }

    @Test fun forgedMatchingKeysWithOldHistoryCannotBeAdmitted() {
        val inconsistent = GrantScopedSearchSession(
            photoScopeEpoch = "grant-A",
            peopleGeneration = "reviewed-people-1",
            facets = typed,
            recent = EphemeralSearchHistory(listOf("old Person name"), "grant-OLDER")
        )
        assertNull(inconsistent.currentOrNull("grant-A", "reviewed-people-1"))
        val repaired = inconsistent.enterScope("grant-A", "reviewed-people-1")
        assertEquals(LocalSearchFacets(), repaired.facets)
        assertTrue(repaired.recent.terms.isEmpty())
        assertEquals("grant-A", repaired.recent.permissionEpoch)
        assertSame(repaired, repaired.enterScope("grant-A", "reviewed-people-1"))
    }

    @Test fun noScopeCannotSaveQueriesOrExistingSelections() {
        val unscoped = GrantScopedSearchSession(
            facets = typed,
            recent = EphemeralSearchHistory(listOf("private legacy query"))
        )
        val rejected = unscoped.submit("New private query", null, null, null, null)
        assertEquals(LocalSearchFacets(), rejected.facets)
        assertTrue(rejected.recent.terms.isEmpty())
        assertNull(rejected.currentOrNull(null, null))
    }

    /** SORT-1S (#177): the chosen order belongs to one search, and [GrantScopedSearchSession.searchId] names it. */
    @Test fun otherWordsAreAnotherSearchAndAChipIsNot() {
        fun GrantScopedSearchSession.to(facets: LocalSearchFacets) = changeFacets(facets,
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1")
        val beach = active().to(LocalSearchFacets(text = "beach"))
        val narrowed = beach.to(beach.facets.copy(kind = SearchMediaKind.PHOTOS))
        assertEquals("a chip", beach.searchId, narrowed.searchId)
        assertEquals("a space", beach.searchId, narrowed.to(narrowed.facets.copy(text = "beach ")).searchId)
        assertNotEquals("other words", beach.searchId, narrowed.to(narrowed.facets.copy(text = "beaches")).searchId)
        val empty = narrowed.to(LocalSearchFacets())
        val chipOnly = empty.to(LocalSearchFacets(kind = SearchMediaKind.PHOTOS))
        assertNotEquals("the same words after an empty field", beach.searchId, empty.to(beach.facets).searchId)
        assertNotEquals("a search by chip only", empty.searchId, chipOnly.searchId)
        assertEquals(chipOnly.searchId, chipOnly.to(chipOnly.facets.copy(onlyTheseIndexedFaces = true)).searchId)
    }

    /** KEEP-2 (#2266): a scan that names somebody changes the People list, not the search or its order. */
    @Test fun anotherPeopleListIsTheSameSearchAndAnotherPhotoAccessIsNot() {
        val beach = active().changeFacets(LocalSearchFacets(text = "beach"),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1")
        assertEquals(beach.searchId, beach.enterScope("grant-A", "reviewed-people-2").searchId)
        assertNotEquals(beach.searchId, beach.enterScope("grant-B", "reviewed-people-1").searchId)
        val person = active().changeFacets(LocalSearchFacets(confirmedPersonIds = setOf(7L)),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1")
        assertEquals("nothing is left of it", "", person.enterScope("grant-A", "reviewed-people-2").searchId)
    }

    /** A tab that comes back with the words of the Search key looks for their scenes again, and for no others. */
    @Test fun theSearchKeysWordsAreRememberedUntilOthersAreTyped() {
        fun GrantScopedSearchSession.type(text: String) = changeFacets(facets.copy(text = text),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1")
        fun GrantScopedSearchSession.key(grant: String = "grant-A") = submit(facets.text,
            grant, "reviewed-people-1", "grant-A", "reviewed-people-1")
        val typed = active().type("beach at sunset")
        assertEquals("only typed", 0, typed.asked)
        val asked = typed.key()
        assertEquals(1, asked.asked)
        assertEquals("the key again looks again", 2, asked.key().asked)
        assertEquals("a chip only narrows it", 1, asked.changeFacets(asked.facets.copy(kind = SearchMediaKind.PHOTOS),
            "grant-A", "reviewed-people-1", "grant-A", "reviewed-people-1").asked)
        assertEquals("a space is no other word", 1, asked.type("beach at sunset ").asked)
        assertEquals("other words", 0, asked.type("beach").asked)
        assertEquals("typed again, not asked again", 0, asked.type("beach").type("beach at sunset").asked)
        assertEquals("another grant", 0, asked.enterScope("grant-B", "reviewed-people-1").asked)
        assertEquals("a key of an old grant", 0, typed.key(grant = "grant-0").asked)
        assertEquals("the key without words", 0, active().key().asked)
    }
}
