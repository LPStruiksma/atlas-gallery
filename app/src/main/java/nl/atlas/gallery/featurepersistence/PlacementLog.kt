package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.PlacedFaces

/**
 * #2389: what the last publications of a few new faces changed, for whoever still holds the People review from
 * before them. Every other change of the review breaks the row of generations, and a publication places new
 * faces only in a library at rest ([PeopleFaceSums]); so nothing else happened from the first step to the last.
 * Added to after a commit, one at a time; read from any thread.
 */
internal class PlacementLog {
    /** One publication, which took the review of [version] from generation [from] to [to]. */
    class Step(val version: String, val from: String, val to: String, val placed: PlacedFaces)

    @Volatile private var steps: List<Step> = emptyList()

    fun add(step: Step) {
        val row = if (steps.lastOrNull()?.to == step.from) steps + step else listOf(step)
        var faces = 0
        steps = row.takeLastWhile { faces += it.placed.new.size; faces <= MAX_FACES }.takeLast(MAX_STEPS)
    }

    /** The clusters of [before] as they are at [generation], or null when these steps do not lead there. */
    fun follow(before: EarlierPeopleReview, version: String, generation: String): FaceClusterState? {
        val state = before.clusters
        if (state.modelVersion != version || state.policy.fingerprint != ClusterPolicy.DEFAULT.fingerprint) return null
        val row = steps
        val from = row.indexOfFirst { it.from == before.generation }
        val to = row.indexOfLast { it.to == generation }
        if (from < 0 || to < from || row[from].version != version) return null
        return FaceClusterer.follow(state, row.subList(from, to + 1).map { it.placed })
    }

    private companion object {
        /** At most a megabyte and a half, and those the review has too. */
        const val MAX_FACES = 2_048
        const val MAX_STEPS = 256
    }
}
