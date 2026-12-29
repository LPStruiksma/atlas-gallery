package nl.atlas.gallery.featuresearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** BRAND-L7 (#660): the open bar's field against the screen's query. */
class BottomSearchAcknowledgeTest {
    @Test fun ownValuesComingBackLateNeverReplaceTheField() {
        val sent = ArrayDeque(listOf("b", "be", "bea"))
        // The screen's query lags two keystrokes behind the field.
        assertNull(bottomSearchAcknowledge(sent, "b", "bea"))
        assertNull(bottomSearchAcknowledge(sent, "be", "bea"))
        assertNull(bottomSearchAcknowledge(sent, "bea", "bea"))
        assertTrue(sent.isEmpty())
    }

    @Test fun anOutsideResetReplacesTheField() {
        val sent = ArrayDeque(listOf("beach"))
        assertNull(bottomSearchAcknowledge(sent, "beach", "beach"))
        // A grant or route change clears the screen's query.
        assertEquals("", bottomSearchAcknowledge(sent, "", "beach"))
    }

    @Test fun aClearTypedEarlierDoesNotHideALaterOutsideClear() {
        val sent = ArrayDeque(listOf("", "x"))
        assertNull(bottomSearchAcknowledge(sent, "", "x"))
        assertNull(bottomSearchAcknowledge(sent, "x", "x"))
        assertEquals("", bottomSearchAcknowledge(sent, "", "x"))
    }
}
