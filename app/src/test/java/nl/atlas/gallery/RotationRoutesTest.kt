package nl.atlas.gallery

import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** ROT-1 (#1192): what a rotation may and may not bring back. */
class RotationRoutesTest {
    private fun record(i: Int, video: Boolean = false) = MediaRecord(
        i.toLong(), "content://media/external/images/media/$i", "ATLAS_$i.png",
        "Pictures/ROT/", 1_000L + i, 1_000_000L - i, video)

    private val full = GalleryMediaGrant(images = true, videos = true, selected = false)
    private val items = (1..4).map { record(it) }

    private fun viewer(grants: GalleryMediaGrant = full, epoch: Long = 7L) =
        RotationRoutes.ViewerRoute(items, items[2].uri, false, grants, epoch)

    @Test fun viewerComesBackOnlyOnTheGrantThatOpenedIt() {
        val routes = RotationRoutes()
        routes.viewer = viewer()
        val back = routes.restorableViewer(full, 7L, showable = true) { true }
        assertNotNull(back)
        assertSame(items, back!!.items)
        assertEquals(items[2].uri, back.focusedUri)

        // KEEP-1 (#2181): a newer library on the same grant keeps it while the photo exists.
        assertSame(back, routes.restorableViewer(full, 8L, showable = true) { it == items[2].uri })
        assertNull(routes.restorableViewer(full, 8L, showable = true) { false })

        // A changed grant, a hidden publication or no access: nothing returns.
        assertNull(routes.restorableViewer(full.copy(videos = false), 7L, showable = true) { true })
        assertNull(routes.restorableViewer(full, 7L, showable = false) { true })
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        routes.viewer = viewer(grants = none)
        assertNull(routes.restorableViewer(none, 7L, showable = true) { true })
        routes.viewer = viewer(epoch = -1L)
        assertNull(routes.restorableViewer(full, -1L, showable = true) { true })
        routes.viewer = null
        assertNull(routes.restorableViewer(full, 7L, showable = true) { true })
    }

    @Test fun searchRouteKeepsTheTextAndScopeItWasTypedWith() {
        val search = RotationRoutes.SearchRoute("3:null:null:null:null:false:false", "beach",
            AtlasSearchScope.LIBRARY, full)
        assertEquals("beach", search.query)
        assertEquals(AtlasSearchScope.LIBRARY, search.scope)
    }

    /** #1920: the search of each page on the back stack. */
    private fun RotationRoutes.at(depth: Int, route: String, grants: GalleryMediaGrant = full) =
        searchAt(depth, route, grants, AtlasSearchScope.THIS_SCREEN)

    @Test fun backAndARecreationFindEachPagesOwnSearch() {
        val routes = RotationRoutes()
        val pictures = routes.at(0, "pictures")
        pictures.query = "beach"
        val album = routes.at(1, "album")
        assertEquals("a page opened on top starts with its own search", "", album.query)
        album.facets = LocalSearchFacets(nativePersonKeys = setOf("ada"))
        // A recreated Activity asks again at the same place.
        assertSame(album, routes.at(1, "album"))
        assertSame("Back to Pictures", pictures, routes.at(0, "pictures"))
        assertEquals("beach", pictures.query)
        // Opened again, the album is a new visit.
        assertFalse(routes.at(1, "album").active)
    }

    @Test fun aPageOverAnotherOneSharesItsSearchAndDoesNotEndIt() {
        val routes = RotationRoutes()
        val album = routes.at(1, "album")
        album.query = "beach"
        // Settings, face results or a deck over the album have the same route.
        assertSame(album, routes.at(2, "album"))
        assertSame(album, routes.at(3, "album"))
        assertSame(album, routes.at(1, "album"))
    }

    @Test fun anotherTabOrASlabTapFromAnOpenPageStartsWithoutASearch() {
        val routes = RotationRoutes()
        routes.at(0, "people").query = "ada"
        assertFalse(routes.at(0, "pictures").active)
        assertFalse(routes.at(0, "people").active)
        routes.at(0, "people").query = "ada"
        routes.at(1, "person")
        routes.forgetSearches()
        assertFalse(routes.at(0, "people").active)
    }

    @Test fun aSearchReturnsOnlyOnThePhotoAccessItWasTypedOn() {
        val routes = RotationRoutes()
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        val kept = routes.at(0, "pictures").also { it.query = "beach" }
        assertFalse("without access nothing is searched", routes.at(0, "pictures", none).active)
        assertSame("the grant flickered while the Activity went away", kept, routes.at(0, "pictures"))
        assertFalse(routes.at(0, "pictures", full.copy(videos = false)).active)
        assertFalse("and it does not come back later", routes.at(0, "pictures").active)
    }

    @Test fun peopleGenerationIsKeptForTheSameListAndRenewedForAnother() {
        val routes = RotationRoutes()
        val first = listOf("a")
        val token = routes.peopleGeneration(first)
        assertEquals(token, routes.peopleGeneration(first))
        assertNotEquals(token, routes.peopleGeneration(listOf("a")))
    }

    @Test fun playIntentIsCarriedOnceAndOnlyAfterARestore() {
        val playback = ViewerRotationPlayback()
        playback.pausedPlayingUri = "content://v/1"
        // A plain pause (screen off, shade) arms nothing by itself.
        assertNull(playback.autoPlayUri)
        playback.armAutoPlay()
        assertEquals("content://v/1", playback.autoPlayUri)
        assertNull(playback.pausedPlayingUri)
        // Another video never consumes it; the matching one does, once.
        playback.consumeAutoPlay("content://v/2")
        assertEquals("content://v/1", playback.autoPlayUri)
        playback.consumeAutoPlay("content://v/1")
        assertNull(playback.autoPlayUri)
    }

    @Test fun closingOrReopeningTheViewerForgetsPositionsAndIntent() {
        val playback = ViewerRotationPlayback()
        playback.positions.save("content://v/1", 4_200L)
        playback.pausedPlayingUri = "content://v/1"
        assertEquals(4_200L, playback.positions.get("content://v/1"))
        playback.clear()
        assertNull(playback.positions.find("content://v/1"))
        assertNull(playback.pausedPlayingUri)
        assertNull(playback.autoPlayUri)
    }

    @Test fun declutterReviewIsKeptOnlyForTheSameDeckChoiceAndGeneration() {
        val retention = DeclutterReviewRetention()
        val key = DeclutterReviewRetention.Key(items, "scope", chosen = false, generation = 0)
        assertNull(retention.restoredReview(key))
        val session = DeclutterSession().decide(items, discard = true)
            .decide(items, discard = true)
        retention.saveReview(key, items, session, reviewing = true, searchText = "x",
            searchScope = AtlasSearchScope.LIBRARY)

        val same = retention.restoredReview(
            DeclutterReviewRetention.Key(items, "scope", chosen = false, generation = 0))
        assertNotNull(same)
        assertSame(session, same!!.session)
        assertSame(items, same.reviewDeck)
        assertEquals(2, same.session.stagedCount)
        assertEquals(2, same.session.position)
        assertTrue(same.reviewing)
        assertEquals("x", same.searchText)
        assertEquals(AtlasSearchScope.LIBRARY, same.searchScope)

        // A replaced deck, another scope, the other resume choice, or a restart: fresh start.
        assertNull(retention.restoredReview(
            DeclutterReviewRetention.Key(items.toList(), "scope", false, 0)))
        assertNull(retention.restoredReview(
            DeclutterReviewRetention.Key(items, "other", false, 0)))
        assertNull(retention.restoredReview(
            DeclutterReviewRetention.Key(items, "scope", true, 0)))
        assertNull(retention.restoredReview(
            DeclutterReviewRetention.Key(items, "scope", false, 1)))
        retention.clear()
        assertNull(retention.restoredReview(key))
    }

    @Test fun resumeChoiceIsKeptOnlyForTheSameSource() {
        val retention = DeclutterReviewRetention()
        assertNull(retention.restoredResume(items, "scope", 0))
        retention.saveResume(items, "scope", 0, true)
        assertEquals(true, retention.restoredResume(items, "scope", 0))
        assertNull(retention.restoredResume(items.toList(), "scope", 0))
        assertNull(retention.restoredResume(items, "scope", 1))
        retention.saveResume(items, "scope", 0, null)
        assertNull(retention.restoredResume(items, "scope", 0))
        assertFalse(retention.restoredResume(items, "other", 0) == true)
    }

    @Test fun detailsStackRestoresOnlyForItsExactViewerAndGrant() {
        val routes = RotationRoutes()
        val parent = viewer()
        routes.viewer = parent
        val layers = listOf(
            DetailsLayer.Day(20000L),
            DetailsLayer.Photo(items, items[1].uri),
            DetailsLayer.Folder(nl.atlas.gallery.featurealbums.AlbumRoute(
                "Pictures/ROT/", nl.atlas.gallery.featurealbums.AlbumMediaFilter.ALL, "external"))
        )
        routes.captureDetailsLayers(parent, layers, detailsOpen = true)

        val restored = routes.restorableDetailsLayers(full, 7L, true) { true }
        assertNotNull(restored)
        assertSame(layers, restored!!.layers)
        assertTrue(restored.detailsOpen)
        assertEquals(3, restored.layers.size)

        assertNull(routes.restorableDetailsLayers(full.copy(videos = false), 7L, true) { true })
        // KEEP-1 (#2181): a library change keeps the stack, but not on a photo that is gone.
        assertSame(layers, routes.restorableDetailsLayers(full, 8L, true) { true }?.layers)
        assertNull(routes.restorableDetailsLayers(full, 8L, true) { false })
        assertNull(routes.restorableDetailsLayers(full, 7L, false) { true })
        routes.viewer = viewer().let {
            RotationRoutes.ViewerRoute(items.toList(), it.focusedUri, it.hidden, it.grants, it.epoch)
        }
        assertNull("an equal-content replacement must not inherit Details",
            routes.restorableDetailsLayers(full, 7L, true) { true })
        routes.viewer = RotationRoutes.ViewerRoute(items, items[0].uri, false, full, 7L)
        assertNull("a different parent photo cannot inherit Details",
            routes.restorableDetailsLayers(full, 7L, true) { true })
    }

    @Test fun detailsBackPopAndNewViewerClearNeverReopenAnOldStack() {
        val routes = RotationRoutes()
        val parent = viewer()
        routes.viewer = parent
        val day = DetailsLayer.Day(20000L)
        val photo = DetailsLayer.Photo(items, items[0].uri)
        routes.captureDetailsLayers(parent, listOf(day, photo), detailsOpen = true)
        val once = requireNotNull(routes.restorableDetailsLayers(full, 7L, true) { true })
            .layers.popDetailsLayer()
        assertEquals(listOf(day), once)
        routes.captureDetailsLayers(parent, once, detailsOpen = true)
        assertEquals(listOf(day), routes.restorableDetailsLayers(full, 7L, true) { true }?.layers)
        routes.captureDetailsLayers(parent, once.popDetailsLayer(), detailsOpen = true)
        assertEquals(emptyList<DetailsLayer>(), routes.restorableDetailsLayers(full, 7L, true) { true }?.layers)
        routes.captureDetailsLayers(parent, emptyList(), detailsOpen = false)
        assertNull(routes.restorableDetailsLayers(full, 7L, true) { true })
        routes.captureDetailsLayers(parent, listOf(day), detailsOpen = true)
        routes.clearDetailsLayers()
        assertNull(routes.restorableDetailsLayers(full, 7L, true) { true })
        routes.viewer = null
        assertNull(routes.restorableDetailsLayers(full, 7L, true) { true })
        // A fresh Activity ViewModel starts with no mirror; there is no disk/Bundle path.
        assertNull(RotationRoutes().restorableDetailsLayers(full, 7L, true) { true })
    }

    /** KEEP-2 (#2266): a newer library no longer closes them; the results follow it. */
    @Test fun resultRoutesRequireTheSameGrantAfterRotationAndNeverAnOlderLibrary() {
        val routes = RotationRoutes()
        routes.resultGate = RotationRoutes.DeclutterGate(full, 7L)
        assertTrue(routes.resultGateHolds(full, 7L, showable = true))
        assertFalse(routes.resultGateHolds(full.copy(images = false), 7L, showable = true))
        assertTrue("a newer library", routes.resultGateHolds(full, 8L, showable = true))
        assertFalse("an older one", routes.resultGateHolds(full, 6L, showable = true))
        assertFalse(routes.resultGateHolds(full, 7L, showable = false))
        assertFalse(routes.resultGateHolds(full, 8L, showable = false))
        routes.clearResults()
        assertFalse(routes.resultGateHolds(full, 7L, showable = true))
    }

    @Test fun anOpenSearchRecordsItsPairOnceAndTheLastCloseForgetsIt() {
        val routes = RotationRoutes()
        routes.trackResults(open = false, full, 7L, showable = true)
        assertNull(routes.resultGate)
        routes.trackResults(open = true, full, 7L, showable = false)
        assertNull("nothing showable admits no search", routes.resultGate)
        routes.trackResults(open = true, full, 7L, showable = true)
        val opened = routes.resultGate
        assertTrue(routes.resultGateHolds(full, 7L, showable = true))
        // A later frame never moves the pair by itself: that needs a recheck.
        routes.trackResults(open = true, full, 8L, showable = true)
        assertSame(opened, routes.resultGate)
        routes.trackResults(open = false, full, 8L, showable = true)
        assertNull(routes.resultGate)
    }

    @Test fun aNewerLibraryRechecksAnOpenSearchAndAnotherGrantClosesIt() {
        val routes = RotationRoutes()
        assertEquals("no search open", RotationRoutes.ResultsFence.KEEP,
            routes.resultsFence(full.copy(videos = false), 9L, showable = true))
        routes.trackResults(open = true, full, 7L, showable = true)
        assertEquals(RotationRoutes.ResultsFence.KEEP, routes.resultsFence(full, 7L, showable = true))
        assertEquals(RotationRoutes.ResultsFence.RECHECK, routes.resultsFence(full, 8L, showable = true))
        routes.resultsRechecked(full, 8L)
        assertTrue(routes.resultGateHolds(full, 8L, showable = true))
        assertFalse("never back to the library before it", routes.resultGateHolds(full, 7L, showable = true))
        for (changed in listOf(full.copy(videos = false), full.copy(selected = true),
            GalleryMediaGrant(images = false, videos = false, selected = false)))
            assertEquals("$changed", RotationRoutes.ResultsFence.CLOSE,
                routes.resultsFence(changed, 8L, showable = true))
        assertEquals(RotationRoutes.ResultsFence.CLOSE, routes.resultsFence(full, 8L, showable = false))
        // A search closed while the recheck ran stays closed.
        routes.trackResults(open = false, full, 8L, showable = true)
        routes.resultsRechecked(full, 9L)
        assertNull(routes.resultGate)
    }

    @Test fun aPersonPageKeepsItsSearchUntilThePhotoAccessChanges() {
        val routes = RotationRoutes()
        val search = routes.personSearch(1L, full)
        search.queryState.value = "beach"
        assertSame("behind a photo, a rotation or a newer library", search, routes.personSearch(1L, full))
        assertEquals("another opening of the same person", "", routes.personSearch(2L, full).queryState.value)
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        assertEquals("nothing is shown without access", "", routes.personSearch(1L, none).queryState.value)
        val picked = full.copy(images = false, videos = false, selected = true)
        assertEquals("another access", "", routes.personSearch(1L, picked).queryState.value)
        assertEquals("nor does it come back", "", routes.personSearch(1L, full).queryState.value)
        routes.personSearch(3L, full).queryState.value = "hills"
        routes.forgetSearches()
        assertEquals("", routes.personSearch(3L, full).queryState.value)
    }

    /** #2266: words that go with another photo access are not lost in silence, on any page. */
    @Test fun aSearchThatAnotherAccessEndsIsSaidOnce() {
        val picked = full.copy(images = false, videos = false, selected = true)
        fun afterAnotherAccess(now: GalleryMediaGrant = picked, search: RotationRoutes.() -> Unit) = RotationRoutes().run {
            search()
            searchAt(1, "album", now, AtlasSearchScope.THIS_SCREEN)
            searchEnded.also { searchEnded = false; searchAt(1, "album", now, AtlasSearchScope.THIS_SCREEN) }
                .also { assertFalse("said again", searchEnded) }
        }
        fun RotationRoutes.words(depth: Int, route: String) {
            searchAt(depth, route, full, AtlasSearchScope.THIS_SCREEN).queryState.value = "beach"
        }
        assertTrue("the page's own", afterAnotherAccess { words(1, "album") })
        assertTrue("that of the page Back leads to", afterAnotherAccess { words(0, "pictures") })
        assertFalse("a page that is closed already", afterAnotherAccess { words(2, "photo") })
        assertFalse("nothing was typed", afterAnotherAccess { searchAt(1, "album", full, AtlasSearchScope.THIS_SCREEN) })
        assertFalse("the same access", afterAnotherAccess(full) { words(1, "album") })
    }

    @Test fun aPersonPageSaysThatItsOwnSearchEnded() {
        val routes = RotationRoutes()
        val picked = full.copy(images = false, videos = false, selected = true)
        for (opening in 1L..3L) routes.personSearch(opening, full).queryState.value = if (opening == 2L) "" else "beach"
        routes.personSearch(2L, picked)
        assertFalse("not the search of a page that is not on screen", routes.searchEnded)
        routes.personSearch(3L, picked)
        assertTrue("the page that Back leads to", routes.searchEnded)
        routes.searchEnded = false
        routes.personSearch(3L, picked)
        assertFalse("once", routes.searchEnded)
        routes.forgetSearches()
        routes.personSearch(1L, picked)
        assertFalse("forgotten with every page", routes.searchEnded)
    }

    /** #2266: the page of an imported person stays through a rotation while its People list does. */
    @Test fun aPeopleListIsShownUntilAnotherOneIs() {
        val routes = RotationRoutes()
        val first = listOf(PersonEntry(1L, "Ada", emptySet()))
        val second = listOf(PersonEntry(1L, "Bea", emptySet()))
        assertFalse(routes.shows(first))
        routes.peopleGeneration(first)
        assertTrue(routes.shows(first))
        assertFalse("the same id is somebody else here", routes.shows(second))
        routes.peopleGeneration(second)
        assertTrue(routes.shows(second))
        assertFalse(routes.shows(first))
    }

    /** A few person pages is the usual case: none is forgotten, and asking for one never fails. */
    @Test fun fewerThanEightPersonPagesKeepTheirSearches() {
        for (pages in 1L..8L) {
            val routes = RotationRoutes()
            for (opening in 1L..pages) routes.personSearch(opening, full).queryState.value = "words $opening"
            for (opening in 1L..pages) assertEquals("one of $pages pages", "words $opening",
                routes.personSearch(opening, full).queryState.value)
        }
    }

    @Test fun manyPersonPagesNeverPileUp() {
        val routes = RotationRoutes()
        for (opening in 1L..40L) routes.personSearch(opening, full).queryState.value = "words $opening"
        assertEquals("words 40", routes.personSearch(40L, full).queryState.value)
        assertEquals("the oldest is forgotten", "", routes.personSearch(1L, full).queryState.value)
    }

    /** Only somebody who has the same id and the same name in the list right before is the same person. */
    @Test fun aNewPeopleListKnowsWhoStayed() {
        val routes = RotationRoutes()
        fun list(vararg people: Pair<Long, String>) = people.map { (id, name) -> PersonEntry(id, name, emptySet()) }
        val first = routes.peopleGeneration(list(1L to "Ada", 2L to "Bea", 3L to "Cy"))
        val second = routes.peopleGeneration(list(1L to "Ada", 2L to "Bo", 4L to "Cy"))
        assertEquals(setOf(1L), routes.samePeople(first, second))
        val third = routes.peopleGeneration(list(1L to "Ada"))
        assertEquals("not over a list in between", emptySet<Long>(), routes.samePeople(first, third))
        assertEquals(emptySet<Long>(), routes.samePeople(null, third))
        assertEquals(setOf(1L), routes.samePeople(second, third))
    }

    @Test fun aClosedSearchReturnsToItsOwnListAsTheLibraryHasItNow() {
        val origin = items to items[2].uri
        fun back(library: List<MediaRecord>?, hidden: Set<String>? = emptySet()) =
            resolveSearchOriginReturn(origin, library, hidden)
        // After a rotation: an equal but new library list, in an order of its own, with more in it.
        assertEquals(items.map { it.uri }, back(items.reversed())?.first?.map { it.uri })
        assertEquals(items[2].uri, back(items.toList())?.second)
        // Another photo of the list was marked favourite: the list has its current record.
        val liked = items.map { if (it.uri == items[0].uri) record(it, isFavorite = true) else it }
        assertTrue(checkNotNull(back(liked)).first.first { it.uri == items[0].uri }.isFavorite)
        // Another photo of the list is gone: the list goes on without it.
        assertEquals(items.drop(1).map { it.uri }, back(items.drop(1))?.first?.map { it.uri })
        // The photo itself is gone, changed or hidden, or it was never in the list.
        assertNull(back(items.filterNot { it.uri == items[2].uri }))
        assertNull(back(items.map { if (it.uri == items[2].uri) record(it, sizeBytes = it.sizeBytes + 1) else it }))
        assertNull(back(items, setOf(nl.atlas.gallery.featurepersistence.HiddenMedia.keyOf(items[2]))))
        assertNull(resolveSearchOriginReturn(items to "content://media/unknown", items, emptySet()))
        // The grant, publication or Hidden set is not current.
        assertNull(back(null))
        assertNull(back(items, hidden = null))
    }

    @Test fun aSearchReturnStopsWhenTheUserMovesOn() {
        val origin = items to items[2].uri
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            resolveSearchOriginReturn(origin, items, emptySet()) {
                throw java.util.concurrent.CancellationException("left")
            }
        }
    }

    private fun record(of: MediaRecord, isFavorite: Boolean = of.isFavorite, sizeBytes: Long = of.sizeBytes) =
        MediaRecord(of.id, of.uri, of.name, of.relativePath, sizeBytes, of.takenAtMillis, of.isVideo,
            of.durationMillis, of.modifiedAtSeconds, of.volumeName, of.providerVersion, of.generationModified,
            of.widthPixels, of.heightPixels, of.orientationDegrees, isFavorite, of.favoriteKnown, of.dateSource)
}
