package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.*
import nl.atlas.gallery.featuresearch.*
import org.junit.Assert.*
import org.junit.Test

class FavouritesCollectionTest {
    private fun item(id: Long, date: Long, video: Boolean = false,
                     favourite: Boolean = true, known: Boolean = true,
                     folder: String = "Pictures/Camera/") = MediaRecord(
        id, "content://media/external/${if (video) "video" else "images"}/media/$id",
        "sample-$id", folder, 1, date, video, isFavorite = favourite, favoriteKnown = known
    )

    @Test fun physicalSameNameDoesNotDefineVirtualMembership() {
        val folder = item(1, 1, favourite = false, folder = "Pictures/Favourites/")
        val photo = item(2, 2)
        val video = item(2, 3, video = true)
        val unknown = item(4, 4, known = false)
        val visible = listOf(folder, photo, video, unknown)
        val snapshot = buildFavouritesProjection(visible, 7L)
        assertEquals(listOf(photo, video), snapshot.items)
        assertEquals(1, snapshot.photoCount)
        assertEquals(1, snapshot.videoCount)
        assertEquals(photo, snapshot.cover)
        assertEquals(3L, snapshot.latestAtMillis)
        assertEquals(listOf(photo), snapshot.recentMedia)
        assertNotEquals(FavouritesRoute, AlbumRoute("Pictures/Favourites/", AlbumMediaFilter.ALL))
    }

    @Test fun stalePublicationAndAccessEpochNeverProvideCoverOrCount() {
        val photo = item(1, 1)
        val video = item(2, 2, video = true)
        val visible = listOf(photo, video)
        val snapshot = buildFavouritesProjection(visible, 1L)
        assertSame(snapshot, currentFavouritesProjectionOrNull(snapshot, visible, 1L))
        assertNull(currentFavouritesProjectionOrNull(snapshot, visible.toList(), 1L))
        assertNull(currentFavouritesProjectionOrNull(snapshot, visible, 2L))
        val next = buildFavouritesProjection(listOf(video), 2L)
        assertEquals(video, next.cover)
        assertEquals(listOf(video), next.recentMedia)
        val empty = buildFavouritesProjection(emptyList(), 3L)
        assertTrue(empty.items.isEmpty())
        assertNull(empty.cover)
        assertEquals(0, empty.photoCount + empty.videoCount)
    }

    @Test fun searchFacetIntersectsKindQueryAndCurrentVisibleSourceAndClears() {
        val photo = item(1, 1)
        val video = item(2, 2, video = true)
        val unmarked = item(3, 3, favourite = false)
        val unknown = item(4, 4, known = false)
        val source = listOf(photo, video, unmarked, unknown)
        val facet = LocalSearchFacets(text = "sample", favouritesOnly = true)
        assertTrue(facet.hasActiveFilterFacets())
        assertEquals(listOf(photo, video), searchWithFacets(source, emptyList(), facet))
        assertEquals(listOf(video), searchWithFacets(source, emptyList(),
            facet.copy(kind = SearchMediaKind.VIDEOS)))
        assertEquals(emptyList<MediaRecord>(), searchWithFacets(listOf(unmarked), emptyList(), facet))
        val cleared = facet.clearFiltersKeepingQuery()
        assertFalse(cleared.hasActiveFilterFacets())
        assertEquals("sample", cleared.text)
        assertEquals(source, searchWithFacets(source, emptyList(), cleared))
    }
}
