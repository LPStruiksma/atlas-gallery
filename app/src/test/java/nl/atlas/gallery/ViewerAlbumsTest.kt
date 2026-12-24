package nl.atlas.gallery

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.AtlasCollection
import nl.atlas.gallery.featurecollections.CollectionKind
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featurecollections.LivingAlbumState
import nl.atlas.gallery.featurecollections.LivingRule
import nl.atlas.gallery.featurecollections.LivingRuleFolder
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featureinsights.InsightsScope
import nl.atlas.gallery.featureinsights.InsightsType
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featureorganization.MediaAction
import nl.atlas.gallery.featureorganization.MediaActionContext
import nl.atlas.gallery.featureorganization.MediaActionKind
import nl.atlas.gallery.featureorganization.MediaActionPlace
import nl.atlas.gallery.featureorganization.mediaActionSet
import nl.atlas.gallery.featureorganization.planAlbumTransfer
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** ORG-2 (#1568): the viewer's "In albums" row and its Add to album entry. */
class ViewerAlbumsTest {
    private fun album(id: Long, title: String, members: List<MediaRecord>) = AlbumEntry(
        AtlasCollection(id, "uid-$id", CollectionKind.LIST, title, 1, 10L - id),
        members, members.indices.map { it.toLong() + 100 * id }, 0)

    @Test fun inAlbumsListsEveryAlbumThatHoldsThisItemInHomeOrder() {
        val a = photo(1)
        val b = photo(2)
        val video = photo(3, video = true)
        val albums = listOf(
            album(1, "Honeymoon", listOf(a, b)),
            album(2, "Best of 2026", listOf(b, video)),
            album(3, "ChatGPT Uploads", listOf(a)))
        assertEquals(listOf(ViewerAlbumLink("uid-1", "Honeymoon"), ViewerAlbumLink("uid-3", "ChatGPT Uploads")),
            viewerAlbumLinks(albums, a))
        assertEquals(listOf("Best of 2026"), viewerAlbumLinks(albums, video).map { it.title })
        assertTrue("absent when the item is in no album", viewerAlbumLinks(albums, photo(9)).isEmpty())
        assertTrue(viewerAlbumLinks(emptyList(), a).isEmpty())
    }

    @Test fun theSameIdOnAnotherVolumeIsAnotherItem() {
        val card = photo(1, volume = "1234-abcd")
        val albums = listOf(album(1, "Honeymoon", listOf(photo(1))))
        assertTrue(viewerAlbumLinks(albums, card).isEmpty())
    }

    @Test fun theSharedPolicyOffersAddToAlbumInTheViewerForPhotosAndVideos() {
        for (kind in listOf(MediaActionKind.PHOTO, MediaActionKind.VIDEO)) {
            val set = mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER, kind),
                setOf(MediaAction.ADD_TO_ALBUM))
            assertTrue(kind.name, MediaAction.ADD_TO_ALBUM in set.visible + set.more)
        }
    }

    @Test fun anAlbumLayerIsItsOwnPlaceOnTheStack() {
        val layer = DetailsLayer.ListAlbum("uid-1")
        val stack = emptyList<DetailsLayer>().pushDetailsLayer(layer).pushDetailsLayer(layer)
        assertEquals("a double tap opens it once", listOf<DetailsLayer>(layer), stack)
        assertTrue(stack.popDetailsLayer().isEmpty())
    }

    // ALBUM-M1e (#1966): Move and Copy to folder of the open item.

    private val family = AlbumTransferTarget("external_primary", "Pictures/Family/", "Family")
    private val list = listOf(photo(1), photo(2, video = true), photo(3))
    private fun ViewerFolders.move(record: MediaRecord, target: AlbumTransferTarget = family, taken: Set<String> = emptySet()) =
        onMoved(planAlbumTransfer(AlbumTransferMode.MOVE, target, listOf(record), taken))

    @Test fun android10GetsNoFolderRows() {
        assertFalse(folderRowsShown(29))
        assertTrue(folderRowsShown(30))
    }

    @Test fun thePickerIsForTheItemOfTheSheetAndClosesOnce() {
        val folders = ViewerFolders()
        folders.sheetUri = list[1].uri
        folders.pick(AlbumTransferMode.MOVE, list[1].uri)
        assertNull("the sheet makes room", folders.sheetUri)
        assertEquals(list[1].uri, folders.picking?.uri)
        assertTrue(folders.closePicker())
        assertFalse("the next Back is the viewer's", folders.closePicker())
        folders.sheetUri = list[0].uri
        folders.pick(AlbumTransferMode.COPY, list[0].uri)
        folders.sheetUri = list[0].uri
        folders.reset()
        assertNull(folders.picking)
        assertNull("another viewer never finds this one's sheet", folders.sheetUri)
    }

    @Test fun onlyTheOneItemIsSelectedAsTheLibraryHasItNow() {
        val folders = ViewerFolders()
        val selection = checkNotNull(folders.selectionOf(list[1].uri, list, 7L))
        assertEquals(listOf(list[1]), selection.source)
        assertEquals(setOf(list[1].uri), selection.uris)
        assertNull("an item that is gone", folders.selectionOf(list[1].uri, list - list[1], 7L))
        // Until the library has followed a move, the next one starts from the new folder and name.
        folders.move(list[0], taken = setOf(list[0].name))
        val moved = checkNotNull(folders.selectionOf(list[0].uri, list, 7L)).source.single()
        assertEquals("Pictures/Family/" to "IMG_1(1).jpg", moved.relativePath to moved.name)
        assertSame("the others are as they were", list[1], folders.placed(list[1]))
    }

    /** The library's record is the newer one as soon as it has the item in its new folder. */
    @Test fun aNewNameInTheLibraryOrInDetailsIsTheOneThatCounts() = runBlocking {
        val folders = ViewerFolders()
        folders.move(list[0])
        folders.follow(list)
        assertEquals("the library has not seen the move", "Pictures/Family/", folders.placed(list[0]).relativePath)
        val renamed = list[0].copy(relativePath = "Pictures/Family/", name = "Boat.jpg")
        folders.follow(listOf(renamed))
        assertEquals("Details follows", "Boat.jpg", folders.placed(list[0]).name)
        assertEquals("Boat.jpg", checkNotNull(folders.selectionOf(list[0].uri, listOf(renamed), 7L)).source.single().name)
        // Typed in Details: it counts before the library is read again, also for an item that never moved.
        folders.onRenamed(folders.placed(list[0]), "Sail.jpg")
        assertEquals("Sail.jpg", checkNotNull(folders.selectionOf(list[0].uri, listOf(renamed), 7L)).source.single().name)
        folders.onRenamed(list[2], "Pier.jpg")
        assertEquals("DCIM/Camera/" to "Pier.jpg", folders.placed(list[2]).let { it.relativePath to it.name })
        assertSame("a new name takes nothing out of a list", list,
            folders.remaining(list, list[2].uri, ViewerPage(searches = listOf(LocalSearchFacets(text = "IMG_3"))))?.first)
    }

    /** Moved here from Camera to Family, and later by the grid or another app. */
    @Test fun aLaterMoveInTheLibraryCountsAnOlderReadDoesNot() = runBlocking {
        val folders = ViewerFolders()
        fun library(path: String) = listOf(list[0].copy(relativePath = path))
        fun now() = folders.placed(list[0]).relativePath
        folders.move(list[0])
        folders.follow(library("DCIM/Camera/"))
        assertEquals("read before the move", "Pictures/Family/", now())
        folders.follow(library("Pictures/Family/"))
        folders.follow(library("Pictures/Trips/"))
        assertEquals("moved on to another folder", "Pictures/Trips/", now())
        folders.follow(library("DCIM/Camera/"))
        assertEquals("and back to the first one", "DCIM/Camera/", now())
        // Without a read in between, the first one that knows of the move may already know the next one too.
        folders.move(list[0])
        folders.follow(library("Pictures/Trips/"))
        assertEquals("Pictures/Trips/", now())
    }

    private val camera = ViewerPage(AlbumRoute("DCIM/Camera/", AlbumMediaFilter.ALL, "external_primary"))

    @Test fun afterAMoveTheNextItemIsShownElseTheOneBeforeElseNothing() {
        val folders = ViewerFolders()
        assertSame("nothing moved", list, folders.remaining(list, list[1].uri, camera)?.first)
        folders.move(list[1])
        assertSame("a list that still holds it stays the same", list,
            folders.remaining(list, list[1].uri, ViewerPage())?.first)
        assertEquals(listOf(list[0], list[2]) to list[2].uri, folders.remaining(list, list[1].uri, camera))
        assertEquals("the user swiped on meanwhile", listOf(list[0], list[2]) to list[0].uri,
            folders.remaining(list, list[0].uri, camera))
        folders.move(list[2])
        assertEquals("nothing after it", listOf(list[0]) to list[0].uri, folders.remaining(list, list[2].uri, camera))
        folders.move(list[0])
        assertNull("nothing left", folders.remaining(list, list[0].uri, camera))
        folders.move(folders.placed(list[0]), AlbumTransferTarget("external_primary", "DCIM/Camera/", "Camera"))
        assertEquals("moved back", list.take(1), folders.remaining(list, list[0].uri, camera)?.first)
    }

    /** Every kind of list, by the filters that make it: does it still hold a photo after its move to Family? */
    @Test fun aListLetsGoOnlyOfWhatItsOwnFiltersNoLongerHold() {
        val folders = ViewerFolders()
        val shot = photo(4).copy(relativePath = "DCIM/Screenshots/", name = "Screenshot_4.jpg")
        fun stays(page: ViewerPage, item: MediaRecord = list[0]): Boolean {
            folders.reset()
            folders.move(item)
            return folders.remaining(listOf(item), item.uri, page) != null
        }
        fun storage(scope: InsightsScope) = ViewerPage(
            AlbumRoute(INSIGHTS_ROUTE_PREFIX + scope.encode(), AlbumMediaFilter.ALL, INSIGHTS_ROUTE_VOLUME))
        fun search(facets: LocalSearchFacets) = ViewerPage(searches = listOf(facets))
        val inCamera = SearchAlbumLocation("external_primary", "DCIM/Camera/")
        val inFamily = SearchAlbumLocation("external_primary", "Pictures/Family/")
        val family = setOf(AlbumBucketKey("external_primary", "Pictures/Family/"))

        assertTrue("Pictures", stays(ViewerPage()))
        assertFalse("a folder", stays(camera))
        assertFalse("into a folder kept out of Pictures", stays(ViewerPage(hiddenFolders = family)))
        assertTrue("Storage, Videos", stays(storage(InsightsScope.Type(InsightsType.VIDEOS)), list[1]))
        assertTrue("Storage, a year", stays(storage(InsightsScope.Year(null)), list[0].copy(takenAtMillis = 0L)))
        assertFalse("Storage, a folder", stays(storage(InsightsScope.Folder("external_primary", "DCIM/Camera/"))))
        assertFalse("Search, Screenshots", stays(search(LocalSearchFacets(quickFacet = SearchQuickFacet.SCREENSHOTS)), shot))
        assertFalse("a folder chip", stays(search(LocalSearchFacets(albumLocations = setOf(inCamera)))))
        assertTrue("both folder chips", stays(search(LocalSearchFacets(albumLocations = setOf(inCamera, inFamily)))))
        assertFalse("the folder's name typed", stays(search(LocalSearchFacets(text = "camera"))))
        assertTrue("the file's name typed", stays(search(LocalSearchFacets(text = "IMG_1"))))
        assertTrue("found by what it shows", stays(search(LocalSearchFacets(text = "boat on a lake"))))
        assertTrue("a person", stays(search(LocalSearchFacets(nativePersonKeys = setOf("someone")))))
        assertFalse("a person in a folder", stays(search(LocalSearchFacets(nativePersonKeys = setOf("someone"),
            albumLocations = setOf(inCamera)))))

        fun album(rule: LivingRule, pinned: Boolean = false) = ViewerPage(living = LivingAlbumState(rule, 1L,
            LivingAlbumState.Phase.READY, pinnedKeys = if (pinned) setOf(MediaKey(list[0].volumeName, list[0].id)) else emptySet()))
        val ofCamera = LivingRule(folders = listOf(LivingRuleFolder("DCIM/Camera/", "external_primary")))
        assertFalse("a living album by folder", stays(album(ofCamera)))
        assertTrue("added to it by hand", stays(album(ofCamera, pinned = true)))
        assertTrue("a living album of videos", stays(album(LivingRule(mediaKind = SearchMediaKind.VIDEOS)), list[1]))
    }

    @Test fun aViewerAboveAFolderPageKeepsWaitingForItsFirstCheck() {
        val layer = DetailsLayer.Photo(list, list[0].uri)
        val restored = LiveDetailsPhotos(layer, checkFirst = true)
        assertFalse(restored.leave(list.drop(1) to list[1].uri))
        assertNull("drawn only after the check", restored.shown)
        assertFalse(restored.apply(restored.items))
        assertEquals(list.drop(1) to list[1].uri, restored.shown?.let { it.items to it.startUri })
        assertTrue("nothing left", restored.leave(null))
        assertNull(restored.shown)
    }
}
