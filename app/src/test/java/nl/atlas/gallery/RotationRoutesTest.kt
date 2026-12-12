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

    @Test fun viewerComesBackOnlyOnTheGrantAndPublicationThatOpenedIt() {
        val routes = RotationRoutes()
        routes.viewer = viewer()
        val back = routes.restorableViewer(full, 7L, showable = true)
        assertNotNull(back)
        assertSame(items, back!!.items)
        assertEquals(items[2].uri, back.focusedUri)

        // A changed grant, a refreshed library, a hidden publication or no access: nothing returns.
        assertNull(routes.restorableViewer(full.copy(videos = false), 7L, showable = true))
        assertNull(routes.restorableViewer(full, 8L, showable = true))
        assertNull(routes.restorableViewer(full, 7L, showable = false))
        val none = GalleryMediaGrant(images = false, videos = false, selected = false)
        routes.viewer = viewer(grants = none)
        assertNull(routes.restorableViewer(none, 7L, showable = true))
        routes.viewer = viewer(epoch = -1L)
        assertNull(routes.restorableViewer(full, -1L, showable = true))
        routes.viewer = null
        assertNull(routes.restorableViewer(full, 7L, showable = true))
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
}
