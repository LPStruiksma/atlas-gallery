package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SELECT-2 (#1187): the one selection as a result list sees it, and where a selection lives. */
class ResultsSelectionTest {
    private fun photo(id: Long) = MediaRecord(id = id, uri = "content://media/external/images/media/$id",
        name = "IMG_$id.png", relativePath = "Pictures/Invented/", sizeBytes = 1_000L + id,
        takenAtMillis = id * 1_000L, isVideo = false, modifiedAtSeconds = 1_700_000_000L,
        volumeName = "external_primary", providerVersion = "invented", generationModified = 1L,
        widthPixels = 100, heightPixels = 100, orientationDegrees = 0, durationMillis = 0L)

    private val shown = List(4) { photo(it + 1L) }
    private var now: GalleryBatchSelection? = null
    private var allowed = true

    private fun on(list: List<MediaRecord>, epoch: Long = 7L) =
        ResultsSelection(list, epoch, current = { now }, allowed = { allowed }, onChange = { now = it })

    private fun uris(vararg ids: Long) = ids.mapTo(HashSet()) { photo(it).uri }

    @Test fun aLongPressATapAndAllOnTheListOnScreen() {
        assertFalse(on(shown).selecting)
        assertNull("not the same as an empty selection", on(shown).uris)
        on(shown).select(uris(2))
        assertEquals(uris(2), now?.uris)
        on(shown).toggle(shown[2])
        assertEquals(uris(2, 3), on(shown).uris)
        assertFalse(on(shown).allSelected)
        on(shown).toggleAll()
        assertEquals("only what this list shows", uris(1, 2, 3, 4), now?.uris)
        assertTrue(on(shown).allSelected)
        on(shown).toggleAll()
        assertEquals("none, and still selecting", 0, now?.count)
        assertTrue(on(shown).selecting)
        on(shown).end()
        assertFalse(on(shown).selecting)
    }

    /** A frame drawn from an older list or library may still get a touch: it changes nothing. */
    @Test fun aListThatIsGoneChangesNothing() {
        on(shown).select(uris(2))
        val chosen = now
        for (older in listOf(on(shown.toList().toMutableList()), on(shown, epoch = 6L))) {
            older.select(uris(1, 2, 3))
            older.toggle(shown[0])
            older.toggleAll()
            assertTrue("untouched", chosen === now)
        }
    }

    @Test fun withoutPhotoAccessOrWhileAnActionRunsNothingChanges() {
        allowed = false
        on(shown).select(uris(2))
        assertNull(now)
        allowed = true
        on(shown).select(uris(2))
        val chosen = now
        allowed = false
        assertFalse("All is greyed", on(shown).canChange)
        on(shown).toggle(shown[0])
        on(shown).toggleAll()
        on(shown).select(uris(1, 3))
        assertTrue("untouched", chosen === now)
        on(shown).end()
        assertNull("Back always works", now)
    }

    /** What covers the page counts, and only a list with results is a place to select. */
    @Test fun thePlaceIsTheResultListOnTop() {
        fun place(faceOpen: Boolean = false, face: Boolean = false, similarOpen: Boolean = false,
            similar: Boolean = false, person: Long? = null, searching: Boolean = false, hidden: Boolean = false) =
            ResultsPlace.of(faceOpen, face, similarOpen, similar, person, searching, hidden)
        assertNull("Pictures and albums have their own way", place())
        assertEquals(ResultsPlace.SEARCH, place(searching = true))
        assertEquals(ResultsPlace.person(7), place(person = 7L, searching = true))
        assertEquals(ResultsPlace.HIDDEN, place(hidden = true))
        assertEquals("similar photos of a hidden one", ResultsPlace.SIMILAR, place(similarOpen = true, similar = true, hidden = true))
        assertEquals(ResultsPlace.FACE, place(faceOpen = true, face = true, person = 7L, searching = true))
        assertNull("still searching: nothing under it can be selected", place(faceOpen = true, searching = true))
        assertEquals(ResultsPlace.SIMILAR, place(faceOpen = true, face = true, similarOpen = true, similar = true))
        assertNull(place(faceOpen = true, face = true, similarOpen = true))
    }

    /** A rotation restores a selection only where it was made. */
    @Test fun everyPlaceHasItsOwnHome() {
        val folder = AlbumRoute("Pictures/Invented/", AlbumMediaFilter.ALL, "external_primary")
        val homes = listOf(SelectionHome(), SelectionHome(folder), SelectionHome(personOpening = 7L),
            SelectionHome(results = ResultsPlace.person(7)), SelectionHome(results = ResultsPlace.SEARCH),
            SelectionHome(results = ResultsPlace.FACE), SelectionHome(results = ResultsPlace.SIMILAR),
            SelectionHome(results = ResultsPlace.HIDDEN))
        assertEquals(homes.size, homes.mapTo(HashSet()) { it.scopePath }.size)
        assertEquals("the results cover the album they were searched from",
            SelectionHome(results = ResultsPlace.FACE).scopePath,
            SelectionHome(folder, results = ResultsPlace.FACE).scopePath)
        assertNotEquals(SelectionHome(folder), SelectionHome(folder, results = ResultsPlace.FACE))
        assertEquals(listOf(false, false, true, true, true, true, true, true), homes.map { it.hosted })
    }
}
