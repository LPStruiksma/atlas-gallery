package nl.atlas.gallery.featurepeopleui

import kotlin.math.hypot
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleConstellationModelTest {
    @Test
    fun empty() {
        assertEquals(Constellation(emptyList(), emptyList(), 0), PeopleConstellationModel.build(emptyList()))
    }

    @Test
    fun onePersonIsCentred() {
        val result = PeopleConstellationModel.build(listOf(setOf("person")))

        assertEquals(listOf(ConstellationNode("person", 1, 0.5, 0.5)), result.nodes)
        assertTrue(result.edges.isEmpty())
    }

    @Test
    fun twoPeopleHaveTheirCoOccurrence() {
        val result = PeopleConstellationModel.build(
            listOf(setOf("alice", "bob"), setOf("alice"), setOf("alice", "bob")),
        )

        assertEquals("alice", result.nodes.first().personId)
        assertEquals(ConstellationEdge("alice", "bob", 2), result.edges.single())
        assertTrue(distance(result.nodes[1]) < 0.42)
    }

    @Test
    fun twentyPeopleKeepTwelveAndReportEightOverflow() {
        val result = PeopleConstellationModel.build(
            (1..20).map { index -> setOf("person-${index.toString().padStart(2, '0')}") },
        )

        assertEquals(12, result.nodes.size)
        assertEquals(8, result.overflow)
    }

    @Test
    fun tiesUseSmallerPersonIdAndEdgesHaveStableTieOrder() {
        val result = PeopleConstellationModel.build(
            listOf(setOf("charlie", "alice"), setOf("charlie", "bob"), setOf("alice", "bob")),
        )

        assertEquals(listOf("alice", "bob", "charlie"), result.nodes.map { it.personId })
        assertEquals(
            listOf(
                ConstellationEdge("alice", "bob", 1),
                ConstellationEdge("alice", "charlie", 1),
                ConstellationEdge("bob", "charlie", 1),
            ),
            result.edges,
        )
    }

    @Test
    fun strongerCentreConnectionIsStrictlyCloser() {
        val result = PeopleConstellationModel.build(
            listOf(
                setOf("centre", "close", "far"),
                setOf("centre", "close"),
                setOf("centre", "close"),
                setOf("centre"),
            ),
        )

        val nodes = result.nodes.associateBy { it.personId }
        assertTrue(distance(nodes.getValue("close")) < distance(nodes.getValue("far")))
    }

    @Test
    fun photoOrderDoesNotAffectCountsEdgesOrCoordinates() {
        val photos = listOf(
            setOf("a", "b", "c"),
            setOf("a", "b"),
            setOf("a", "d"),
            setOf("b", "d"),
        )
        val shuffled = photos.shuffled(Random(1976))

        assertEquals(rounded(PeopleConstellationModel.build(photos)), rounded(PeopleConstellationModel.build(shuffled)))
    }

    @Test
    fun fiftyThousandPhotosBuildInUnderOneSecond() {
        val photos = List(50_000) { index ->
            setOf("person-${index % 20}", "person-${(index + 3) % 20}", "person-${(index + 7) % 20}")
        }
        var result: Constellation? = null

        val elapsed = measureTimeMillis { result = PeopleConstellationModel.build(photos) }

        assertEquals(12, result?.nodes?.size)
        assertTrue("build took ${elapsed}ms", elapsed < 1_000)
    }

    private fun distance(node: ConstellationNode): Double = hypot(node.x - 0.5, node.y - 0.5)

    private fun rounded(constellation: Constellation): Constellation = constellation.copy(
        nodes = constellation.nodes.map { node ->
            node.copy(
                x = "%.6f".format(java.util.Locale.ROOT, node.x).toDouble(),
                y = "%.6f".format(java.util.Locale.ROOT, node.y).toDouble(),
            )
        },
    )
}
