package nl.atlas.gallery.featureorganization

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.currentMediaManagement
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.readGalleryMediaGrant

const val FOLDER_TRASH_LOG = "ATLAS_FOLDER_TRASH"

/**
 * Trashed rows are left out of this check: they are already in Trash and this
 * request never names them, so an earlier delete does not lock the folder.
 */
private fun folderTrashRunner(
    context: android.content.Context,
    hiddenKeys: Set<String>?
): FolderTrashRunner {
    val store = MediaStoreFolderRenameStore(context,
        fullAccess = { readGalleryMediaGrant(context).let { it.images && it.videos } },
        hiddenKeys = { hiddenKeys },
        trashedRowsExclude = false)
    return FolderTrashRunner(store::scope, store::members) { Log.i(FOLDER_TRASH_LOG, it) }
}

/** True when the folder page More may offer Delete folder. Never below Android 11. */
@Composable
fun rememberFolderTrashOffer(folder: AlbumBucketKey?, hiddenKeys: Set<String>?, refreshKey: Any?): Boolean {
    val context = LocalContext.current
    val state = produceState<AlbumBucketKey?>(null, folder, hiddenKeys, refreshKey) {
        value = null
        if (folder == null || Build.VERSION.SDK_INT < 30) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                folder.takeIf { folderTrashRunner(context, hiddenKeys).plan(it) is FolderTrashPlan.Accepted }
            } catch (failure: Exception) {
                Log.w(FOLDER_TRASH_LOG, "availability failed", failure)
                null
            }
        }
    }
    return folder != null && state.value == folder
}

/**
 * Returns the folder page's Delete folder action: a fresh plan, then Android's
 * own Trash request (no Atlas dialog first; without a window when Android lets
 * Atlas manage media, #1648: Undo and Open Trash are the way back). The waiting
 * URI set is saved state, because Android trashes the items even if the activity
 * was recreated.
 */
@Composable
fun rememberFolderTrash(
    results: SelectionResultMessages,
    hiddenKeys: Set<String>?,
    /** After the provider was requeried; [allTrashed] means the folder is empty now. */
    onResult: (folder: AlbumBucketKey, allTrashed: Boolean) -> Unit,
    /** The app's existing Trash restore, for exactly these items. */
    onUndo: (List<String>) -> Unit,
    onOpenTrash: () -> Unit
): (AlbumBucketKey) -> Unit {
    if (Build.VERSION.SDK_INT < 30) return {}
    val context = LocalContext.current
    val media = currentMediaManagement()
    val scope = rememberCoroutineScope()
    val latestHidden = rememberUpdatedState(hiddenKeys)
    var pendingUris by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var pendingVideos by rememberSaveable { mutableStateOf(0) }
    var pendingVolume by rememberSaveable { mutableStateOf("") }
    var pendingPath by rememberSaveable { mutableStateOf("") }
    val planning = remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingUris
        val videos = pendingVideos
        val folder = AlbumBucketKey(pendingVolume, pendingPath)
        pendingUris = emptyList()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val consented = result.resultCode == Activity.RESULT_OK
        if (consented) media.answeredYes()
        val name = folder.relativePath.trimEnd('/').substringAfterLast('/')
        scope.launch {
            val states = try {
                withContext(Dispatchers.IO) { TrashRepository(context).states(uris) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w(FOLDER_TRASH_LOG, "requery failed items=${uris.size}", failure)
                emptyMap()
            }
            val outcome = folderTrashOutcome(uris, videos, states, consented)
            Log.i(FOLDER_TRASH_LOG, "result consented=$consented total=${outcome.total} " +
                "trashed=${outcome.trashed.size} stayed=${outcome.stayed} unknown=${outcome.unknown}")
            onResult(folder, outcome.trashed.size == outcome.total)
            val moved = outcome.trashed
            // Without Android's question nobody canceled this: its own answer is the reason.
            val refusal = if (moved.isEmpty()) media.refusal(result.resultCode) else null
            results.show(if (refusal == null) folderTrashMessage(name, outcome)
                else folderTrashMessage(name, outcome.copy(consented = true)).trimEnd('.') + ". $refusal.",
                duration = if (moved.isEmpty()) SelectionResultDuration.SHORT else SelectionResultDuration.LONG,
                action = if (moved.isEmpty()) null
                    else SelectionResultAction("Undo", "atlas-trash-undo") { onUndo(moved) },
                secondAction = if (moved.isEmpty()) null
                    else SelectionResultAction("Open Trash", "atlas-folder-trash-open", onOpenTrash))
            if (moved.isNotEmpty()) media.offer.succeeded()
        }
    }
    return remember(context, results, launcher) {
        { folder: AlbumBucketKey ->
            if (!planning.value && pendingUris.isEmpty()) {
                planning.value = true
                scope.launch {
                    try {
                        val plan = withContext(Dispatchers.IO) {
                            folderTrashRunner(context, latestHidden.value).plan(folder)
                        }
                        when (plan) {
                            is FolderTrashPlan.Refused -> results.show(
                                "The folder changed · nothing was deleted")
                            is FolderTrashPlan.Accepted -> {
                                val request = MediaStore.createTrashRequest(context.contentResolver,
                                    plan.uris.map(Uri::parse), true)
                                pendingVolume = folder.volumeName
                                pendingPath = folder.relativePath
                                pendingVideos = plan.videos
                                pendingUris = plan.uris
                                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        Log.w(FOLDER_TRASH_LOG, "delete request failed", failure)
                        pendingUris = emptyList()
                        results.show("Couldn't delete this folder: ${failure.javaClass.simpleName}. " +
                            "Nothing was deleted")
                    } finally {
                        planning.value = false
                    }
                }
            }
        }
    }
}
