package nl.atlas.gallery.featureorganization

import org.junit.Assert.*
import org.junit.Test

class BatchRoundCoordinatorTest {
    private fun uris(count: Int) = (1..count).map { "content://synthetic/$it" }
    private fun confirmed(round: BatchRound) = round.identities.associateWith {
        BatchItemResult(BatchItemState.CONFIRMED)
    }
    private fun accepted(value: BatchCallbackResult) =
        (value as BatchCallbackResult.Accepted).progress

    @Test fun nativeRoundBoundariesAndLargeFrozenPlans() {
        for (count in listOf(1, 200, 201, 500, 501, 2000, 2001, 5400, 150000)) {
            val coordinator = BatchRoundCoordinator()
            var progress = coordinator.start(BatchRoundAction.TRASH, uris(count))
            assertEquals(count, progress.intent.identities.size)
            var attempted = 0
            while (progress.nextRound != null) {
                val round = progress.nextRound!!
                assertTrue("count=$count round=${round.index}", round.identities.size <= 2000)
                attempted += round.identities.size
                progress = accepted(coordinator.completeRound(
                    round.operationId, round.index, confirmed(round)))
            }
            assertEquals(count, attempted)
            assertTrue(progress.finished)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroIdentitiesCannotStart() {
        BatchRoundCoordinator().start(BatchRoundAction.TRASH, emptyList())
    }

    @Test fun duplicateUrisFreezeAsDistinctStableIdentities() {
        val progress = BatchRoundCoordinator().start(BatchRoundAction.TRASH,
            listOf("u3", "u1", "u3", "u2", "u1"))
        assertEquals(listOf("u3", "u1", "u2"), progress.intent.identities)
        assertEquals(progress.intent.identities, progress.nextRound!!.identities)
    }

    @Test fun favouriteDirectionAndTransferDestinationCannotDrift() {
        val favourite = BatchRoundCoordinator().start(
            BatchRoundAction.FAVOURITE, listOf("u1"), favourite = false)
        assertEquals(false, favourite.intent.favourite)
        val copy = BatchRoundCoordinator().start(
            BatchRoundAction.COPY, listOf("u2"), destination = "Pictures/Fixed/")
        assertEquals("Pictures/Fixed/", copy.intent.destination)
        assertEquals(BatchRoundAction.COPY, copy.intent.action)
    }

    @Test fun copyUsesBoundedPerItemRounds() {
        val coordinator = BatchRoundCoordinator(copyWorkerLimit = 3)
        var progress = coordinator.start(
            BatchRoundAction.COPY, uris(500), destination = "Pictures/Fixed/")
        var count = 0
        while (progress.nextRound != null) {
            val round = progress.nextRound!!
            assertTrue(round.identities.size in 1..3)
            assertTrue(round.workerCount in 1..3)
            assertEquals(round.identities.size, round.workerCount)
            count += round.identities.size
            progress = accepted(coordinator.completeRound(
                round.operationId, round.index, confirmed(round)))
        }
        assertEquals(500, count)
    }

    @Test fun partialOutcomeKeepsTruthAndStopsBeforeNextRound() {
        val coordinator = BatchRoundCoordinator()
        val first = coordinator.start(BatchRoundAction.TRASH, uris(2001)).nextRound!!
        val outcomes = confirmed(first).toMutableMap()
        outcomes[first.identities[0]] = BatchItemResult(
            BatchItemState.ALREADY_CORRECT)
        outcomes[first.identities[1]] = BatchItemResult(
            BatchItemState.SKIPPED, "Provider excluded read-only row")
        outcomes[first.identities[2]] = BatchItemResult(
            BatchItemState.FAILED, "RecoverableSecurityException: grant revoked")
        outcomes.remove(first.identities[3])

        val progress = accepted(coordinator.completeRound(
            first.operationId, first.index, outcomes))
        assertEquals(BatchItemState.ALREADY_CORRECT,
            progress.results.getValue(first.identities[0]).state)
        assertEquals(BatchItemState.SKIPPED,
            progress.results.getValue(first.identities[1]).state)
        assertEquals(BatchItemState.FAILED,
            progress.results.getValue(first.identities[2]).state)
        assertEquals(BatchItemState.UNKNOWN,
            progress.results.getValue(first.identities[3]).state)
        assertEquals(BatchItemState.NOT_ATTEMPTED,
            progress.results.getValue("content://synthetic/2001").state)
        assertEquals("RecoverableSecurityException: grant revoked", progress.stoppedReason)
    }

    @Test fun staleDuplicateAndForeignCallbacksAreRejected() {
        val coordinator = BatchRoundCoordinator()
        val round = coordinator.start(BatchRoundAction.TRASH, uris(2001)).nextRound!!
        val next = accepted(coordinator.completeRound(
            round.operationId, round.index, confirmed(round))).nextRound!!
        assertTrue(coordinator.completeRound(round.operationId, round.index, confirmed(round))
            is BatchCallbackResult.Rejected)
        assertTrue(coordinator.completeRound(round.operationId + 1, next.index, confirmed(next))
            is BatchCallbackResult.Rejected)
        assertTrue(coordinator.completeRound(round.operationId, next.index,
            mapOf("content://foreign" to BatchItemResult(BatchItemState.CONFIRMED)))
            is BatchCallbackResult.Rejected)
    }

    @Test fun cancellationAndAccessFailureStopWithoutInventingOutcomes() {
        for (reason in listOf("User cancelled system consent",
            "SecurityException: persisted grant changed", "RemoteException: provider died")) {
            val coordinator = BatchRoundCoordinator()
            val initial = coordinator.start(BatchRoundAction.TRASH, uris(2001))
            val stopped = accepted(coordinator.stop(
                initial.nextRound!!.operationId, reason))
            assertEquals(reason, stopped.stoppedReason)
            assertTrue(stopped.results.values.all { it.state == BatchItemState.NOT_ATTEMPTED })
            assertTrue(coordinator.completeRound(initial.nextRound!!.operationId,
                initial.nextRound!!.index, confirmed(initial.nextRound!!))
                is BatchCallbackResult.Rejected)
        }
    }

    @Test fun onlyOneOperationCanBeActive() {
        val coordinator = BatchRoundCoordinator()
        coordinator.start(BatchRoundAction.TRASH, listOf("u1"))
        try {
            coordinator.start(BatchRoundAction.TRASH, listOf("u2"))
            fail("second operation started")
        } catch (expected: IllegalStateException) {
            assertEquals("A batch operation is already active", expected.message)
        }
    }

    @Test fun reconciliationRetriesOnlyVerifiedOutstandingIdentities() {
        val coordinator = BatchRoundCoordinator()
        val round = coordinator.start(BatchRoundAction.TRASH, uris(3)).nextRound!!
        val stopped = accepted(coordinator.completeRound(round.operationId, round.index, mapOf(
            round.identities[0] to BatchItemResult(BatchItemState.CONFIRMED),
            round.identities[1] to BatchItemResult(BatchItemState.FAILED, "errno=EACCES")
        )))
        val retry = accepted(coordinator.reconcileAndRetry(round.operationId, mapOf(
            round.identities[1] to BatchItemResult(BatchItemState.ALREADY_CORRECT),
            round.identities[2] to BatchItemResult(BatchItemState.FAILED,
                "query: row still present")
        )))
        assertEquals(listOf(round.identities[2]), retry.nextRound!!.identities)
        assertEquals(BatchItemState.CONFIRMED,
            retry.results.getValue(round.identities[0]).state)
        assertEquals(BatchItemState.ALREADY_CORRECT,
            retry.results.getValue(round.identities[1]).state)
        assertEquals(BatchItemState.NOT_ATTEMPTED,
            retry.results.getValue(round.identities[2]).state)
        assertNotNull(stopped.stoppedReason)
        assertNull(retry.stoppedReason)
    }
}
