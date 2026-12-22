package nl.atlas.gallery.featurestacks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StackSelectionModelTest {
    @Test fun emptyInputsStayEmpty() {
        assertEquals(emptySet<String>(), StackSelectionModel.expandSelection(emptySet(), emptyList()))
        assertEquals(
            setOf("standalone"),
            StackSelectionModel.expandSelection(setOf("standalone"), emptyList())
        )
        assertEquals(emptyList<StackView>(), StackSelectionModel.applyUnstacked(emptyList(), emptySet()))
        assertThrows(IllegalArgumentException::class.java) {
            StackSelectionModel.chooseCover(emptyList())
        }
    }

    @Test fun selectingCoverExpandsOneStackWhileSelectingMemberDoesNot() {
        val stack = StackView("burst", listOf("cover", "middle", "last"), "cover")

        assertEquals(
            setOf("cover", "middle", "last"),
            StackSelectionModel.expandSelection(setOf("cover"), listOf(stack))
        )
        assertEquals(
            setOf("middle"),
            StackSelectionModel.expandSelection(setOf("middle"), listOf(stack))
        )
    }

    @Test fun groupedStackKeepsMemberOrderAndUserPickedCover() {
        val grouped = StackTile.Stack(StackReason.BURST, listOf(9L, 3L, 7L), 3L, userPicked = true)
        val view = StackView("burst", grouped)

        assertEquals(StackView("burst", listOf("9", "3", "7"), "3"), view)
        assertEquals(setOf("9", "3", "7"), StackSelectionModel.expandSelection(setOf("3"), listOf(view)))
    }

    @Test fun overlappingCoverAndMemberSelectionIsDeduplicated() {
        val stack = StackView("burst", listOf("cover", "middle", "last"), "cover")

        assertEquals(
            setOf("cover", "middle", "last"),
            StackSelectionModel.expandSelection(setOf("cover", "middle"), listOf(stack))
        )
    }

    @Test fun highestScoreWinsOverEarlierLowerScore() {
        val members = listOf(
            StackMember("early-low", 0.4f, 10),
            StackMember("late-best", 0.95f, 30),
            StackMember("mid", 0.7f, 20)
        )

        assertEquals("late-best", StackSelectionModel.chooseCover(members))
    }

    @Test fun equalScoresChooseEarliestThenKey() {
        val members = listOf(
            StackMember("later", 0.9f, 20),
            StackMember("z-key", 0.9f, 10),
            StackMember("a-key", 0.9f, 10)
        )

        assertEquals("a-key", StackSelectionModel.chooseCover(members))
    }

    @Test fun nullAndNonFiniteScoresChooseEarliestAndRankBelowMeasuredScores() {
        assertEquals(
            "early",
            StackSelectionModel.chooseCover(
                listOf(StackMember("late", null, 20), StackMember("early", null, 10))
            )
        )
        assertEquals(
            "scored",
            StackSelectionModel.chooseCover(
                listOf(
                    StackMember("unscored", null, 1),
                    StackMember("nan-score", Float.NaN, 2),
                    StackMember("scored", 0.1f, 20)
                )
            )
        )
    }

    @Test fun applyUnstackedDropsKnownIdsInOriginalOrderAndIgnoresUnknownIds() {
        val first = StackView("first", listOf("a", "b"), "a")
        val second = StackView("second", listOf("c", "d"), "c")
        val third = StackView("third", listOf("e", "f"), "e")

        assertEquals(
            listOf(first, third),
            StackSelectionModel.applyUnstacked(
                listOf(first, second, third),
                setOf("missing", "second")
            )
        )
    }

    @Test fun selectingCoverAndChoosingCoverHandleStackOfFiveHundredMembers() {
        val members = (0 until 500).map { "member-$it" }
        val stack = StackView("large", members, members.first())

        assertEquals(
            members.toSet(),
            StackSelectionModel.expandSelection(setOf(members.first()), listOf(stack))
        )

        val candidates = (0 until 500).map { idx ->
            StackMember(
                key = "member-$idx",
                qualityScore = if (idx == 321) 0.99f else 0.5f,
                takenAtMillis = 1_000L + idx
            )
        }
        assertEquals("member-321", StackSelectionModel.chooseCover(candidates))
    }
}
