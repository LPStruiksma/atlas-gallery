package nl.atlas.gallery.featureeditor.ui

import android.app.Activity
import android.net.Uri
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureeditor.save.RecoveryResolution
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasBarIconsWhile
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.save.EditorSaveResult
import nl.atlas.gallery.featureeditor.save.EditorSaver
import nl.atlas.gallery.featureeditor.save.RevertResult
import nl.atlas.gallery.featureeditor.save.SaveMode
import kotlin.math.max

/**
 * Open-time samples (BUDGETS.md "Photo editor opens with image visible"): pencil tap to the draw
 * pass of the first frame showing the photo. In memory only; tests and the trace read them.
 */
internal object EditorOpenTiming {
    private val lock = Any()
    private val samples = mutableListOf<Long>()

    fun record(ms: Long) = synchronized(lock) { samples += ms }
    fun drain(): List<Long> = synchronized(lock) { samples.toList().also { samples.clear() } }
}

private const val TRACE_OPEN = "editor_open"

/** Marks the pencil tap (`editor_open_start`); returns the monotonic tap time for the host. */
internal fun editorOpenStart(): Long {
    val now = SystemClock.elapsedRealtimeNanos()
    Trace.beginAsyncSection(TRACE_OPEN, (now and 0x7fffffff).toInt())
    return now
}

/**
 * EDIT-4 (#634): Atlas Editor for one MediaStore photo, drawn over the viewer. Opens the photo
 * (EXIF upright, screen-size proxy), keeps the one [EditHistory][nl.atlas.gallery.featureeditor.engine.EditHistory],
 * and saves through EDIT-3's [EditorSaver] (platform consent, verified write, Revert).
 *
 * [onPhotoChanged] runs when the file changed but the editor stays open (Revert); [onExit] when
 * it closes. [onLibraryChanged] asks the gallery to rescan (a new copy, a changed photo).
 * [onReady] hands tests the shell's edit entry point; tools of M2 to M5 use the same one.
 */
@Composable
internal fun AtlasEditorHost(
    uri: String,
    tapNanos: Long,
    onExit: (EditorExit) -> Unit,
    modifier: Modifier = Modifier,
    onPhotoChanged: (String) -> Unit = {},
    onLibraryChanged: () -> Unit = {},
    dark: Boolean = isSystemInDarkTheme(),
    onReady: ((edit: (EditOperation) -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val saver = remember { EditorSaver(appContext) }
    val loader = remember { EditorPhotoLoader(appContext, saver) }
    val copyIntents = remember { EditorCopyIntents(File(appContext.noBackupFilesDir, "editor-copy-intents")) }
    val photoUri = remember(uri) { Uri.parse(uri) }
    val latestExit by rememberUpdatedState(onExit)
    val latestLibrary by rememberUpdatedState(onLibraryChanged)
    val latestChanged by rememberUpdatedState(onPhotoChanged)

    var state by remember { mutableStateOf(EditorShellState()) }
    var photo by remember { mutableStateOf<OpenedPhoto?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var openEpoch by remember { mutableIntStateOf(0) }
    var firstOpen by remember { mutableStateOf(true) }
    var pendingSave by remember { mutableStateOf<EditorSaveMode?>(null) }
    var pendingRevert by remember { mutableStateOf(false) }
    var pendingResolve by remember { mutableStateOf(false) }

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    val proxyLongEdge = remember(configuration, density) {
        (max(configuration.screenWidthDp, configuration.screenHeightDp) * density).toInt().coerceIn(1024, 2560)
    }

    LaunchedEffect(photoUri, openEpoch) {
        state = state.reopening()
        // A Save as copy that finished while the app was gone: report it, never copy twice.
        if (loader.resumeCopy(photoUri, copyIntents) is CopyResume.Published) {
            latestLibrary()
            Toast.makeText(context, "Saved as copy", Toast.LENGTH_SHORT).show()
        }
        when (val result = loader.open(photoUri, proxyLongEdge)) {
            is OpenResult.Opened -> {
                photo = result.photo
                preview = result.photo.proxy.asImageBitmap()
                state = state.opened(result.photo.history, result.photo.canRevertFile)
                onReady?.invoke { op -> state = state.edit(op) }
            }
            is OpenResult.Failed -> {
                photo = null
                preview = null
                state = state.failedToOpen(result.reason)
            }
        }
    }

    // Re-render only when what the canvas shows changes (an edit, undo, compare).
    val displayed = state.history?.displayed
    LaunchedEffect(photo, displayed) {
        val p = photo ?: return@LaunchedEffect
        val h = state.history ?: return@LaunchedEffect
        try {
            preview = loader.renderPreview(p, h).asImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AtlasEditor", "preview render failed: ${e.javaClass.simpleName}")
        }
    }

    lateinit var runSave: (EditorSaveMode, Boolean) -> Unit
    lateinit var runRevert: () -> Unit
    lateinit var runResolve: () -> Unit

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val saveMode = pendingSave
        val revert = pendingRevert
        val resolve = pendingResolve
        pendingSave = null
        pendingRevert = false
        pendingResolve = false
        val granted = result.resultCode == Activity.RESULT_OK
        when {
            resolve && granted -> runResolve()
            resolve -> (state.open as? EditorOpen.Interrupted)?.let { state = state.copy(open = it.copy(resolving = false)) }
            saveMode != null && granted -> { state = state.saveDismissed(); runSave(saveMode, true) }
            saveMode != null -> state = state.saveFailed(saveMode) // consent declined is a failure
            revert && granted -> { state = state.saveDismissed(); runRevert() }
            revert -> state = state.revertFailed()
        }
    }

    runSave = save@{ mode, retry ->
        val p = photo ?: return@save
        val next = state.startSave(mode)
        if (next.save !is EditorSave.Saving) return@save
        state = next
        val recipe = next.history!!.committed
        scope.launch {
            try {
                // One request ID per Save as copy intent, the same one on Retry (SAVE.md).
                val requestId = if (mode == EditorSaveMode.COPY)
                    withContext(Dispatchers.IO) { copyIntents.begin(uri, recipe, retry) } else null
                val image = loader.export(p, recipe)
                val result = saver.save(
                    photoUri, image, recipe,
                    if (mode == EditorSaveMode.IN_PLACE) SaveMode.IN_PLACE else SaveMode.COPY,
                    onRefresh = { latestLibrary() },
                    copyRequestId = requestId,
                )
                if (result is EditorSaveResult.Saved && requestId != null) copyIntents.clear(uri)
                when (result) {
                    is EditorSaveResult.Saved -> latestExit(
                        if (mode == EditorSaveMode.IN_PLACE) EditorExit.SavedInPlace(uri)
                        else EditorExit.SavedCopy(result.uri.toString())
                    )
                    is EditorSaveResult.NeedsWriteConsent -> {
                        pendingSave = mode
                        consent.launch(IntentSenderRequest.Builder(result.request).build())
                    }
                    is EditorSaveResult.CopyRequired -> state = state.copyOffered()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("AtlasEditor", "save failed: ${e.javaClass.simpleName}")
                state = state.saveFailed(mode)
            }
        }
    }

    runRevert = {
        state = state.startRevert()
        scope.launch {
            try {
                when (val r = saver.revert(photoUri, onRefresh = { latestLibrary() })) {
                    RevertResult.Reverted -> {
                        latestChanged(uri)
                        openEpoch++
                    }
                    is RevertResult.NeedsWriteConsent -> {
                        pendingRevert = true
                        consent.launch(IntentSenderRequest.Builder(r.request).build())
                    }
                    RevertResult.ChangedOutside, RevertResult.NothingToRevert -> state = state.revertFailed()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AtlasEditor", "revert failed: ${e.javaClass.simpleName}")
                state = state.revertFailed()
            }
        }
    }

    runResolve = resolve@{
        val sha = (state.open as? EditorOpen.Interrupted)?.observedSha ?: return@resolve
        state = state.resolvingInterrupted()
        scope.launch {
            try {
                // Only ever after the user chose Finish saving, against the digest recover() showed.
                when (val r = saver.resolveInterruptedWrite(photoUri, sha)) {
                    RecoveryResolution.Resolved -> {
                        latestChanged(uri)
                        latestLibrary()
                        openEpoch++
                    }
                    is RecoveryResolution.NeedsWriteConsent -> {
                        pendingResolve = true
                        consent.launch(IntentSenderRequest.Builder(r.request).build())
                    }
                    // The photo changed again: look again, and ask again with the new state.
                    RecoveryResolution.ChangedAgain -> openEpoch++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AtlasEditor", "resolve failed: ${e.javaClass.simpleName}")
                openEpoch++
            }
        }
    }

    /** A Save as copy that failed and is not retried is an abandoned intent. */
    fun abandonCopy() {
        if ((state.save as? EditorSave.Failed)?.mode == EditorSaveMode.COPY) copyIntents.clear(uri)
    }

    fun back() {
        abandonCopy()
        val (next, close) = state.back()
        state = next
        if (close) latestExit(EditorExit.Cancelled)
    }

    BackHandler(onBack = ::back)

    val actions = remember {
        object : EditorActions {
            override fun cancel() = back()
            override fun undo() { state = state.undo() }
            override fun redo() { state = state.redo() }
            override fun revert() { state = state.askRevert() }
            override fun save() = runSave(EditorSaveMode.IN_PLACE, false)
            override fun saveMenu(open: Boolean) { state = state.openSaveMenu(open) }
            override fun saveCopy() { state = state.saveDismissed(); runSave(EditorSaveMode.COPY, false) }
            override fun compare(on: Boolean) { state = state.compare(on) }
            override fun retryOpen() { openEpoch++ }
            override fun keepEditing() { state = state.dismissDialog() }
            override fun discard() { state = state.dismissDialog(); latestExit(EditorExit.Cancelled) }
            override fun confirmRevert() = runRevert()
            override fun retrySave() {
                val mode = (state.save as? EditorSave.Failed)?.mode ?: EditorSaveMode.IN_PLACE
                state = state.saveDismissed(); runSave(mode, true)
            }
            override fun dismissSave() { abandonCopy(); state = state.saveDismissed() }
            override fun finishInterrupted() = runResolve()
            override fun retryRevert() { state = state.saveDismissed().askRevert() }
        }
    }

    AtlasBarIconsWhile(dark)
    AtlasGalleryTheme(dark = dark) {
        AtlasEditorScreen(
            state, preview, actions,
            // Nothing under the editor (the viewer) may receive its touches.
            modifier = modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                }
            },
            onFirstPixel = {
                if (firstOpen) {
                    firstOpen = false
                    val ms = (SystemClock.elapsedRealtimeNanos() - tapNanos) / 1_000_000
                    Trace.endAsyncSection(TRACE_OPEN, (tapNanos and 0x7fffffff).toInt())
                    Trace.beginSection("first_photo_pixel"); Trace.endSection()
                    EditorOpenTiming.record(ms)
                    Log.i("AtlasEditor", "open_ms=$ms")
                }
            },
        )
    }
}
