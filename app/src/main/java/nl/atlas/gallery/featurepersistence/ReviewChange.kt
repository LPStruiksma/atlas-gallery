package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.MatchedFaces
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster

/**
 * #2392: what one answer in People changes in the rows of the library, told from the state it was given on and
 * the state it leads to. Each map holds only the rows that the other state has not, or has otherwise.
 */
internal class ReviewChange private constructor(
    /** Of `cluster_members`: face to the first face of its group ([ClusterPublication.membership]). */
    val membersBefore: Map<String, String>, val membersAfter: Map<String, String>,
    /** Of `people_matched`: face to person. */
    val matchedBefore: Map<String, String>, val matchedAfter: Map<String, String>,
    /** Of `people_confirmed`: face to person. */
    val confirmedBefore: Map<String, String>, val confirmedAfter: Map<String, String>
) {
    /** The people who gain or lose a face. */
    val people: Set<String> get() = HashSet<String>().apply {
        for (rows in listOf(matchedBefore, matchedAfter, confirmedBefore, confirmedAfter)) addAll(rows.values)
    }

    /** The faces that people gain or lose, or have in another way. */
    val facesOfPeople: Set<String> get() = HashSet<String>().apply {
        for (rows in listOf(matchedBefore, matchedAfter, confirmedBefore, confirmedAfter)) addAll(rows.keys)
    }

    companion object {
        /**
         * Null when they are not states of as many faces. When [before] has every face once, in a group, with a
         * person it was matched to or confirmed, so has [after]; else this throws, as
         * [PeopleReviewRecords.requireConsistent] would.
         */
        fun between(before: FaceClusterState, after: FaceClusterState): ReviewChange? {
            if (before.faceCount != after.faceCount) return null
            val membersBefore = HashMap<String, String>()
            val membersAfter = HashMap<String, String>()
            fun put(rows: HashMap<String, String>, face: String, anchor: String) =
                require(rows.put(face, anchor) == null) { "A face is in two groups" }
            val left = HashMap<String, UnknownFaceCluster>(before.unknownClusters.size * 2)
            for (group in before.unknownClusters) left[group.id.anchor.localHex] = group
            for (group in after.unknownClusters) {
                val anchor = group.id.anchor.localHex
                if (left[anchor]?.members == group.members) left.remove(anchor)
                else for (face in group.members) put(membersAfter, face.localHex, anchor)
            }
            for ((anchor, group) in left) for (face in group.members) put(membersBefore, face.localHex, anchor)

            val matchedBefore = HashMap<String, String>()
            val matchedAfter = HashMap<String, String>()
            fun matches(of: FaceClusterState, other: FaceClusterState,
                        rows: HashMap<String, String>, members: HashMap<String, String>) {
                MatchedFaces.of(of.matched).eachOtherThan(other.matched) { face, match ->
                    val there = other.matched[face]?.person
                    if (there == match.person) return@eachOtherThan
                    rows[face.localHex] = match.person.value
                    if (there == null) put(members, face.localHex, face.localHex)
                }
            }
            if (before.matched !== after.matched) {
                matches(before, after, matchedBefore, membersBefore)
                matches(after, before, matchedAfter, membersAfter)
            }
            // A face alone keeps its row when it comes from a person or goes to one.
            membersBefore.entries.removeAll { (face, anchor) -> membersAfter.remove(face, anchor) }

            val confirmedBefore = HashMap<String, String>()
            val confirmedAfter = HashMap<String, String>()
            val facesBefore = HashSet(membersBefore.keys)
            val facesAfter = HashSet(membersAfter.keys)
            fun confirmed(of: FaceClusterState, other: FaceClusterState,
                          rows: HashMap<String, String>, faces: HashSet<String>) {
                ConfirmedFaces.of(of.reviews.confirmed).eachOtherThan(other.reviews.confirmed) { face, person ->
                    rows[face.localHex] = person.value
                    if (face in of) require(faces.add(face.localHex)) { "A confirmed face is still in an unknown cluster" }
                }
            }
            if (before.reviews.confirmed !== after.reviews.confirmed) {
                confirmed(before, after, confirmedBefore, facesBefore)
                confirmed(after, before, confirmedAfter, facesAfter)
            }
            require(facesBefore == facesAfter) { "Unknown clusters and confirmed faces do not cover every face" }
            return ReviewChange(membersBefore, membersAfter, matchedBefore, matchedAfter, confirmedBefore, confirmedAfter)
        }
    }
}
