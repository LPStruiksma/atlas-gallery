package nl.atlas.gallery.featureorganization

/** Maximum number of URIs in one Android MediaStore consent request. */
const val MAX_NATIVE_BATCH_ROUND_URIS = 2_000

/** Copy I/O is deliberately per item and uses no more than this many workers. */
const val MAX_COPY_WORKERS = 4

enum class BatchRoundAction { TRASH, FAVOURITE, COPY, MOVE }

data class FrozenBatchIntent(
    val action: BatchRoundAction,
    val identities: List<String>,
    val favourite: Boolean? = null,
    val destination: String? = null
) {
    init {
        require(identities.isNotEmpty()) { "Batch identities must not be empty" }
        require(identities.size == identities.toSet().size) { "Batch identities must be distinct" }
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

data class BatchRound(
    val operationId: Long,
    val index: Int,
    val identities: List<String>,
    val workerCount: Int
)

data class BatchProgress(
    val intent: FrozenBatchIntent,
    val results: Map<String, BatchItemResult>,
    val nextRound: BatchRound?,
    val stoppedReason: String? = null
) {
    val finished: Boolean get() = nextRound == null &&
        results.values.none { it.state == BatchItemState.NOT_ATTEMPTED }
}

sealed class BatchCallbackResult {
    data class Accepted(val progress: BatchProgress) : BatchCallbackResult()
    data class Rejected(val reason: String) : BatchCallbackResult()
}

/**
 * Pure state machine for a single production batch. URI/access resolution and
 * actual I/O happen outside this class, so callers can run both off the main
 * thread. Callback correlation is exact and a round is consumed only once.
 */
class BatchRoundCoordinator(private val copyWorkerLimit: Int = MAX_COPY_WORKERS) {
    private data class Active(
        val intent: FrozenBatchIntent,
        val results: LinkedHashMap<String, BatchItemResult>,
        var round: BatchRound,
        var stoppedReason: String? = null
    )

    private var nextOperationId = 1L
    private var active: Active? = null

    init { require(copyWorkerLimit > 0) { "Copy worker limit must be positive" } }

    fun start(
        action: BatchRoundAction,
        resolvedIdentities: Iterable<String>,
        favourite: Boolean? = null,
        destination: String? = null
    ): BatchProgress {
        check(active == null) { "A batch operation is already active" }
        val distinct = LinkedHashSet<String>()
        for (identity in resolvedIdentities) {
            require(identity.isNotBlank()) { "Resolved identity must not be blank" }
            distinct += identity
        }
        val intent = FrozenBatchIntent(action, distinct.toList(), favourite, destination)
        val results = LinkedHashMap<String, BatchItemResult>(distinct.size)
        distinct.forEach { results[it] = BatchItemResult(BatchItemState.NOT_ATTEMPTED) }
        val id = nextOperationId++
        val round = roundFor(intent, id, 0, intent.identities)
        active = Active(intent, results, round)
        return snapshot(active!!)
    }

    fun completeRound(
        operationId: Long,
        roundIndex: Int,
        outcomes: Map<String, BatchItemResult>
    ): BatchCallbackResult {
        val current = active ?: return BatchCallbackResult.Rejected(
            "No active operation; callback operation=$operationId round=$roundIndex")
        if (current.round.operationId != operationId || current.round.index != roundIndex) {
            return BatchCallbackResult.Rejected(
                "Stale callback operation=$operationId round=$roundIndex; expected " +
                    "operation=${current.round.operationId} round=${current.round.index}")
        }
        if (current.stoppedReason != null) return BatchCallbackResult.Rejected(
            "Operation $operationId is stopped: ${current.stoppedReason}")
        val expected = current.round.identities.toSet()
        val unexpected = outcomes.keys - expected
        if (unexpected.isNotEmpty()) return BatchCallbackResult.Rejected(
            "Callback contains identities outside active round: $unexpected")

        for (identity in current.round.identities) {
            current.results[identity] = outcomes[identity] ?: BatchItemResult(
                BatchItemState.UNKNOWN, "Provider returned no outcome for $identity")
        }
        val failed = current.round.identities.firstOrNull {
            current.results.getValue(it).state in setOf(BatchItemState.FAILED, BatchItemState.UNKNOWN)
        }
        if (failed != null) {
            current.stoppedReason = current.results.getValue(failed).reason
            return BatchCallbackResult.Accepted(snapshot(current))
        }
        val remaining = current.intent.identities.filter {
            current.results.getValue(it).state == BatchItemState.NOT_ATTEMPTED
        }
        if (remaining.isEmpty()) {
            val done = snapshot(current, nextRound = null)
            active = null
            return BatchCallbackResult.Accepted(done)
        }
        current.round = roundFor(current.intent, operationId, roundIndex + 1, remaining)
        return BatchCallbackResult.Accepted(snapshot(current))
    }

    fun stop(operationId: Long, reason: String): BatchCallbackResult {
        require(reason.isNotBlank()) { "A raw stop reason is required" }
        val current = active ?: return BatchCallbackResult.Rejected(
            "No active operation; stop operation=$operationId reason=$reason")
        if (current.round.operationId != operationId) return BatchCallbackResult.Rejected(
            "Stale stop operation=$operationId; expected operation=${current.round.operationId}: $reason")
        current.stoppedReason = reason
        return BatchCallbackResult.Accepted(snapshot(current))
    }

    /**
     * Applies fresh provider observations before retry. Only verified outstanding
     * identities are retried; confirmed items can never be attempted twice.
     */
    fun reconcileAndRetry(
        operationId: Long,
        observations: Map<String, BatchItemResult>
    ): BatchCallbackResult {
        val current = active ?: return BatchCallbackResult.Rejected(
            "No active operation; reconcile operation=$operationId")
        if (current.round.operationId != operationId) return BatchCallbackResult.Rejected(
            "Stale reconcile operation=$operationId; expected operation=${current.round.operationId}")
        val unknown = observations.keys - current.intent.identities.toSet()
        if (unknown.isNotEmpty()) return BatchCallbackResult.Rejected(
            "Reconciliation contains identities outside frozen batch: $unknown")
        for ((identity, result) in observations) {
            if (current.results.getValue(identity).state !in
                setOf(BatchItemState.CONFIRMED, BatchItemState.ALREADY_CORRECT)) {
                current.results[identity] = result
            }
        }
        val outstanding = current.intent.identities.filter {
            current.results.getValue(it).state !in
                setOf(BatchItemState.CONFIRMED, BatchItemState.ALREADY_CORRECT,
                    BatchItemState.SKIPPED)
        }
        if (outstanding.isEmpty()) {
            val done = snapshot(current, nextRound = null)
            active = null
            return BatchCallbackResult.Accepted(done)
        }
        outstanding.forEach { current.results[it] = BatchItemResult(BatchItemState.NOT_ATTEMPTED) }
        current.stoppedReason = null
        current.round = roundFor(current.intent, operationId, current.round.index + 1, outstanding)
        return BatchCallbackResult.Accepted(snapshot(current))
    }

    private fun roundFor(intent: FrozenBatchIntent, id: Long, index: Int, remaining: List<String>): BatchRound {
        val native = intent.action == BatchRoundAction.TRASH ||
            intent.action == BatchRoundAction.FAVOURITE
        val identities = when {
            native -> remaining.take(MAX_NATIVE_BATCH_ROUND_URIS)
            intent.action == BatchRoundAction.COPY -> remaining.take(copyWorkerLimit)
            else -> remaining.take(1)
        }
        val workers = if (intent.action == BatchRoundAction.COPY)
            minOf(copyWorkerLimit, identities.size) else 1
        return BatchRound(id, index, identities, workers)
    }

    private fun snapshot(value: Active, nextRound: BatchRound? = value.round) = BatchProgress(
        value.intent, LinkedHashMap(value.results), nextRound, value.stoppedReason)
}
