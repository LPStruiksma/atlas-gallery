package nl.atlas.gallery.featurecuration

/** Frozen exact-copy review. The host still owns fresh byte verification and consent. */
class PhotoDnaBulkPlan private constructor(
    val scopeEpoch: String,
    val groups: List<Group>,
    private val eligibleUris: Set<String>,
    val totalBytes: Long
) {
    val totalCount: Int get() = eligibleUris.size

    data class Group(
        val digest: String,
        val keeperUri: String,
        val members: List<CurationAsset>,
        val eligibleUris: List<String>
    )

    enum class StopCause {
        SCOPE_CHANGED, INVALID_CONFIRMATION, DUPLICATE_LIVE_URI,
        KEEPER_MISSING, KEEPER_CHANGED, MEMBER_MISSING, REVISION_CHANGED,
        SIZE_CHANGED, DIGEST_CHANGED, COPY_PROTECTED
    }

    sealed interface Round {
        data class Ready(val uris: List<String>) : Round
        data object Done : Round
        // A scope change affects the whole catalogue and has no individual URI.
        data class Stop(val cause: StopCause, val uri: String?) : Round
    }

    fun nextRound(
        confirmedTrashedUris: Set<String>,
        liveEpoch: String,
        liveAssets: List<CurationAsset>
    ): Round {
        if (scopeEpoch != liveEpoch) return Round.Stop(StopCause.SCOPE_CHANGED, null)
        for (uri in confirmedTrashedUris) {
            if (uri !in eligibleUris) return Round.Stop(StopCause.INVALID_CONFIRMATION, uri)
        }
        val current = HashMap<String, CurationAsset>(liveAssets.size)
        for (asset in liveAssets) {
            if (current.put(asset.uri, asset) != null) {
                return Round.Stop(StopCause.DUPLICATE_LIVE_URI, asset.uri)
            }
        }

        // Check the entire surviving manifest even when the first round is already full.
        for (group in groups) {
            for (member in group.members) {
                val uri = member.uri
                if (uri in confirmedTrashedUris) continue
                val live = current[uri]
                val keeper = uri == group.keeperUri
                val cause = when {
                    live == null -> if (keeper) StopCause.KEEPER_MISSING else StopCause.MEMBER_MISSING
                    keeper && live != member -> StopCause.KEEPER_CHANGED
                    live.revision != member.revision -> StopCause.REVISION_CHANGED
                    live.bytes != member.bytes -> StopCause.SIZE_CHANGED
                    live.sha256 != group.digest || live.sha256AtRevision != live.revision -> StopCause.DIGEST_CHANGED
                    live.protected && uri in eligibleUris -> StopCause.COPY_PROTECTED
                    else -> continue
                }
                return Round.Stop(cause, uri)
            }
        }
        val next = eligibleUris.asSequence().filterNot { it in confirmedTrashedUris }.take(ROUND_LIMIT).toList()
        return if (next.isEmpty()) Round.Done else Round.Ready(next)
    }

    companion object {
        private const val ROUND_LIMIT = 200

        fun freeze(
            review: CurationReviewPlan,
            keeperByDigest: Map<String, String> = emptyMap()
        ): PhotoDnaBulkPlan {
            val choices = keeperByDigest.toMutableMap()
            // Preserve the review's group order and the URI order within each group.
            val eligible = linkedSetOf<String>()
            var bytes = 0L
            val groups = buildList {
                for (group in review.exactGroups) {
                    val keeper = choices.remove(group.key) ?: group.suggestedKeeperUri
                    require(group.members.any { it.uri == keeper }) {
                        "Keeper $keeper does not belong to group ${group.key}"
                    }
                    val copies = buildList {
                        for (member in group.members) {
                            if (member.uri == keeper || member.protected) continue
                            if (eligible.add(member.uri)) {
                                add(member.uri)
                                bytes = Math.addExact(bytes, member.bytes)
                            }
                        }
                    }
                    if (copies.isNotEmpty()) {
                        add(Group(group.key, keeper, buildList { addAll(group.members) }, copies))
                    }
                }
            }
            require(choices.isEmpty()) { "Keeper choices for unknown exact groups: $choices" }
            return PhotoDnaBulkPlan(review.scopeEpoch, groups, eligible, bytes)
        }
    }
}
