package nl.atlas.gallery.featureorganization

import android.app.Activity
import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import nl.atlas.gallery.featurecollections.NameSheet
import nl.atlas.gallery.readGalleryMediaGrant

const val FOLDER_RENAME_LOG = "ATLAS_FOLDER_RENAME"

/**
 * #1853: the folder page's Rename folder, from the name sheet to Android's
 * consent and the verified result. The plan waiting for consent lives only in
 * memory: after activity recreation Android's answer finds no plan and
 * nothing is written (LostPlan), so a stale consent is never re-applied.
 */
@Stable
class FolderRenameFlow internal constructor(
    private val runner: FolderRenameRunner,
    private val resolver: ContentResolver,
    private val scope: CoroutineScope,
    private val results: SelectionResultMessages,
    private val onApplied: (FolderRenameResult) -> Unit
) {
    /** The folder whose name sheet is open. */
    var sheetFor by mutableStateOf<AlbumBucketKey?>(null)
        private set
    /** A refusal from the fresh plan, shown under the field while the typed name is unchanged. */
    var saveError by mutableStateOf<Pair<String, String>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    internal var pending: FolderRenamePending? = null
    internal lateinit var launcher: ActivityResultLauncher<IntentSenderRequest>

    fun open(folder: AlbumBucketKey) {
        if (busy) return
        saveError = null
        sheetFor = folder
    }

    fun dismiss() {
        if (!busy) sheetFor = null
    }

    fun save(newName: String) {
        val source = sheetFor ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (val decision = withContext(Dispatchers.IO) { runner.plan(source, newName) }) {
                    is AlbumManageDecision.Refused ->
                        saveError = newName to folderRenameRefusalText(decision.reason)
                    is AlbumManageDecision.Accepted -> {
                        if (requestConsent(FolderRenamePending(decision.plan, newName.trim(), retry = false))) {
                            sheetFor = null
                        }
                    }
                }
            } catch (failure: Exception) {
                Log.w(FOLDER_RENAME_LOG, "plan failed", failure)
                saveError = newName to "Couldn't read this folder: ${failure.javaClass.simpleName}"
            } finally {
                if (pending == null) busy = false
            }
        }
    }

    /** Retry after a partial rename: a fresh plan of what is still in [source], then fresh consent. */
    fun retry(source: AlbumBucketKey, destination: AlbumBucketKey, newName: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (val decision = withContext(Dispatchers.IO) { runner.planRetry(source, destination) }) {
                    is AlbumManageDecision.Refused -> results.show(
                        if (decision.reason == AlbumManageRefusal.NO_MEMBERS) "Nothing left to move"
                        else folderRenameRefusalText(decision.reason))
                    is AlbumManageDecision.Accepted ->
                        requestConsent(FolderRenamePending(decision.plan, newName, retry = true))
                }
            } catch (failure: Exception) {
                Log.w(FOLDER_RENAME_LOG, "retry plan failed", failure)
                results.show("Couldn't read this folder: ${failure.javaClass.simpleName}")
            } finally {
                if (pending == null) busy = false
            }
        }
    }

    /** Requery right before consent; true when Android's dialog was launched. */
    private suspend fun requestConsent(candidate: FolderRenamePending): Boolean {
        val stale = withContext(Dispatchers.IO) { runner.currentBeforeConsent(candidate) }
        if (stale != null) {
            if (candidate.retry) results.show("Folder changed · nothing was renamed. Try again")
            else saveError = candidate.newName to "The folder changed. Try again"
            return false
        }
        val request = MediaStore.createWriteRequest(resolver,
            // Exact, deduplicated plan URIs; the planner caps them at 2,000, one request.
            candidate.plan.uris.distinct().map(Uri::parse))
        pending = candidate
        Log.i(FOLDER_RENAME_LOG, "consent requested items=${candidate.plan.uris.size} retry=${candidate.retry}")
        launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        return true
    }

    internal fun onConsentResult(resultCode: Int) {
        val held = pending
        pending = null
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runner.onConsent(held, resultCode == Activity.RESULT_OK)
                }
                val result = (outcome as? FolderRenameConsentOutcome.Applied)?.result
                if (result != null) onApplied(result)
                results.show(folderRenameMessage(outcome),
                    duration = if (outcome == FolderRenameConsentOutcome.Denied) SelectionResultDuration.SHORT
                        else SelectionResultDuration.LONG,
                    action = if (result != null && folderRenameOffersRetry(outcome)) SelectionResultAction(
                        "Retry", "atlas-folder-rename-retry") {
                        retry(result.source, result.destination, result.newName)
                    } else null)
            } catch (failure: Exception) {
                Log.w(FOLDER_RENAME_LOG, "apply failed", failure)
                results.show("Couldn't finish renaming: ${failure.javaClass.simpleName}. Check the folder")
            } finally {
                busy = false
            }
        }
    }
}

/** Null below Android 11: Rename folder is absent there (no per-item fallback in this slice). */
@Composable
fun rememberFolderRenameFlow(
    results: SelectionResultMessages,
    hiddenKeys: Set<String>?,
    onApplied: (FolderRenameResult) -> Unit
): FolderRenameFlow? {
    if (Build.VERSION.SDK_INT < 30) return null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestApplied = rememberUpdatedState(onApplied)
    val latestHidden = rememberUpdatedState(hiddenKeys)
    val flow = remember(context, results) {
        val store = MediaStoreFolderRenameStore(context,
            fullAccess = { readGalleryMediaGrant(context).let { it.images && it.videos } },
            hiddenKeys = { latestHidden.value })
        FolderRenameFlow(FolderRenameRunner(store, log = { Log.i(FOLDER_RENAME_LOG, it) }),
            context.contentResolver, scope, results) { latestApplied.value(it) }
    }
    flow.launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> flow.onConsentResult(result.resultCode) }
    return flow
}

/** Fresh folder scope for the folder page More; Absent while it loads. */
@Composable
fun rememberFolderRenameAvailability(
    folder: AlbumBucketKey?,
    hiddenKeys: Set<String>?,
    refreshKey: Any?
): FolderRenameAvailability {
    val context = LocalContext.current
    val state = produceState<FolderRenameAvailability>(FolderRenameAvailability.Absent, folder, hiddenKeys, refreshKey) {
        value = FolderRenameAvailability.Absent
        if (folder == null || Build.VERSION.SDK_INT < 30) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val store = MediaStoreFolderRenameStore(context,
                    fullAccess = { readGalleryMediaGrant(context).let { it.images && it.videos } },
                    hiddenKeys = { hiddenKeys })
                folderRenameAvailability(Build.VERSION.SDK_INT, store.scope(folder), store.members(folder).size)
            } catch (failure: Exception) {
                Log.w(FOLDER_RENAME_LOG, "availability failed", failure)
                FolderRenameAvailability.Absent
            }
        }
    }
    return state.value
}

/** The shared name sheet, titled Rename folder, with the folder's current name. */
@Composable
fun FolderRenameSheet(flow: FolderRenameFlow) {
    val folder = flow.sheetFor ?: return
    val current = folder.relativePath.trimEnd('/').substringAfterLast('/')
    NameSheet(
        title = "Rename folder", initial = current, confirmLabel = "Save", placeholder = "Folder name",
        check = { typed -> folderNameCheck(typed, current, flow.saveError, flow.busy) },
        onConfirm = flow::save, onDismiss = flow::dismiss
    )
}

/** Live check while typing; the fresh plan at Save has the last word. */
fun folderNameCheck(typed: String, current: String, saveError: Pair<String, String>?, busy: Boolean): AlbumNameCheck {
    val name = typed.trim()
    if (name.isEmpty() || name == current || busy) return AlbumNameCheck.Blank
    albumNameProblem(name, emptyList(), "")?.let { return AlbumNameCheck.Problem(albumNameProblemText(it)) }
    if (saveError != null && saveError.first.trim() == name) return AlbumNameCheck.Problem(saveError.second)
    return AlbumNameCheck.Ok
}
