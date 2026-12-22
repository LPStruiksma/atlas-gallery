package nl.atlas.gallery

import nl.atlas.gallery.featuresearch.AtlasSearchScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

    @Test fun resultRoutesRequireTheSameGrantAndPublicationAfterRotation() {
        val routes = RotationRoutes()
        routes.resultGate = RotationRoutes.DeclutterGate(full, 7L)
        assertTrue(routes.resultGateHolds(full, 7L, showable = true))
        assertFalse(routes.resultGateHolds(full.copy(images = false), 7L, showable = true))
        assertFalse(routes.resultGateHolds(full, 8L, showable = true))
        assertFalse(routes.resultGateHolds(full, 7L, showable = false))
        routes.clearResults()
        assertFalse(routes.resultGateHolds(full, 7L, showable = true))
    }

    @Test fun rotationOriginUsesOnlyCurrentAuthorizedMembersAndItsOriginalFocus() {
        val origin = items to items[2].uri
        assertTrue(rotationOriginStillAuthorized(origin, items))
        assertTrue(rotationOriginStillAuthorized(items.take(2) to items.first().uri, items))
        assertFalse(rotationOriginStillAuthorized(origin, items.dropLast(1)))
        assertFalse(rotationOriginStillAuthorized(items.take(2) to items[2].uri, items))
        assertFalse(rotationOriginStillAuthorized(items to "content://media/unknown", items))
        assertFalse(rotationOriginStillAuthorized(emptyList<MediaRecord>() to items[2].uri, items))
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
        assertFalse(routes.resultGateHolds(full, 8L, showable = true))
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
        // Until the recheck is done, a rotation still closes the step.
        assertFalse(routes.resultGateHolds(full, 8L, showable = true))
        routes.resultsRechecked(full, 8L)
        assertTrue(routes.resultGateHolds(full, 8L, showable = true))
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

    @Test fun findSimilarReturnsToItsOwnListOrTheSamePhotoInTheLiveOne() {
        val origin = items to items[2].uri
        // The list still on screen, and after a rotation an equal but new library list.
        assertSame(origin, resolveSimilarOriginReturn(origin, items.toList(), items, emptySet()))
        assertSame(origin, resolveSimilarOriginReturn(origin, items.toList(), items.toList(), emptySet()))
        // Another photo of the list is gone: the same photo, on the live list.
        val live = items.drop(1)
        val moved = resolveSimilarOriginReturn(origin, live, live, emptySet())
        assertSame(live, moved?.first)
        assertEquals(items[2].uri, moved?.second)
        // The photo itself is gone or hidden, or the grant, publication or Hidden set is not current.
        val without = items.filterNot { it.uri == items[2].uri }
        assertNull(resolveSimilarOriginReturn(origin, without, without, emptySet()))
        assertNull(resolveSimilarOriginReturn(origin, without, items.toList(),
            setOf(nl.atlas.gallery.featurepersistence.HiddenMedia.keyOf(items[2]))))
        assertNull(resolveSimilarOriginReturn(origin, null, items, emptySet()))
        assertNull(resolveSimilarOriginReturn(origin, items, items, null))
    }
}
