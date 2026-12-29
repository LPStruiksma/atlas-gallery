package nl.atlas.gallery.featureaiedit

import org.junit.Assert.assertEquals
import org.junit.Test

class StrangerSelectionTest {
    @Test
    fun emptyInputReturnsEmptyProposal() {
        assertEquals(StrangerProposal(emptyList(), emptyList()), StrangerSelection.select(emptyList()))
    }

    @Test
    fun onlyReviewedPeopleAreNotStrangers() {
        val reviewed = face("reviewed", reviewedPersonId = "person-1")

        assertEquals(StrangerProposal(emptyList(), listOf(reviewed)), StrangerSelection.select(listOf(reviewed)))
    }

    @Test
    fun threeStrangersKeepInputOrder() {
        val strangers = listOf(face("a"), face("b", left = 0.3f), face("c", left = 0.6f))

        assertEquals(strangers, StrangerSelection.select(strangers).strangers)
    }

    @Test
    fun tinyFacesAreIgnored() {
        val tiny = face("tiny", right = 0.01f, bottom = 0.01f)

        assertEquals(StrangerProposal(emptyList(), emptyList()), StrangerSelection.select(listOf(tiny)))
    }

    @Test
    fun invalidBoxesAreIgnored() {
        val invalid = listOf(
            face("inverted", left = 0.4f, right = 0.2f),
            face("zero", right = 0f),
            face("nan", left = Float.NaN),
            face("outside-left", left = -0.1f),
            face("outside-bottom", bottom = 1.1f),
        )

        assertEquals(StrangerProposal(emptyList(), emptyList()), StrangerSelection.select(invalid))
    }

    @Test
    fun strangerOverlappingReviewedFaceIsIgnoredAsDuplicate() {
        val reviewed = face("reviewed", right = 0.2f, bottom = 0.2f, reviewedPersonId = "person-1")
        val duplicate = face("duplicate", left = 0.02f, top = 0.02f, right = 0.18f, bottom = 0.18f)
        val distinct = face("distinct", left = 0.5f, top = 0.5f, right = 0.7f, bottom = 0.7f)

        assertEquals(
            StrangerProposal(listOf(distinct), listOf(reviewed)),
            StrangerSelection.select(listOf(duplicate, reviewed, distinct)),
        )
    }

    @Test
    fun moreThanTwelveStrangersKeepsLargestInInputOrder() {
        val faces = (1..15).map { index ->
            val size = index / 100f + 0.02f
            face(index.toString(), right = size, bottom = size)
        }

        assertEquals((4..15).map(Int::toString), StrangerSelection.select(faces).strangers.map(PhotoFace::id))
    }

    @Test
    fun capPreservesOriginalOrderWhenSizesAreNonMonotonic() {
        val sizes = listOf(
            0.20f, 0.03f, 0.18f, 0.04f, 0.16f,
            0.15f, 0.05f, 0.14f, 0.13f, 0.12f,
            0.11f, 0.10f, 0.09f, 0.08f, 0.07f,
        )
        val faces = sizes.mapIndexed { index, size ->
            face("f$index", right = size, bottom = size)
        }
        val expected = listOf("f0", "f2", "f4", "f5", "f7", "f8", "f9", "f10", "f11", "f12", "f13", "f14")

        assertEquals(expected, StrangerSelection.select(faces).strangers.map(PhotoFace::id))
    }

    @Test
    fun largerStrangerOverlappingSmallerReviewedFaceIsIgnoredAsDuplicate() {
        val reviewed = face("reviewed", left = 0.1f, top = 0.1f, right = 0.2f, bottom = 0.2f, reviewedPersonId = "person-1")
        val enclosingStranger = face("enclosing", left = 0.0f, top = 0.0f, right = 0.5f, bottom = 0.5f)
        val nonDuplicate = face("fifty-percent", left = 0.15f, top = 0.1f, right = 0.35f, bottom = 0.3f)

        assertEquals(
            StrangerProposal(listOf(nonDuplicate), listOf(reviewed)),
            StrangerSelection.select(listOf(enclosingStranger, reviewed, nonDuplicate)),
        )
    }

    private fun face(
        id: String,
        left: Float = 0f,
        top: Float = 0f,
        right: Float = left + 0.1f,
        bottom: Float = top + 0.1f,
        reviewedPersonId: String? = null,
    ) = PhotoFace(id, left, top, right, bottom, reviewedPersonId)
}
