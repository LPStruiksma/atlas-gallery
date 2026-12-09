package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScopedSearchTest {
    @Test fun namesAreAccentInsensitiveAndContainMatches() {
        assertTrue(scopedNameMatches("Jóse de Vries", "jose"))
        assertTrue(scopedNameMatches("Jóse de Vries", "VRIE"))
        assertFalse(scopedNameMatches("Jóse de Vries", "someone else"))
        assertFalse(scopedNameMatches("", "jose"))
    }

    @Test fun namesRetainIncomingSortAndHideUnnamed() {
        val ordered = listOf("Zoë", "", "José", "Anna")
        assertEquals(listOf("José"), scopedNamedMatches(ordered, "jos") { it })
        assertEquals(listOf("Zoë", "José"), scopedNamedMatches(ordered, "e") { it })
        assertSame(ordered, scopedNamedMatches(ordered, "") { it })
    }

    private fun photo(id: Long, folder: String, name: String) =
        MediaRecord(id, "content://media/external/images/media/$id", name, folder, 100, 42, false)

    @Test fun scopeAndAlbumOrPersonOrKindIntersectWithoutWidening() {
        val holidayOne = photo(201, "Pictures/Holiday/", "one.jpg")
        val holidayTwo = photo(202, "Pictures/Holiday/", "two.jpg")
        val winter = photo(203, "Pictures/Winter/", "three.jpg")
        val unrelated = photo(204, "Pictures/Other/", "four.jpg")
        val screen = listOf(holidayOne, holidayTwo, winter)
        val library = screen + unrelated
        val alice = PersonEntry(1L, "Alice", setOf(holidayOne.absolutePath))
        val bob = PersonEntry(2L, "Bob", setOf(winter.absolutePath))
        val filters = LocalSearchFacets(
            albumPaths = setOf("Pictures/Holiday/", "Pictures/Winter/"),
            anyConfirmedPersonIds = setOf(1L, 2L),
            kind = SearchMediaKind.PHOTOS
        )
        assertEquals(listOf(holidayOne, winter),
            scopedMediaMatches(screen, library, listOf(alice, bob), "",
                facets = filters))
        assertEquals(listOf(holidayOne),
            scopedMediaMatches(screen, library, listOf(alice, bob), "",
                facets = filters.copy(albumPaths = setOf("Pictures/Holiday/"))))
        assertEquals(screen,
            scopedMediaMatches(screen, library, listOf(alice, bob), ""))
        assertTrue(scopedMediaMatches(screen, library, listOf(alice, bob), "",
            facets = filters.copy(categoryIds = setOf("not-yet-indexed"))).isEmpty())
    }

    @Test fun scopedSnapshotRejectsChangedSourceAndPermission() {
        val screen = arrayListOf<MediaRecord>()
        val library = arrayListOf<MediaRecord>()
        val people = arrayListOf<PersonEntry>()
        val snapshot = ScopedMediaSearchSnapshot(screen, library, people, "epoch-1", "2019",
            AtlasSearchScope.THIS_SCREEN, screen)
        assertSame(screen, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-1", "2019", AtlasSearchScope.THIS_SCREEN))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-2", "2019", AtlasSearchScope.THIS_SCREEN))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-1", "2019", AtlasSearchScope.LIBRARY))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot,
            arrayListOf<MediaRecord>(), library, people, "epoch-1", "2019",
            AtlasSearchScope.THIS_SCREEN))
    }
}
