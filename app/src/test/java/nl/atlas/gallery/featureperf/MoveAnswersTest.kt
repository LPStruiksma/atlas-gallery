package nl.atlas.gallery.featureperf

import nl.atlas.gallery.SpeedTestReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #2689: how long a screen takes to answer, from its frames alone. */
class MoveAnswersTest {
    private fun frame(atMs: Int, totalMs: Double = 8.0) = FrameSample(atMs * 1_000_000L, totalMs, 16.7)
    private fun move(kind: MoveKind, atMs: Int, what: String? = null) = Move(kind, atMs * 1_000_000L, what)
    private fun of(moves: List<Move>, frames: List<FrameSample>, endMs: Int = 60_000) =
        MoveAnswers.of(moves, frames, endMs * 1_000_000L)

    @Test fun aScreenThatStandsStillBeforeItMovesIsSlowThoughNoFrameIsLate() {
        // 640 ms of nothing after the second swipe, then a fluent movement of 300 ms.
        val frames = (1_010..1_310 step 10).map { frame(it) } + (3_640..3_940 step 10).map { frame(it) }
        val answers = of(listOf(move(MoveKind.SWIPE, 1_000), move(MoveKind.SWIPE, 3_000)), frames)
        assertEquals(listOf(18.0, 648.0), answers.map { it.firstMs })
        assertEquals(listOf(318.0, 948.0), answers.map { it.stillMs })
        assertEquals(0, frames.count { it.totalMs > it.deadlineMs })
        assertEquals("answer on screen: 2 swipes after 333 ms, slowest 648 ms (number 2), " +
            "still again after 633 ms, slowest 948 ms", MoveAnswers.describe(answers))
    }

    @Test fun aMoveThatComesBeforeTheScreenIsStillHasNoStillness() {
        val frames = (1_010..2_000 step 10).map { frame(it) }
        val answers = of(listOf(move(MoveKind.BACK, 1_000), move(MoveKind.BACK, 1_300)), frames)
        assertEquals(listOf(null, 708.0), answers.map { it.stillMs })
    }

    @Test fun aFrameThatWasOnItsWayBeforeTheMoveIsNoAnswer() {
        val answers = of(listOf(move(MoveKind.TAP, 1_000)), listOf(frame(990, 500.0), frame(1_500)))
        assertEquals(508.0, answers.single().firstMs!!, 0.0)
    }

    @Test fun aMoveWithoutAPictureSaysSo() {
        val answers = of(listOf(move(MoveKind.LETTER, 1_000), move(MoveKind.LETTER, 2_000)), listOf(frame(1_010)))
        assertEquals("answer on screen: 2 letters after 18 ms, 1 without a new picture, still again after 18 ms",
            MoveAnswers.describe(answers))
        assertEquals("answer on screen: 1 tap without a new picture",
            MoveAnswers.describe(of(listOf(move(MoveKind.TAP, 1_000)), emptyList())))
        assertNull(MoveAnswers.describe(emptyList()))
    }

    @Test fun theReportNamesTheSlowestAnswersOfAllSteps() {
        val steps = listOf(
            "feel_viewer_back" to listOf(MoveAnswer(MoveKind.BACK, 640.0, 900.0, "right after opening"), MoveAnswer(MoveKind.TAP, 12.0, null)),
            "feel_search" to listOf(MoveAnswer(MoveKind.LETTER, 130.0, null), MoveAnswer(MoveKind.LETTER, null, null)))
        val said = "4 moves: 2 answered after more than 100 ms, 1 after more than 250 ms, 1 without a new picture; " +
            "slowest: Back (right after opening) 640 ms in feel_viewer_back, letter 130 ms in feel_search, " +
            "tap 12 ms in feel_viewer_back"
        assertEquals(said, MoveAnswers.overall(steps))
        val results = steps.map { (id, answers) -> SpeedTestReport.Result(id, id, listOf(1.0), answers = answers) }
        val report = SpeedTestReport.format(emptyList(), results, cancelled = false, totalMs = 1.0)
        assertTrue(report, "\nWaiting for the screen, all smoothness steps: $said\n" in report)
        assertFalse(SpeedTestReport.format(emptyList(), results.map { it.copy(answers = emptyList()) }, false, 1.0)
            .contains("Waiting for the screen"))
    }
}
