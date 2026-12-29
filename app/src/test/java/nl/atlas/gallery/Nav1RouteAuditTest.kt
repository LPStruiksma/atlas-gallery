package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.*
import org.junit.Assert.*
import org.junit.Test

/**
 * NAV-1 (#1808): the audited journeys must survive a semantic push/pop,
 * including origin identity, search context and an already-open Details sheet.
 * The MainActivity adapter is required to use these outcomes, not host flags.
 */
class Nav1RouteAuditTest {
    private val pictures = GalleryRoute(GalleryPage.Root(GalleryTab.PICTURES), "timeline:tile-42")
    private val collections = GalleryRoute(GalleryPage.Root(GalleryTab.ALBUMS), "collections:row-7")
    private fun push(nav: GalleryNavigation, page: GalleryPage, underlay: String) =
        reduceGalleryNavigation(nav, GalleryNavigationIntent.Push(GalleryRoute(page, underlay))).navigation
    private fun back(nav: GalleryNavigation) =
        reduceGalleryNavigation(nav, GalleryNavigationIntent.CommitBack(nav.current)).navigation

    @Test fun detailsPersonReturnsToSamePhotoAndOpenSheet() {
        val viewer = GalleryPage.Viewer("pictures:2026-12-10", "media:42", detailsOpen = true)
        val opened = push(GalleryNavigation(listOf(pictures)), viewer, "timeline:tile-42")
        val person = push(opened, GalleryPage.Person("native:7"), "person:grid-7")
        assertEquals(viewer, back(person).current.page)
        assertEquals("timeline:tile-42", back(person).current.underlayId)
        assertEquals(pictures, back(back(person)).current)
    }

    @Test fun personPhotoDetailsPersonIsReversible() {
        val root = GalleryNavigation(listOf(collections))
        val firstPerson = push(root, GalleryPage.Person("native:1"), "person:1")
        val firstPhoto = push(firstPerson,
            GalleryPage.Viewer("person:1", "media:101", true), "viewer:101")
        val nextPerson = push(firstPhoto, GalleryPage.Person("native:2"), "person:2")
        val nav = push(nextPerson,
            GalleryPage.Viewer("person:2", "media:202", true), "viewer:202")
        assertEquals(GalleryPage.Person("native:2"), back(nav).current.page)
        assertEquals(GalleryPage.Viewer("person:1", "media:101", true),
            back(back(nav)).current.page)
        assertEquals(GalleryPage.Person("native:1"), back(back(back(nav))).current.page)
    }

    @Test fun findPersonResultRetainsStartingPhoto() {
        val origin = push(GalleryNavigation(listOf(pictures)),
            GalleryPage.Viewer("pictures", "media:1", true), "tile:1")
        val results = push(origin, GalleryPage.FaceSearch("results:face-1"), "face:results")
        val target = push(results, GalleryPage.Person("native:21"), "person:21")
        assertEquals(results.current, back(target).current)
        assertEquals(origin.current, back(back(target)).current)
    }

    @Test fun wholeLibrarySearchReturnsToEachOrigin() {
        val sources = listOf(GalleryPage.Album("volume:camera"),
            GalleryPage.Person("native:7"), GalleryPage.Declutter)
        for (page in sources) {
            val origin = push(GalleryNavigation(listOf(collections)), page, "scroll:$page")
            val search = push(origin, GalleryPage.SearchResults("query:dogs"), "search:dogs")
            assertEquals(origin.current, back(search).current)
            assertEquals(collections, back(back(search)).current)
        }
    }

    @Test fun collectionsAlbumHighlightsCollectionsAndCurrentPlaceReturnsToRoot() {
        val nav = push(GalleryNavigation(listOf(collections)),
            GalleryPage.Album("volume:camera"), "album:scroll:11")
        assertEquals(GalleryTab.ALBUMS, nav.originTab)
        assertEquals(collections, nav.returnTo)
        assertEquals(GalleryNavigation(listOf(collections)),
            reduceGalleryNavigation(nav, GalleryNavigationIntent.SwitchTab(collections)).navigation)
    }

    @Test fun sameDestinationAndLateBackNeverPopDifferentPage() {
        val origin = GalleryNavigation(listOf(pictures))
        val viewer = push(origin, GalleryPage.Viewer("pictures", "media:7", false), "viewer:7")
        val repeat = push(viewer, viewer.current.page, viewer.current.underlayId)
        assertSame(viewer, repeat)
        val person = push(viewer, GalleryPage.Person("native:7"), "person:7")
        val after = back(person)
        assertSame(after, reduceGalleryNavigation(after,
            GalleryNavigationIntent.CommitBack(person.current)).navigation)
    }

    @Test fun nonPicturesRootGoesToPicturesBeforeSystemExit() {
        val root = GalleryNavigation.root(GalleryTab.ALBUMS, "collections")
        val previous = reduceGalleryNavigation(root,
            GalleryNavigationIntent.CommitBack(root.current)).navigation
        assertEquals(GalleryTab.PICTURES, (previous.current.page as GalleryPage.Root).tab)
        assertEquals(GalleryBackKind.SYSTEM_ROOT,
            chooseGalleryBack(previous, GalleryBackOwners()).kind)
    }

    @Test fun restorationRetainsCompleteRouteAndDetectsUnavailableMedia() {
        val opened = push(GalleryNavigation(listOf(pictures)),
            GalleryPage.Viewer("pictures", "media:42", true), "viewer:42")
        val n = push(opened, GalleryPage.Person("native:7"), "person:7")
        val restored = GalleryNavigationCodec.decode(GalleryNavigationCodec.encode(n))
        assertEquals(n, restored)
        val revoked = restored.withAccessibleMedia { it != "media:42" }
        assertEquals(pictures, revoked.current)
    }
}
