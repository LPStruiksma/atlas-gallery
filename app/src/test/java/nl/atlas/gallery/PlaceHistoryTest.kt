package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceHistoryTest {
    private data class Place(val tab: Int, val page: String? = null)

    @Test fun backOnTheLandingPlaceReturnsToTheOrigin() {
        val album = Place(1, "album:Camera")
        val search = Place(3)
        val history = emptyList<PlaceJump<Place, String>>()
            .pushJump(album, extras = "scroll 40")
            .settleLanding(search)
        val (jump, rest) = history.backFrom(search)!!
        assertEquals(album, jump.origin)
        assertEquals("scroll 40", jump.extras)
        assertEquals(emptyList<PlaceJump<Place, String>>(), rest)
    }

    @Test fun backDeeperThanTheLandingIsThePagesOwn() {
        val history = emptyList<PlaceJump<Place, Nothing>>()
            .pushJump(Place(0, "face results"))
            .settleLanding(Place(2, "person:7"))
        // The person page opened an album of its own: Back there is not ours.
        assertNull(history.backFrom(Place(1, "album:Trips")))
        assertEquals(Place(0, "face results"), history.backFrom(Place(2, "person:7"))!!.first.origin)
    }

    @Test fun jumpsNestAndUnwindOneAtATime() {
        val a = Place(1, "album:A")
        val person = Place(2, "person:1")
        val search = Place(3)
        var history = emptyList<PlaceJump<Place, Nothing>>()
            .pushJump(a).settleLanding(person)
            .pushJump(person).settleLanding(search)
        val (first, afterFirst) = history.backFrom(search)!!
        assertEquals(person, first.origin)
        history = afterFirst
        val (second, afterSecond) = history.backFrom(person)!!
        assertEquals(a, second.origin)
        assertEquals(0, afterSecond.size)
    }

    @Test fun aJumpThatDidNotMoveIsDropped() {
        val here = Place(3)
        val history = emptyList<PlaceJump<Place, Nothing>>().pushJump(here).settleLanding(here)
        assertEquals(0, history.size)
    }

    @Test fun landingIsRecordedOnceAndAnUnsettledJumpNeverPops() {
        val unsettled = emptyList<PlaceJump<Place, Nothing>>().pushJump(Place(0))
        assertNull(unsettled.backFrom(Place(3)))
        val settled = unsettled.settleLanding(Place(3)).settleLanding(Place(2))
        assertEquals(Place(3), settled.single().landing)
    }

    @Test fun emptyHistoryNeverHandlesBack() {
        assertNull(emptyList<PlaceJump<Place, Nothing>>().backFrom(Place(0)))
        assertEquals(0, emptyList<PlaceJump<Place, Nothing>>().settleLanding(Place(0)).size)
    }
}
