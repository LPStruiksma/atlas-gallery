package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerReturnAdmissionTest {
    private val grant = GalleryMediaGrant(images = true, videos = true, selected = false)

    private fun media(id: Long) = MediaRecord(id, "content://media/$id",
        "fiction-$id.jpg", "DCIM/", 123L, 1000L, false)

    @Test fun republishedListRestoresTheEndedOnUriInItsCurrentPosition() {
        val opened = listOf(media(1), media(2), media(3))
        val current = listOf(media(3), media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertEquals(2, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun removedPhotoReturnsToNextSurvivingViewerNeighbour() {
        val opened = listOf(media(1), media(2), media(3), media(4))
        val current = listOf(media(4), media(1), media(3))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        // The next photo in the viewer's traversal order survives at current index 2.
        assertEquals(2, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun removedPhotoFallsBackToPreviousNeighbourWhenNoLaterItemSurvives() {
        val opened = listOf(media(1), media(2), media(3))
        val current = listOf(media(3), media(1))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertEquals(1, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun changedGrantRouteOrScreenScopeRejectsTheReturn() {
        val opened = listOf(media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant.copy(selected = true), true, "photos"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 1, grant, true, "photos"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant, true, "album:DCIM/Camera"))
        assertNull(resolveViewerReturnIndexOrNull(
            request, opened, 0, grant, false, "photos"))
    }

    @Test fun nearestPreviousNeighbourWinsOverMoreDistantNextItem() {
        val opened = listOf(media(1), media(2), media(3), media(4), media(5), media(6))
        val current = listOf(media(6), media(1))
        val request = PendingViewerReturn(opened, opened[2].uri, 0, grant, "photos")
        // Previous id 1 is two steps away; next id 6 is three steps away.
        assertEquals(1, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun noSurvivingNeighbourKeepsTheGridAtItsPriorPosition() {
        val opened = listOf(media(1), media(2))
        val request = PendingViewerReturn(opened, opened[1].uri, 0, grant, "photos")
        assertNull(resolveViewerReturnIndexOrNull(
            request, emptyList(), 0, grant, true, "photos"))
    }

    @Test fun largeCatalogueUsesUriLookupWithoutRequiringListIdentity() {
        val opened = (0 until 150_000).map { media(it.toLong()) }
        val current = opened.toList().toMutableList()
        val request = PendingViewerReturn(opened, opened.last().uri, 0, grant, "photos")
        assertEquals(current.lastIndex, resolveViewerReturnIndexOrNull(
            request, current, 0, grant, true, "photos"))
    }

    @Test fun visibleItemKeepsScrollOffsetOffscreenItemSeeks() {
        assertTrue(viewerReturnOverlapsViewport(300, 200, 0, 1000))
        assertTrue(viewerReturnOverlapsViewport(900, 200, 0, 1000))
        assertFalse(viewerReturnOverlapsViewport(1000, 200, 0, 1000))
        assertFalse(viewerReturnOverlapsViewport(-300, 200, 0, 1000))
    }
}
