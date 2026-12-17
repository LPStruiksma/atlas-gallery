package nl.atlas.gallery

import nl.atlas.gallery.featurepersistence.HiddenMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** #1935: the origin is a photo in a browsing context, not a results-list instance. */
class FaceOriginReturnTest {
    private fun record(id: Long, volume: String = "external_primary") =
        MediaRecord(id, "content://media/$volume/images/media/$id",
            "$id.jpg", "DCIM/Camera/", 42L, 500L, false,
            modifiedAtSeconds = 120L, volumeName = volume, generationModified = 4L)

    private val first = record(1)
    private val second = record(2)
    private val origin = listOf(first, second) to first.uri

    @Test fun replacedListWithSameUriStillReturnsStartingPhoto() {
        val republished = listOf(first.copy(), second.copy())
        val returned = resolveFaceOriginReturn(origin, republished, emptySet(), authorized = true)
        assertSame(republished, returned?.first)
        assertEquals(first.uri, returned?.second)
    }

    @Test fun hiddenOrDeletedOriginNeverReopensViewer() {
        assertNull(resolveFaceOriginReturn(origin, listOf(first, second),
            setOf(HiddenMedia.keyOf(first)), authorized = true))
        assertNull(resolveFaceOriginReturn(origin, listOf(second),
            emptySet(), authorized = true))
        assertNull(resolveFaceOriginReturn(origin, listOf(first.copy(sizeBytes = 99L), second),
            emptySet(), authorized = true))
        assertNull(resolveFaceOriginReturn(origin,
            listOf(first.copy(generationModified = 5L), second),
            emptySet(), authorized = true))
    }

    @Test fun originAbsentFromCurrentRouteNeverReopensViewer() {
        assertNull(resolveFaceOriginReturn(origin, listOf(record(1, "1234-abcd")),
            emptySet(), authorized = true))
        assertNull(resolveFaceOriginReturn(listOf(second) to first.uri,
            listOf(first), emptySet(), authorized = true))
    }

    @Test fun revokedOrChangedGrantNeverReopensViewer() {
        assertNull(resolveFaceOriginReturn(origin, listOf(first, second),
            emptySet(), authorized = false))
        assertNull(resolveFaceOriginReturn(origin, listOf(first, second),
            null, authorized = true))
        assertNull(resolveFaceOriginReturn(null, listOf(first, second),
            emptySet(), authorized = true))
    }
}
