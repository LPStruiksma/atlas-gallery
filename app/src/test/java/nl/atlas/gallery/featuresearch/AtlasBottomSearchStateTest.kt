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
}
