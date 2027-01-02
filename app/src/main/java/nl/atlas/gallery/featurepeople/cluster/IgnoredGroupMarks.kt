package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * #2343 "Ignore this person" for a group without a name. Such a group has no lasting key: it is made again
 * when photos arrive or the grouping changes. So what is remembered are the faces that were ignored, and a
 * group is an ignored one while most of its faces are. In doubt it is shown.
 *
 * Faces of a named person are in no such group and are never remembered as ignored.
 */
object IgnoredGroupMarks {

    /** More than half of the [faces] of a group are [ignored] ones. */
    fun isIgnored(ignored: Int, faces: Int): Boolean = ignored * 2L > faces

    /**
     * Whether new faces become ignored with the group they came to: at least three quarters of the [faces]
     * it had without them were [ignored]. A group between that and half stays away and takes nobody along.
     */
    fun takesAlong(ignored: Int, faces: Int): Boolean = ignored > 0 && ignored * 4L >= faces * 3L

    /** Those of [groups] that are ignored, when [faces] are the ignored faces. */
    fun of(groups: List<UnknownFaceCluster>, faces: Set<NativeFaceObservationId>): Set<FaceClusterId> {
        if (faces.isEmpty()) return emptySet()
        return groups.mapNotNullTo(HashSet()) { group ->
            group.id.takeIf { isIgnored(group.members.count(faces::contains), group.members.size) }
        }
    }
}
