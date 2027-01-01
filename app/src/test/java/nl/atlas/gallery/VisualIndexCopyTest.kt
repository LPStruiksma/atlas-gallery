package nl.atlas.gallery

import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** #631: "Search by what is in a photo" in Settings says in plain words what was left out. */
class VisualIndexCopyTest {
    private fun words(done: Int, total: Int, skipped: Int = 0, leftOut: Int = 0) = visualIndexStatusText(
        true, VisualIndexStatus(enabled = true, mayEnable = true, done = done, total = total,
            skipped = skipped, leftOut = leftOut), FaceDiscoveryPhase.SCANNING, false, locale = Locale.US)

    @Test fun theCountAndWhatCouldNotBeRead() {
        assertEquals("Building, 5 of 10", words(5, 10))
        assertEquals("Up to date. 1 unreadable, skipped", words(10, 10, skipped = 1))
    }

    @Test fun leftOutPhotosAreCountedAndExplained() {
        assertEquals("Building, 5 of 10. 1 photo left out: Android gives it no fixed ID, " +
            "so ATLAS can't find it again", words(5, 10, leftOut = 1))
        assertEquals("Up to date. 2 unreadable, skipped. 37 photos left out: " +
            "Android gives them no fixed ID, so ATLAS can't find them again", words(10, 10, 2, 37))
    }
}
