package nl.atlas.gallery

import nl.atlas.gallery.featurecuration.compare.CompareState
import nl.atlas.gallery.featurecuration.compare.compareDecisions
import org.junit.Assert.assertEquals
import org.junit.Test

/** TIDY-1C (#944): compare choices go through the deck in order; filed moves reach the Trash check. */
class DeclutterCompareFilingLogicTest {
    private fun media(id: Long) = MediaRecord(id, "content://media/external/images/media/$id",
        "IMG_$id.jpg", "DCIM/Camera/", 1_000L + id, id, false, modifiedAtSeconds = 10L)
    private val deck = sourceDeclutterDeck((1L..6L).map(::media))

    @Test fun upcomingPositionsAreTheNextUndecidedCardsSkippingTrashedOnes() {
        var session = DeclutterSession()
        assertEquals(listOf(0, 1, 2, 3), session.upcomingPositions(deck.size, 4))
        session = session.decide(deck, discard = true).decide(deck, discard = true)
        session = session.completeTrashBatch(session.nextTrashBatch())
        // Back to card 0 by undo is impossible (committed); the window starts at 2.
        assertEquals(listOf(2, 3), session.upcomingPositions(deck.size, 2))
        repeat(3) { session = session.decide(deck, discard = false) }
        assertEquals(listOf(5), session.upcomingPositions(deck.size, 4))
        assertEquals(emptyList<Int>(), session.decide(deck, false).upcomingPositions(deck.size, 4))
    }

    @Test fun keepSelectedThroughTheDeckKeepsOrderAndUndoesCardByCard() {
        var session = DeclutterSession().decide(deck, discard = false)
        val window = session.upcomingPositions(deck.size, 3).map { deck[it].uri }
        val state = CompareState(window).toggle(window[1])
        compareDecisions(state, keepAll = false).forEach { session = session.decide(deck, it) }
        assertEquals(4, session.position)
        assertEquals(listOf(deck[1], deck[3]), session.staged())
        assertEquals(listOf(false, true, false, true), session.history.map { it.stageForTrash })
        // Undo walks back one compared card at a time, newest first.
        session = session.undo()
        assertEquals(listOf(deck[1]), session.staged())
        assertEquals(3, session.position)
    }

    @Test fun aMovedCardIsCheckedAtItsNewFolderAndNameOnly() {
        val card = deck[2]
        val moved = card.atFiledLocation(mapOf(card.uri to DeclutterFiledLocation("Pictures/Travel/", "IMG_3(1).jpg")))
        assertEquals("Pictures/Travel/", moved.relativePath)
        assertEquals("IMG_3(1).jpg", moved.name)
        assertEquals(card.id, moved.id)
        assertEquals(card.sizeBytes, moved.sizeBytes)
        assertEquals(card.modifiedAtSeconds, moved.modifiedAtSeconds)
        assertEquals(card.uri, moved.uri)
        // Cards that were not moved are checked exactly as reviewed.
        assertEquals(deck[1], deck[1].atFiledLocation(mapOf(card.uri to DeclutterFiledLocation("X/", "y"))))
    }
}
