package nl.atlas.gallery

import nl.atlas.gallery.featurecuration.PhotoDnaPart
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
        assertEquals("saved page state has 1 fields, this version writes 24", tooShort?.message)
    }

    /** ONE-14A (#1898): a page of its own, so Back gives People back and a new process still has it. */
    @Test fun samePersonIsAPageOverPeople() {
        val home = NavPageState(tab = 2)
        val nav = navRootOf(home).commit(home.copy(samePersonOpen = true))
        assertEquals(GalleryPage.SamePerson, nav.current.page)
        assertEquals(home, nav.popped()?.state)
        val restored = restoredNavigation(GalleryNavigationCodec.encode(nav)).getOrThrow()
        assertEquals(nav.pages.map { it.pageState }, restored.pages.map { it.pageState })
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
        val cleanUp = collections.copy(cleanUpOpen = true)
        val insights = cleanUp.copy(insightsOpen = true)
        val nav = navRootOf(collections).commit(cleanUp).commit(insights)
        val row = nav.commit(pictures.copy(album = "DCIM/Synthetic", albumVolume = "external_primary",
            insightsReturn = true), NavCommit.JUMP)
        assertEquals(3, row.depth)
        assertEquals(insights, row.popped()!!.state)
        // The row leaves insightsOpen set (as openInsightsRow did before the
        // fix): the effect clearing it later must read as a close of the row.
        val leftOpen = nav.commit(insights.copy(tab = 0, cleanUpOpen = false, album = "DCIM/Synthetic",
            albumVolume = "external_primary", insightsReturn = true), NavCommit.JUMP)
        val effect = leftOpen.commit(leftOpen.state.copy(insightsOpen = false))
        assertEquals(insights, effect.state)
        assertEquals("a list from Storage lights Collections", 1, row.state.slabTab)
    }

    /** ONE-7 (#1222). */
    @Test fun everyPageOfCleanUpIsOneStepAndSurvivesProcessDeath() {
        val cleanUp = collections.copy(cleanUpOpen = true)
        val exact = cleanUp.copy(photoDnaOpen = true, photoDnaPart = PhotoDnaPart.EXACT)
        val nav = navRootOf(collections).commit(cleanUp).commit(exact)
        assertEquals(listOf(GalleryPage.Root(GalleryTab.ALBUMS), GalleryPage.CleanUp, GalleryPage.PhotoDna),
            nav.pages.map { it.page })
        assertEquals(cleanUp, nav.commit(cleanUp).state)
        assertEquals(collections, nav.commit(cleanUp).commit(collections).state)
        val restored = restoredNavigation(GalleryNavigationCodec.encode(nav)).getOrThrow()
        assertEquals(nav.pages.map { it.pageState }, restored.pages.map { it.pageState })
        // The app may have saved its place just before the update that brought Clean up and "Same person?".
        val before = album.encode().dropLast(3)
        assertEquals(21, before.size)
        assertEquals(album, NavPageState.decode(before).first)
    }

    @Test fun peopleFromTheCollectionsLandingReturnsToTheLanding() {
        val people = navRootOf(collections).commit(collections.copy(tab = 2, collectionsLandingOpen = false), NavCommit.JUMP)
        assertEquals(1, people.depth)
        assertEquals(collections, people.popped()!!.state)
    }

    @Test fun aRotationKeepsBothSearchStepsWithTheirOriginsOrDropsThemEverywhere() {
        val photo = nl.atlas.gallery.MediaRecord(1L, "content://media/external/images/media/1",
            "synthetic.png", "Pictures/Synthetic/", 1_000L, 1_000L, false)
        val origin = Same(listOf(photo) to photo.uri)
        val face = pictures.copy(faceOrigin = origin,
            faceStep = nl.atlas.gallery.featuresearch.face.FaceSearchStep.Results)
        val similar = pictures.copy(tab = 3, similarOrigin = origin,
            similarStep = nl.atlas.gallery.featuresearch.visual.FindSimilarStep.Results)
        // Face results under a person page, and Find similar, on one stack with a person filter.
        val nav = navRootOf(pictures).commit(face)
            .commit(pictures.copy(tab = 2, nativePersonAlbum = person), NavCommit.JUMP)
            .commit(similar, NavCommit.JUMP)
        val kept = nav.mapEntries {
            it.copy(personFilter = 7L).withoutComposeOnly(keepDeclutter = true, keepSearch = true)
        }
        assertEquals(nav.pages.map { it.pageState }, kept.pages.map { it.pageState })
        val dropped = nav.mapEntries { it.withoutComposeOnly(keepDeclutter = true, keepSearch = false) }
        assertEquals("no entry keeps a step or an origin, also not one under another page", emptyList<NavPageState>(),
            dropped.pages.map { it.pageState }.filter {
                it.holdsSearch || it.faceOrigin != null || it.similarOrigin != null
            })
        assertEquals(pictures.copy(tab = 3), dropped.state)
        assertEquals(person, dropped.popped()!!.state.nativePersonAlbum)
        // #2266: on the same People list the page of an imported person stays, with a search inside it.
        assertEquals("the person's page too", nav.mapEntries { it.copy(personFilter = 7L) }.pages.map { it.pageState },
            nav.mapEntries { it.copy(personFilter = 7L)
                .withoutComposeOnly(keepDeclutter = true, keepSearch = true, keepPerson = true) }.pages.map { it.pageState })
        // The default is still: nothing that lived in the old Activity's memory.
        assertEquals(pictures, face.withoutComposeOnly())
    }
}
