package nl.atlas.gallery.featureorganization

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** LIMIT-1 (#1196): a frozen batch against an invented media library, without Android. */
class BatchRoundCoordinatorTest {
    private val family = AlbumTransferTarget("external_primary", "Pictures/Fiction-Family/", "Fiction-Family")

    /** An invented library that answers like MediaStore: rows are done, changed, gone or untouched. */
    private class Library(count: Int) : BatchRoundStore {
        val items = (1..count).map { "content://synthetic/$it" }
        val done: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val changed = HashMap<String, String>()
        val gone = HashSet<String>()
        var access: String? = null
        var readFailure: Exception? = null
        var onRead: () -> Unit = {}
        var onApply: suspend (String) -> BatchItemResult = {
            done += it
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        val applied: MutableSet<String> = ConcurrentHashMap.newKeySet()

        override fun accessProblem() = access
        override fun observe(identities: List<String>): Map<String, BatchObservation> {
            onRead()
            readFailure?.let { throw it }
            return identities.filter { it !in gone }.associateWith { item ->
                when {
                    item in done -> BatchObservation.Done
                    item in changed -> BatchObservation.Changed(changed.getValue(item))
                    else -> BatchObservation.Ready
                }
            }
        }
        override suspend fun apply(identity: String): BatchItemResult {
            assertTrue("$identity was changed twice", applied.add(identity))
            return onApply(identity)
        }
    }

    /** Android's confirmation as a user would answer it; by default every round is allowed. */
    private inner class Batch(
        val library: Library, action: BatchRoundAction, items: List<String> = library.items,
        favourite: Boolean? = null, var answer: suspend (BatchRound) -> BatchConsent = { round ->
            if (action != BatchRoundAction.MOVE) library.done += round.identities
            BatchConsent.Accepted
        }
    ) {
        val asked = ArrayList<BatchRound>()
        val seen = ArrayList<BatchProgress>()
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        val coordinator = BatchRoundCoordinator()
        val intent = coordinator.start(action, items, favourite,
            family.takeIf { action == BatchRoundAction.COPY || action == BatchRoundAction.MOVE })
        val runner = BatchRoundRunner(coordinator, library, consent = { asked += it; answer(it) },
            publish = { synchronized(seen) { seen += it } }, log = { log += it }, recheckPauseMillis = 0L)
        fun run() = runBlocking(Dispatchers.Default) { runner.run() }
        fun recheck() = runBlocking(Dispatchers.Default) { runner.recheck() }
    }

    private fun trash(count: Int, answer: (suspend (Batch, BatchRound) -> BatchConsent)? = null): Batch {
        val batch = Batch(Library(count), BatchRoundAction.TRASH)
        if (answer != null) batch.answer = { answer(batch, it) }
        return batch
    }

    @Test fun everyBatchSizeUsesTheFewestRoundsAndAsksForEachItemOnce() {
        for (count in listOf(1, 200, 201, 500, 501, 2_000, 2_001, 5_400, 150_000)) {
            for (action in listOf(BatchRoundAction.TRASH, BatchRoundAction.FAVOURITE, BatchRoundAction.MOVE)) {
                val batch = Batch(Library(count), action,
                    favourite = true.takeIf { action == BatchRoundAction.FAVOURITE })
                val outcome = batch.run()
                assertEquals("$action $count", (count + 1_999) / 2_000, batch.asked.size)
                assertTrue(batch.asked.all { it.identities.size <= MAX_NATIVE_BATCH_ROUND_URIS })
                assertEquals("$action $count keeps the frozen order", batch.library.items,
                    batch.asked.flatMap { it.identities })
                assertEquals(count, outcome.counts.confirmed)
                assertEquals(batch.library.items, outcome.confirmed)
                assertTrue(outcome.remaining.isEmpty() && !outcome.needsCheck && outcome.stop == null)
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroItemsCannotStart() {
        BatchRoundCoordinator().start(BatchRoundAction.TRASH, emptyList())
    }

    @Test fun duplicatesAreAskedForOnceAndNothingElseIsDropped() {
        val library = Library(3)
        val (a, b, c) = library.items
        val batch = Batch(library, BatchRoundAction.TRASH, listOf(c, a, c, b, a))
        assertEquals(listOf(c, a, b), batch.intent.identities)
        assertEquals(3, batch.run().counts.confirmed)
        assertEquals(listOf(c, a, b), batch.asked.single().identities)
    }

    @Test fun itemsThatArriveLaterAreNeverTouched() {
        val library = Library(2_500)
        val batch = Batch(library, BatchRoundAction.TRASH, library.items.take(2_100))
        batch.run()
        assertEquals(library.items.take(2_100).toSet(), library.done.toSet())
    }

    @Test fun changedMissingAndFinishedItemsAreCountedApartAndDoNotCostARound() {
        val library = Library(2_100)
        library.changed[library.items[0]] = "size=1->2"
        library.gone += library.items[1]
        library.done += library.items.subList(2, 102)
        val batch = Batch(library, BatchRoundAction.TRASH)
        val outcome = batch.run()
        assertEquals("the freed places are filled, so one round is enough", 1, batch.asked.size)
        assertEquals(BatchCounts(1_998, 100, 2, 0, 0, 0), outcome.counts)
        assertFalse(library.items[0] in batch.asked.single().identities)
        assertEquals(mapOf("SKIPPED: size=1->2" to 1,
            "SKIPPED: MediaStore returned no row for this item" to 1), outcome.reasons)
        assertEquals("1,998 moved to Trash. 100 already in Trash. " +
            "2 skipped: changed since you selected them.", batchOutcomeText(outcome))
    }

    @Test fun refusingTheSecondRoundStopsAndKeepsOnlyTheVerifiedRest() {
        val batch = trash(5_400) { batch, round ->
            if (round.index == 0) BatchConsent.Accepted.also { batch.library.done += round.identities }
            else BatchConsent.Declined("Android's confirmation returned result code 0")
        }
        val outcome = batch.run()
        assertEquals("no third request after a refusal", 2, batch.asked.size)
        assertEquals(2_000, outcome.counts.confirmed)
        assertEquals(batch.library.items.drop(2_000), outcome.remaining)
        assertTrue(outcome.verified && !outcome.needsCheck)
        assertEquals("Android's confirmation returned result code 0", outcome.stop?.reason)
        assertEquals("Stopped. 2,000 moved, 3,400 left unchanged.", batchOutcomeText(outcome))
        assertEquals(outcome.remaining, selectionAfterBatch(outcome))
    }

    @Test fun refusingTheFirstRoundChangesNothingAndKeepsTheSelection() {
        val outcome = trash(2) { _, _ -> BatchConsent.Declined("code 0") }.run()
        assertEquals("Trash canceled · your photos are unchanged", batchOutcomeText(outcome))
        assertNull("the selection is left exactly as it is", selectionAfterBatch(outcome))
    }

    @Test fun cancelRemainingWhileARoundIsWithAndroidStillCountsThatRound() {
        val batch = trash(5_400) { batch, round ->
            batch.runner.cancelRemaining("The user tapped Cancel remaining")
            BatchConsent.Accepted.also { batch.library.done += round.identities }
        }
        val outcome = batch.run()
        assertEquals(1, batch.asked.size)
        assertEquals(2_000, outcome.counts.confirmed)
        assertEquals("Stopped. 2,000 moved, 3,400 left unchanged.", batchOutcomeText(outcome))
    }

    @Test fun lostAccessBetweenRoundsAsksNothingMoreAndClaimsNothing() {
        val batch = trash(5_400) { batch, round ->
            batch.library.done += round.identities
            BatchConsent.Accepted
        }
        batch.library.onRead = { if (batch.asked.size == 1 && batch.library.done.size == 2_000 &&
            batch.seen.last().phase == BatchPhase.CHECKING) batch.library.access = "images=true -> images=false" }
        // The rows of the second round disappear together with the access that showed them.
        batch.library.gone += batch.library.items.drop(2_000).take(10)
        val outcome = batch.run()
        assertEquals(1, batch.asked.size)
        assertEquals(BatchCounts(2_000, 0, 0, 0, 0, 3_400), outcome.counts)
        assertTrue("a missing row proves nothing without access", outcome.needsCheck)
        assertTrue(outcome.stop!!.reason.contains("images=true -> images=false"))
        assertFalse(outcome.stop!!.byUser)
        assertEquals("2,000 moved to Trash. 3,400 not attempted.", batchOutcomeText(outcome))
    }

    @Test fun anUnreadableResultIsUnknownUntilItIsReadAgainAndOnlyTheRestIsRetried() {
        val library = Library(5_400)
        val batch = Batch(library, BatchRoundAction.TRASH)
        batch.answer = { round ->
            library.done += round.identities
            if (round.index == 1) library.readFailure = IllegalStateException("provider died: DeadObjectException")
            BatchConsent.Accepted
        }
        val broken = batch.run()
        assertEquals(BatchCounts(2_000, 0, 0, 0, 2_000, 1_400), broken.counts)
        assertTrue(broken.needsCheck)
        assertEquals(listOf("2,000 moved to Trash.", "2,000 outcome not verified.", "1,400 not attempted."),
            batchUnverifiedLines(broken))
        assertTrue(broken.stop!!.reason.contains("provider died: DeadObjectException"))
        assertEquals("nothing is asked while the library is unreadable", 2, batch.asked.size)

        assertTrue("still unreadable", batch.recheck().needsCheck)
        library.readFailure = null
        val read = batch.recheck()
        assertEquals("reading again asks for nothing", 2, batch.asked.size)
        assertEquals(BatchCounts(4_000, 0, 0, 0, 0, 1_400), read.counts)
        assertEquals(library.items.drop(4_000), read.remaining)
        assertEquals("4,000 already moved. 1,400 verified unchanged. Tap Delete to retry only these items.",
            batchOutcomeText(read))

        val retry = Batch(library, BatchRoundAction.TRASH, selectionAfterBatch(read)!!)
        assertEquals(1_400, retry.run().counts.confirmed)
        assertEquals("no confirmed item is asked for twice", library.items.drop(4_000),
            retry.asked.single().identities)
        assertNotEquals(batch.asked[0].operationId, retry.asked[0].operationId)
    }

    @Test fun aLostAnswerIsSettledByTheLibraryNotByAGuess() {
        val batch = trash(3_000) { batch, round ->
            batch.library.done += round.identities.take(500)
            BatchConsent.Lost("no result")
        }
        val outcome = batch.run()
        assertEquals(1, batch.asked.size)
        assertEquals(BatchCounts(500, 0, 0, 0, 0, 2_500), outcome.counts)
        assertEquals("500 moved to Trash. 2,500 left unchanged. Reason: no result.", batchOutcomeText(outcome))
    }

    @Test fun okWithoutAnyChangeIsAFailureNotASuccess() {
        val outcome = trash(5_400) { _, _ -> BatchConsent.Accepted }.run()
        assertEquals(BatchCounts(0, 0, 0, 2_000, 0, 3_400), outcome.counts)
        assertEquals(5_400, outcome.remaining.size)
        assertTrue(batchOutcomeText(outcome).startsWith(
            "Nothing was moved to Trash. 3,400 left unchanged. 2,000 couldn't be moved. Reason: Android reported OK"))
    }

    @Test fun aPartlyAppliedRoundKeepsTheFailedItemsForARetry() {
        val batch = trash(2_001) { batch, round ->
            batch.library.done += round.identities.drop(3.takeIf { round.index == 0 } ?: 0)
            BatchConsent.Accepted
        }
        val outcome = batch.run()
        assertEquals("one item that did not change does not stop the others", 2, batch.asked.size)
        assertEquals(BatchCounts(1_998, 0, 0, 3, 0, 0), outcome.counts)
        assertEquals(batch.library.items.take(3), selectionAfterBatch(outcome))
    }

    @Test fun aRequestAndroidRefusesIsSplitThenReportedWhole() {
        val small = trash(4_000) { batch, round ->
            if (round.identities.size > 500) BatchConsent.Refused("TransactionTooLargeException: 612000")
            else BatchConsent.Accepted.also { batch.library.done += round.identities }
        }
        val outcome = small.run()
        assertEquals(4_000, outcome.counts.confirmed)
        assertEquals("every item was asked for once in an accepted round", small.library.items,
            small.asked.filter { it.identities.size <= 500 }.flatMap { it.identities })

        val never = trash(3_000) { _, _ -> BatchConsent.Refused("SecurityException: not allowed") }
        val refused = never.run()
        assertEquals(listOf(2_000, 1_000, 500, 250), never.asked.map { it.identities.size })
        assertEquals(3_000, refused.remaining.size)
        assertEquals("Nothing was moved to Trash. 3,000 left unchanged. " +
            "Reason: SecurityException: not allowed.", batchOutcomeText(refused))
    }

    @Test fun theFavouriteDirectionIsFixedAtTheTap() {
        for (direction in listOf(true, false)) {
            val library = Library(4_500)
            val batch = Batch(library, BatchRoundAction.FAVOURITE, favourite = direction)
            val outcome = batch.run()
            assertEquals(direction, batch.intent.favourite)
            assertTrue(batch.seen.all { it.favourite == direction })
            assertEquals(if (direction) "4,500 added to Favourites." else "4,500 removed from Favourites.",
                batchOutcomeText(outcome))
        }
    }

    @Test fun moveChangesNothingBeforeAndroidAllowsItAndStopsBetweenItems() {
        val refused = Batch(Library(2_500), BatchRoundAction.MOVE)
        refused.answer = { BatchConsent.Declined("code 0") }
        assertEquals("Move canceled · your photos are unchanged", batchOutcomeText(refused.run()))
        assertTrue(refused.library.applied.isEmpty())

        val library = Library(2_500)
        val batch = Batch(library, BatchRoundAction.MOVE)
        library.onApply = { item ->
            library.done += item
            if (library.done.size == 700) batch.runner.cancelRemaining("The user tapped Cancel remaining")
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        val outcome = batch.run()
        assertEquals(700, library.applied.size)
        assertEquals("Stopped. 700 moved, 1,800 left unchanged.", batchOutcomeText(outcome))
        assertEquals(library.items.drop(700), outcome.remaining)
    }

    @Test fun copyNeverAsksAndNeverRunsMoreThanFourAtOnce() {
        val library = Library(5_400)
        val now = AtomicInteger()
        val most = AtomicInteger()
        library.onApply = {
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            yield()
            now.decrementAndGet()
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        val batch = Batch(library, BatchRoundAction.COPY)
        val outcome = batch.run()
        assertTrue(batch.asked.isEmpty())
        assertEquals(5_400, outcome.counts.confirmed)
        assertEquals(5_400, library.applied.size)
        assertTrue("at most ${most.get()} at once", most.get() in 1..MAX_COPY_WORKERS)
    }

    @Test fun cancellingACopyEndsTheOnesInFlightAndKeepsTheFinishedOnes() = runBlocking {
        val library = Library(50)
        val stuck = AtomicInteger()
        val allStuck = CompletableDeferred<Unit>()
        library.onApply = { item ->
            if (library.items.indexOf(item) >= 10) {
                if (stuck.incrementAndGet() == MAX_COPY_WORKERS) allStuck.complete(Unit)
                awaitCancellation()
            }
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        val batch = Batch(library, BatchRoundAction.COPY)
        val outcome = withContext(Dispatchers.Default) {
            launch { allStuck.await(); batch.runner.cancelRemaining("The user tapped Cancel remaining") }
            batch.runner.run()
        }
        assertEquals(BatchCounts(10, 0, 0, 0, 0, 40), outcome.counts)
        assertEquals(library.items.drop(10), selectionAfterBatch(outcome))
        assertEquals("Stopped. 10 copied, 40 not copied.", batchOutcomeText(outcome))
    }

    @Test fun oneFailedCopyIsCountedAndARowOfFailuresStopsWithTheRealReason() {
        val one = Library(300)
        one.onApply = { if (it == one.items[5]) throw java.io.IOException("EIO")
            else BatchItemResult(BatchItemState.CONFIRMED) }
        val partial = Batch(one, BatchRoundAction.COPY).run()
        assertEquals(299, partial.counts.confirmed)
        assertEquals("java.io.IOException: EIO", partial.failure)
        assertEquals(listOf(one.items[5]), selectionAfterBatch(partial))

        val full = Library(300)
        full.onApply = { throw java.io.IOException("write failed: ENOSPC (No space left on device)") }
        val batch = Batch(full, BatchRoundAction.COPY)
        val outcome = batch.run()
        assertTrue("stopped early, after ${full.applied.size}",
            full.applied.size < MAX_CONSECUTIVE_ITEM_FAILURES + MAX_COPY_WORKERS)
        assertTrue(batchOutcomeText(outcome), batchOutcomeText(outcome).endsWith(
            "Reason: java.io.IOException: write failed: ENOSPC (No space left on device)."))
        assertEquals(300, outcome.remaining.size)
    }

    @Test fun aClusterOfUnreadableItemsNeverHidesTheRest() {
        for (action in listOf(BatchRoundAction.COPY, BatchRoundAction.MOVE)) {
            val library = Library(300)
            val broken = library.items.take(10)
            library.onApply = { if (it in broken) throw java.io.IOException("read failed: EIO (I/O error)")
                else { library.done += it; BatchItemResult(BatchItemState.CONFIRMED) } }
            val outcome = Batch(library, action).run()
            assertEquals("$action", 290, outcome.counts.confirmed)
            assertNull("$action", outcome.stop)
            assertEquals("$action", broken, selectionAfterBatch(outcome))
            assertEquals("$action", broken.toSet(), outcome.failed)
            assertEquals("java.io.IOException: read failed: EIO (I/O error)", outcome.failure)
        }
    }

    @Test fun lostAccessStopsACopyAtOnceWithItsOwnReason() {
        val library = Library(300)
        library.onApply = {
            if (library.applied.size > 20) library.access = "Photo access changed: images=false"
            if (library.access != null) throw SecurityException("no access to the source")
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        val outcome = Batch(library, BatchRoundAction.COPY).run()
        assertTrue("stopped after ${library.applied.size}", library.applied.size <= 21 + MAX_COPY_WORKERS)
        assertEquals("Photo access changed: images=false", outcome.stop!!.reason)
        assertFalse(outcome.stop.byUser)
    }

    @Test fun closingAtlasEndsAMoveAfterTheItemInProgress() = runBlocking {
        val library = Library(700)
        val batch = Batch(library, BatchRoundAction.MOVE)
        val job = launch(Dispatchers.Default, CoroutineStart.LAZY) { batch.runner.run() }
        library.onApply = {
            if (library.applied.size == 5) job.cancel()
            library.done += it
            BatchItemResult(BatchItemState.CONFIRMED)
        }
        job.start()
        job.join()
        assertEquals("the fifth move is finished, the sixth never begins", library.items.take(5).toSet(),
            library.applied.toSet())
        assertEquals("and the finished ones are counted", 5, batch.coordinator.progress().counts.confirmed)
    }

    @Test fun lateRepeatedAndForeignAnswersChangeNothing() {
        val coordinator = BatchRoundCoordinator()
        val library = Library(2_001)
        coordinator.start(BatchRoundAction.TRASH, library.items)
        val first = coordinator.openRound(coordinator.claim(MAX_NATIVE_BATCH_ROUND_URIS))!!
        fun all(round: BatchRound) = round.identities.associateWith { BatchItemResult(BatchItemState.CONFIRMED) }
        assertTrue(coordinator.completeRound(first.operationId, first.index, all(first))
            is BatchCallbackResult.Accepted)
        val second = coordinator.openRound(coordinator.claim(MAX_NATIVE_BATCH_ROUND_URIS))!!
        val before = coordinator.progress()
        for (late in listOf(
            coordinator.completeRound(first.operationId, first.index, all(first)),
            coordinator.completeRound(first.operationId - 1, second.index, all(second)),
            coordinator.completeRound(second.operationId, second.index,
                mapOf("content://foreign" to BatchItemResult(BatchItemState.CONFIRMED)))
        )) assertTrue("$late", late is BatchCallbackResult.Rejected)
        assertEquals(before, coordinator.progress())
        assertTrue(coordinator.stop(first.operationId + 9, "late") is BatchCallbackResult.Rejected)
        assertNull(coordinator.stopped)
    }

    @Test fun anItemWithoutAnOutcomeIsUnknownAndAConfirmedOneStaysConfirmed() {
        val coordinator = BatchRoundCoordinator()
        val (a, b) = Library(2).items
        coordinator.start(BatchRoundAction.TRASH, listOf(a, b))
        val round = coordinator.openRound(coordinator.claim(10))!!
        coordinator.completeRound(round.operationId, round.index,
            mapOf(a to BatchItemResult(BatchItemState.CONFIRMED)))
        assertEquals(BatchCounts(1, 0, 0, 0, 1, 0), coordinator.progress().counts)
        coordinator.record(a, BatchItemResult(BatchItemState.FAILED, "late"))
        coordinator.reconcile(a, BatchObservation.Ready)
        assertEquals(1, coordinator.progress().counts.confirmed)
    }

    @Test fun aStoppedBatchOpensNoRoundButStillAcceptsTheOpenOne() {
        val coordinator = BatchRoundCoordinator()
        coordinator.start(BatchRoundAction.TRASH, Library(2_001).items)
        val open = coordinator.openRound(coordinator.claim(MAX_NATIVE_BATCH_ROUND_URIS))!!
        coordinator.stop(open.operationId, "SecurityException: persisted grant changed")
        coordinator.stop(open.operationId, "a later reason")
        assertTrue(coordinator.completeRound(open.operationId, open.index,
            open.identities.associateWith { BatchItemResult(BatchItemState.CONFIRMED) })
            is BatchCallbackResult.Accepted)
        assertEquals(2_000, coordinator.progress().counts.confirmed)
        assertNull(coordinator.openRound(coordinator.claim(10)))
        assertEquals("the first raw reason is kept", "SecurityException: persisted grant changed",
            coordinator.outcome(verified = true).stop?.reason)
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

    @Test fun everyDoubtfulStateNeedsItsRawReason() {
        for (state in listOf(BatchItemState.SKIPPED, BatchItemState.FAILED, BatchItemState.UNKNOWN)) {
            try {
                BatchItemResult(state)
                fail("$state without a reason")
            } catch (expected: IllegalArgumentException) {
                assertNotNull(expected.message)
            }
        }
    }

    @Test fun progressCountsConfirmedChangesAndNamesTheRound() {
        val batch = Batch(Library(5_400), BatchRoundAction.TRASH)
        batch.run()
        val asking = batch.seen.filter { it.phase == BatchPhase.CONSENT }.distinctBy { it.round }
        assertEquals(listOf("0 of 5,400 moved to Trash", "2,000 of 5,400 moved to Trash",
            "4,000 of 5,400 moved to Trash"), asking.map(::batchProgressTitle))
        assertEquals(listOf("Round 1 of 3 pending", "Round 2 of 3 pending", "Round 3 of 3 pending"),
            asking.map(::batchProgressDetail))
        val single = Batch(Library(450), BatchRoundAction.TRASH)
        single.run()
        assertEquals("Opening Android confirmation",
            batchProgressDetail(single.seen.first { it.phase == BatchPhase.CONSENT }))
        // #1648: where Android answers by itself there is no confirmation to open.
        assertEquals("Moving to Trash",
            batchProgressDetail(single.seen.first { it.phase == BatchPhase.CONSENT }, silent = true))
        var last = 0f
        batch.seen.map(::batchProgressFraction).forEach { assertTrue(it >= last); last = it }
        assertEquals(1f, last)
    }
}
