package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.*
import org.junit.Assert.*
import org.junit.Test

class GallerySemanticNavigationTest {
    private val photos = GalleryRoute(GalleryPage.Root(GalleryTab.PICTURES), "pictures-scroll")
    private val albums = GalleryRoute(GalleryPage.Root(GalleryTab.ALBUMS), "albums-scroll")
    private val settings = GalleryRoute(GalleryPage.Settings, "settings-scroll")
    private val insights = GalleryRoute(GalleryPage.LibraryInsights, "insights-scroll")

    @Test fun allPageKindsCanPushAndReturnToTheirCapturedUnderlay() {
        val pages = listOf(
            GalleryPage.Album("volume:bucket"), GalleryPage.Person("person-1"),
            GalleryPage.Settings, GalleryPage.LibraryStatus, GalleryPage.LibraryInsights,
            GalleryPage.SettingsDetail("privacy"), GalleryPage.Stories, GalleryPage.PhotoDna, GalleryPage.CleanUp,
            GalleryPage.Declutter, GalleryPage.HideAlbums, GalleryPage.CollectionsLanding,
            GalleryPage.PeopleReview, GalleryPage.HiddenPeople, GalleryPage.IgnoredPeople,
            GalleryPage.NeedsSplitting, GalleryPage.HiddenNeedsSplitting, GalleryPage.SamePerson,
            GalleryPage.SearchResults("query-snapshot"))
        for (page in pages) {
            val root = GalleryNavigation(listOf(photos))
            val child = GalleryRoute(page, "child-$page")
            val pushed = reduceGalleryNavigation(root, GalleryNavigationIntent.Push(child))
            assertEquals("push of $page", GalleryDirection.FORWARD, pushed.direction)
            assertEquals(1, pushed.navigation.depth)
            assertEquals(photos, pushed.navigation.returnTo)
            assertEquals(child, pushed.to)
            val choice = chooseGalleryBack(pushed.navigation, GalleryBackOwners())
            assertEquals(GalleryBackKind.POP_PAGE, choice.kind)
            assertEquals(photos, choice.to)
            val popped = reduceGalleryNavigation(pushed.navigation,
                GalleryNavigationIntent.CommitBack(child))
            assertEquals(GalleryDirection.BACK, popped.direction)
            assertEquals(root, popped.navigation)
        }
    }

    @Test fun nestedSettingsAndInsightsRestoreExactUnderlay() {
        val n = GalleryNavigation(listOf(photos, settings, insights,
            GalleryRoute(GalleryPage.SettingsDetail("diagnostics"), "detail-scroll")))
        assertEquals(3, n.depth)
        assertEquals(insights, chooseGalleryBack(n, GalleryBackOwners()).to)
        val afterDetail = reduceGalleryNavigation(n,
            GalleryNavigationIntent.CommitBack(n.current)).navigation
        assertEquals(settings, chooseGalleryBack(afterDetail, GalleryBackOwners()).to)
        val afterInsights = reduceGalleryNavigation(afterDetail,
            GalleryNavigationIntent.CommitBack(insights)).navigation
        assertEquals(photos, chooseGalleryBack(afterInsights, GalleryBackOwners()).to)
    }

    @Test fun simultaneousTabAndAlbumMutationIsOneSemanticPush() {
        val album = GalleryRoute(GalleryPage.Album("camera"), "album-grid")
        val n = galleryNestedRoute(GalleryNavigation(listOf(albums)), album)
        assertEquals(albums, n.returnTo)
        assertEquals(album, n.current)
        assertEquals(GalleryDirection.BACK,
            reduceGalleryNavigation(n, GalleryNavigationIntent.CommitBack(album)).direction)
        assertEquals(albums, reduceGalleryNavigation(n,
            GalleryNavigationIntent.CommitBack(album)).navigation.current)
    }

    @Test fun insightsRowReturnsViaExplicitRouteDespiteMultipleHostFlags() {
        val row = GalleryRoute(GalleryPage.Album("insights:large-files"), "row-scroll")
        val n = GalleryNavigation(listOf(photos, settings, insights, row))
        assertEquals(insights, chooseGalleryBack(n, GalleryBackOwners()).to)
        assertEquals(insights, reduceGalleryNavigation(n,
            GalleryNavigationIntent.CommitBack(row)).navigation.current)
    }

    @Test fun nestedPeopleBackPreservesHiddenGroupContext() {
        val hidden = GalleryRoute(GalleryPage.HiddenNeedsSplitting, "hidden-group-scroll")
        val person = GalleryRoute(GalleryPage.Person("group-id"), "person-scroll")
        val n = GalleryNavigation(listOf(albums, hidden, person))
        assertEquals(hidden, chooseGalleryBack(n, GalleryBackOwners()).to)
        assertEquals(albums, reduceGalleryNavigation(
            reduceGalleryNavigation(n, GalleryNavigationIntent.CommitBack(person)).navigation,
            GalleryNavigationIntent.CommitBack(hidden)).navigation.current)
    }

    @Test fun delegatePrecedenceAlwaysBeatsPagePop() {
        val n = GalleryNavigation(listOf(photos, settings))
        val cases = listOf(
            GalleryBackOwners(modal = true, ime = true, search = true, viewer = true, selection = true) to GalleryDelegate.MODAL,
            GalleryBackOwners(ime = true, search = true, viewer = true, selection = true) to GalleryDelegate.IME,
            GalleryBackOwners(search = true, viewer = true, selection = true) to GalleryDelegate.SEARCH,
            GalleryBackOwners(viewer = true, selection = true) to GalleryDelegate.VIEWER,
            GalleryBackOwners(selection = true) to GalleryDelegate.SELECTION)
        for ((owners, expected) in cases) {
            val choice = chooseGalleryBack(n, owners)
            assertEquals(expected, choice.delegate)
            assertEquals(GalleryBackKind.DELEGATE, choice.kind)
            assertNull(choice.to)
        }
    }

    @Test fun unknownHostFlagsAreExplicitInsteadOfAccidentalPop() {
        val n = GalleryNavigation(listOf(photos, settings))
        val choice = chooseGalleryBack(n,
            GalleryBackOwners(unmapped = setOf("nativePersonAlbum", "coverSession")))
        assertEquals(GalleryBackKind.UNMAPPED, choice.kind)
        assertEquals(setOf("nativePersonAlbum", "coverSession"), choice.reason)
        assertNull(choice.to)
    }

    @Test fun rootBackDelegatesToSystemAndTabsAreNotNestedPages() {
        for (tab in GalleryTab.entries) {
            val root = GalleryNavigation.root(tab, "scroll-${tab.name}")
            val expected = if (tab == GalleryTab.PICTURES)
                GalleryBackKind.SYSTEM_ROOT else GalleryBackKind.POP_PAGE
            assertEquals(expected, chooseGalleryBack(root, GalleryBackOwners()).kind)
            if (tab != GalleryTab.PICTURES) {
                val returned = reduceGalleryNavigation(root,
                    GalleryNavigationIntent.CommitBack(root.current)).navigation
                assertEquals(GalleryTab.PICTURES,
                    (returned.current.page as GalleryPage.Root).tab)
            }
        }
        val switched = reduceGalleryNavigation(GalleryNavigation(listOf(photos)),
            GalleryNavigationIntent.SwitchTab(albums))
        assertEquals(GalleryDirection.TAB_SWITCH, switched.direction)
        assertEquals(0, switched.navigation.depth)
        assertEquals(GalleryBackKind.POP_PAGE,
            chooseGalleryBack(switched.navigation, GalleryBackOwners()).kind)
    }

    @Test fun cancellationAndDuplicateCommitCannotPopAgain() {
        val n = GalleryNavigation(listOf(photos, settings, insights))
        val cancelled = reduceGalleryNavigation(n, GalleryNavigationIntent.CancelBack)
        assertSame(n, cancelled.navigation)
        assertEquals(GalleryDirection.NONE, cancelled.direction)
        val first = reduceGalleryNavigation(n, GalleryNavigationIntent.CommitBack(insights))
        assertEquals(settings, first.navigation.current)
        assertEquals(GalleryDirection.BACK, first.direction)
        val duplicate = reduceGalleryNavigation(first.navigation,
            GalleryNavigationIntent.CommitBack(insights))
        assertSame(first.navigation, duplicate.navigation)
        assertEquals(GalleryDirection.NONE, duplicate.direction)
    }

    @Test fun disabledMotionChangesOnlyMotionChoice() {
        val n = GalleryNavigation(listOf(photos, settings))
        val normal = reduceGalleryNavigation(n, GalleryNavigationIntent.CommitBack(settings))
        val reduced = reduceGalleryNavigation(n, GalleryNavigationIntent.CommitBack(settings),
            animationsDisabled = true)
        assertEquals(normal.navigation, reduced.navigation)
        assertEquals(normal.direction, reduced.direction)
        assertEquals(GalleryMotion.ANIMATED, normal.motion)
        assertEquals(GalleryMotion.IMMEDIATE, reduced.motion)
    }

    @Test fun invalidRootPushAndEmptyNavigationAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            GalleryNavigation(emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            reduceGalleryNavigation(GalleryNavigation(listOf(photos)),
                GalleryNavigationIntent.Push(albums))
        }
    }
}
