package nl.atlas.gallery.featurepeopleui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class Constellation(
    val nodes: List<ConstellationNode>,
    val edges: List<ConstellationEdge>,
    val overflow: Int,
)

data class ConstellationNode(
    val personId: String,
    val photoCount: Int,
    val x: Double,
    val y: Double,
)

data class ConstellationEdge(
    val a: String,
    val b: String,
    val together: Int,
)

/** Builds the deterministic, presentation-independent data for a people constellation. */
object PeopleConstellationModel {
    private const val CENTRE = 0.5
    private const val OUTER_RADIUS = 0.42
    private val GOLDEN_ANGLE = PI * (3.0 - kotlin.math.sqrt(5.0))

    fun build(photos: List<Set<String>>, maxNodes: Int = 12): Constellation {
        val photoCounts = HashMap<String, Int>()
        photos.forEach { people ->
            people.forEach { personId -> photoCounts.merge(personId, 1, Int::plus) }
        }

        val limit = maxNodes.coerceAtLeast(0)
        val keptPeople = photoCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
        if (keptPeople.isEmpty()) {
            return Constellation(emptyList(), emptyList(), photoCounts.size)
        }

        val keptIds = keptPeople.mapTo(HashSet(keptPeople.size)) { it.key }
        val togetherCounts = HashMap<PersonPair, Int>()
        photos.forEach { people ->
            val keptInPhoto = people.asSequence().filter(keptIds::contains).sorted().toList()
            for (firstIndex in 0 until keptInPhoto.lastIndex) {
                for (secondIndex in firstIndex + 1 until keptInPhoto.size) {
                    val pair = PersonPair(keptInPhoto[firstIndex], keptInPhoto[secondIndex])
                    togetherCounts.merge(pair, 1, Int::plus)
                }
            }
        }

        val centreId = keptPeople.first().key
        val nodes = keptPeople.mapIndexed { rank, person ->
            if (rank == 0) {
                ConstellationNode(person.key, person.value, CENTRE, CENTRE)
            } else {
                val pair = PersonPair.ordered(centreId, person.key)
                val radius = OUTER_RADIUS / (togetherCounts.getOrDefault(pair, 0) + 1.0)
                val angle = (rank - 1) * GOLDEN_ANGLE
                ConstellationNode(
                    personId = person.key,
                    photoCount = person.value,
                    x = CENTRE + radius * cos(angle),
                    y = CENTRE + radius * sin(angle),
                )
            }
        }
        val edges = togetherCounts
            .map { (pair, together) -> ConstellationEdge(pair.a, pair.b, together) }
            .sortedWith(
                compareByDescending<ConstellationEdge> { it.together }
                    .thenBy { it.a }
                    .thenBy { it.b },
            )

        return Constellation(nodes, edges, photoCounts.size - keptPeople.size)
    }

    private data class PersonPair(val a: String, val b: String) {
        companion object {
            fun ordered(first: String, second: String): PersonPair =
                if (first < second) PersonPair(first, second) else PersonPair(second, first)
        }
    }
}
