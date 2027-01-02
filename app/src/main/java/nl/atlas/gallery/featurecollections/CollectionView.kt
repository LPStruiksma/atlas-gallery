package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaRecord

/**
 * What a collection shows right now: the catalogue records of its members, in
 * the order they were added, plus an honest count of the members that are not
 * here. Unresolved members are never hidden by dropping them.
 */
data class CollectionView(
    val records: List<MediaRecord>,
    /** Parallel to [records]: the ledger id of each shown member, for Remove. */
    val refIds: List<Long>,
    val missing: Int,
    val needsChoice: Int,
    val inaccessible: Int
) {
    val total: Int get() = records.size + missing + needsChoice + inaccessible

    companion object {
        /**
         * [resolutions] answer [members] one to one. A photo that two
         * references resolve to (a moved photo that was also added again) is
         * shown once.
         */
        fun of(members: List<CollectionMember>, resolutions: List<MediaRefResolution>): CollectionView {
            require(members.size == resolutions.size) { "One resolution per member" }
            val records = ArrayList<MediaRecord>(members.size)
            val refIds = ArrayList<Long>(members.size)
            val shown = HashSet<Pair<String, Long>>(members.size * 2)
            var missing = 0
            var needsChoice = 0
            var inaccessible = 0
            for (index in members.indices) {
                val resolution = resolutions[index]
                val record = resolution.record
                if (record != null) {
                    if (shown.add(record.volumeName to record.id)) {
                        records.add(record)
                        refIds.add(members[index].stored.id)
                    }
                } else when (resolution.state) {
                    MediaRefState.AMBIGUOUS -> needsChoice++
                    MediaRefState.INACCESSIBLE -> inaccessible++
                    else -> missing++
                }
            }
            return CollectionView(records, refIds, missing, needsChoice, inaccessible)
        }
    }
}
