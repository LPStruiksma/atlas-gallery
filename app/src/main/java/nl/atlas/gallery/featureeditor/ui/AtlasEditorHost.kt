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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.layout.ContentScale
import nl.atlas.gallery.featureeditor.ui.panels.DecoratePanel
import nl.atlas.gallery.featureeditor.ui.panels.DecorateSticker
import nl.atlas.gallery.featureeditor.overlay.DecorationAssetStore
import nl.atlas.gallery.featureeditor.overlay.StoredSticker
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureeditor.save.RecoveryResolution
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasBarIconsWhile
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import nl.atlas.gallery.featureeditor.render.EditorAssets
import nl.atlas.gallery.featureeditor.render.FilterEditorAssets
import nl.atlas.gallery.featureeditor.render.Lut3D
import nl.atlas.gallery.featureeditor.render.PlacedRaster
import nl.atlas.gallery.featureeditor.engine.OverlayLayer
import nl.atlas.gallery.featurecollections.OwnPhotoWrites
import nl.atlas.gallery.featureeditor.save.EditorSaveResult
import nl.atlas.gallery.featureeditor.save.EditorSaver
import nl.atlas.gallery.featureeditor.save.RevertConfirmation
import nl.atlas.gallery.featureeditor.save.RevertResult
import nl.atlas.gallery.featureeditor.save.SaveMode
import nl.atlas.gallery.featureeditor.tools.ai.AiPatchReadException
import nl.atlas.gallery.featureeditor.tools.ai.AiPatchStore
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
    ownWrites: OwnPhotoWrites? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val saver = remember { EditorSaver(appContext, ownWrites = ownWrites) }
    // EDIT-15 (#916): the verified Atlas looks and the user's saved looks render on the stage and
    // in the export; one lock because PlanRenderer's assets are single-threaded and a preview
    // render can overlap an export.
    // EDIT-16 (#917): sticker layers resolve their pixels from the content-addressed store, in
    // the preview and in the saved photo (PlanRenderer draws every decoration layer).
    val decorationStore = remember { DecorationAssetStore(File(appContext.filesDir, "editor-stickers")) }
    val patches = remember { AiPatchStore(File(appContext.filesDir, "editor-ai-patches")) }
    val filterAssets = remember {
        LockedEditorAssets(decorationStore.withLooks(
            FilterEditorAssets({ appContext.assets.open(it) }, CustomFilterStore(FiltersEnvironment.filtersDirectory(appContext)))))
    }
    var stickers by remember { mutableStateOf<List<StoredSticker>>(emptyList()) }
    var stickerError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(decorationStore) {
        stickers = withContext(Dispatchers.IO) {
            runCatching { decorationStore.ensureAtlasSet() }
                .onFailure { Log.w("AtlasEditor", "Atlas stickers could not be prepared", it) }
                .getOrElse { decorationStore.catalogue() }
        }
    }
    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val entry = withContext(Dispatchers.IO) { importSticker(appContext, decorationStore, picked, stickers.count { !it.atlas } + 1) }
                stickers = listOf(entry) + stickers.filter { it.sha256 != entry.sha256 }
                stickerError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AtlasEditor", "sticker import failed for $picked", e)
                stickerError = "That image could not be made into a sticker"
            }
        }
    }
    val loader = remember { EditorPhotoLoader(appContext, saver, filterAssets) }
    fun renderLoader(recipe: EditRecipe) = EditorPhotoLoader(appContext, saver, patches.forRender(recipe, filterAssets))
    val copyIntents = remember { EditorCopyIntents(File(appContext.noBackupFilesDir, "editor-copy-intents")) }
    val photoUri = remember(uri) { Uri.parse(uri) }
    val latestExit by rememberUpdatedState(onExit)
    val latestLibrary by rememberUpdatedState(onLibraryChanged)
    val latestChanged by rememberUpdatedState(onPhotoChanged)

    var state by remember { mutableStateOf(EditorShellState()) }
    DisposableEffect(patches) {
        onDispose {
            // The composition scope is cancelled on close. Finish cleanup off the UI thread.
            state.history?.let { history ->
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        saver.sweepPatches(patches, history)
                    } catch (e: Exception) {
                        Log.w("AtlasEditor", "AI patch cleanup failed", e)
                    }
                }
            }
        }
    }
    var photo by remember { mutableStateOf<OpenedPhoto?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var openEpoch by remember { mutableIntStateOf(0) }
    // Saveable so a rotation (activity recreation) keeps the edit and any consent round trip:
    // the history as RecipeJson, the pending consent, and whether the open was already timed.
    var firstOpen by rememberSaveable { mutableStateOf(true) }
    var pendingSave by rememberSaveable { mutableStateOf<EditorSaveMode?>(null) }
    var pendingRevert by rememberSaveable { mutableStateOf(false) }
    var pendingResolve by rememberSaveable { mutableStateOf(false) }
    var savedHistory by rememberSaveable(uri) { mutableStateOf<String?>(null) }
    // Consent granted before the recreated editor reopened its snapshot: Save once it is open.
    var saveAfterOpen by rememberSaveable { mutableStateOf<EditorSaveMode?>(null) }
    // Revert of a photo changed outside Atlas: the token the user confirmed (SAVE.md "Revert").
    var revertToken by remember { mutableStateOf<RevertConfirmation?>(null) }
    // SourceChanged: the history to carry onto the reopened version, and the Save it stopped.
    var keepHistory by remember { mutableStateOf<EditHistory?>(null) }
    var changedDuring by remember { mutableStateOf<EditorSaveMode?>(null) }
    // EDIT-15: the open tool and the reference picker survive activity recreation (rotation while
    // the system photo picker is open), so a chosen reference still reaches the Filters panel.
    var savedTool by rememberSaveable { mutableStateOf<String?>(null) }
    val referencePicker = rememberSystemReferencePicker()
    // Unresolved copy request shown to the user: Try again checks it, Stop abandons it.
    var unresolvedCopy by remember { mutableStateOf(false) }

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    val proxyLongEdge = remember(configuration, density) {
        (max(configuration.screenWidthDp, configuration.screenHeightDp) * density).toInt().coerceIn(1024, 2560)
    }

    LaunchedEffect(photoUri, openEpoch) {
        state = state.reopening()
        // A Save as copy that finished while the app was gone: report it, never copy twice.
        val resumed = loader.resumeCopy(photoUri, copyIntents)
        if (resumed is CopyResume.Published) {
            latestLibrary()
            Toast.makeText(context, "Saved as copy", Toast.LENGTH_SHORT).show()
        }
        val keep = keepHistory ?: savedHistory?.let { text ->
            runCatching { RecipeJson.decodeHistory(text) }
                .onFailure { Log.w("AtlasEditor", "saved history unreadable; starting fresh", it) }.getOrNull()
        }
        keepHistory = null
        when (val result = loader.open(photoUri, proxyLongEdge, keep)) {
            is OpenResult.Opened -> {
                photo = result.photo
                preview = result.photo.proxy.asImageBitmap()
                state = state.opened(result.photo.history, result.photo.canRevertFile)
                EditorTool.entries.firstOrNull { it.name == savedTool && state.tool != it }?.let { state = state.selectTool(it) }
                changedDuring?.let { mode -> state = state.saveFailed(mode, SaveProblem.SOURCE_CHANGED) }
                if (resumed is CopyResume.Unresolved) { unresolvedCopy = true; state = state.copyUnresolved() }
                onReady?.invoke { op -> state = state.edit(op) }
            }
            is OpenResult.Failed -> {
                photo = null
                preview = null
                state = state.failedToOpen(result.reason)
                changedDuring = null
            }
        }
    }

    // Re-render only when what the canvas shows changes (an edit, undo, compare).
    val displayed = state.history?.displayed
    LaunchedEffect(photo, displayed) {
        val p = photo ?: return@LaunchedEffect
        val h = state.history ?: return@LaunchedEffect
        try {
            preview = renderLoader(h.displayed).renderPreview(p, h).asImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AtlasEditor", "preview render failed", e)
        }
    }

    LaunchedEffect(state.history) {
        state.history?.let { savedHistory = RecipeJson.encodeHistory(it.setComparing(false)) }
    }

    lateinit var runSave: (EditorSaveMode, Boolean) -> Unit
    lateinit var runRevert: (RevertConfirmation?) -> Unit
    lateinit var runCopyCheck: () -> Unit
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
            saveMode != null && granted && photo == null -> saveAfterOpen = saveMode
            saveMode != null && granted -> { state = state.saveDismissed(); runSave(saveMode, true) }
            saveMode != null -> state = state.saveFailed(saveMode, SaveProblem.CONSENT_DECLINED)
            revert && granted -> { state = state.saveDismissed(); runRevert(revertToken) }
            revert -> state = state.revertFailed()
        }
    }

    runSave = save@{ mode, retry ->
        val p = photo ?: return@save
        changedDuring = null
        val next = state.startSave(mode)
        if (next.save !is EditorSave.Saving) return@save
        state = next
        val recipe = next.history!!.committed
        scope.launch {
            try {
                // One request ID per Save as copy intent, the same one on Retry (SAVE.md).
                val requestId = if (mode == EditorSaveMode.COPY)
                    withContext(Dispatchers.IO) { copyIntents.begin(uri, recipe, retry) } else null
                val image = renderLoader(recipe).export(p, recipe)
                // The snapshot opened before rendering, also after a consent round trip (SAVE.md).
                val result = saver.save(
                    p.source, image, recipe,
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
                    // Another app changed the photo after it opened: reopen and render the new
                    // version (never retry the old image against new bytes); edits carry over.
                    is EditorSaveResult.SourceChanged -> {
                        Log.w("AtlasEditor", "save stopped, source changed: ${result.reason}")
                        keepHistory = state.history?.setComparing(false)
                        changedDuring = mode
                        openEpoch++
                    }
                    // Confirmed deleted: that request is over; Try again is a new copy intent.
                    is EditorSaveResult.CopyGone -> {
                        copyIntents.clear(uri)
                        state = state.saveFailed(mode)
                    }
                    is EditorSaveResult.CopyUnresolved -> {
                        Log.w("AtlasEditor", "copy unresolved: ${result.reason}")
                        unresolvedCopy = true
                        state = state.copyUnresolved()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiPatchReadException) {
                Log.w("AtlasEditor", "Save refused: ${e.message}", e)
                state = state.saveFailed(mode)
            } catch (e: Throwable) {
                Log.w("AtlasEditor", "save failed", e)
                state = state.saveFailed(mode)
            }
        }
    }

    LaunchedEffect(state.open, saveAfterOpen) {
        val mode = saveAfterOpen ?: return@LaunchedEffect
        if (state.open != EditorOpen.Ready) return@LaunchedEffect
        saveAfterOpen = null
        state = state.saveDismissed()
        runSave(mode, true)
    }

    runRevert = { token ->
        state = state.startRevert()
        scope.launch {
            try {
                when (val r = saver.revert(photoUri, confirmation = token, onRefresh = { latestLibrary() })) {
                    RevertResult.Reverted -> {
                        revertToken = null
                        latestChanged(uri)
                        openEpoch++
                    }
                    is RevertResult.NeedsWriteConsent -> {
                        revertToken = token
                        pendingRevert = true
                        consent.launch(IntentSenderRequest.Builder(r.request).build())
                    }
                    // Changed outside Atlas since the Save: ask, bound to exactly this version.
                    // No token (the photo's identity changed) means Revert can't apply.
                    is RevertResult.ChangedOutside -> {
                        revertToken = r.confirmation
                        state = if (r.confirmation != null) state.askRevertChangedOutside() else state.revertFailed()
                    }
                    RevertResult.NothingToRevert -> state = state.revertFailed()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AtlasEditor", "revert failed", e)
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
                Log.w("AtlasEditor", "resolve failed", e)
                openEpoch++
            }
        }
    }

    // Try again on an unresolved copy re-checks the SAME request; it never starts a new copy.
    runCopyCheck = {
        state = state.saveDismissed()
        scope.launch {
            when (val r = loader.resumeCopy(photoUri, copyIntents)) {
                is CopyResume.Published -> {
                    unresolvedCopy = false
                    latestLibrary()
                    latestExit(EditorExit.SavedCopy(r.copyUri.toString()))
                }
                is CopyResume.Unresolved -> state = state.copyUnresolved()
                CopyResume.None -> unresolvedCopy = false
            }
        }
    }

    /**
     * A Save as copy that failed and is not retried is an abandoned intent. An unresolved one is
     * abandoned explicitly through EDIT-3, which keeps its request reserved (SAVE.md).
     */
    fun abandonCopy() {
        if (unresolvedCopy) {
            unresolvedCopy = false
            val id = copyIntents.pending(uri)?.requestId
            if (id != null) scope.launch {
                runCatching { saver.abandonUnresolvedCopy(photoUri, id) }
                    .onFailure { Log.w("AtlasEditor", "abandon copy failed", it) }
                copyIntents.clear(uri)
            }
            return
        }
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
            override fun confirmRevert() = runRevert(null)
            override fun confirmRevertChangedOutside() { state = state.dismissDialog(); runRevert(revertToken) }
            override fun retrySave() {
                if (state.save == EditorSave.CopyUnresolved) return runCopyCheck()
                val mode = (state.save as? EditorSave.Failed)?.mode ?: EditorSaveMode.IN_PLACE
                state = state.saveDismissed(); runSave(mode, true)
            }
            override fun dismissSave() { abandonCopy(); state = state.saveDismissed() }
            override fun finishInterrupted() = runResolve()
            override fun retryRevert() { state = state.saveDismissed().askRevert() }
            override fun selectTool(tool: EditorTool) {
                state = state.selectTool(tool)
                savedTool = state.tool?.name
            }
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
            toolPanel = { tool ->
                val h = state.history
                when (tool) {
                    EditorTool.FILTERS -> if (h != null) FiltersPanelHost(
                        history = h, photo = photo?.proxy, enabled = !state.isBusy,
                        commit = { op -> state = state.edit(op) },
                        preview = { op -> state = state.previewEdit(op) },
                        commitPending = { state = state.commitEdit() },
                        picker = referencePicker,
                    )
                    EditorTool.DECORATE -> if (h != null) DecoratePanel(
                        history = h,
                        onEdit = { ops -> state = state.editAll(ops) },
                        onPreview = { op -> state = if (op == null) state.cancelEdit() else state.previewEdit(op) },
                        stickers = stickers.map { DecorateSticker(it.sha256, it.label, it.aspect) },
                        onImportSticker = {
                            stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        error = stickerError,
                        onDismissError = { stickerError = null },
                    ) {
                        preview?.let { Image(it, "Photo being decorated", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    }
                    else -> Unit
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

/** Serialises an [EditorAssets] that keeps per-instance caches across the preview and export threads. */
internal class LockedEditorAssets(private val inner: EditorAssets) : EditorAssets {
    override fun bitmap(contentHash: String): android.graphics.Bitmap? = synchronized(this) { inner.bitmap(contentHash) }
    override fun lut(lutId: String, lutHash: String?): Lut3D? = synchronized(this) { inner.lut(lutId, lutHash) }
    override fun overlay(layer: OverlayLayer, sourceWidth: Int, sourceHeight: Int): PlacedRaster? =
        synchronized(this) { inner.overlay(layer, sourceWidth, sourceHeight) }
}

/**
 * EDIT-16: the user's picked image as a sticker: decoded upright, at most 1024 px on its long
 * edge (keeps transparency), stored by SHA-256 and listed first in the Sticker tool.
 */
internal fun importSticker(context: android.content.Context, store: DecorationAssetStore, uri: Uri, n: Int): StoredSticker {
    val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        val long = max(info.size.width, info.size.height)
        if (long > 1024) {
            val k = 1024.0 / long
            decoder.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
    }
    return try { store.addUserSticker(bitmap, "Your image $n") } finally { bitmap.recycle() }
}
