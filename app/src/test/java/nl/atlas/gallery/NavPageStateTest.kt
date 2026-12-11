package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.GalleryNavigationCodec
import nl.atlas.gallery.featuredesign.GalleryPage
import nl.atlas.gallery.featuredesign.GalleryTab
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** NAV-1 (#1808): the page flags as one back stack. Synthetic names only. */
class NavPageStateTest {
    private val pictures = NavPageState()
    private val collections = NavPageState(tab = 1, collectionsLandingOpen = true)
    private val album = collections.copy(tab = 0, collectionsLandingOpen = false, album = "DCIM/Synthetic", albumVolume = "external_primary",
        albumReturnToAlbums = true)
    private val person = NativePersonAlbumRequest(PersonKey("synthetic-person"), "Synthetic")

    @Test fun openPushesAndCloseReturnsToTheEntryUnderItExactlyAsItWas() {
        val category = collections.copy(collectionsLandingOpen = false)
        val opened = navRootOf(collections).commit(category).commit(album)
        assertEquals(2, opened.depth)
        assertEquals(GalleryPage.Album("external_primary:DCIM/Synthetic"), opened.current.page)
        // The album's own close names its parent (Albums): back to that entry.
        val closed = opened.commit(album.copy(album = null, albumVolume = null, albumReturnToAlbums = false, tab = 1))
        assertEquals(1, closed.depth)
        assertEquals(category, closed.state)
        // A close that guesses a parent which is not under it still pops one step.
        val guessed = navRootOf(collections).commit(album)
            .commit(album.copy(album = null, albumVolume = null, albumReturnToAlbums = false, tab = 3, settingsOpen = false))
        assertEquals(collections, guessed.state)
    }

    @Test fun detailsPersonBackLandsWhereThePersonWasOpenedNotOnCollections() {
        // #1808 audit: Pictures -> person page -> Back.
        val nav = navRootOf(pictures).commit(pictures.copy(tab = 2, nativePersonAlbum = person))
        val back = nav.commit(nav.state.copy(nativePersonAlbum = null, tab = 1, collectionsLandingOpen = true))
        assertEquals(pictures, back.state)
    }

    @Test fun sameFlagsOnTheSamePageEditInPlace() {
        val nav = navRootOf(collections).commit(album)
        val filtered = nav.commit(nav.state.copy(albumSelectedFilter = nl.atlas.gallery.featurealbums.AlbumMediaFilter.VIDEOS))
        assertEquals(1, filtered.depth)
        assertEquals(collections, filtered.popped()!!.state)
    }

    @Test fun tabSwitchOnARootReplacesIt() {
        val nav = navRootOf(pictures).commit(pictures.copy(tab = 3))
        assertEquals(0, nav.depth)
        assertEquals(GalleryPage.Root(GalleryTab.SEARCH), nav.current.page)
    }

    @Test fun aJumpToAnotherRootPushesSoBackReturns() {
        val personPage = navRootOf(pictures).commit(pictures.copy(tab = 2, nativePersonAlbum = person))
        val search = personPage.commit(personPage.state.copy(nativePersonAlbum = null, tab = 3), NavCommit.JUMP)
        assertEquals(2, search.depth)
        assertEquals(person, search.popped()!!.state.nativePersonAlbum)
        // Without the jump, leaving the person for a root is a close.
        assertEquals(0, personPage.commit(personPage.state.copy(nativePersonAlbum = null, tab = 3)).depth)
    }

    @Test fun slabTapStartsOverAtThatRoot() {
        val deep = navRootOf(collections).commit(album).commit(album.copy(settingsOpen = true))
        val reset = deep.commit(NavPageState(tab = 2), NavCommit.RESET)
        assertEquals(0, reset.depth)
        assertEquals(GalleryPage.Root(GalleryTab.PEOPLE), reset.current.page)
    }

    @Test fun collectionsAlbumLightsCollections() {
        assertEquals(1, album.slabTab)
        assertEquals(0, album.copy(albumReturnToAlbums = false).slabTab)
    }

    @Test fun faceStepChangesNeverPushAStep() {
        val choose = NavPageState(faceStep = nl.atlas.gallery.featuresearch.face.FaceSearchStep.ChooseReference)
        val nav = navRootOf(pictures).commit(choose)
        val results = nav.commit(choose.copy(faceStep = nl.atlas.gallery.featuresearch.face.FaceSearchStep.Results))
        assertEquals(1, results.depth)
        assertEquals(GalleryPage.FaceSearch("face"), results.current.page)
    }

    @Test fun processDeathKeepsRouteFlagsAndDropsEntriesThatNeededMemory() {
        val nav = navRootOf(collections).commit(album).commit(album.copy(settingsOpen = true))
        val restored = restoredNavigation(GalleryNavigationCodec.encode(nav)).getOrThrow()
        assertEquals(nav.pages.map { it.pageState }, restored.pages.map { it.pageState })
        val withPerson = navRootOf(pictures).commit(pictures.copy(tab = 2, nativePersonAlbum = person))
            .commit(pictures.copy(tab = 2, nativePersonAlbum = person, settingsOpen = true))
        val restoredPerson = restoredNavigation(GalleryNavigationCodec.encode(withPerson)).getOrThrow()
        assertEquals(0, restoredPerson.depth)
        assertNull(restoredPerson.state.nativePersonAlbum)
        // A copy this version can't read keeps its decoder's reason, never a bare null.
        val failure = restoredNavigation(listOf("garbage")).exceptionOrNull()
        assertEquals(true, failure?.message?.isNotBlank())
        val tooShort = runCatching { NavPageState.decode(listOf("0")) }.exceptionOrNull()
        assertEquals("saved page state has 1 fields, this version writes 20", tooShort?.message)
    }

    @Test fun rosterChangeClearsPersonFiltersAndCollapsesEqualEntries() {
        val nav = navRootOf(NavPageState(tab = 2)).commit(NavPageState(tab = 2, personFilter = 7L))
        val mapped = nav.mapEntries { it.copy(personFilter = null) }
        assertEquals(0, mapped.depth)
    }

    @Test fun sameComparesByIdentity() {
        val list = listOf<MediaRecord>()
        assertEquals(Same(list), Same(list))
        assertEquals(false, Same(ArrayList<MediaRecord>()) == Same(ArrayList<MediaRecord>()))
    }

    @Test fun anInsightsRowOpensOnTopOfInsights() {
        val insights = pictures.copy(settingsOpen = true, insightsOpen = true)
        val nav = navRootOf(pictures).commit(pictures.copy(settingsOpen = true)).commit(insights)
        val row = nav.commit(pictures.copy(album = "DCIM/Synthetic", albumVolume = "external_primary",
            insightsReturn = true), NavCommit.JUMP)
        assertEquals(3, row.depth)
        assertEquals(insights, row.popped()!!.state)
        // The row leaves insightsOpen set (as openInsightsRow did before the
        // fix): the effect clearing it later must read as a close of the row.
        val leftOpen = nav.commit(insights.copy(settingsOpen = false, album = "DCIM/Synthetic",
            albumVolume = "external_primary", insightsReturn = true), NavCommit.JUMP)
        val effect = leftOpen.commit(leftOpen.state.copy(insightsOpen = false))
        assertEquals(insights, effect.state)
    }

    @Test fun peopleFromTheCollectionsLandingReturnsToTheLanding() {
        val people = navRootOf(collections).commit(collections.copy(tab = 2, collectionsLandingOpen = false), NavCommit.JUMP)
        assertEquals(1, people.depth)
        assertEquals(collections, people.popped()!!.state)
    }
}
