package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BRAND-L7 (#660): how the open bar ends. A permission grant/reset, a route
 * or Settings change (the host's key) clears the query without touching
 * scope; Close and Back clear it the FIND-5 way.
 */
class AtlasBottomSearchStateTest {
    private class Calls { var dismissed = 0; var cleared = 0 }

    private fun registered(state: AtlasBottomSearchState): Pair<AtlasBottomSearchState.Entry, Calls> {
        val calls = Calls()
        val entry = AtlasBottomSearchState.Entry().apply {
            onDismiss = { calls.dismissed++ }
            onClearQuery = { calls.cleared++ }
        }
        state.register(entry)
        return entry to calls
    }

    @Test fun aScreenWithoutItsOwnSearchKeepsTheSphereBehaviour() {
        val state = AtlasBottomSearchState()
        assertFalse(state.available)
        assertFalse(state.requestOpen())
        assertFalse(state.open)
    }

    @Test fun aGrantOrRouteChangeClosesAndClearsTheQueryOnly() {
        val state = AtlasBottomSearchState()
        val (entry, calls) = registered(state)
        assertTrue(state.requestOpen())
        assertTrue(state.isActive(entry))
        state.dismissForRoute()
        assertFalse(state.open)
        assertEquals(1, calls.cleared)
        assertEquals("scope is the new route's, not reset by the close", 0, calls.dismissed)
        // Nothing open: a second route change does nothing.
        state.dismissForRoute()
        assertEquals(1, calls.cleared)
    }

    @Test fun closeAndBackDismissTheFind5Way() {
        val state = AtlasBottomSearchState()
        val (_, calls) = registered(state)
        state.requestOpen()
        state.dismiss()
        assertFalse(state.open)
        assertEquals(1, calls.dismissed)
        assertEquals(0, calls.cleared)
    }

    @Test fun theLatestScreenIsTheOneThatOpensAndAnOpenBarSurvivesItsHeader() {
        val state = AtlasBottomSearchState()
        val (first, _) = registered(state)
        val (second, secondCalls) = registered(state)
        state.requestOpen()
        assertTrue(state.isActive(second))
        assertFalse(state.isActive(first))
        // The selection bar replaces the header: the bar keeps its entry.
        state.unregister(second)
        assertTrue(state.open)
        state.dismissForRoute()
        assertEquals(1, secondCalls.cleared)
    }

    @Test fun theHeaderComingBackAfterSelectionTakesOverTheOpenBar() {
        val state = AtlasBottomSearchState()
        val (before, beforeCalls) = registered(state)
        state.requestOpen()
        state.unregister(before) // selection starts: the header leaves
        val (after, afterCalls) = registered(state) // selection ends: a new header search
        assertTrue("the bar draws the returned header's search", state.isActive(after))
        assertTrue(state.open)
        // A route change clears both, so the earlier one's query is not left applied.
        state.dismissForRoute()
        assertEquals(1, afterCalls.cleared)
        assertEquals(1, beforeCalls.cleared)
        assertFalse(state.isActive(before))
    }

    @Test fun aClosedBarIsNotTakenOverByANewScreen() {
        val state = AtlasBottomSearchState()
        val (first, _) = registered(state)
        state.requestOpen()
        state.dismiss()
        state.unregister(first)
        val (second, _) = registered(state)
        assertFalse(state.isActive(second))
        assertFalse(state.open)
    }

    @Test fun aHeaderRebuiltBeforeTheOldOneLeavesTakesOverTheOpenBar() {
        val state = AtlasBottomSearchState()
        val (before, beforeCalls) = registered(state)
        state.requestOpen()
        val (after, _) = registered(state) // the new header is composed first
        assertTrue(state.isActive(before))
        state.unregister(before)
        assertTrue("the bar draws the search that is still on screen", state.isActive(after))
        state.dismiss()
        assertEquals("the old header's query is cleared too", 1, beforeCalls.cleared)
        assertFalse(state.open)
    }

    @Test fun onlyAnExplicitOpenAsksForTheKeyboard() {
        val state = AtlasBottomSearchState()
        val (entry, _) = registered(state)
        assertFalse(state.takeFocusRequest())
        state.requestOpen()
        assertTrue(state.takeFocusRequest())
        assertFalse("once per open", state.takeFocusRequest())
        // Selection ends: the bar comes back quietly.
        state.unregister(entry)
        val (back, _) = registered(state)
        assertFalse(state.takeFocusRequest())
        // The header's search icon goes to the open bar's field.
        assertTrue(state.focusIfActive(back))
        assertTrue(state.takeFocusRequest())
        state.dismiss()
        assertFalse("closed: the header opens its own search", state.focusIfActive(back))
    }

    @Test fun aRotationBringsTheBarBackOnceWithoutTheKeyboard() {
        val state = AtlasBottomSearchState(reopen = true)
        assertTrue(state.reopening)
        val (entry, calls) = registered(state)
        assertTrue(state.isActive(entry))
        assertFalse(state.reopening)
        assertFalse(state.takeFocusRequest())
        assertEquals("the kept query is not cleared", 0, calls.cleared + calls.dismissed)
        state.dismiss()
        registered(state)
        assertFalse("only once", state.open)
    }

    @Test fun anotherPageBeforeTheBarIsBackDropsTheReopen() {
        val state = AtlasBottomSearchState(reopen = true)
        state.dismissForRoute()
        registered(state)
        assertFalse(state.open)
    }

    // #1920: pages whose host keeps their search across Back and rotation.

    private fun page(kept: ScopedSearchState): Pair<AtlasBottomSearchState.Entry, Calls> {
        val calls = Calls()
        return AtlasBottomSearchState.Entry(kept).apply {
            onDismiss = { calls.dismissed++ }
            onClearQuery = { calls.cleared++; kept.clear() }
        } to calls
    }

    @Test fun anotherPageClosesTheBarAndBackBringsItBackWithItsSearch() {
        val state = AtlasBottomSearchState()
        val pictures = ScopedSearchState()
        val (header, calls) = page(pictures)
        state.register(header)
        state.requestOpen()
        assertTrue(state.takeFocusRequest())
        pictures.query = "beach"
        // An album opens: its header replaces this one, then the host reports the new page.
        state.unregister(header)
        val (album, _) = page(ScopedSearchState())
        state.register(album)
        assertFalse("the album has no search yet", state.open)
        state.dismissForRoute()
        assertFalse(state.open)
        assertEquals("the page under it keeps its search", 0, calls.cleared + calls.dismissed)
        // Back.
        state.unregister(album)
        val (again, _) = page(pictures)
        state.register(again)
        assertTrue(state.isActive(again))
        state.dismissForRoute()
        assertTrue("reporting the page does not close its own bar", state.isActive(again))
        assertEquals("beach", pictures.query)
        assertFalse("results, not the keyboard", state.takeFocusRequest())
    }

    @Test fun aKeptSearchThatWasInTheHeaderOrIsEmptyDoesNotOpenTheBar() {
        val state = AtlasBottomSearchState()
        val (header, _) = page(ScopedSearchState("beach"))
        state.register(header)
        assertFalse(state.open)
        state.unregister(header)
        val empty = ScopedSearchState().also { it.inBar = true }
        state.register(page(empty).first)
        assertFalse(state.open)
    }

    @Test fun leavingForFacesAPictureOrDetailsEndsAKeptSearchToo() {
        val state = AtlasBottomSearchState()
        val kept = ScopedSearchState()
        val (header, calls) = page(kept)
        state.register(header)
        state.requestOpen()
        kept.facets = LocalSearchFacets(nativePersonKeys = setOf("ada"))
        state.leaveSearch()
        assertFalse(state.open)
        assertEquals(1, calls.cleared)
        assertFalse("no chip is left out of sight", kept.active)
    }

    @Test fun theSamePagesReturningHeaderStillTakesTheOpenBar() {
        val state = AtlasBottomSearchState()
        val kept = ScopedSearchState()
        val (before, _) = page(kept)
        state.register(before)
        state.requestOpen()
        kept.query = "beach"
        state.unregister(before) // selection starts
        assertTrue(state.open)
        val (after, _) = page(kept) // selection ends
        state.register(after)
        assertTrue(state.isActive(after))
    }

    // #181: a search by face or with a picture that stays inside the page it was started on.

    private val inside = nl.atlas.gallery.SearchInside(
        nl.atlas.gallery.SearchInsidePlace("Harbour", "Album order"), route = "album")

    @Test fun aSearchInsideThePageKeepsItsWordsAndBackBringsTheBarBackAlsoWithoutWords() {
        for (words in listOf("beach", "")) {
            val state = AtlasBottomSearchState()
            val kept = ScopedSearchState()
            val (album, calls) = page(kept)
            album.inside = { inside }
            state.register(album)
            state.requestOpen()
            assertTrue(state.takeFocusRequest())
            kept.query = words
            var asked: Any? = null
            state.start(AtlasBottomSearchState.EntryAction("Faces", "faces", staysInside = true) { asked = it }, album)
            assertTrue("the page goes along", asked === inside)
            assertFalse(state.open)
            assertEquals("its words are part of what is searched", 0, calls.cleared + calls.dismissed)
            assertEquals(words, kept.query)
            // The chooser replaces the page; the host reports it.
            state.unregister(album)
            state.dismissForRoute()
            assertFalse(state.open)
            // Back.
            val (again, _) = page(kept)
            state.register(again)
            state.dismissForRoute()
            assertTrue("\"$words\": the bar is back", state.isActive(again))
            assertFalse("without the keyboard", state.takeFocusRequest())
            // From here the bar follows the ordinary rules: an album opens, and Back finds a closed bar without words.
            state.unregister(again)
            state.dismissForRoute()
            state.register(page(kept).first)
            assertEquals("\"$words\"", words.isNotEmpty(), state.open)
        }
    }

    @Test fun aBarThatComesBackFromASearchInsideAndIsClosedStaysClosed() {
        val state = AtlasBottomSearchState()
        val kept = ScopedSearchState()
        val (album, _) = page(kept)
        album.inside = { inside }
        state.register(album)
        state.requestOpen()
        state.start(AtlasBottomSearchState.EntryAction("Faces", "faces", staysInside = true) {}, album)
        state.unregister(album)
        val (again, _) = page(kept)
        state.register(again)
        assertTrue(state.isActive(again))
        state.dismiss()
        state.unregister(again)
        state.register(page(kept).first)
        assertFalse(state.open)
    }

    @Test fun detailsAndAPageThatIsNoPlaceToSearchInStillEndThePagesSearch() {
        val details = AtlasBottomSearchState.EntryAction("Details", "details") { assertEquals(null, it) }
        val faces = AtlasBottomSearchState.EntryAction("Faces", "faces", staysInside = true) { assertEquals(null, it) }
        for ((action, place) in listOf(details to inside, faces to null)) {
            val state = AtlasBottomSearchState()
            val kept = ScopedSearchState()
            val (header, calls) = page(kept)
            header.inside = { place }
            state.register(header)
            state.requestOpen()
            kept.query = "beach"
            state.start(action, header)
            assertFalse(state.open)
            assertEquals(action.label, 1, calls.cleared)
        }
    }
}
