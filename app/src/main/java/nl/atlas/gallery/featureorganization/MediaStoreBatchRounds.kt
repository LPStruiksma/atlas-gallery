package nl.atlas.gallery.featureorganization

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withResumed
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.CurrentDeclutterMedia
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.TRANSFER_LOG
import nl.atlas.gallery.currentMediaManagement
import nl.atlas.gallery.readGalleryMediaGrant
import nl.atlas.gallery.sameReviewedMedia
import nl.atlas.gallery.viewerCanChangeInMediaStore

/** Logcat tag of Trash and Favourite batches. Copy and Move keep [TRANSFER_LOG]. */
const val BATCH_LOG = "ATLAS_BATCH"

/** One MediaStore row, read right before or right after a change. */
internal data class BatchRow(
    val media: CurrentDeclutterMedia,
    val isVideo: Boolean,
    val volumeName: String,
    val isFavourite: Boolean
)

/**
 * Compares the row with the item as it was selected. The reason names the
 * columns that differ, never their contents: no file name or folder is logged.
 */
internal fun batchVerdict(intent: FrozenBatchIntent, selected: MediaRecord, row: BatchRow): BatchObservation {
    if (row.media.id != selected.id || row.isVideo != selected.isVideo ||
        !sameStorageVolume(row.volumeName, selected.volumeName)) {
        return BatchObservation.Changed("The row is another item: same_id=${row.media.id == selected.id} " +
            "same_kind=${row.isVideo == selected.isVideo} " +
            "same_volume=${sameStorageVolume(row.volumeName, selected.volumeName)}")
    }
    val inTrash = BatchObservation.Changed("The item is in Trash: is_trashed=1")
    return when (intent.action) {
        BatchRoundAction.TRASH -> when {
            row.media.isTrashed -> BatchObservation.Done
            sameReviewedMedia(selected, row.media) -> BatchObservation.Ready
            else -> BatchObservation.Changed("The file changed after it was selected: " +
                "same_name=${row.media.name == selected.name} " +
                "same_folder=${row.media.relativePath == selected.relativePath} " +
                "size=${selected.sizeBytes}->${row.media.sizeBytes} " +
                "date_modified=${selected.modifiedAtSeconds}->${row.media.modifiedAtSeconds}")
        }
        BatchRoundAction.FAVOURITE -> when {
            row.media.isTrashed -> inTrash
            row.isFavourite == intent.favourite -> BatchObservation.Done
            else -> BatchObservation.Ready
        }
        BatchRoundAction.MOVE -> when {
            row.media.isTrashed -> inTrash
            row.media.relativePath == intent.destination?.relativePath -> BatchObservation.Done
            row.media.relativePath == selected.relativePath -> BatchObservation.Ready
            else -> BatchObservation.Changed("The item was moved to another folder after it was selected")
        }
        BatchRoundAction.COPY -> if (row.media.isTrashed) inTrash else BatchObservation.Ready
    }
}

/** What the running batch also needs from Android itself. JVM tests answer it with an invented library. */
internal interface BatchDeviceStore : BatchRoundStore {
    /** Android's own confirmation for exactly this round. Building it changes nothing. */
    fun request(round: BatchRound): PendingIntent
    /** Copies whose original photo location Android withheld (#1460). */
    val locationUnavailable: Int
}

/** Android's media library behind one frozen batch. */
@RequiresApi(Build.VERSION_CODES.R)
internal class MediaStoreBatchStore(
    private val context: Context,
    private val intent: FrozenBatchIntent,
    records: List<MediaRecord>,
    steps: List<AlbumTransferStep>,
    private val grant: GalleryMediaGrant,
    private val log: (String) -> Unit
) : BatchDeviceStore {
    private val resolver: ContentResolver get() = context.contentResolver
    private val byUri = records.associateByTo(HashMap(records.size * 2)) { it.uri }
    private val stepByUri = steps.associateByTo(HashMap(steps.size * 2)) { it.source.uri }
    private val withoutLocation = AtomicInteger()
    override val locationUnavailable: Int get() = withoutLocation.get()

    override fun accessProblem(): String? {
        val now = readGalleryMediaGrant(context)
        return if (now == grant) null else "Photo access changed: at the tap $grant, now $now"
    }

    /** One bounded query per [OBSERVE_CHUNK] items, trashed rows included. */
    override fun observe(identities: List<String>): Map<String, BatchObservation> {
        val out = HashMap<String, BatchObservation>(identities.size * 2)
        for (part in identities.chunked(OBSERVE_CHUNK)) {
            val wanted = HashMap<Long, MediaRecord>(part.size * 2)
            for (uri in part) {
                val record = byUri.getValue(uri)
                if (viewerCanChangeInMediaStore(uri, Build.VERSION.SDK_INT)) wanted[record.id] = record
                else out[uri] = BatchObservation.Changed("The item has no MediaStore address")
            }
            if (wanted.isEmpty()) continue
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                    wanted.keys.joinToString(",", "${MediaStore.MediaColumns._ID} IN (", ")"))
            }
            val cursor = checkNotNull(resolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), COLUMNS, args, null)) {
                "MediaStore returned no cursor for ${wanted.size} selected items"
            }
            cursor.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val type = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val volume = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
                val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val path = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val trashed = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)
                val favourite = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE)
                while (c.moveToNext()) {
                    val record = wanted[c.getLong(id)] ?: continue
                    out[record.uri] = batchVerdict(intent, record, BatchRow(
                        CurrentDeclutterMedia(c.getLong(id), c.getString(name).orEmpty(),
                            c.getString(path).orEmpty(), c.getLong(size), c.getLong(modified),
                            c.getInt(trashed) != 0),
                        isVideo = c.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                        volumeName = c.getString(volume) ?: MediaStore.VOLUME_EXTERNAL,
                        isFavourite = c.getInt(favourite) != 0))
                }
            }
        }
        return out
    }

    override fun request(round: BatchRound): PendingIntent {
        val uris = round.identities.map(Uri::parse)
        return when (intent.action) {
            BatchRoundAction.TRASH -> MediaStore.createTrashRequest(resolver, uris, true)
            BatchRoundAction.FAVOURITE ->
                MediaStore.createFavoriteRequest(resolver, uris, checkNotNull(intent.favourite))
            BatchRoundAction.MOVE -> MediaStore.createWriteRequest(resolver, uris)
            BatchRoundAction.COPY -> error("Copy asks for no confirmation")
        }
    }

    override suspend fun apply(identity: String): BatchItemResult {
        val step = stepByUri.getValue(identity)
        val target = checkNotNull(intent.destination)
        if (intent.action == BatchRoundAction.COPY) {
            val copied = try {
                MediaStoreAlbumTransfer.copy(context, step, target)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w(TRANSFER_LOG, "step failed COPY", failure)
                return BatchItemResult(BatchItemState.FAILED, failure.toString())
            }
            if (copied.published && copied.locationUnavailable) withoutLocation.incrementAndGet()
            return if (copied.published) BatchItemResult(BatchItemState.CONFIRMED)
                else BatchItemResult(BatchItemState.FAILED, copied.failureReason ?: "Copy: not published, no reason given")
        }
        val landed = try {
            MediaStoreAlbumTransfer.move(resolver, step, target)
        } catch (failure: Exception) {
            Log.w(TRANSFER_LOG, "step failed MOVE", failure)
            return BatchItemResult(BatchItemState.FAILED, failure.toString())
        }
        if (!landed) log("step not done MOVE")
        return if (landed) BatchItemResult(BatchItemState.CONFIRMED) else BatchItemResult(
            BatchItemState.FAILED, "MediaStore does not show the item in the folder after the move")
    }

    private companion object {
        const val OBSERVE_CHUNK = 500
        val COLUMNS = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.IS_FAVORITE)
    }
}

/**
 * One Android confirmation waiting to be shown. [token] names the exact batch,
 * round and attempt. [undoable] is the whole batch when it is one small move to
 * Trash: the screen saves it, so Undo survives if Android ends Atlas meanwhile.
 */
internal class BatchConsentRequest(val token: String, val sender: IntentSender, val undoable: ArrayList<String>)

/** A batch that ended. Shown once, then [BatchOperations.consumed]. */
internal class BatchSettled(
    val action: BatchRoundAction,
    val outcome: BatchOutcome?,
    val plan: AlbumTransferPlan?,
    val locationUnavailable: Int,
    /** Set when there is no outcome: nothing was attempted, and why. */
    val problem: String? = null
)

/**
 * The one running batch. It lives in a ViewModel, so turning the phone or a
 * new activity neither repeats nor loses a round. Leaving Atlas for good ends
 * it; everything MediaStore already confirmed stays as it is.
 */
class BatchOperations(application: Application) : AndroidViewModel(application) {
    private class Waiting(val token: String, val answer: CompletableDeferred<BatchConsent>) {
        var launched = false
    }

    /** True from the tap until the result was handed to the screen: no second batch can begin. */
    var running by mutableStateOf(false)
        private set
    /** The progress panel waits for [PANEL_AFTER_MILLIS] of work, so a small batch never flashes it. */
    var panelShown by mutableStateOf(false)
        private set
    /** #1966: the last batch is the item open in the viewer, so its panel is drawn there too. */
    var fromViewer by mutableStateOf(false)
        private set
    /** Set while MediaStore could not be read: nothing may change before Check results or Close. */
    internal var unchecked by mutableStateOf<BatchOutcome?>(null)
        private set
    internal var consent by mutableStateOf<BatchConsentRequest?>(null)
        private set
    internal var settled by mutableStateOf<BatchSettled?>(null)
        private set
    private val latest = MutableStateFlow<BatchProgress?>(null)
    val progress: StateFlow<BatchProgress?> = latest.asStateFlow()

    /** Test seam only: production always asks Android's own library. */
    internal var stores: (FrozenBatchIntent, List<MediaRecord>, List<AlbumTransferStep>, GalleryMediaGrant,
        (String) -> Unit) -> BatchDeviceStore = { intent, records, steps, grant, log ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("Batch changes need Android 11")
        else MediaStoreBatchStore(getApplication(), intent, records, steps, grant, log)
    }

    private var runner: BatchRoundRunner? = null
    private var waiting: Waiting? = null
    private var asked = 0
    /** Items that failed in an earlier batch of this process: a retry reaches all the others first. */
    private var failedBefore: Set<String> = emptySet()
    /** Batches of this process. A saved id that is not here was cut off by a restart. */
    private val known = HashSet<String>()
    var operation by mutableStateOf("")
        private set

    internal fun knows(operation: String) = operation in known

    /** Trash, or Favourite in the one direction the whole selection had at the tap. */
    internal fun start(action: BatchRoundAction, selection: GalleryBatchSelection, grant: GalleryMediaGrant) {
        begin(action, null) {
            val records = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                resolveBatchSelection(selection, selection.source) { worker.ensureActive() }
            }
            if (records.isNullOrEmpty()) return@begin BatchSettled(action, null, null, 0,
                "A selected item is not in the list it was selected from")
            // Samsung: favourite all, unless every selected item already is one.
            val favourite = if (action != BatchRoundAction.FAVOURITE) null
                else withContext(Dispatchers.Default) { !records.all { it.isFavorite } }
            run(action, records, emptyList(), favourite, null, grant)
        }
    }

    /** Copy or Move of a finished plan: its items, names and folder no longer change. */
    internal fun transfer(plan: AlbumTransferPlan, grant: GalleryMediaGrant) {
        val action = if (plan.mode == AlbumTransferMode.COPY) BatchRoundAction.COPY else BatchRoundAction.MOVE
        begin(action, plan) {
            val records = withContext(Dispatchers.Default) { plan.steps.map { it.source } }
            run(action, records, plan.steps, null, plan, grant)
        }
    }

    private fun begin(action: BatchRoundAction, plan: AlbumTransferPlan?, work: suspend () -> BatchSettled?) {
        if (running) return
        running = true
        fromViewer = plan?.fromViewer == true
        latest.value = null
        showPanelLater()
        viewModelScope.launch {
            val done = try {
                work()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w(tag(action), "batch $action failed", failure)
                BatchSettled(action, null, plan, 0, failure.toString())
            }
            if (done != null) settle(done)
        }
    }

    private var panelTimer: Job? = null
    private fun showPanelLater() {
        panelTimer?.cancel()
        panelTimer = viewModelScope.launch { delay(PANEL_AFTER_MILLIS); panelShown = true }
    }

    private suspend fun run(
        action: BatchRoundAction, records: List<MediaRecord>, steps: List<AlbumTransferStep>,
        favourite: Boolean?, plan: AlbumTransferPlan?, grant: GalleryMediaGrant
    ): BatchSettled? {
        val log: (String) -> Unit = { Log.i(tag(action), it) }
        val coordinator = BatchRoundCoordinator()
        val store = withContext(Dispatchers.Default) {
            val inOrder = records.sortedBy { it.uri in failedBefore }
            val intent = coordinator.start(action, inOrder.map { it.uri }, favourite, plan?.target)
            stores(intent, records, steps, grant, log)
        }
        val started = coordinator.progress()
        log("batch ${started.operationId} $action items=${started.counts.total} of=${records.size}")
        operation = started.operationId.toString()
        known += operation
        latest.value = started
        val now = BatchRoundRunner(coordinator, store, consent = { ask(it, coordinator, store, log) },
            publish = { latest.value = it }, log = log)
        runner = now
        recheck = { again ->
            val outcome = withContext(Dispatchers.IO) { if (again) now.recheck() else now.run() }
            failedBefore = withContext(Dispatchers.Default) {
                failedBefore + outcome.failed - outcome.confirmed.toHashSet() }
            report(outcome, log)
            BatchSettled(action, outcome, plan, store.locationUnavailable)
        }
        return finish(checkNotNull(recheck)(false))
    }

    /** Runs the batch (false) or only reads its results again (true). */
    private var recheck: (suspend (Boolean) -> BatchSettled)? = null
    private var held: BatchSettled? = null

    /** An unproven result is held back for the user's Check results or Close. */
    private fun finish(done: BatchSettled): BatchSettled? {
        if (done.outcome?.needsCheck != true) return done
        held = done
        unchecked = done.outcome
        panelShown = true
        return null
    }

    fun checkResults() {
        val again = recheck ?: return
        if (unchecked == null) return
        unchecked = null
        viewModelScope.launch { finish(again(true))?.let(::settle) }
    }

    /** Leaves the unproven items as they are. The next batch reads every item again anyway. */
    fun closeUnchecked() {
        if (unchecked == null) return
        held?.let(::settle)
    }

    private fun settle(done: BatchSettled) {
        panelTimer?.cancel()
        panelShown = false
        unchecked = null
        held = null
        runner = null
        recheck = null
        settled = done
    }

    /** The screen has shown [done]; the selection bar works again. */
    internal fun consumed(done: BatchSettled) {
        if (settled !== done) return
        settled = null
        operation = ""
        running = false
    }

    fun cancelRemaining() {
        runner?.cancelRemaining("The user tapped Cancel remaining")
        // A confirmation that is already with Android can still be allowed there, and then its items
        // do change. Only its real answer, or consentMissing, ends that round.
        waiting?.takeIf { !it.launched }?.answer?.complete(BatchConsent.Declined(CANCELLED_BEFORE_ASKING))
    }

    private suspend fun ask(
        round: BatchRound, coordinator: BatchRoundCoordinator, store: BatchDeviceStore, log: (String) -> Unit
    ): BatchConsent {
        val pending = try {
            store.request(round)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Log.w(BATCH_LOG, "Android refused a request for ${round.identities.size} items", failure)
            return BatchConsent.Refused(failure.toString())
        }
        return withContext(Dispatchers.Main.immediate) {
            // Tapped while the request was being built.
            if (coordinator.stopped != null) return@withContext BatchConsent.Declined(CANCELLED_BEFORE_ASKING)
            val now = Waiting("${round.operationId}:${round.index}:${++asked}", CompletableDeferred())
            log("consent requested steps=${round.identities.size} round=${round.index + 1}")
            val onlyRound = coordinator.progress().rounds <= 1
            // The time Android's one question stays open is no reason to show progress behind it.
            val quiet = !panelShown && onlyRound
            if (quiet) panelTimer?.cancel()
            waiting = now
            consent = BatchConsentRequest(now.token, pending.intentSender,
                if (onlyRound && coordinator.progress().action == BatchRoundAction.TRASH &&
                    round.identities.size <= MAX_SAVED_UNDO_ITEMS) ArrayList(round.identities) else ArrayList())
            try {
                now.answer.await()
            } finally {
                if (waiting === now) waiting = null
                consent = null
                if (quiet && running) showPanelLater()
            }
        }
    }

    /** True once per round, for whichever activity is on screen: a recreated one never asks again. */
    internal fun claimLaunch(token: String): Boolean {
        val now = waiting ?: return false
        if (now.token != token || now.launched) return false
        now.launched = true
        return true
    }

    internal fun consentFailedToOpen(token: String, failure: Exception) {
        Log.w(BATCH_LOG, "Android's confirmation did not open", failure)
        waiting?.takeIf { it.token == token }?.answer?.complete(BatchConsent.Refused(failure.toString()))
    }

    /**
     * False for a result of any other round, batch or process: it changes nothing here.
     * [notSent] is why Android could not open the confirmation: nobody was asked anything.
     * Not [asked] (#1648): the answer is Android's own, so a No is no "canceled" but gives its reason.
     */
    internal fun consentResult(
        token: String, resultCode: Int, notSent: Exception? = null, asked: Boolean = true
    ): Boolean {
        val now = waiting
        if (now == null || now.token != token || !now.launched) {
            Log.w(BATCH_LOG, "late confirmation ignored token=$token code=$resultCode waiting=${now?.token}")
            return false
        }
        if (notSent != null) {
            Log.w(BATCH_LOG, "Android could not open the confirmation token=$token", notSent)
            return now.answer.complete(BatchConsent.Refused(notSent.toString()))
        }
        Log.i(BATCH_LOG, "confirmation token=$token code=$resultCode")
        val reason = "Android's confirmation returned result code $resultCode"
        return now.answer.complete(when {
            resultCode == Activity.RESULT_OK -> BatchConsent.Accepted
            asked -> BatchConsent.Declined(reason)
            else -> BatchConsent.Lost(reason)
        })
    }

    /** Atlas is in front again but Android returned nothing: ask the library, never assume. */
    internal fun consentMissing(token: String) {
        waiting?.takeIf { it.token == token && it.launched }?.answer?.complete(
            BatchConsent.Lost("Android's confirmation closed without returning a result"))
    }

    private fun report(outcome: BatchOutcome, log: (String) -> Unit) {
        log("batch ${outcome.operationId} ended ${outcome.counts} verified=${outcome.verified} " +
            "remaining=${outcome.remaining.size} stop=${outcome.stop}")
        outcome.reasons.entries.take(MAX_LOGGED_REASONS).forEach { (reason, items) -> log("items=$items $reason") }
        if (outcome.reasons.size > MAX_LOGGED_REASONS)
            log("${outcome.reasons.size - MAX_LOGGED_REASONS} more distinct reasons not printed here")
    }

    private fun tag(action: BatchRoundAction) =
        if (action == BatchRoundAction.COPY || action == BatchRoundAction.MOVE) TRANSFER_LOG else BATCH_LOG

    private companion object {
        const val PANEL_AFTER_MILLIS = 600L
        const val MAX_LOGGED_REASONS = 200
        /** About 50 KB of saved state; a longer list could cost the whole saved screen. */
        const val MAX_SAVED_UNDO_ITEMS = 500
        const val CANCELLED_BEFORE_ASKING =
            "Cancel remaining was tapped before Android's confirmation opened"
    }
}

/**
 * The selection bar's one busy flag: true while the screen prepares something
 * itself, and for as long as a batch runs. Setting it false never hides a
 * running batch.
 */
class BatchBusyFlag(private val operations: BatchOperations) : MutableState<Boolean> {
    private var preparing by mutableStateOf(false)
    override var value: Boolean
        get() = preparing || operations.running
        set(next) { preparing = next }
    override fun component1() = value
    override fun component2(): (Boolean) -> Unit = { value = it }
}

@Composable
fun rememberBatchBusy(operations: BatchOperations): MutableState<Boolean> =
    remember(operations) { BatchBusyFlag(operations) }

/** What the screen lends to a finished batch. All of it runs on the main thread. */
class BatchScreen(
    val results: SelectionResultMessages,
    val selection: () -> GalleryBatchSelection?,
    /** Null also forgets the copy of the selection that was kept for a rebuilt activity. */
    val select: (GalleryBatchSelection?) -> Unit,
    /** The list a selection can be shown on now and its epoch, or null when another page is open. */
    val shown: () -> Pair<List<MediaRecord>, Long>?,
    /** False while that list is still being read, sorted or filtered, as in an activity that was just rebuilt. */
    val listReady: () -> Boolean,
    /** Starts selection again on [shown] after it was lost with its activity. */
    val reselect: (GalleryBatchSelection) -> Unit,
    /** A Copy or Move that ran to its end, or [stopped] with the text that says how far it came. */
    val onTransferred: (AlbumTransferPlan, AlbumTransferResult, stopped: String?) -> Unit,
    val onLibraryChanged: () -> Unit,
    val onUndo: (List<String>) -> Unit,
    /** Android ended Atlas while its Trash question was open, and the answer was yes for exactly these. */
    val onTrashedBeforeRestart: (List<String>) -> Unit,
    val onOpenTrash: () -> Unit,
    /** #1966: the message line for the item open in the viewer. */
    val viewerResults: () -> SelectionResultMessages = { results }
)

/**
 * Opens each round's Android confirmation, gives its result back to exactly
 * that round, and shows how the batch ended. Draws nothing.
 */
@Composable
fun BatchOperationHost(operations: BatchOperations, screen: BatchScreen) {
    val owner = LocalLifecycleOwner.current
    val media = currentMediaManagement()
    val live by rememberUpdatedState(screen)
    // Saved, because Android can return a result to a recreated activity.
    var launchedToken by rememberSaveable { mutableStateOf("") }
    var launchedTrash by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var openOperation by rememberSaveable { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val token = launchedToken
        val trash = launchedTrash
        launchedToken = ""
        launchedTrash = ArrayList()
        val action = operations.progress.value?.action
        // #1648: the permission changes nothing about a heart, so that is no reason for the offer.
        if (result.resultCode == Activity.RESULT_OK && (trash.isNotEmpty() || action.deletesOrMoves()))
            media.answeredYes()
        // Whatever a late answer changed is read from the library, not guessed.
        if (!operations.consentResult(token, result.resultCode, notSentReason(result.data),
                asked = action != BatchRoundAction.TRASH || media.refusal(result.resultCode) == null)) {
            live.onLibraryChanged()
            if (result.resultCode == Activity.RESULT_OK && trash.isNotEmpty() && !operations.running) {
                openOperation = "" // This result says more than "Atlas restarted".
                live.onTrashedBeforeRestart(trash)
            }
        }
    }
    LaunchedEffect(operations.operation) {
        val before = openOperation
        openOperation = operations.operation
        if (before.isNotEmpty() && operations.operation.isEmpty() && !operations.knows(before)) {
            Log.w(BATCH_LOG, "batch $before was cut off by a restart of Atlas")
            live.onLibraryChanged()
            live.results.show("Atlas restarted before this finished. Check your photos, " +
                "then select the ones that are left.")
        }
    }
    val request = operations.consent
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        // A round that is ready while Atlas is in the background waits for its return.
        owner.lifecycle.withResumed {
            if (!operations.claimLaunch(request.token)) return@withResumed
            launchedToken = request.token
            launchedTrash = request.undoable
            try {
                launcher.launch(IntentSenderRequest.Builder(request.sender).build())
            } catch (failure: Exception) {
                launchedToken = ""
                operations.consentFailedToOpen(request.token, failure)
            }
        }
    }
    DisposableEffect(launchedToken) {
        val token = launchedToken
        // Real time, on the activity's own clock: a result always arrives before Atlas is
        // in front again. The first wait is long, because the confirmation may open slowly.
        val watch = if (token.isEmpty()) null else owner.lifecycleScope.launch {
            var wait = FIRST_RESULT_WAIT_MILLIS
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val patience = wait
                wait = RETURNED_RESULT_WAIT_MILLIS
                delay(patience)
                operations.consentMissing(token)
            }
        }
        onDispose { watch?.cancel() }
    }
    // The panel takes the place of the previous result.
    LaunchedEffect(operations.running) {
        if (operations.running) for (line in setOf(live.results, live.viewerResults()))
            line.current?.let { line.dismiss(it.generation) }
    }
    // The user left selection mode while the batch ran: its rest is not selected again.
    val selecting = live.selection() != null
    var hadSelection by remember { mutableStateOf(false) }
    var left by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selecting, operations.running) {
        if (!operations.running) left = false
        else if (hadSelection && !selecting) left = true
        hadSelection = selecting
    }
    val settled = operations.settled
    LaunchedEffect(settled) {
        if (settled == null) return@LaunchedEffect
        val outcome = settled.outcome
        val lost = live.selection() == null
        // #1966: the item open in the viewer was never selected, so what the grid has selected stays as it is.
        val selected = outcome?.takeIf { settled.plan?.fromViewer != true }
        val decided = selected?.let(::selectionAfterBatch)
        // Nothing changed, but the selection went with its activity: all of it is still to do.
        val keep = decided ?: selected?.remaining?.takeIf { lost && it.isNotEmpty() }
        if (keep != null && lost) {
            // The saved copy is the whole old selection, items that are done included.
            if (decided != null) live.select(null)
            if (!left && keep.isNotEmpty()) withTimeoutOrNull(LIST_WAIT_MILLIS) {
                snapshotFlow { live.listReady() }.first { it }
            }
            val on = if (left || keep.isEmpty()) null else live.shown()
            val again = on?.let { (list, epoch) -> withContext(Dispatchers.Default) {
                GalleryBatchSelection.of(list, epoch, keep.toHashSet())?.rebasedOnto(list, epoch)
            } }
            if (again != null && again.count > 0 && live.selection() == null) live.reselect(again)
        } else if (keep != null && !left) {
            // The library may reload meanwhile and rebase the selection: narrow the one shown now.
            while (true) {
                val current = live.selection() ?: break
                val next = withContext(Dispatchers.Default) { current.narrowedTo(keep) }
                if (live.selection() === current) { live.select(next); break }
            }
        }
        showBatchResult(settled, live)
        if ((outcome?.counts?.confirmed ?: 0) > 0) {
            live.onLibraryChanged()
            if (outcome?.stop == null && settled.action.deletesOrMoves()) media.offer.succeeded()
        }
        operations.consumed(settled)
    }
}

private fun BatchRoundAction?.deletesOrMoves() = this == BatchRoundAction.TRASH || this == BatchRoundAction.MOVE

private const val FIRST_RESULT_WAIT_MILLIS = 30_000L
private const val RETURNED_RESULT_WAIT_MILLIS = 1_500L
/** The result is shown after this at the latest, also when the list never gets ready. */
private const val LIST_WAIT_MILLIS = 10_000L

/** androidx.activity catches this exception itself and hands it over inside a "canceled" result. */
private fun notSentReason(data: Intent?): Exception? = data?.let {
    IntentCompat.getSerializableExtra(it,
        ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION, Exception::class.java)
}

private fun showBatchResult(done: BatchSettled, screen: BatchScreen) {
    val outcome = done.outcome
    val results = if (done.plan?.fromViewer == true) screen.viewerResults() else screen.results
    if (outcome == null) {
        results.show(when (done.action) {
            BatchRoundAction.TRASH -> "Couldn't check these files, so they were not deleted."
            BatchRoundAction.FAVOURITE -> "Couldn't change favourites."
            BatchRoundAction.COPY -> "Couldn't copy the selection."
            BatchRoundAction.MOVE -> "Couldn't move the selection."
        } + (done.problem?.let { " Reason: $it" } ?: ""))
        return
    }
    val text = batchOutcomeText(outcome)
    val plan = done.plan
    val nothingChanged = outcome.counts.confirmed == 0 && outcome.stop?.byUser == true
    if (plan != null && !nothingChanged) {
        val result = AlbumTransferResult(outcome.counts.confirmed,
            outcome.counts.failed + outcome.counts.skipped + plan.otherVolume.size,
            outcome.counts.alreadyCorrect + plan.alreadyThere.size, done.locationUnavailable)
        val ended = outcome.stop == null && !outcome.needsCheck && !outcome.rechecked
        val noLocation = done.locationUnavailable
        screen.onTransferred(plan, result, if (ended) null else if (noLocation == 0) text else
            "$text Location may be missing from ${batchCount(noLocation)} copied " +
                if (noLocation == 1) "item." else "items.")
        return
    }
    val duration = if (nothingChanged || (done.action == BatchRoundAction.FAVOURITE && outcome.remaining.isEmpty()))
        SelectionResultDuration.SHORT else SelectionResultDuration.LONG
    // Undo is one Android restore request, so it can hold one round. More than that opens Trash.
    val way = when {
        done.action != BatchRoundAction.TRASH || outcome.confirmed.isEmpty() -> null
        outcome.confirmed.size <= MAX_NATIVE_BATCH_ROUND_URIS ->
            SelectionResultAction("Undo", "atlas-trash-undo") { screen.onUndo(outcome.confirmed) }
        else -> SelectionResultAction("Open Trash", "atlas-batch-open-trash") { screen.onOpenTrash() }
    }
    results.show(text, duration, action = way, movedToTrash = way != null && outcome.remaining.isEmpty())
}
