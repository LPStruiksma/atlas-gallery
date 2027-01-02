package nl.atlas.gallery

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumPickerScreen
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferPlan
import nl.atlas.gallery.featureorganization.AlbumTransferResult
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featureorganization.MediaStoreAlbumTransfer
import nl.atlas.gallery.featureorganization.RecentFolderStore
import nl.atlas.gallery.featureorganization.SharedPreferencesRecentFolderStore
import nl.atlas.gallery.featureorganization.albumNameProblem
import nl.atlas.gallery.featureorganization.albumNameProblemText
import nl.atlas.gallery.featureorganization.albumTransferMessage
import nl.atlas.gallery.featureorganization.newAlbumRelativePath
import nl.atlas.gallery.featureorganization.planAlbumTransfer
import nl.atlas.gallery.featureorganization.recentFilingFolders

/**
 * #568 Copy/Move to folder. Each step is tried on its own; one failure never
 * stops the rest, and the result says how many did not make it. Shared by the
 * selection's Move/Copy and the Declutter deck's filing (TIDY-1C, #944).
 */
internal suspend fun runAlbumTransferSteps(context: Context, plan: AlbumTransferPlan): AlbumTransferResult =
    withContext(Dispatchers.IO) {
        var done = 0
        var locationUnavailable = 0
        var failed = plan.otherVolume.size
        for (step in plan.steps) {
            currentCoroutineContext().ensureActive()
            val ok = try {
                if (plan.mode == AlbumTransferMode.COPY) {
                    val copied = MediaStoreAlbumTransfer.copy(context, step, plan.target)
                    if (copied.published && copied.locationUnavailable) locationUnavailable++
                    copied.published
                } else MediaStoreAlbumTransfer.move(context.contentResolver, step, plan.target)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                // Keep the exception and stack in the local device diagnostic log.
                Log.w(TRANSFER_LOG, "step failed ${plan.mode.name}", failure)
                false
            }
            if (!ok) Log.i(TRANSFER_LOG, "step not done ${plan.mode.name}")
            if (ok) done++ else failed++
        }
        AlbumTransferResult(done, failed, plan.alreadyThere.size, locationUnavailable)
    }

/**
 * TIDY-1C (#944): the host side of filing one deck card into a folder. The
 * deck stays frozen; a Move is remembered in [filedMoves] so the counted
 * Delete's MediaStore check looks for the file where it is now.
 */
/**
 * What filing keeps across an Activity recreation (rotation), in the
 * Activity-retained view model like the deck itself (ROT-1): a Move waiting
 * for Android's consent, the moves already made from this deck, and the last
 * result. A recreated Activity reconnects its own context and launcher.
 */
@Stable
internal class DeclutterFilingRetention {
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var messageUri by mutableStateOf<String?>(null)
    var picked by mutableStateOf<AlbumTransferTarget?>(null)
    var filedMoves by mutableStateOf<Map<String, DeclutterFiledLocation>>(emptyMap())
    var pendingMove by mutableStateOf<AlbumTransferPlan?>(null, referentialEqualityPolicy())
}

@Stable
internal class DeclutterFilingFlow(
    private val context: Context,
    private val scope: CoroutineScope,
    private val recentStore: RecentFolderStore,
    private val kept: DeclutterFilingRetention = DeclutterFilingRetention()
) {
    var busy: Boolean
        get() = kept.busy
        private set(value) { kept.busy = value }
    var message: String?
        get() = kept.message
        private set(value) { kept.message = value }
    /** The card [message] is about; another card shows no stale result. */
    private var messageUri: String?
        get() = kept.messageUri
        set(value) { kept.messageUri = value }
    var pickerOpen by mutableStateOf(false)
    var picked: AlbumTransferTarget?
        get() = kept.picked
        set(value) { kept.picked = value }
    var filedMoves: Map<String, DeclutterFiledLocation>
        get() = kept.filedMoves
        private set(value) { kept.filedMoves = value }
    var recentKeys by mutableStateOf(recentStore.load())
        private set
    internal var pendingMove: AlbumTransferPlan?
        get() = kept.pendingMove
        set(value) { kept.pendingMove = value }
    internal var launchMove: ((IntentSenderRequest) -> Unit)? = null
    internal var refresh: () -> Unit = {}

    /** A closed deck forgets its filing state; recent folders stay. */
    fun reset() {
        message = null
        messageUri = null
        pickerOpen = false
        picked = null
        filedMoves = emptyMap()
        // A Move still waiting for Android's answer is cancelled by its result
        // (the deck is gone); busy clears there.
    }

    /** Any successful Copy or Move, from the deck or a selection, makes its folder recent. */
    fun rememberFolder(plan: AlbumTransferPlan, result: AlbumTransferResult) {
        if (result.done <= 0) return
        recentStore.record(plan.target.bucket)
        recentKeys = recentStore.load()
    }

    fun recentFor(item: MediaRecord, folders: List<AlbumSummary>?): List<AlbumSummary>? = folders?.let {
        val here = item.atFiledLocation(filedMoves)
        recentFilingFolders(recentKeys, it, AlbumBucketKey(here.volumeName, here.relativePath))
    }

    internal fun finish(plan: AlbumTransferPlan, result: AlbumTransferResult) {
        Log.i(TRANSFER_LOG, "deck done ${plan.mode.name} ok=${result.done} failed=${result.failed} " +
            "skipped=${result.skipped} otherVolume=${plan.otherVolume.size}")
        message = albumTransferMessage(plan.mode, plan.target.title, result)
        if (result.done <= 0) return
        rememberFolder(plan, result)
        if (plan.mode == AlbumTransferMode.MOVE) {
            filedMoves = filedMoves + plan.steps.associate {
                it.source.uri to DeclutterFiledLocation(plan.target.relativePath, it.targetName)
            }
        }
        refresh()
    }

    internal fun onMoveConsent(resultCode: Int, deckOpen: Boolean) {
        val plan = pendingMove
        pendingMove = null
        Log.i(TRANSFER_LOG, "deck consent result=$resultCode plan=${plan != null}")
        if (plan == null || resultCode != Activity.RESULT_OK || !deckOpen) {
            busy = false
            message = "Move cancelled. Your photo is still in the same folder."
            return
        }
        scope.launch {
            try {
                finish(plan, runAlbumTransferSteps(context, plan))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w(TRANSFER_LOG, "deck move failed", failure)
                message = "Couldn't move this photo"
            } finally {
                busy = false
            }
        }
    }

    /** Files [record] only after the user picked [target] and tapped Move or Copy. */
    fun file(record: MediaRecord, mode: AlbumTransferMode, target: AlbumTransferTarget, accessCurrent: Boolean) {
        if (busy) return
        messageUri = record.uri
        if (!accessCurrent) {
            message = "Photo access changed. Nothing was moved or copied."
            return
        }
        if (!viewerCanChangeInMediaStore(record.uri, Build.VERSION.SDK_INT)) {
            message = "Moving and copying need Android 11 or newer."
            return
        }
        val where = record.atFiledLocation(filedMoves)
        busy = true
        message = null
        Log.i(TRANSFER_LOG, "deck start ${mode.name}")
        scope.launch {
            var handedOff = false
            try {
                val plan = withContext(Dispatchers.IO) {
                    planAlbumTransfer(mode, target, listOf(where),
                        MediaStoreAlbumTransfer.takenNames(context.contentResolver, target))
                }
                if (plan.steps.isEmpty()) {
                    finish(plan, AlbumTransferResult(0, plan.otherVolume.size, plan.alreadyThere.size))
                } else if (mode == AlbumTransferMode.COPY) {
                    finish(plan, runAlbumTransferSteps(context, plan))
                } else {
                    // Move, with the folder's name, was tapped for this one photo. Android asks on top of
                    // that, unless it lets Atlas manage media (#1648); the photo can move back.
                    val request = MediaStore.createWriteRequest(context.contentResolver,
                        plan.steps.map { Uri.parse(it.source.uri) })
                    val launch = launchMove ?: error("Move launcher not attached")
                    pendingMove = plan
                    launch(IntentSenderRequest.Builder(request.intentSender).build())
                    handedOff = true
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                pendingMove = null
                Log.w(TRANSFER_LOG, "deck ${mode.name} failed", failure)
                message = if (mode == AlbumTransferMode.COPY) "Couldn't copy this photo"
                    else "Couldn't move this photo"
            } finally {
                if (!handedOff) busy = false
            }
        }
    }

    fun host(folders: List<AlbumSummary>?, onFile: (MediaRecord, AlbumTransferMode, AlbumTransferTarget) -> Unit) =
        DeclutterFilingHost(
            recentFor = { recentFor(it, folders) },
            picked = picked,
            busy = busy,
            messageFor = { item -> message?.takeIf { item.uri == messageUri } },
            onMoreFolders = { if (!busy) pickerOpen = true },
            onPickedShown = { picked = null },
            onFile = onFile
        )
}

@Composable
internal fun rememberDeclutterFilingFlow(
    scope: CoroutineScope,
    refresh: () -> Unit,
    // The same Activity-retained view model AtlasApp uses: a rotation during
    // Android's Move consent keeps the pending plan for the recreated Activity.
    retained: DeclutterFilingRetention =
        androidx.lifecycle.viewmodel.compose.viewModel<GalleryViewModel>().rotation.declutterFiling,
    deckOpen: () -> Boolean
): DeclutterFilingFlow {
    val context = LocalContext.current
    val flow = remember(context, scope, retained) {
        DeclutterFilingFlow(context, scope, SharedPreferencesRecentFolderStore(
            context.getSharedPreferences("atlas_recent_folders", Context.MODE_PRIVATE)), retained)
    }
    val currentDeckOpen by rememberUpdatedState(deckOpen)
    val media = currentMediaManagement()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) media.answeredYes()
        flow.onMoveConsent(it.resultCode, currentDeckOpen())
    }
    flow.launchMove = { launcher.launch(it) }
    flow.refresh = refresh
    return flow
}

/**
 * More folders: the existing folder chooser, drawn over the still-composed
 * deck so the review keeps its place. Picking only chooses a folder; Move or
 * Copy in the deck's panel does the filing.
 */
@Composable
internal fun DeclutterFilingPicker(
    flow: DeclutterFilingFlow,
    folders: List<AlbumSummary>?,
    existingKeys: () -> List<AlbumBucketKey>
) {
    if (!flow.pickerOpen) return
    AlbumPickerScreen(
        title = "File to folder",
        albums = folders,
        onPick = { chosen ->
            flow.pickerOpen = false
            flow.picked = AlbumTransferTarget(chosen.volumeName, chosen.relativePath, chosen.title)
        },
        onCreate = { name ->
            flow.pickerOpen = false
            flow.picked = AlbumTransferTarget(MediaStore.VOLUME_EXTERNAL_PRIMARY, newAlbumRelativePath(name), name)
        },
        nameProblem = { typed ->
            albumNameProblem(typed, existingKeys(), MediaStore.VOLUME_EXTERNAL_PRIMARY)?.let(::albumNameProblemText)
        },
        onClose = { flow.pickerOpen = false },
        modifier = Modifier.testTag("atlas-declutter-filing-picker"),
        coverRenderer = { record, modifier -> MediaPreview(record, modifier, ContentScale.Crop, 512) }
    )
}

/**
 * The Declutter route's body, kept out of AtlasApp (which sits at the JVM
 * method-size limit): the preparing line, the review deck with compare and
 * filing (TIDY-1C, #944), and the More folders chooser drawn over the deck.
 */
@Composable
internal fun DeclutterRouteBody(
    folder: String,
    items: List<MediaRecord>?,
    scopeKey: String?,
    validationError: String?,
    verifying: Boolean,
    completedBatch: List<MediaRecord>?,
    onBatchConsumed: (Boolean) -> Unit,
    retention: DeclutterReviewRetention,
    compareSimilar: Boolean,
    filing: DeclutterFilingFlow,
    albums: List<AlbumSummary>?,
    emptyFolders: List<nl.atlas.gallery.featureorganization.EmptyFolder>,
    onFile: (MediaRecord, AlbumTransferMode, AlbumTransferTarget) -> Unit,
    onExit: () -> Unit,
    onSearchWholeLibrary: () -> Unit,
    onTrashRequest: (List<MediaRecord>) -> Unit,
    onSwipePerformed: (() -> Unit)? = null,
    trashSupported: Boolean = true,
    rounds: DeclutterRounds = remember { DeclutterRounds() }
) {
    val context = LocalContext.current
    val folders = remember(albums, emptyFolders) {
        albums?.let { nl.atlas.gallery.featureorganization.withEmptyFolders(it, emptyFolders) }
    }
    if (items == null || scopeKey == null) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            androidx.compose.material3.Text("Preparing this source-ordered review…")
        }
    } else {
        DeclutterScreen(
            folder = folder,
            deck = items,
            validationError = validationError,
            verifying = verifying,
            completedBatch = completedBatch,
            onBatchConsumed = onBatchConsumed,
            retention = retention,
            scopeKey = scopeKey,
            keepStore = remember {
                SharedPreferencesDeclutterKeepStore(
                    context.getSharedPreferences("atlas_declutter_keeps", Context.MODE_PRIVATE))
            },
            onExit = onExit,
            onSearchWholeLibrary = onSearchWholeLibrary,
            onTrashRequest = onTrashRequest,
            compareSimilar = compareSimilar,
            filing = filing.host(folders, onFile),
            onSwipePerformed = onSwipePerformed,
            trashSupported = trashSupported,
            rounds = rounds
        )
        DeclutterFilingPicker(filing, folders) {
            folders.orEmpty().map { AlbumBucketKey(it.volumeName, it.relativePath) }
        }
    }
}
