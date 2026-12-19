package nl.atlas.gallery.featurestacks

import org.junit.Assert.assertEquals
import org.junit.Test

class StackSelectionModelTest {
    @Test fun emptyInputsStayEmpty() {
        assertEquals(emptySet<String>(), StackSelectionModel.expandSelection(emptySet(), emptyList()))
        assertEquals(emptyList<StackView>(), StackSelectionModel.applyUnstacked(emptyList(), emptySet()))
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

    @Test fun overlappingCoverAndMemberSelectionIsDeduplicated() {
        val stack = StackView("burst", listOf("cover", "middle", "last"), "cover")

        assertEquals(
            setOf("cover", "middle", "last"),
            StackSelectionModel.expandSelection(setOf("cover", "middle"), listOf(stack))
        )
    }

    @Test fun equalScoresChooseEarliestThenKey() {
        val members = listOf(
            StackMember("later", 0.9f, 20),
            StackMember("z-key", 0.9f, 10),
            StackMember("a-key", 0.9f, 10)
        )

        assertEquals("a-key", StackSelectionModel.chooseCover(members))
    }

    @Test fun nullScoresChooseEarliestAndRankBelowMeasuredScores() {
        assertEquals(
            "early",
            StackSelectionModel.chooseCover(
                listOf(StackMember("late", null, 20), StackMember("early", null, 10))
            )
        )
        assertEquals(
            "scored",
            StackSelectionModel.chooseCover(
                listOf(StackMember("unscored", null, 1), StackMember("scored", 0.1f, 20))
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

    @Test fun selectingCoverExpandsStackOfFiveHundredMembers() {
        val members = (0 until 500).map { "member-$it" }
        val stack = StackView("large", members, members.first())

        assertEquals(
            members.toSet(),
            StackSelectionModel.expandSelection(setOf(members.first()), listOf(stack))
        )
    }
}
