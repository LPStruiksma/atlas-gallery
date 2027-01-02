package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertEquals
import org.junit.Test

/** #2343: when a group without a name counts as ignored, and when it takes new faces along. */
class IgnoredGroupMarksTest {
    private fun id(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private fun group(faces: IntRange) = UnknownFaceCluster(FaceClusterId(id(faces.first)), faces.map(::id), null)

    @Test fun moreThanHalfOfTheFacesMakeAGroupAnIgnoredOne() {
        val ignored = { of: Int -> (0..of).filter { IgnoredGroupMarks.isIgnored(it, of) } }
        assertEquals(listOf(1), ignored(1))
        assertEquals(listOf(2), ignored(2))
        assertEquals(listOf(2, 3), ignored(3))
        assertEquals(listOf(3, 4), ignored(4))
        assertEquals(false, IgnoredGroupMarks.isIgnored(0, 0))
        assertEquals(true, IgnoredGroupMarks.isIgnored(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun threeQuartersOfTheFacesTakeTheNewOnesAlong() {
        val along = { of: Int -> (0..of).filter { IgnoredGroupMarks.takesAlong(it, of) } }
        assertEquals(listOf(1), along(1))
        assertEquals(listOf(2), along(2))
        assertEquals(listOf(3), along(3))
        assertEquals(listOf(3, 4), along(4))
        assertEquals(listOf(6, 7, 8), along(8))
        assertEquals(false, IgnoredGroupMarks.takesAlong(0, 0))
        assertEquals(true, IgnoredGroupMarks.takesAlong(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun theIgnoredFacesSayWhichGroupsAre() {
        val groups = listOf(group(1..4), group(5..6), group(7..7))
        assertEquals(emptySet<FaceClusterId>(), IgnoredGroupMarks.of(groups, emptySet()))
        assertEquals(setOf(groups[0].id, groups[2].id),
            IgnoredGroupMarks.of(groups, setOf(1, 2, 3, 5, 7, 99).map(::id).toSet()))
    }
}
