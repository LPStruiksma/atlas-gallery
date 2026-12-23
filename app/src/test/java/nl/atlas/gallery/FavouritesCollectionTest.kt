package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.FavouritesProjection
import nl.atlas.gallery.featurealbums.FavouritesRoute
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurealbums.buildFavouritesProjection
import nl.atlas.gallery.featurealbums.currentFavouritesProjectionOrNull
import nl.atlas.gallery.featurealbums.favouritesCountLine
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurealbums.favouritesScope
import nl.atlas.gallery.featurecollections.livingRuleFromSearch
import nl.atlas.gallery.featuregrid.firstSurvivingAnchor
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.SearchStartChoice
import nl.atlas.gallery.featuresearch.clearFiltersKeepingQuery
import nl.atlas.gallery.featuresearch.favouritesOn
import nl.atlas.gallery.featuresearch.hasActiveFilterFacets
import nl.atlas.gallery.featuresearch.offersFavourites
import nl.atlas.gallery.featuresearch.searchWithFacets
import nl.atlas.gallery.featuresearch.searchedLibrary
import nl.atlas.gallery.featuresearch.withFavourites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** FAV-1 (#1189): what counts as a favourite, on the row, on the page and in Search. Synthetic media only. */
class FavouritesCollectionTest {
    private fun item(id: Long, date: Long, video: Boolean = false,
                     favourite: Boolean = true, known: Boolean = true,
                     folder: String = "Pictures/Camera/", name: String = "sample-$id") = MediaRecord(
        id, "content://media/external/${if (video) "video" else "images"}/media/$id",
        name, folder, 1, date, video, isFavorite = favourite, favoriteKnown = known
    )

    private fun page(shown: List<MediaRecord>) = shown.filter { matchesAlbumRoute(it, FavouritesRoute.album) }

    @Test fun aFolderCalledFavouritesIsAnotherPlace() {
        val folderRoute = AlbumRoute("Pictures/Favourites/", AlbumMediaFilter.ALL)
        val inFolder = item(1, 1, favourite = false, folder = "Pictures/Favourites/")
        val heart = item(2, 2)
        val library = listOf(inFolder, heart)
        assertNotEquals(folderRoute, FavouritesRoute.album)
        assertEquals(listOf(heart), page(library))
        assertEquals(listOf(inFolder), library.filter { matchesAlbumRoute(it, folderRoute) })
        // No MediaStore path holds a NUL, and without a trailing slash no folder action is offered.
        assertTrue('\u0000' in FavouritesRoute.PATH && '\u0000' in FavouritesRoute.VOLUME)
        assertFalse(FavouritesRoute.PATH.endsWith('/'))
    }

    @Test fun rowCountsExactlyWhatThePageShows() {
        val library = listOf(item(1, 1, favourite = false), item(2, 2), item(3, 3, video = true),
            item(4, 4, known = false), item(5, 5), item(6, 6), item(7, 7), item(8, 8, favourite = false))
        val row = buildFavouritesProjection(library, 7L)
        assertEquals(4, row.photoCount)
        assertEquals(1, row.videoCount)
        assertEquals(page(library).size, row.count)
        assertEquals("newest first, photos and videos together, four at most",
            listOf(7L, 6L, 5L, 3L), row.recentMedia.map { it.id })
        assertEquals(7L, row.latestAtMillis)
    }

    @Test fun onlyVideosStillHaveACountAndAStrip() {
        val row = buildFavouritesProjection(listOf(item(1, 1, video = true), item(2, 2, video = true)), 1L)
        assertEquals("2 videos, latest today", favouritesCountLine(row.photoCount, row.videoCount, "today"))
        assertEquals(listOf(2L, 1L), row.recentMedia.map { it.id })
        assertEquals("1 video", favouritesCountLine(0, 1, null))
        assertEquals("2 photos and 1 video", favouritesCountLine(2, 1, null))
    }

    @Test fun thereIsNoRowWithoutFavourites() {
        fun member(projection: FavouritesProjection?) = favouritesLandingMember(projection, { "today" }) {}
        assertNull(member(null))
        assertNull(member(buildFavouritesProjection(listOf(item(1, 1, favourite = false)), 1L)))
        val row = member(buildFavouritesProjection(listOf(item(1, 1)), 1L))!!
        assertEquals("Favourites", row.name)
        assertEquals("1 photo, latest today", row.countLabel)
    }

    @Test fun anOlderLibraryOrGrantNeverSuppliesTheRow() {
        val shown = listOf(item(1, 1), item(2, 2, video = true))
        val row = buildFavouritesProjection(shown, 1L)
        assertSame(row, currentFavouritesProjectionOrNull(row, shown, 1L))
        assertNull(currentFavouritesProjectionOrNull(row, shown.toList(), 1L))
        assertNull(currentFavouritesProjectionOrNull(row, shown, 2L))
        assertEquals(0, buildFavouritesProjection(emptyList(), 3L).count)
    }

    @Test fun hiddenAlbumsLeaveTheRowAndThePageLikePictures() {
        val open = item(1, 1)
        val inHidden = item(2, 2, folder = "Pictures/Private/")
        val library = listOf(inHidden, open)
        val hidden = setOf(AlbumBucketKey(inHidden.volumeName, "Pictures/Private/"))
        val pictures = HiddenAlbumFilterSnapshot(library, hidden, HiddenAlbums.filterPhotos(library, hidden))
        val shown = pictures.currentOrNull(library, hidden)!!
        assertEquals(1, buildFavouritesProjection(shown, 1L).count)
        assertEquals(listOf(open), page(pictures.orderedPhotos(library)))
        assertEquals("shown again after Unhide", 2, buildFavouritesProjection(library, 2L).count)
    }

    @Test fun theFavouritesFilterSearchesWhatPicturesShowsAndOtherSearchesDoNot() {
        val open = item(1, 1)
        val inHidden = item(2, 2, folder = "Pictures/Private/")
        val library = listOf(inHidden, open)
        val hidden = setOf(AlbumBucketKey(inHidden.volumeName, "Pictures/Private/"))
        val pictures = HiddenAlbumFilterSnapshot(library, hidden, HiddenAlbums.filterPhotos(library, hidden))
            .orderedPhotos(library)
        fun found(filters: LocalSearchFacets) =
            searchWithFacets(filters.searchedLibrary(library, pictures)!!, emptyList(), filters)
        val words = LocalSearchFacets(text = "sample")
        assertEquals("as on the page", page(pictures), found(words.withFavourites(true)))
        assertEquals(listOf(open), found(words.copy(quickFacet = SearchQuickFacet.FAVOURITES)))
        assertEquals("without the filter Search still covers hidden albums", library, found(words))
        // Hidden albums still being applied: the filter waits and never reads the whole library.
        assertNull(words.withFavourites(true).searchedLibrary(library, null))
        assertSame(library, words.searchedLibrary(library, null))
    }

    @Test fun onlyAFullGrantWithKnownHiddenPhotosKeepsWhatWasShown() {
        val full = GalleryMediaGrant(images = true, videos = true, selected = false)
        val album = setOf(AlbumBucketKey("external_primary", "Pictures/Private/"))
        val scope = favouritesScope(full, setOf("a"), album)!!
        assertEquals(scope, favouritesScope(full, setOf("a"), album))
        assertNotEquals(scope, favouritesScope(full.copy(videos = false), setOf("a"), album))
        assertNotEquals(scope, favouritesScope(full, setOf("a", "b"), album))
        assertNotEquals(scope, favouritesScope(full, setOf("a"), emptySet()))
        assertNull("hidden photos not read yet", favouritesScope(full, null, album))
        assertNull("picked photos: another pick looks the same",
            favouritesScope(GalleryMediaGrant(images = false, videos = false, selected = true), emptySet(), album))
        assertNull("no access", favouritesScope(GalleryMediaGrant(false, false, false), emptySet(), album))
    }

    @Test fun searchFilterCombinesWithEveryOtherAndClearsKeepingTheWords() {
        val photo = item(1, 1)
        val video = item(2, 2, video = true)
        val screenshot = item(5, 5, folder = "Pictures/Screenshots/", name = "sample-Screenshot_5")
        val library = listOf(photo, video, item(3, 3, favourite = false), item(4, 4, known = false), screenshot,
            item(6, 6, favourite = false, folder = "Pictures/Screenshots/", name = "sample-Screenshot_6"))
        fun found(filters: LocalSearchFacets) = searchWithFacets(library, emptyList(), filters)
        val on = LocalSearchFacets(text = "sample").withFavourites(true)
        assertTrue(on.favouritesOn && on.hasActiveFilterFacets())
        assertEquals(listOf(photo, video, screenshot), found(on))
        assertEquals(listOf(video), found(on.copy(kind = SearchMediaKind.VIDEOS)))
        assertEquals("with a shortcut", listOf(screenshot), found(on.copy(quickFacet = SearchQuickFacet.SCREENSHOTS)))
        assertEquals("with words", listOf(photo), found(on.copy(text = "sample-1")))
        val cleared = on.copy(kind = SearchMediaKind.VIDEOS).clearFiltersKeepingQuery()
        assertEquals(LocalSearchFacets(text = "sample"), cleared)
        assertEquals(library, found(cleared))
        assertEquals("off keeps the other filters", LocalSearchFacets(text = "sample", kind = SearchMediaKind.PHOTOS),
            on.copy(kind = SearchMediaKind.PHOTOS).withFavourites(false))
    }

    @Test fun theOlderFavouritesShortcutIsTheSameChip() {
        val older = LocalSearchFacets(quickFacet = SearchQuickFacet.FAVOURITES)
        assertTrue(older.favouritesOn)
        assertEquals(LocalSearchFacets(), older.withFavourites(false))
        assertEquals(LocalSearchFacets(quickFacet = SearchQuickFacet.SCREENSHOTS, favouritesOnly = true),
            LocalSearchFacets(quickFacet = SearchQuickFacet.SCREENSHOTS).withFavourites(true))
        // Offered when there is something to find, or while on.
        assertFalse(LocalSearchFacets().offersFavourites(setOf(SearchStartChoice.VIDEOS)))
        assertTrue(LocalSearchFacets().offersFavourites(setOf(SearchStartChoice.FAVOURITES)))
        assertTrue(LocalSearchFacets(favouritesOnly = true).offersFavourites(emptySet()))
    }

    @Test fun aLivingAlbumKeepsTheFavouritesFilterOrIsNotOffered() {
        assertEquals(SearchQuickFacet.FAVOURITES,
            livingRuleFromSearch(LocalSearchFacets(favouritesOnly = true), { null })!!.category)
        assertNull("a rule holds one category", livingRuleFromSearch(LocalSearchFacets(favouritesOnly = true,
            quickFacet = SearchQuickFacet.SCREENSHOTS), { null }))
    }

    @Test fun thePhotoAtTheTopOrTheNearestOneLeftKeepsThePlace() {
        val before = (1L..40L).map { item(it, 100 - it) }
        val onScreen = before.subList(20, 29).map { it.uri }
        fun after(vararg gone: Long) = before.filter { it.id !in gone }
        assertEquals("nothing on screen left", 0 to 20, firstSurvivingAnchor(onScreen, before))
        assertEquals("three above left", 0 to 17, firstSurvivingAnchor(onScreen, after(3, 4, 5)))
        assertEquals("the top one left, and three above", 1 to 17, firstSurvivingAnchor(onScreen, after(3, 4, 5, 21)))
        assertNull(firstSurvivingAnchor(onScreen, before.take(20)))
        assertNull(firstSurvivingAnchor(emptyList(), before))
    }
}
