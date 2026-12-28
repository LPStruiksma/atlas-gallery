package nl.atlas.gallery.featureorganization

import java.text.NumberFormat
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Most URIs in one Android MediaStore request (measured on API 30, 33 and 35, issue #1196). */
const val MAX_NATIVE_BATCH_ROUND_URIS = 2_000

/** A request Android refuses to open is retried in smaller rounds, but never below this size. */
const val MIN_NATIVE_BATCH_ROUND_URIS = 250

/** Copying is per item and uses no more than this many workers. */
const val MAX_COPY_WORKERS = 4

/** Copies whose access and identity are read again together, just before they start. */
const val COPY_WINDOW_ITEMS = 100

/** This many failures in a row that every other item would meet too stop the rest. */
const val MAX_CONSECUTIVE_ITEM_FAILURES = 8

/** Raw texts of a full, read-only or gone library: the next item cannot do better. */
private val EVERY_ITEM_FAILURES =
    listOf("ENOSPC", "No space left on device", "EDQUOT", "EROFS", "DeadObjectException")

/** A photo that cannot be read says nothing about the next one, however many of them lie together. */
internal fun failsForEveryItem(reason: String): Boolean = EVERY_ITEM_FAILURES.any { it in reason }

enum class BatchRoundAction { TRASH, FAVOURITE, COPY, MOVE }

/** What the tap froze. Nothing in here can change while the batch runs or is retried. */
data class FrozenBatchIntent(
    val action: BatchRoundAction,
    val identities: List<String>,
    val favourite: Boolean? = null,
    val destination: AlbumTransferTarget? = null
) {
    init {
        require(identities.isNotEmpty()) { "Batch identities must not be empty" }
        require(identities.size == identities.toHashSet().size) { "Batch identities must be distinct" }
        require((action == BatchRoundAction.FAVOURITE) == (favourite != null)) {
            "Favourite direction must be fixed exactly for Favourite"
        }
        require((action == BatchRoundAction.COPY || action == BatchRoundAction.MOVE) ==
            (destination != null)) { "Destination must be fixed exactly for Copy/Move" }
    }
}

enum class BatchItemState {
    CONFIRMED, ALREADY_CORRECT, SKIPPED, FAILED, UNKNOWN, NOT_ATTEMPTED
}

data class BatchItemResult(val state: BatchItemState, val reason: String? = null) {
    init {
        require(reason != null || state == BatchItemState.CONFIRMED ||
            state == BatchItemState.ALREADY_CORRECT || state == BatchItemState.NOT_ATTEMPTED) {
            "A raw reason is required for $state"
        }
    }
}

/** One Android request, or one window of copies. */
data class BatchRound(val operationId: Long, val index: Int, val identities: List<String>)

data class BatchCounts(
    val confirmed: Int, val alreadyCorrect: Int, val skipped: Int,
    val failed: Int, val unknown: Int, val notAttempted: Int
) {
    val total: Int get() = confirmed + alreadyCorrect + skipped + failed + unknown + notAttempted
}

/** Why the rest was not attempted, in the words of whoever stopped it. */
data class BatchStop(val reason: String, val byUser: Boolean)

enum class BatchPhase { CHECKING, CONSENT, WORKING, VERIFYING }

/** What the progress panel shows. Counts only: building it costs the same for 2 or 150,000 items. */
data class BatchProgress(
    val operationId: Long,
    val action: BatchRoundAction,
    val favourite: Boolean?,
    val destination: AlbumTransferTarget?,
    val counts: BatchCounts,
    /** The open round, or the next one, counted from 1. */
    val round: Int,
    val rounds: Int,
    val phase: BatchPhase,
    val stop: BatchStop?
)

/** What really happened, for the result message, the selection and a retry. */
data class BatchOutcome(
    val operationId: Long,
    val action: BatchRoundAction,
    val favourite: Boolean?,
    val destination: AlbumTransferTarget?,
    val counts: BatchCounts,
    /** Changes MediaStore itself confirmed, in the frozen order. */
    val confirmed: List<String>,
    /** Still as they were when selected: the only items a retry may touch. */
    val remaining: List<String>,
    /** False while MediaStore could not be read, so [remaining] is not proven unchanged. */
    val verified: Boolean,
    val stop: BatchStop?,
    /** The first item failure, whole. */
    val failure: String?,
    /** Every distinct raw reason with its number of items, for the device log. */
    val reasons: Map<String, Int>,
    /** The user asked for the results to be read again. */
    val rechecked: Boolean = false,
    /** Tried without success. A retry takes these last. */
    val failed: Set<String> = emptySet()
) {
    val needsCheck: Boolean get() = counts.unknown > 0 || (!verified && remaining.isNotEmpty())
}

sealed class BatchCallbackResult {
    data class Accepted(val progress: BatchProgress) : BatchCallbackResult()
    data class Rejected(val reason: String) : BatchCallbackResult()
}

/** Unique across processes too, so a result from before a restart never matches a new batch. */
private val batchOperationIds = AtomicLong(System.currentTimeMillis() * 1_000L)

/**
 * The bookkeeping of one batch: which items were frozen, what is proven about
 * each of them, and which round is open. It does no I/O and is safe to call
 * from the worker and the main thread. A round is consumed exactly once, and
 * only by its own operation and index.
 */
class BatchRoundCoordinator(
    private val operationIds: () -> Long = { batchOperationIds.incrementAndGet() }
) {
    private class Active(val operationId: Long, val intent: FrozenBatchIntent) {
        val index = HashMap<String, Int>(intent.identities.size * 2).also { map ->
            intent.identities.forEachIndexed { i, identity -> map[identity] = i }
        }
        val results = arrayOfNulls<BatchItemResult>(intent.identities.size) // null: not attempted
        val counts = IntArray(BatchItemState.entries.size)
            .also { it[BatchItemState.NOT_ATTEMPTED.ordinal] = intent.identities.size }
        var cursor = 0
        var round: BatchRound? = null
        /** Items of the open round that have no result yet. */
        var openLeft = 0
        var opened = 0
        var phase = BatchPhase.CHECKING
        var stop: BatchStop? = null

        fun state(at: Int) = results[at]?.state ?: BatchItemState.NOT_ATTEMPTED

        fun put(at: Int, result: BatchItemResult) {
            val old = state(at)
            // A change MediaStore confirmed stays confirmed: no late answer can undo or repeat it.
            if (old == BatchItemState.CONFIRMED) return
            counts[old.ordinal]--
            counts[result.state.ordinal]++
            results[at] = result.takeIf { it.state != BatchItemState.NOT_ATTEMPTED }
        }
    }

    private var active: Active? = null

    val stopped: BatchStop? @Synchronized get() = active?.stop

    @Synchronized
    fun start(
        action: BatchRoundAction,
        resolvedIdentities: Iterable<String>,
        favourite: Boolean? = null,
        destination: AlbumTransferTarget? = null
    ): FrozenBatchIntent {
        check(active == null) { "A batch operation is already active" }
        val distinct = LinkedHashSet<String>()
        for (identity in resolvedIdentities) {
            require(identity.isNotBlank()) { "Resolved identity must not be blank" }
            distinct += identity
        }
        val intent = FrozenBatchIntent(action, distinct.toList(), favourite, destination)
        active = Active(operationIds(), intent)
        return intent
    }

    /** The next frozen items nothing is known about yet, at most [limit], in order. */
    @Synchronized
    fun claim(limit: Int): List<String> {
        require(limit > 0) { "Claim limit must be positive" }
        val now = active ?: return emptyList()
        val out = ArrayList<String>(minOf(limit, now.results.size - now.cursor))
        while (out.size < limit && now.cursor < now.results.size) {
            if (now.results[now.cursor] == null) out += now.intent.identities[now.cursor]
            now.cursor++
        }
        return out
    }

    /** Null when the batch was stopped: no new round may begin after that. */
    @Synchronized
    fun openRound(identities: List<String>): BatchRound? {
        val now = checkNotNull(active) { "No active batch operation" }
        check(now.round == null) { "Round ${now.round?.index} is still open" }
        require(identities.isNotEmpty() && identities.size <= MAX_NATIVE_BATCH_ROUND_URIS) {
            "A round holds 1 to $MAX_NATIVE_BATCH_ROUND_URIS items, not ${identities.size}" }
        require(identities.all { it in now.index }) { "Round contains identities outside the frozen batch" }
        if (now.stop != null) return null
        now.openLeft = identities.size
        return BatchRound(now.operationId, now.opened++, identities).also { now.round = it }
    }

    /** One item of the running batch: a fresh provider reading, or a finished copy or move. */
    @Synchronized
    fun record(identity: String, result: BatchItemResult) {
        val now = checkNotNull(active) { "No active batch operation" }
        val at = requireNotNull(now.index[identity]) { "Identity outside the frozen batch" }
        if (now.round != null && now.state(at) == BatchItemState.NOT_ATTEMPTED &&
            result.state != BatchItemState.NOT_ATTEMPTED) now.openLeft--
        now.put(at, result)
    }

    /** Android never showed this round: its items were not attempted and it does not count. */
    @Synchronized
    fun withdrawRound(round: BatchRound) {
        val now = checkNotNull(active) { "No active batch operation" }
        check(now.round == round) { "Only the open round can be withdrawn" }
        now.round = null
        now.openLeft = 0
        now.opened--
    }

    /**
     * Closes the open round with what the provider shows. An item without an
     * outcome is unknown, never assumed. A stopped batch still accepts the
     * outcome of the round that was open, because those changes are real.
     */
    @Synchronized
    fun completeRound(
        operationId: Long,
        roundIndex: Int,
        outcomes: Map<String, BatchItemResult>
    ): BatchCallbackResult {
        val now = active ?: return BatchCallbackResult.Rejected(
            "No active operation; callback operation=$operationId round=$roundIndex")
        val open = now.round
        if (now.operationId != operationId || open == null || open.index != roundIndex) {
            return BatchCallbackResult.Rejected(
                "Stale callback operation=$operationId round=$roundIndex; expected " +
                    "operation=${now.operationId} round=${open?.index}")
        }
        val expected = open.identities.toHashSet()
        val unexpected = outcomes.keys.count { it !in expected }
        if (unexpected > 0) return BatchCallbackResult.Rejected(
            "Callback contains $unexpected identities outside round $roundIndex")
        for (identity in open.identities) {
            val at = now.index.getValue(identity)
            val outcome = outcomes[identity]
            if (outcome != null) now.put(at, outcome)
            else if (now.results[at] == null) now.put(at, BatchItemResult(
                BatchItemState.UNKNOWN, "No outcome was returned for this item"))
        }
        now.round = null
        now.openLeft = 0
        return BatchCallbackResult.Accepted(snapshot(now))
    }

    /** Closes a copy or move round: finished items were recorded, the others were never begun. */
    @Synchronized
    fun closeItemRound(round: BatchRound) {
        val now = checkNotNull(active) { "No active batch operation" }
        check(now.round == round) { "Only the open round can be closed" }
        now.round = null
        now.openLeft = 0
    }

    /** The first reason wins: it is why the batch stopped. */
    @Synchronized
    fun stop(operationId: Long, reason: String, byUser: Boolean = false): BatchCallbackResult {
        require(reason.isNotBlank()) { "A raw stop reason is required" }
        val now = active ?: return BatchCallbackResult.Rejected(
            "No active operation; stop operation=$operationId reason=$reason")
        if (now.operationId != operationId) return BatchCallbackResult.Rejected(
            "Stale stop operation=$operationId; expected operation=${now.operationId}: $reason")
        if (now.stop == null) now.stop = BatchStop(reason, byUser)
        return BatchCallbackResult.Accepted(snapshot(now))
    }

    /** Items not proven to be done or gone: not attempted, failed or unknown. */
    @Synchronized
    fun outstanding(): List<String> {
        val now = active ?: return emptyList()
        return now.intent.identities.filterIndexed { at, _ -> now.state(at) in OUTSTANDING }
    }

    /**
     * A fresh reading of an outstanding item. When the wanted state is there now,
     * an attempted item is a confirmed change; one that was never attempted was
     * changed by something else.
     */
    @Synchronized
    fun reconcile(identity: String, seen: BatchObservation) {
        val now = checkNotNull(active) { "No active batch operation" }
        val at = requireNotNull(now.index[identity]) { "Identity outside the frozen batch" }
        val old = now.state(at)
        if (old !in OUTSTANDING) return
        when (seen) {
            BatchObservation.Done -> now.put(at, BatchItemResult(
                if (old == BatchItemState.NOT_ATTEMPTED) BatchItemState.ALREADY_CORRECT
                else BatchItemState.CONFIRMED))
            is BatchObservation.Changed -> now.put(at, BatchItemResult(BatchItemState.SKIPPED, seen.reason))
            BatchObservation.Ready -> if (old == BatchItemState.UNKNOWN)
                now.put(at, BatchItemResult(BatchItemState.NOT_ATTEMPTED))
        }
    }

    @Synchronized
    fun progress(phase: BatchPhase? = null): BatchProgress {
        val now = checkNotNull(active) { "No active batch operation" }
        if (phase != null) now.phase = phase
        return snapshot(now)
    }

    @Synchronized
    fun outcome(verified: Boolean, rechecked: Boolean = false): BatchOutcome {
        val now = checkNotNull(active) { "No active batch operation" }
        val confirmed = ArrayList<String>()
        val remaining = ArrayList<String>()
        val failed = HashSet<String>()
        val reasons = LinkedHashMap<String, Int>()
        var failure: String? = null
        now.intent.identities.forEachIndexed { at, identity ->
            val state = now.state(at)
            if (state == BatchItemState.CONFIRMED) confirmed += identity
            if (state in OUTSTANDING) remaining += identity
            if (state == BatchItemState.FAILED) failed += identity
            val reason = now.results[at]?.reason
            if (reason != null) {
                reasons.merge("$state: $reason", 1, Int::plus)
                if (failure == null && state == BatchItemState.FAILED) failure = reason
            }
        }
        return BatchOutcome(now.operationId, now.intent.action, now.intent.favourite,
            now.intent.destination, countsOf(now), confirmed, remaining, verified, now.stop,
            failure, reasons, rechecked, failed)
    }

    private fun countsOf(now: Active): BatchCounts {
        fun of(state: BatchItemState) = now.counts[state.ordinal]
        return BatchCounts(of(BatchItemState.CONFIRMED), of(BatchItemState.ALREADY_CORRECT),
            of(BatchItemState.SKIPPED), of(BatchItemState.FAILED), of(BatchItemState.UNKNOWN),
            of(BatchItemState.NOT_ATTEMPTED))
    }

    private fun snapshot(now: Active): BatchProgress {
        val counts = countsOf(now)
        val later = (counts.notAttempted - now.openLeft).coerceAtLeast(0)
        val laterRounds = (later + MAX_NATIVE_BATCH_ROUND_URIS - 1) / MAX_NATIVE_BATCH_ROUND_URIS
        val rounds = maxOf(1, now.opened + laterRounds)
        val round = if (now.round != null) now.opened else minOf(rounds, now.opened + 1)
        return BatchProgress(now.operationId, now.intent.action, now.intent.favourite,
            now.intent.destination, counts, round, rounds, now.phase, now.stop)
    }

    private companion object {
        val OUTSTANDING = setOf(BatchItemState.NOT_ATTEMPTED, BatchItemState.FAILED, BatchItemState.UNKNOWN)
    }
}

/** One provider row compared with the item as it was selected and the state that is wanted. */
sealed interface BatchObservation {
    /** Still the selected item, and not yet in the wanted state. */
    data object Ready : BatchObservation
    /** Already in the wanted state. */
    data object Done : BatchObservation
    /** No longer the selected item (moved, edited, trashed or gone): never touched. */
    data class Changed(val reason: String) : BatchObservation
}

/** Android's answer to one round. Only the provider says what it changed. */
sealed interface BatchConsent {
    data object Accepted : BatchConsent
    data class Declined(val reason: String) : BatchConsent
    /** The confirmation is gone but its result never arrived, or (#1648) Android said no unasked. */
    data class Lost(val reason: String) : BatchConsent
    /** Android could not build or open the confirmation, so nothing was asked. */
    data class Refused(val reason: String) : BatchConsent
}

/** What a batch needs from Android's media library. Called off the main thread. */
interface BatchRoundStore {
    /** Null while Atlas has exactly the access the batch was started under, else the difference. */
    fun accessProblem(): String?

    /** Fresh rows for [identities]. An item the provider does not return is left out. */
    fun observe(identities: List<String>): Map<String, BatchObservation>

    /** Copies or moves one item and proves it. A cancelled copy removes its own unfinished file. */
    suspend fun apply(identity: String): BatchItemResult
}

/** Media access is not what it was when the batch started. The message is the raw difference. */
class BatchAccessChanged(message: String) : Exception(message) {
    override fun toString(): String = message ?: "Media access changed"
}

/**
 * Runs one frozen batch to a truthful end: reads access and every item again
 * right before each round, asks Android once per round of at most 2,000,
 * counts only what MediaStore shows afterwards, and stops at a cancel, lost
 * access or a provider failure. Nothing is rolled back and nothing is assumed.
 */
class BatchRoundRunner(
    private val coordinator: BatchRoundCoordinator,
    private val store: BatchRoundStore,
    private val consent: suspend (BatchRound) -> BatchConsent,
    private val publish: (BatchProgress) -> Unit = {},
    private val log: (String) -> Unit = {},
    private val copyWorkers: Int = MAX_COPY_WORKERS,
    private val recheckPauseMillis: Long = 750L
) {
    private val operationId = coordinator.progress().operationId
    private val action = coordinator.progress().action
    private val stopSignal = CompletableDeferred<Unit>()
    /** Claimed, but its round was never shown by Android. */
    private val again = ArrayDeque<String>()
    private var roundLimit =
        if (action == BatchRoundAction.COPY) COPY_WINDOW_ITEMS else MAX_NATIVE_BATCH_ROUND_URIS
    /** Only failures that [failsForEveryItem]; a success in between starts the count again. */
    private val failuresInARow = AtomicInteger()
    private val lastPublished = AtomicLong(Long.MIN_VALUE)

    /** The user's Cancel remaining: no new round, copy or move begins after this. */
    fun cancelRemaining(reason: String) = stop(reason, byUser = true)

    private fun stop(reason: String, byUser: Boolean = false) {
        log("stop byUser=$byUser reason=$reason")
        coordinator.stop(operationId, reason, byUser)
        stopSignal.complete(Unit)
        publish(coordinator.progress())
    }

    suspend fun run(): BatchOutcome {
        while (coordinator.stopped == null) {
            publish(coordinator.progress(BatchPhase.CHECKING))
            val ready = readyItems() ?: break
            if (ready.isEmpty()) break
            val round = coordinator.openRound(ready) ?: break
            if (action == BatchRoundAction.COPY) copyRound(round) else consentRound(round)
        }
        return settle(rechecked = false)
    }

    /** Reads the library again for everything that is not proven, without changing anything. */
    suspend fun recheck(): BatchOutcome = settle(rechecked = true)

    /** Up to one full round of items that are still exactly what was selected. Null: stopped. */
    private fun readyItems(): List<String>? {
        val ready = ArrayList<String>(roundLimit)
        while (ready.size < roundLimit && coordinator.stopped == null) {
            val room = roundLimit - ready.size
            val next = if (again.isEmpty()) coordinator.claim(room)
                else List(minOf(room, again.size)) { again.removeFirst() }
            if (next.isEmpty()) break
            val seen = try {
                observe(next)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                stop("Reading the selected items before the change failed: $failure")
                return null
            }
            for (identity in next) when (val row = seen.getValue(identity)) {
                BatchObservation.Ready -> ready += identity
                BatchObservation.Done ->
                    coordinator.record(identity, BatchItemResult(BatchItemState.ALREADY_CORRECT))
                is BatchObservation.Changed ->
                    coordinator.record(identity, BatchItemResult(BatchItemState.SKIPPED, row.reason))
            }
        }
        return ready
    }

    /** A missing row only means "gone" while access is unchanged; otherwise it means nothing. */
    private fun observe(identities: List<String>): Map<String, BatchObservation> {
        store.accessProblem()?.let { throw BatchAccessChanged(it) }
        val seen = store.observe(identities)
        if (seen.size < identities.size) store.accessProblem()?.let { throw BatchAccessChanged(it) }
        return identities.associateWith {
            seen[it] ?: BatchObservation.Changed("MediaStore returned no row for this item")
        }
    }

    private suspend fun consentRound(round: BatchRound) {
        publish(coordinator.progress(BatchPhase.CONSENT))
        val answer = consent(round)
        log("round=${round.index + 1} items=${round.identities.size} answer=$answer")
        if (answer is BatchConsent.Refused) {
            coordinator.withdrawRound(round)
            if (round.identities.size > MIN_NATIVE_BATCH_ROUND_URIS) {
                // Some Android builds may accept fewer URIs per request than the measured ones.
                roundLimit = maxOf(MIN_NATIVE_BATCH_ROUND_URIS, round.identities.size / 2)
                round.identities.asReversed().forEach(again::addFirst)
                log("round size now $roundLimit")
            } else stop(answer.reason)
            return
        }
        if (action == BatchRoundAction.MOVE) {
            if (answer == BatchConsent.Accepted) moveRound(round) else coordinator.closeItemRound(round)
        } else verifyRound(round, answer)
        when (answer) {
            is BatchConsent.Declined -> stop(answer.reason, byUser = true)
            is BatchConsent.Lost -> stop(answer.reason)
            else -> Unit
        }
    }

    /** Trash and Favourite: Android made the change, MediaStore says for which items. */
    private fun verifyRound(round: BatchRound, answer: BatchConsent) {
        publish(coordinator.progress(BatchPhase.VERIFYING))
        val seen = try {
            observe(round.identities)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            val reason = "Reading the result back failed: $failure"
            close(round, round.identities.associateWith { BatchItemResult(BatchItemState.UNKNOWN, reason) })
            stop(reason)
            return
        }
        var confirmed = 0
        var unchanged = 0
        close(round, seen.mapValues { (_, row) ->
            when (row) {
                BatchObservation.Done -> if (answer is BatchConsent.Declined)
                    BatchItemResult(BatchItemState.ALREADY_CORRECT)
                else BatchItemResult(BatchItemState.CONFIRMED).also { confirmed++ }
                is BatchObservation.Changed -> BatchItemResult(BatchItemState.SKIPPED, row.reason)
                BatchObservation.Ready -> if (answer == BatchConsent.Accepted)
                    BatchItemResult(BatchItemState.FAILED, UNCHANGED_AFTER_OK).also { unchanged++ }
                else BatchItemResult(BatchItemState.NOT_ATTEMPTED)
            }
        })
        if (answer == BatchConsent.Accepted && confirmed == 0 && unchanged > 0) stop(UNCHANGED_AFTER_OK)
    }

    private suspend fun moveRound(round: BatchRound) {
        publish(coordinator.progress(BatchPhase.WORKING))
        for (identity in round.identities) {
            // Atlas was closed: the move before this one is finished and counted, the next never begins.
            currentCoroutineContext().ensureActive()
            if (coordinator.stopped != null) break
            applyOne(identity)
        }
        coordinator.closeItemRound(round)
    }

    /** At most [copyWorkers] copies at a time; Cancel remaining also ends the ones in flight. */
    private suspend fun copyRound(round: BatchRound) {
        publish(coordinator.progress(BatchPhase.WORKING))
        val next = AtomicInteger()
        coroutineScope {
            val work = launch {
                repeat(minOf(copyWorkers, round.identities.size)) {
                    launch {
                        // The worker that saw the last failure in a row is about to stop the rest.
                        while (coordinator.stopped == null &&
                            failuresInARow.get() < MAX_CONSECUTIVE_ITEM_FAILURES) {
                            applyOne(round.identities.getOrNull(next.getAndIncrement()) ?: break)
                        }
                    }
                }
            }
            val watch = launch { stopSignal.await(); work.cancel() }
            work.join()
            watch.cancel()
        }
        coordinator.closeItemRound(round)
    }

    private suspend fun applyOne(identity: String) {
        val result = try {
            store.apply(identity)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            BatchItemResult(BatchItemState.FAILED, failure.toString())
        }
        // No suspension point between the finished copy and this line: a real copy is never forgotten.
        coordinator.record(identity, result)
        if (result.state != BatchItemState.FAILED) failuresInARow.set(0) else {
            val reason = checkNotNull(result.reason)
            val lost = store.accessProblem()
            if (lost != null) stop(lost)
            else if (failsForEveryItem(reason) &&
                failuresInARow.incrementAndGet() == MAX_CONSECUTIVE_ITEM_FAILURES) stop(reason)
        }
        val now = System.nanoTime() / 1_000_000L
        val last = lastPublished.get()
        if ((last == Long.MIN_VALUE || now - last >= PUBLISH_EVERY_MILLIS) &&
            lastPublished.compareAndSet(last, now)) publish(coordinator.progress())
    }

    private fun close(round: BatchRound, outcomes: Map<String, BatchItemResult>) {
        val closed = coordinator.completeRound(round.operationId, round.index, outcomes)
        if (closed is BatchCallbackResult.Rejected) log("round rejected: ${closed.reason}")
        publish(coordinator.progress())
    }

    private suspend fun settle(rechecked: Boolean): BatchOutcome {
        var verified = verifyOutstanding()
        if (!verified && !rechecked) {
            delay(recheckPauseMillis)
            verified = verifyOutstanding()
        }
        return coordinator.outcome(verified, rechecked).also { publish(coordinator.progress()) }
    }

    /** True when the library was read for every item that is not proven done or gone. */
    private fun verifyOutstanding(): Boolean {
        // A copy that was not made leaves nothing behind, and its original was never opened for writing.
        if (action == BatchRoundAction.COPY) return true
        val left = coordinator.outstanding()
        if (left.isEmpty()) return true
        publish(coordinator.progress(BatchPhase.VERIFYING))
        for (part in left.chunked(MAX_NATIVE_BATCH_ROUND_URIS)) {
            val seen = try {
                observe(part)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                log("reading ${left.size} outstanding items failed: $failure")
                return false
            }
            seen.forEach { (identity, row) -> coordinator.reconcile(identity, row) }
        }
        return true
    }

    private companion object {
        const val PUBLISH_EVERY_MILLIS = 100L
        const val UNCHANGED_AFTER_OK =
            "Android reported OK, but MediaStore still shows the item unchanged"
    }
}

/** The app's grouping for item counts: 5,400. */
internal fun batchCount(count: Int): String = NumberFormat.getIntegerInstance().format(count)

private fun BatchRoundAction.doneWord() = when (this) {
    BatchRoundAction.TRASH, BatchRoundAction.MOVE -> "moved"
    BatchRoundAction.COPY -> "copied"
    BatchRoundAction.FAVOURITE -> "changed"
}

/** "moved to Trash", "added to Favourites", "copied", "moved". */
private fun donePhrase(action: BatchRoundAction, favourite: Boolean?) = when (action) {
    BatchRoundAction.TRASH -> "moved to Trash"
    BatchRoundAction.FAVOURITE -> if (favourite == false) "removed from Favourites" else "added to Favourites"
    BatchRoundAction.COPY -> "copied"
    BatchRoundAction.MOVE -> "moved"
}

fun batchProgressTitle(progress: BatchProgress): String =
    "${batchCount(progress.counts.confirmed)} of ${batchCount(progress.counts.total)} " +
        donePhrase(progress.action, progress.favourite)

/** [silent] (#1648): Android answers by itself, so there is no confirmation to wait for. */
fun batchProgressDetail(progress: BatchProgress, silent: Boolean = false): String {
    val round = if (progress.action != BatchRoundAction.COPY && progress.rounds > 1)
        "Round ${batchCount(progress.round)} of ${batchCount(progress.rounds)}" else null
    return when {
        progress.phase == BatchPhase.VERIFYING -> "Checking the result"
        progress.stop != null -> "Stopping"
        progress.phase == BatchPhase.WORKING ->
            listOfNotNull(progress.destination?.let { "To ${it.title}" }, round).joinToString(" · ")
        round != null -> "$round pending"
        progress.phase == BatchPhase.CONSENT && !silent -> "Opening Android confirmation"
        progress.phase == BatchPhase.CONSENT -> progress.destination?.let { "To ${it.title}" } ?: "Moving to Trash"
        progress.counts.confirmed > 0 && progress.destination != null -> "To ${progress.destination.title}"
        else -> "Checking the selected items"
    }
}

/** How far along, over items whose outcome is known. */
fun batchProgressFraction(progress: BatchProgress): Float {
    val total = progress.counts.total
    return if (total == 0) 0f else (total - progress.counts.notAttempted).toFloat() / total
}

/** The lines shown when Android stopped answering: what is proven, what is not, what was never begun. */
fun batchUnverifiedLines(outcome: BatchOutcome): List<String> = buildList {
    val c = outcome.counts
    add("${batchCount(c.confirmed)} ${donePhrase(outcome.action, outcome.favourite)}.")
    if (c.unknown > 0) add("${batchCount(c.unknown)} outcome not verified.")
    if (c.notAttempted > 0) add("${batchCount(c.notAttempted)} not attempted.")
    if (c.failed > 0) add("${batchCount(c.failed)} failed.")
}

/** One truthful sentence or a few: only confirmed changes are called done. */
fun batchOutcomeText(outcome: BatchOutcome): String {
    val c = outcome.counts
    val action = outcome.action
    val done = donePhrase(action, outcome.favourite)
    if (outcome.needsCheck) return batchUnverifiedLines(outcome).joinToString(" ")
    val stop = outcome.stop
    if (c.confirmed == 0 && stop?.byUser == true && c.failed == 0 && c.skipped == 0) return when (action) {
        BatchRoundAction.TRASH -> "Trash canceled · your photos are unchanged"
        BatchRoundAction.MOVE -> "Move canceled · your photos are unchanged"
        BatchRoundAction.COPY -> "Copy canceled · nothing was copied"
        BatchRoundAction.FAVOURITE -> "Favourites canceled · your photos are unchanged"
    }
    if (c.skipped == c.total) return "Selected files changed or became inaccessible. Select again; " +
        when (action) {
            BatchRoundAction.TRASH -> "nothing was trashed."
            BatchRoundAction.MOVE -> "nothing was moved."
            BatchRoundAction.COPY -> "nothing was copied."
            BatchRoundAction.FAVOURITE -> "nothing was changed."
        }
    val left = outcome.remaining.size
    val parts = ArrayList<String>()
    if (outcome.rechecked && left > 0) {
        parts += if (c.confirmed == 0) "Nothing was $done."
            else "${batchCount(c.confirmed)} already ${action.doneWord()}."
        parts += "${batchCount(left)} verified unchanged."
        parts += "Tap ${retryLabel(action, outcome.favourite)} to retry only these items."
    } else {
        val unchanged = if (action == BatchRoundAction.COPY) "not copied" else "left unchanged"
        if (stop?.byUser == true) {
            parts += "Stopped. ${batchCount(c.confirmed)} ${action.doneWord()}" +
                if (c.notAttempted > 0) ", ${batchCount(c.notAttempted)} $unchanged." else "."
        } else {
            if (c.confirmed > 0 || c.alreadyCorrect == 0) parts +=
                if (c.confirmed > 0) "${batchCount(c.confirmed)} $done." else "Nothing was $done."
            if (c.notAttempted > 0) parts += "${batchCount(c.notAttempted)} $unchanged."
        }
        if (c.failed > 0) parts += "${batchCount(c.failed)} couldn't be ${action.doneWord()}."
    }
    if (c.alreadyCorrect > 0) parts += batchCount(c.alreadyCorrect) + when (action) {
        BatchRoundAction.TRASH -> " already in Trash."
        BatchRoundAction.FAVOURITE -> if (outcome.favourite == false) " already not in Favourites."
            else " already in Favourites."
        else -> " already in ${outcome.destination?.title}."
    }
    if (c.skipped > 0) parts += "${batchCount(c.skipped)} skipped: changed since you selected " +
        if (c.skipped == 1) "it." else "them."
    // The real reason, whole, whenever Android or MediaStore kept items from changing. After
    // Check results the panel has already shown why the batch stopped; that read went well now.
    val reason = stop?.takeIf { !it.byUser && !outcome.rechecked }?.reason ?: outcome.failure
    if (reason != null && left > 0) parts += "Reason: ${reason.trimEnd('.')}."
    return parts.joinToString(" ")
}

private fun retryLabel(action: BatchRoundAction, favourite: Boolean?) = when (action) {
    BatchRoundAction.TRASH -> "Delete"
    BatchRoundAction.FAVOURITE -> if (favourite == false) "Unfavourite" else "Favourite"
    BatchRoundAction.COPY -> "Copy to folder"
    BatchRoundAction.MOVE -> "Move to folder"
}

/**
 * What stays selected afterwards. Null: leave the selection alone, because
 * nothing changed. Otherwise exactly the items a retry may still touch.
 */
fun selectionAfterBatch(outcome: BatchOutcome): List<String>? = when {
    outcome.counts.notAttempted == outcome.counts.total -> null
    outcome.remaining.isNotEmpty() -> outcome.remaining
    outcome.counts.confirmed > 0 || outcome.counts.skipped == 0 -> emptyList()
    else -> null
}
