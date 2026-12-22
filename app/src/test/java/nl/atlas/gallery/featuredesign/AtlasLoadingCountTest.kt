package nl.atlas.gallery.featuredesign

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** BRAND-V15 (#801): the loading line only carries a count when it is real. */
class AtlasLoadingCountTest {
    @Test fun groupsInThePhoneLocale() {
        assertEquals("7.140 of 12.305", atlasLoadingCount(7_140, 12_305, Locale.forLanguageTag("nl-NL")))
        assertEquals("7,140 of 12,305", atlasLoadingCount(7_140, 12_305, Locale.US))
        assertEquals("0 of 3", atlasLoadingCount(0, 3, Locale.US))
        assertEquals("3 of 3", atlasLoadingCount(3, 3, Locale.US))
    }

    @Test fun noCountWithoutARealTotal() {
        assertNull(atlasLoadingCount(null, 10))
        assertNull(atlasLoadingCount(5, null))
        assertNull(atlasLoadingCount(0, 0))
        assertNull(atlasLoadingCount(-1, 10))
        assertNull(atlasLoadingCount(11, 10))
    }

    @Test fun lineDropsTheEllipsisOnlyWhenCounted() {
        assertEquals("Loading albums…", atlasLoadingLine("Loading albums…", null))
        assertEquals("Loading albums, 2 of 9", atlasLoadingLine("Loading albums…", "2 of 9"))
        assertEquals("Finding faces, 2 of 9", atlasLoadingLine("Finding faces", "2 of 9"))
    }
}
