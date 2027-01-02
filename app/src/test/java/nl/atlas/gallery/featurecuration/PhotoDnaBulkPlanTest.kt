package nl.atlas.gallery.featurecuration

import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.Round
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.StopCause
import org.junit.Test

class PhotoDnaBulkPlanTest {
    private val digest = "a".repeat(64)
    private val other = "b".repeat(64)
    private fun asset(uri: String, hash: String = digest) =
        CurationAsset(uri, "v1", 10L, uri, hash, "v1")

    private fun freeze(media: List<CurationAsset>, keepers: Map<String, String> = emptyMap()) =
        PhotoDnaBulkPlan.freeze(CurationReviewPlan.build("scope", media, emptyList()), keepers)

    @Test fun mixedGroupsKeepAllProtectedMembersAndExcludeVisualPairs() {
        val members = listOf(asset("a").copy(userKept = true), asset("b").copy(favorite = true),
            asset("c").copy(peopleProtected = true), asset("d"))
        val media = members + listOf(asset("e", other), asset("f", other),
            asset("g", "c".repeat(64)), asset("h", "d".repeat(64)))
        val pair = CurationPairEvidence("g", "h", CurationPairKind.GEOMETRIC_REVIEW, "scope", "v1", "v1")
        val review = CurationReviewPlan.build("scope", media.reversed(), listOf(pair))
        val plan = PhotoDnaBulkPlan.freeze(review)
        val group = plan.groups.single { it.digest == digest }
        check(group.keeperUri == "a" && group.members == members)
        check(group.eligibleUris == listOf("d"))
        check(plan.totalCount == 2 && plan.totalBytes == 20L)
        check(plan.nextRound(emptySet(), "scope", media) == Round.Ready(listOf("d", "f")))
    }

    @Test fun allProtectedIsEmpty() {
        val media = listOf(asset("a").copy(favorite = true), asset("b").copy(protectedFolder = true))
        val plan = freeze(media)
        check(plan.groups.isEmpty() && plan.totalCount == 0 && plan.totalBytes == 0L)
        check(plan.nextRound(emptySet(), "scope", media) == Round.Done)
    }

    @Test fun keeperOverrideIsFrozenAndCannotUnprotectTheSuggestedKeeper() {
        val media = listOf(asset("a").copy(favorite = true), asset("b"), asset("c"))
        val choices = mutableMapOf(digest to "b")
        val plan = freeze(media, choices)
        choices[digest] = "c"
        check(plan.groups.single().keeperUri == "b")
        check(plan.totalCount == 1 && plan.totalBytes == 10L)
        check(plan.nextRound(emptySet(), "scope", media) == Round.Ready(listOf("c")))
        check(freeze(media, choices).groups.single().eligibleUris == listOf("b"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesKeeperFromAnotherGroup() {
        freeze(listOf(asset("a"), asset("b"), asset("c", other), asset("d", other)), mapOf(digest to "c"))
    }

    @Test(expected = ArithmeticException::class)
    fun refusesOverflowAcrossGroups() {
        freeze(listOf(asset("a"), asset("b").copy(bytes = Long.MAX_VALUE), asset("c", other), asset("d", other)))
    }

    private fun checkRounds(media: List<CurationAsset>, expected: List<String>) {
        val plan = freeze(media.reversed())
        val confirmed = mutableSetOf<String>()
        check(plan.totalCount == expected.size && plan.totalBytes == 10L * expected.size)
        for (batch in expected.chunked(200)) {
            val live = media.filterNot { it.uri in confirmed }
            check(plan.nextRound(confirmed, "scope", live) == Round.Ready(batch))
            confirmed.addAll(batch)
        }
        check(plan.nextRound(confirmed, "scope", media.filterNot { it.uri in confirmed }) == Round.Done)
    }

    @Test fun singleGroupSplitsInto200Then200Then50() {
        val media = (0..450).map { asset(it.toString().padStart(3, '0')) }
        checkRounds(media, media.drop(1).map { it.uri })
    }

    @Test fun laterRoundRechecksKeeperAfterConfirmedRemovals() {
        val items = (0..201).map { asset(it.toString().padStart(3, '0')) }
        val frozen = freeze(items)
        val first = frozen.nextRound(emptySet(), "scope", items) as Round.Ready
        val live = listOf(items.first().copy(revision = "v2"), items.last())
        check(frozen.nextRound(first.uris.toSet(), "scope", live) ==
            Round.Stop(StopCause.KEEPER_CHANGED, "000"))
    }

    @Test fun sixHundredCopiesAcrossGroupsUseOneRoundLimit() {
        val media = (1..200).flatMap { id ->
            (0..3).map { asset("$id-$it", id.toString().padStart(64, '0')) }
        }
        checkRounds(media, media.filterNot { it.uri.endsWith("-0") }.map { it.uri })
    }

    private val keeper = asset("a")
    private val copy = asset("b")
    private val protectedCopy = asset("c").copy(protectedFolder = true)
    private val media = listOf(keeper, copy, protectedCopy)
    private val plan = freeze(media, mapOf(digest to keeper.uri))

    @Test fun newAndNewlyUnprotectedCopiesCannotEnterTheSelection() {
        val live = listOf(keeper, copy, protectedCopy.copy(protectedFolder = false), asset("d"))
        check(plan.nextRound(emptySet(), "scope", live) == Round.Ready(listOf("b")))
    }

    private fun stop(cause: StopCause, uri: String?, live: List<CurationAsset> = media,
                     confirmed: Set<String> = emptySet(), epoch: String = "scope") {
        check(plan.nextRound(confirmed, epoch, live) == Round.Stop(cause, uri))
    }

    @Test fun changedScopeStops() = stop(StopCause.SCOPE_CHANGED, null, epoch = "new")

    @Test fun missingProtectedMemberStopsEvenAfterConfirmedRemoval() =
        stop(StopCause.MEMBER_MISSING, "c", listOf(keeper), setOf("b"))

    @Test fun changedRevisionStops() =
        stop(StopCause.REVISION_CHANGED, "b", listOf(keeper, copy.copy(revision = "v2"), protectedCopy))

    @Test fun changedSizeStops() =
        stop(StopCause.SIZE_CHANGED, "b", listOf(keeper, copy.copy(bytes = 11L), protectedCopy))

    @Test fun changedOrStaleDigestStops() {
        for (changed in listOf(copy.copy(sha256 = other), copy.copy(sha256 = null),
            copy.copy(sha256AtRevision = "old"))) {
            stop(StopCause.DIGEST_CHANGED, "b", listOf(keeper, changed, protectedCopy))
        }
    }

    @Test fun newlyProtectedCopyBeyondFirstRoundStopsBeforeReturningAnyUris() {
        val items = (0..201).map { asset(it.toString().padStart(3, '0')) }
        val live = items.dropLast(1) + items.last().copy(favorite = true)
        check(freeze(items).nextRound(emptySet(), "scope", live) ==
            Round.Stop(StopCause.COPY_PROTECTED, "201"))
    }

    @Test fun missingKeeperStops() = stop(StopCause.KEEPER_MISSING, "a", media.drop(1))

    @Test fun changedKeeperStops() {
        for (changed in listOf(keeper.copy(revision = "v2"), keeper.copy(sha256 = other),
            keeper.copy(favorite = true))) {
            stop(StopCause.KEEPER_CHANGED, "a", listOf(changed, copy, protectedCopy))
        }
    }

    @Test fun onlyEligibleUrisCanBeConfirmed() {
        for (uri in listOf("unknown", "a", "c")) {
            stop(StopCause.INVALID_CONFIRMATION, uri, confirmed = setOf(uri))
        }
    }

    @Test fun duplicateLiveUriStops() = stop(StopCause.DUPLICATE_LIVE_URI, "b", media + copy)

    @Test fun aNewHeartIsCalledProtectedThoughItAlsoChangesTheRevision() =
        stop(StopCause.COPY_PROTECTED, "b",
            listOf(keeper, copy.copy(revision = "v2", sha256AtRevision = "v2", favorite = true), protectedCopy))

    private val four = listOf(asset("a"), asset("b"), asset("c"), asset("d"))
    private fun without(vararg uris: String, keepers: Map<String, String> = emptyMap(),
                        media: List<CurationAsset> = four) = PhotoDnaBulkPlan.freeze(
        CurationReviewPlan.build("scope", media, emptyList()), keepers, uris.toSet())

    @Test fun aLeftOutCopyStaysAndIsStillChecked() {
        val plan = without("c")
        check(plan.totalCount == 2 && plan.totalBytes == 20L)
        check(plan.groups.single().members == four)
        check(plan.nextRound(emptySet(), "scope", four) == Round.Ready(listOf("b", "d")))
        check(plan.nextRound(setOf("c"), "scope", four) == Round.Stop(StopCause.INVALID_CONFIRMATION, "c"))
        check(plan.nextRound(emptySet(), "scope", four - asset("c")) == Round.Stop(StopCause.MEMBER_MISSING, "c"))
        check(plan.nextRound(emptySet(), "scope", four.map { if (it.uri == "c") it.copy(revision = "v2") else it }) ==
            Round.Stop(StopCause.REVISION_CHANGED, "c"))
    }

    @Test fun aGroupLeftOutWholeIsNotInThePlan() {
        val media = four + listOf(asset("e", other), asset("f", other))
        val plan = without("b", "c", "d", media = media)
        check(plan.groups.map { it.digest } == listOf(other))
        check(plan.nextRound(emptySet(), "scope", media) == Round.Ready(listOf("f")))
        check(without("b", "c", "d").totalCount == 0)
    }

    @Test fun aLeftOutCopyCanBecomeTheKeeper() {
        val plan = without("c", keepers = mapOf(digest to "c"))
        check(plan.groups.single().keeperUri == "c")
        check(plan.nextRound(emptySet(), "scope", four) == Round.Ready(listOf("a", "b", "d")))
    }
}
