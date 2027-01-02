package nl.atlas.gallery

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import nl.atlas.gallery.featureeditor.ui.AtlasEditorHost
import nl.atlas.gallery.featureeditor.ui.EditorExit
import nl.atlas.gallery.featureeditor.ui.editorOpenStart
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.snapFlingBehavior
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.MediaStore
import androidx.compose.runtime.saveable.rememberSaveable
import nl.atlas.gallery.featurenotes.PhotoMemoryField
import nl.atlas.gallery.featurenotes.PhotoMemorySlot
import android.os.Build
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import nl.atlas.gallery.featureorganization.MediaAction
import nl.atlas.gallery.featureorganization.MediaActionContext
import nl.atlas.gallery.featureorganization.MediaActionKind
import nl.atlas.gallery.featureorganization.MediaActionPlace
import nl.atlas.gallery.featureorganization.mediaActionSet
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuremedia.AnimatedViewerImage
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.AnimatedPlayToggle
import nl.atlas.gallery.featuremedia.rememberAnimatedViewerState
import nl.atlas.gallery.featuremedia.AnimatedImageBadge
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.isAnimatedMedia
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.request.CachePolicy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import nl.atlas.gallery.featureplaces.SameSpotResult
import nl.atlas.gallery.featureplaces.sameSpotQuietly
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import coil3.request.crossfade
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.paneTitle
import kotlin.math.roundToInt
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import nl.atlas.gallery.featuredesign.LocalAtlasPhoneDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach

/**
 * Filmstrip gestures are the primary navigation mechanism here.
 * LazyRow renders only nearby thumbnails. While the user drags it, the pager
 * jumps (without animation) to the thumbnail nearest the center highlight.
 * A main-image swipe likewise re-centers the thumbnail strip.
 * No full-resolution decoding is requested while actively scrubbing.
 */
/**
 * The viewer owns navigation state only for ONE exact ordered media snapshot.
 * Reusing an existing PagerState for a new (possibly smaller or reordered)
 * list can retain an obsolete index and even index past the new list's end.
 * Re-key the entire viewer subtree on the immutable album-list reference,
 * not on expensive structural equality or a filename which may move.
 */
@androidx.compose.runtime.NonSkippableComposable
@Composable
internal fun GalleryViewer(
    items: List<MediaRecord>, startUri: String,
    timingProbe: ViewerTimingProbe? = null,
    onEdit: ((MediaRecord) -> Boolean)? = null,
    onAiEdit: ((MediaRecord) -> Unit)? = null,
    onPrint: ((MediaRecord) -> Unit)? = null,
    // Optional immutable catalogue-scoped return anchor. Keep onBack LAST
    // so all existing GalleryViewer(items, uri) { ... } callers retain meaning.
    onExitSettledUri: ((String) -> Unit)? = null,
    // VS-F2b (#468): search-by-face hooks. [faceSearch] answers (off main)
    // whether a photo has indexed faces; only then "Find this person" shows.
    faceSearch: ViewerFaceSearch? = null,
    // Matched face boxes per URI, drawn over the photo (search results only).
    faceHighlights: Map<String, List<IndexedFaceBox>> = emptyMap(),
    // VS-S2b (#468): "Find similar" from any photo or video frame; null hides it.
    findSimilar: ViewerFindSimilar? = null,
    // Where each video starts playing (Find similar opens a hit at its moment).
    videoStartPositions: Map<String, Long> = emptyMap(),
    // #509: called after Android's Trash dialog confirmed this item; the host
    // drops it from the list and moves to a neighbour. Null hides Delete.
    onTrashed: ((MediaRecord) -> Unit)? = null,
    // #553: the People row in swipe-up Details; null hides it.
    photoPeople: ViewerPhotoPeople? = null,
    // IDS-11 (#478): "Swap person" under AI Edit in the ⋮ menu; null hides it.
    swapPerson: ViewerSwapPerson? = null,
    // BENCH-2 (#573): who handed us these items. EXTERNAL/SECURE hide every
    // library or write action; SECURE also drops Details (lock-screen review).
    access: ViewerAccess = ViewerAccess.LIBRARY,
    // HIDE-1 (#585): More → Hide (or Unhide when [hiddenMode]); null hides it.
    // Only a stored key changes; the file is never touched. Library access only.
    onHideToggle: ((MediaRecord) -> Unit)? = null,
    hiddenMode: Boolean = false,
    motionProbe: ViewerFilmstripMotionProbe? = null,
    onPrepareSettledUri: ((String) -> Unit)? = null,
    returnRevealUri: () -> String? = { null },
    onCommitGestureFrame: ((String, Rect?) -> Unit)? = null,
    /** VIEW-R4 (#2310): true while the photo is dragged or pinched toward the grid, or springs back. */
    onExitDrag: ((Boolean) -> Unit)? = null,
    onViewerTimingUpdated: (() -> Unit)? = null,
    onFocusedUriChanged: ((String) -> Unit)? = null,
    onOpenDetailsFolder: ((MediaRecord) -> Unit)? = null,
    /** #1653 rev 2: the Details date headline opens that day (library viewers only). */
    onOpenDetailsDay: ((MediaRecord) -> Unit)? = null,
    onFileRenamed: ((MediaRecord, String) -> Unit)? = null,
    /** SAME-SPOT (#1774): earlier visits at this photo's spot; null hides it. */
    sameSpot: ViewerSameSpot? = null,
    /** SAME-SPOT (#1774): a quiet two-line label beside Back ("Same spot", "August 2019"). */
    topLabel: ((MediaRecord) -> Pair<String, String>?)? = null,
    /** TIPS-1 (#1650): a real, completed viewer gesture; the tip store never infers one. */
    onGesturePerformed: ((GestureTips.Kind) -> Unit)? = null,
    /** TIPS-1 (#1650): the contextual tip, drawn above the viewer's action slab while the chrome shows. */
    tipOverlay: (@Composable (Modifier) -> Unit)? = null,
    // ROT-1 (#1192): video positions and play intent kept across a rotation.
    rotationPlayback: ViewerRotationPlayback? = null,
    /** ORG-2 (#1568): More → Add to album and Details "In albums"; null hides both. */
    albums: ViewerAlbums? = null,
    // EDIT-4 (#634): Atlas Editor saved a copy or changed a photo; the host rescans.
    onLibraryChanged: (() -> Unit)? = null,
    // VIDEO-AUTO (#1652): Settings → "Play videos automatically"; null keeps tap-to-play.
    videoAutoplay: ViewerVideoAutoplay? = null,
    /** Recreated MainActivity's retained Details sheet, never a saved-instance state. */
    restoredDetailsOpen: Boolean = false,
    onDetailsOpenChanged: ((Boolean) -> Unit)? = null,
    /** DESIGN-8 (#142): photos open in portrait with their details sheet under them. */
    sheetFirst: Boolean = false,
    /** DESIGN-8 (#142): where the host puts its messages; this viewer keeps it off its sheet and slab. */
    messageArea: ViewerMessageArea? = null,
    onBack: () -> Unit
) {
    // A new immutable album OR an explicit different requested entry URI
    // must start a fresh pager. Routine thumbnail navigation changes neither.
    // Favourite results outlive a remount (a Trash rebuilds the list), keyed by URI,
    // until the next library refresh brings fresh isFavorite values.
    val favouriteOverrides = remember { mutableStateMapOf<String, Boolean>() }
    // VIDEO-AUTO (#1652): the last settled page, kept across an Activity
    // recreation by every host (main, Details-layer and external viewers), so a
    // restored viewer never treats its entry page as a new autoplay activation.
    // An index, never a content URI, enters saved state.
    val autoplayActivatedPage = rememberSaveable { mutableIntStateOf(VIEWER_NO_AUTOPLAY_PAGE) }
    // DESIGN-8 (#142): whether photos show their sheet, as the user last left it; kept
    // from photo to photo, across a video, a remount (Trash) and a rotation.
    val landscapeEntry = LocalWindowInfo.current.containerSize.let { it.width > it.height }
    val photoSheet = rememberSaveable { mutableStateOf(sheetFirst && !landscapeEntry) }
    // VIDEO-1 (#580): the chosen speed of the one video it belongs to, also across a rotation.
    val storedSpeed = rememberSaveable { mutableStateOf(ViewerSpeedMemory.NONE) }
    val videoSpeed = remember(storedSpeed) { ViewerSpeedMemory(storedSpeed) }
    // The restored state belongs to the item this viewer came back on. After Trash or Hide
    // its neighbour starts by its own rule: a video full screen, a photo as the user left photos.
    val restoredSource = remember { CatalogSourceKey(items) }
    val messagePlace = messageArea?.place()
    // NOTE-1 (#2414): this viewer, also when the library is read again or the phone is turned.
    val memoryPlace = rememberSaveable { kotlin.random.Random.nextInt() }
    key(CatalogSourceKey(items), startUri) {
        GalleryViewerSnapshot(items, startUri, timingProbe, onEdit, onAiEdit, onPrint, onExitSettledUri,
            faceSearch, faceHighlights, findSimilar, videoStartPositions, onTrashed,
            favouriteOverrides, photoPeople, swapPerson, access, onHideToggle, hiddenMode, motionProbe,
            onPrepareSettledUri, returnRevealUri, onCommitGestureFrame, onExitDrag, onViewerTimingUpdated,
            onFocusedUriChanged, onOpenDetailsFolder, onOpenDetailsDay, onFileRenamed, sameSpot, topLabel,
            rotationPlayback, albums, onLibraryChanged, videoAutoplay, autoplayActivatedPage, onGesturePerformed, tipOverlay,
            restoredDetailsOpen && restoredSource == CatalogSourceKey(items), onDetailsOpenChanged, photoSheet,
            messagePlace, videoSpeed, memoryPlace, onBack)
    }
}

@OptIn(ExperimentalLayoutApi::class) // systemBarsIgnoringVisibility
@androidx.compose.runtime.NonSkippableComposable
@Composable
private fun GalleryViewerSnapshot(
    items: List<MediaRecord>, startUri: String,
    timingProbe: ViewerTimingProbe?,
    onEdit: ((MediaRecord) -> Boolean)?,
    onAiEdit: ((MediaRecord) -> Unit)?,
    onPrint: ((MediaRecord) -> Unit)?,
    onExitSettledUri: ((String) -> Unit)?,
    faceSearch: ViewerFaceSearch?,
    faceHighlights: Map<String, List<IndexedFaceBox>>,
    findSimilar: ViewerFindSimilar?,
    videoStartPositions: Map<String, Long>,
    onTrashed: ((MediaRecord) -> Unit)?,
    favouriteOverrides: MutableMap<String, Boolean>,
    photoPeople: ViewerPhotoPeople?,
    swapPerson: ViewerSwapPerson?,
    access: ViewerAccess,
    onHideToggle: ((MediaRecord) -> Unit)?,
    hiddenMode: Boolean,
    motionProbe: ViewerFilmstripMotionProbe?,
    onPrepareSettledUri: ((String) -> Unit)?,
    returnRevealUri: () -> String?,
    onCommitGestureFrame: ((String, Rect?) -> Unit)?,
    onExitDrag: ((Boolean) -> Unit)?,
    onViewerTimingUpdated: (() -> Unit)?,
    onFocusedUriChanged: ((String) -> Unit)?,
    onOpenDetailsFolder: ((MediaRecord) -> Unit)?,
    onOpenDetailsDay: ((MediaRecord) -> Unit)?,
    onFileRenamed: ((MediaRecord, String) -> Unit)?,
    sameSpot: ViewerSameSpot?,
    topLabel: ((MediaRecord) -> Pair<String, String>?)?,
    rotationPlayback: ViewerRotationPlayback?,
    albums: ViewerAlbums?,
    onLibraryChanged: (() -> Unit)?,
    videoAutoplay: ViewerVideoAutoplay?,
    autoplayActivatedPage: MutableIntState,
    onGesturePerformed: ((GestureTips.Kind) -> Unit)?,
    tipOverlay: (@Composable (Modifier) -> Unit)?,
    restoredDetailsOpen: Boolean,
    onDetailsOpenChanged: ((Boolean) -> Unit)?,
    photoSheet: MutableState<Boolean>,
    messagePlace: MutableState<(() -> PaddingValues)?>?,
    videoSpeed: ViewerSpeedMemory,
    memoryPlace: Int,
    onBack: () -> Unit
) {
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    // Entry URI lookup is O(150k) on late/missing items. Do it exactly
    // once per catalogue reference and requested URI, never on recomposition.
    // The enclosing viewer is already rekeyed by these same inputs.
    val entry = remember(CatalogSourceKey(items), startUri) {
        ViewerInitialPageSnapshot(items, startUri)
    }
    val start = entry.initialPage
    val pagerState = rememberPagerState(initialPage = start, pageCount = { items.size })
    val latestExitCallback by rememberUpdatedState(onExitSettledUri)
    val latestFocusCallback by rememberUpdatedState(onFocusedUriChanged)
    val latestBackCallback by rememberUpdatedState(onBack)
    val latestFaceSearch by rememberUpdatedState(faceSearch)
    // Catalog generations compare by reference: rememberUpdatedState uses
    // structural equality and would traverse (or throw on) a large list.
    val latestItemsState = remember { mutableStateOf(items, referentialEqualityPolicy()) }
    SideEffect { latestItemsState.value = items }
    val latestPagerState by rememberUpdatedState(pagerState)
    // Only the last settled photo is a safe return anchor. Stale intermediate
    // filmstrip/pager frames must not yank the underlying grid to a wrong URI.
    fun returnToGallery() {
        val settled = pagerState.settledPage.coerceIn(items.indices)
        latestExitCallback?.invoke(items[settled].uri)
        latestBackCallback()
    }
    // Toolbar and Android Back must execute the SAME callback, even when
    // immersive chrome is hidden. No upstream Activity code modified.
    // NOTE-1 (#2414): while a memory is typed, Back first leaves the field.
    val memories = albums?.memories?.takeIf { access == ViewerAccess.LIBRARY }
    fun typedMemory() = memories?.draft?.takeIf { typed ->
        items.getOrNull(pagerState.currentPage)?.let { typed.isOf(it, memoryPlace) } == true }
    BackHandler(onBack = { typedMemory()?.let { memories?.finish(it) } ?: returnToGallery() })
    val stripState = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var editorReturn by remember { mutableStateOf(EditorReturnState.forNewViewer()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                editorReturn = editorReturn.resumed()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    // #509 feel (Lukas 2026-11-10 00:39Z: Samsung's scrub "has weight"):
    // Samsung flings its strip as a plain RecyclerView (velocity x1.0)
    // with a linear snap at the end. Same here: the full
    // platform spline decay carries the momentum, then a soft, critically
    // damped settle onto the centre tile instead of a quick snap.
    val stripDecay = rememberSplineBasedDecay<Float>()
    val snapFling = remember(stripState, stripDecay) {
        snapFlingBehavior(
            SnapLayoutInfoProvider(stripState, SnapPosition.Center),
            stripDecay,
            AtlasMotion.elasticSnap()
        )
    }
    // BRAND-L4: a uniform 48 dp item stride keeps the pager->strip fraction
    // maths exact; the current item is marked by its 2 dp ring.
    val stripStridePx = with(LocalDensity.current) { STRIP_ITEM_WIDTH.roundToPx() }
    val videoPositions = remember(CatalogSourceKey(items)) {
        rotationPlayback?.positions ?: ViewerPlaybackPositions()
    }
    // The playing video's live position, read on main when "Find similar" is tapped.
    val livePlayback = remember(CatalogSourceKey(items)) { HashMap<String, () -> Long>() }
    val videoTimingProbe = LocalViewerVideoTimingProbe.current
    // PERF-VIDEO-1 (#1223): one lazy ExoPlayer for the viewer's lifetime, built
    // off composition on first settled video landing and released on close or ON_STOP.
    // VIDEO-V2 (#961): links the bound player to the filmstrip scrubber.
    val videoScrubBridge = remember(CatalogSourceKey(items)) { ViewerVideoScrubBridge() }
    val latestGesturePerformed by rememberUpdatedState(onGesturePerformed)
    SideEffect {
        videoScrubBridge.onScrubMoved = { latestGesturePerformed?.invoke(GestureTips.Kind.VIDEO_SCRUB) }
    }
    val userEdits = LocalUserEdits.current
    var frameSaveBusy by remember { mutableStateOf(false) }
    // VIDEO-V3 (#961): Save frame. Off main; the full reason on failure.
    fun saveVideoFrame(media: MediaRecord, positionMs: Long) {
        if (frameSaveBusy) return
        frameSaveBusy = true
        userEdits.submit("Save video frame", {
            saveViewerVideoFrame(context.applicationContext, media, positionMs)
        }, completed = { result ->
            frameSaveBusy = false
            val text = when (result) {
                is ViewerSavedFrame.Saved ->
                    "Frame saved · ${result.width} × ${result.height}"
                is ViewerSavedFrame.Failed -> {
                    android.util.Log.w("AtlasVideoFrameSave",
                        "save frame at $positionMs ms failed: ${result.reason()}", result.error)
                    "Couldn't save the frame: ${result.reason()}"
                }
            }
            // The viewer draws above the scaffold's result host, so a Toast is the only message visible here (and after Back).
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }, failed = { frameSaveBusy = false })

    }
    val videoPlayerFactory = LocalViewerExoPlayerFactory.current
    // #583: the clip inside a motion photo plays in the same one player.
    val motionSource = remember { ViewerMotionSource() }
    val videoPlayerHost = remember(CatalogSourceKey(items)) {
        createAndroidViewerVideoPlayerHost(context.applicationContext, videoTimingProbe, videoPlayerFactory, motionSource)
    }
    val pickerPause = rememberViewerPickerPause(albums?.folders, videoPlayerHost)
    DisposableEffect(videoPlayerHost, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && rotationPlayback != null) {
                // ROT-1: remember whether the focused video was playing before the pause.
                val focused = latestItemsState.value
                    .getOrNull(latestPagerState.currentPage)?.takeIf { it.isVideo }
                rotationPlayback.pausedPlayingUri =
                    if (focused != null && (videoPlayerHost.isPlayRequested() || pickerPause.waiting)) focused.uri else null
            }
            if (viewerVideoMustPause(event)) {
                videoPlayerHost.pauseIfActive()
            }
            if (event == Lifecycle.Event.ON_STOP) {
                videoPlayerHost.releaseForBackground()
            } else if (event == Lifecycle.Event.ON_START) {
                videoPlayerHost.onForeground()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        if (!lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            videoPlayerHost.releaseForBackground()
        }
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            videoPlayerHost.release()
        }
    }
    val latestFindSimilar by rememberUpdatedState(findSimilar)
    // Count concurrent programmatic LazyRow scrolls instead of letting a
    // canceled effect's finally clear a still-active sibling's Boolean.
    var controlledScrollDepth by remember { mutableIntStateOf(0) }
    // Gesture callbacks read the holder directly; composition observes only
    // whether the pager is allowed to scroll, not every pinch-frame scale.
    val currentZoom = remember { mutableFloatStateOf(1f) }
    // VIDEO-1 (#580): speed, 2x while held, ten seconds back or on, and zoom of a video.
    val videoControls = remember(CatalogSourceKey(items)) {
        ViewerVideoControls(videoSpeed) { currentZoom.floatValue = it }
    }
    val videoMore = rememberViewerVideoMore()
    // VIDEO-AUTO (#1652): each new settled page is one activation; an armed
    // video page starts once its player has loaded, then is disarmed. Closing
    // Details or returning from the background is not a new activation.
    var videoAutoplayPage by remember(CatalogSourceKey(items)) {
        mutableIntStateOf(VIEWER_NO_AUTOPLAY_PAGE)
    }
    val latestVideoAutoplay by rememberUpdatedState(videoAutoplay)
    LaunchedEffect(pagerState) {
        val rotationRestored = rotationPlayback?.takeRestoredEntry() == true
        val restoredEntry = rotationRestored ||
            autoplayActivatedPage.intValue != VIEWER_NO_AUTOPLAY_PAGE
        var previousSettled = VIEWER_NO_AUTOPLAY_PAGE
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val newActivation = page != previousSettled
            videoAutoplayPage = viewerVideoAutoplayArm(previousSettled, page, videoAutoplayPage,
                enabled = newActivation && latestVideoAutoplay?.enabled() == true &&
                    latestItemsState.value.getOrNull(page)?.isVideo == true,
                access = access, restoredEntry = restoredEntry)
            previousSettled = page
            autoplayActivatedPage.intValue = page
        }
    }
    val zoomAllowsPaging by remember { derivedStateOf { currentZoom.floatValue <= 1.01f } }
    val bodyProbe = LocalViewerBodyRecompositionProbe.current
    // Test-only legacy arm restores the old composition subscription on the same head.
    val rawZoomForProbe = if (bodyProbe?.observeRawZoom == true) currentZoom.floatValue else null
    if (bodyProbe != null) SideEffect { bodyProbe.onComposed(rawZoomForProbe) }
    // One cancelable explicit selection channel, with a source flag so a
    // thumbnail tap eases only the strip; scrub/edge selections stay instant.
    // A new immutable album snapshot resets it.
    var selectionRequest by remember(CatalogSourceKey(items)) {
        mutableStateOf<ViewerJumpIntent?>(null)
    }
    // Keep a generation even when touch-down clears the active request.
    // Otherwise two same-index taps separated by a fast cancel could become
    // structurally equal and be conflated by snapshotFlow.
    var lastIssuedSelection by remember(CatalogSourceKey(items)) {
        mutableStateOf<ViewerJumpIntent?>(null)
    }
    fun requestViewerSelection(index: Int, origin: ViewerJumpOrigin = ViewerJumpOrigin.DIRECT) {
        val intent = nextViewerJumpIntent(lastIssuedSelection, index, items.size, origin)
        lastIssuedSelection = intent
        selectionRequest = intent
    }
    // Track only the last *settled* preview focus, not every intermediate
    // scrub position. Directional prefetch remains useful after a long jump.
    var lastPrefetchFocus by remember(CatalogSourceKey(items)) { mutableIntStateOf(start) }
    // A single tap on a photo hides all chrome (and the system bars), without
    // changing the selected item, pager, zoom or the caller's Back stack.
    // BENCH-1 (#572): which photo revisions' 2400 px base decoded with an
    // Ultra HDR gain map (viewerHdrFactKey), as reported by their own page.
    // An editor return is a new revision, so an old fact never carries over.
    val gainmapFacts = remember { mutableStateMapOf<String, Boolean>() }
    var chromeVisible by remember { mutableStateOf(true) }
    // DESIGN-8 (#142): the details sheet is a state of the viewer, not a layer above it.
    // detailsOpen: the user is in it (settled or settling open); it gates provider reads
    // and video playback. detailsShown: the one details surface is on screen (from the
    // first pixel of a drag until it is fully hidden). detailsProgress: 0 hidden .. 1 open,
    // written by the finger or the settle spring and read only in layout/draw lambdas.
    var detailsOpen by remember {
        mutableStateOf(access.details && (restoredDetailsOpen || photoSheet.value && !items[start].isVideo))
    }
    var detailsShown by remember { mutableStateOf(detailsOpen) }
    val detailsProgress = remember { mutableFloatStateOf(if (detailsOpen) 1f else 0f) }
    var detailsJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LaunchedEffect(Unit) { onDetailsOpenChanged?.invoke(detailsOpen) }
    var moreOpen by remember { mutableStateOf(false) }
    // How far media-side controls (play, error, tip) keep from the safe bottom edge:
    // the measured height of the strip and slab, which grows with the text size.
    var chromeHeight by remember { mutableStateOf(148.dp) }
    val bottomClearance = chromeHeight + 16.dp
    // SHARE-1BC (#1127): counts More opens so B/C eligibility is re-read on each
    // open; the error (if any) of the last B/C activation, shown over the same item.
    var moreOpens by remember { mutableIntStateOf(0) }
    // #580: a video shows More as a sheet, with the rows that were left out of the slab then.
    var moreLimit by remember { mutableIntStateOf(4) }
    val videoSheet = moreOpen && !detailsOpen && items[pagerState.currentPage.coerceIn(items.indices)].isVideo
    /** The sheet and a held 2x take the controls away; neither touches [chromeVisible] or the system bars. */
    val controlsShown = chromeVisible && !videoSheet && !videoControls.held
    val chromeExit = if (videoControls.held) VIDEO_HOLD_EXIT else CHROME_EXIT
    var imageActionError by rememberSaveable { mutableStateOf<ViewerImageActionError?>(null) }
    val moreFocus = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    // The More menu keeps 8 dp / 48 dp from this safe window (insets counted once).
    val safeInsets = WindowInsets.safeDrawing
    val windowSize = LocalWindowInfo.current.containerSize
    val safeDensity = LocalDensity.current
    val safeDirection = LocalLayoutDirection.current
    val safeWindow = IntRect(safeInsets.getLeft(safeDensity, safeDirection), safeInsets.getTop(safeDensity),
        windowSize.width - safeInsets.getRight(safeDensity, safeDirection),
        windowSize.height - safeInsets.getBottom(safeDensity))
    imageActionError?.let { error ->
        ViewerImageActionErrorDialog(error) { imageActionError = null }
    }
    // EDIT-4 (#634): the photo open in Atlas Editor (drawn over the viewer) and its tap time.
    // Saveable: a rotation or other activity recreation keeps the editor open (#2000 review).
    var atlasEditorUri by rememberSaveable { mutableStateOf<String?>(null) }
    var atlasEditorTapNs by rememberSaveable { mutableLongStateOf(0L) }
    // Pending consent requests survive activity recreation while Android's dialog is open.
    var pendingFavouriteUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFavouriteValue by rememberSaveable { mutableStateOf(false) }
    val favouriteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = pendingFavouriteUri
        pendingFavouriteUri = null
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null)
            favouriteOverrides[uri] = pendingFavouriteValue
    }
    val renameController = rememberViewerFileRename(items, access, onFileRenamed?.let { renamed -> { file, name ->
        albums?.folders?.onRenamed(file, name)
        renamed(file, name)
    } })

    val mediaManagement = currentMediaManagement()
    var pendingTrashUri by rememberSaveable { mutableStateOf<String?>(null) }
    val latestTrashed by rememberUpdatedState(onTrashed)
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = pendingTrashUri
        pendingTrashUri = null
        val gone = uri?.let { u -> items.firstOrNull { it.uri == u } }
        // Without Android's question nobody chose No: then say that the photo stayed.
        if (result.resultCode == android.app.Activity.RESULT_OK && gone != null) {
            mediaManagement.nextPhotoShown()
            latestTrashed?.invoke(gone)
        } else mediaManagement.refusal(result.resultCode)?.let {
            Toast.makeText(context, "Not moved to Trash. $it.", Toast.LENGTH_LONG).show()
        }
    }

    // #509 scrub sync. While the user drags/flings the filmstrip the pager is
    // NOT moved page by page (that lagged several photos behind on a fast
    // scrub and then jumped on release). Instead a lightweight overlay shows
    // the item under the strip's centre on every frame, from the strip's own
    // already-decoded thumbnail, sharpening once the finger pauses. On release
    // the pager lands on that same item once, and the overlay is held until
    // it has, so neither the strip nor the photo jumps.
    val liveScrubCentre by remember(CatalogSourceKey(items)) {
        derivedStateOf {
            if (!stripState.isScrollInProgress || isViewerScrollOwned(controlledScrollDepth)) null
            else viewerStripCentreIndex(stripState)?.takeIf { it in items.indices }
        }
    }
    var heldScrubIndex by remember(CatalogSourceKey(items)) { mutableStateOf<Int?>(null) }
    LaunchedEffect(CatalogSourceKey(items)) {
        snapshotFlow { liveScrubCentre }.collect { if (it != null) heldScrubIndex = it }
    }
    // Read ONLY inside small scopes (overlay, tiles, semantics). Reading them
    // here would recompose the whole viewer, pager included, on every scrub
    // frame, which is what made the strip feel weightless and jittery.
    val scrubOverlayState = remember(CatalogSourceKey(items)) {
        derivedStateOf {
            viewerScrubOverlayIndex(liveScrubCentre, heldScrubIndex,
                pagerState.currentPage, pagerState.isScrollInProgress)
        }
    }
    LaunchedEffect(CatalogSourceKey(items)) {
        snapshotFlow { Pair(scrubOverlayState.value, liveScrubCentre == null) }
            .collectLatest { (overlay, released) ->
                if (overlay == null && heldScrubIndex != null) heldScrubIndex = null
                // Safety net: never leave a stale overlay over a page that can't land.
                if (overlay != null && released) {
                    delay(1_000)
                    heldScrubIndex = null
                }
            }
    }
    // The item the user is looking at: the scrub target while scrubbing.
    val displayedIndexState = remember(CatalogSourceKey(items)) {
        derivedStateOf { (scrubOverlayState.value ?: pagerState.currentPage).coerceIn(items.indices) }
    }
    // A light tick each time a new photo reaches the centre during a scrub,
    // like Samsung's filmstrip.
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(CatalogSourceKey(items)) {
        var previousCentre: Int? = null
        snapshotFlow { liveScrubCentre }.collect { centre ->
            if (centre != null && viewerShouldTickScrub(previousCentre, centre)) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
            previousCentre = centre
        }
    }

    // One cancelable explicit navigation consumer. Null signals are retained
    // to cancel obsolete selection if a newer filmstrip swipe starts, rather
    // than leaving an old tap job running after that gesture.
    LaunchedEffect(pagerState, stripState, CatalogSourceKey(items), stripStridePx) {
        snapshotFlow { selectionRequest }.collectLatest { request ->
            if (request == null || request.index !in items.indices)
                return@collectLatest
            controlledScrollDepth = acquireViewerScrollLease(controlledScrollDepth)
            try {
                // The photo/selected semantics land first. Only the strip moves
                // through frames; never animate through intervening photos.
                if (pagerState.currentPage != request.index) {
                    timingProbe?.selectionRequested(request.index)
                    pagerState.scrollToPage(request.index)
                }
                val from = ViewerStripPosition(
                    stripState.firstVisibleItemIndex, stripState.firstVisibleItemScrollOffset)
                if (viewerShouldEaseStripJump(request.origin,
                        AtlasMotion.animationsDisabled(context), from, request.index)) {
                    // A second tap cancels collectLatest, then reads the actually
                    // rendered position. requestScrollToItem is measure-safe and O(1):
                    // no per-frame pager recomposition or intermediate image decode.
                    animate(0f, 1f, animationSpec = AtlasMotion.rigid(
                        AtlasMotion.FILMSTRIP_TAP_MS, AtlasMotion.FilmstripTapEase
                    )) { fraction, _ ->
                        val frame = viewerTapStripFrame(from, request.index,
                            fraction, items.size, stripStridePx)
                        stripState.requestScrollToItem(frame.index, frame.scrollOffsetPx)
                        motionProbe?.stripFrame()
                    }
                }
                // A final exact alignment is harmless after the t=260 ms frame.
                // Direct scrub/edge requests, and remove-animations, only take this path.
                // A strip the sheet has kept off screen so far has no layout to wait for.
                if (stripState.layoutInfo.totalItemsCount == 0) stripState.requestScrollToItem(request.index)
                else stripState.scrollToItem(request.index)
            } finally {
                controlledScrollDepth = releaseViewerScrollLease(controlledScrollDepth)
                // A finished tap must not suppress subsequent pager-driven strip motion.
                // Cancellation of an older request cannot clear a newer one.
                if (selectionRequest == request) selectionRequest = null
            }
        }
    }
    LaunchedEffect(stripState, CatalogSourceKey(items)) {
        snapshotFlow {
            stripState.isScrollInProgress && !isViewerScrollOwned(controlledScrollDepth)
        }.distinctUntilChanged().collect { userScrubbing ->
            if (userScrubbing) selectionRequest = null
        }
    }

    // Continuous pager -> strip coupling. The strip tracks fractional pager
    // motion, but NEVER forcibly re-centres an idle strip: doing so would
    // overwrite a user's newly finished filmstrip fling before its final
    // centered-thumbnail commit. Only a real pager swipe may settle here.
    LaunchedEffect(pagerState, stripState, CatalogSourceKey(items), stripStridePx) {
        var pagerWasMoving = false
        snapshotFlow {
            val stripGesture = stripState.isScrollInProgress &&
                !isViewerScrollOwned(controlledScrollDepth)
            when {
                stripGesture || selectionRequest != null || heldScrubIndex != null ->
                    Pair(false, null)
                pagerState.isScrollInProgress ->
                    Pair(true, viewerStripPosition(
                        pagerState.currentPage, pagerState.currentPageOffsetFraction,
                        items.size, stripStridePx))
                else ->
                    Pair(false, viewerStripPosition(
                        pagerState.currentPage, 0f, items.size, stripStridePx))
            }
        }.distinctUntilChanged().collectLatest { (moving, target) ->
            if (target == null) {
                pagerWasMoving = false
                return@collectLatest
            }
            if (!moving && !pagerWasMoving) return@collectLatest
            pagerWasMoving = moving
            // Measure-safe positional request (see #446): never suspend
            // scrollToItem() from a collector resumed inside pager measure.
            stripState.requestScrollToItem(target.index, target.scrollOffsetPx)
        }
    }

    // PERF-3 (#124): true until the pager first leaves the page it opened on.
    var onEntryPage by remember(CatalogSourceKey(items)) { mutableStateOf(true) }
    LaunchedEffect(pagerState.currentPage) {
        latestFocusCallback?.invoke(items[pagerState.currentPage.coerceIn(items.indices)].uri)
        if (pagerState.currentPage != start) onEntryPage = false
        timingProbe?.pageEntered(pagerState.currentPage)
        onViewerTimingUpdated?.invoke()
        currentZoom.floatValue = 1f
        videoControls.show(items[pagerState.currentPage.coerceIn(items.indices)].uri)
        // Do NOT recenter the strip here: a finished thumbnail fling commits
        // its own centred item; a pager swipe is reconciled above.
    }
    // Once a strip fling ends, commit the photo actually under the centre,
    // exactly the one the scrub overlay was showing. collectLatest cancels
    // the final alignment if another drag begins immediately.
    LaunchedEffect(stripState, CatalogSourceKey(items)) {
        var wasUserScrubbing = false
        snapshotFlow {
            stripState.isScrollInProgress && !isViewerScrollOwned(controlledScrollDepth)
        }.distinctUntilChanged().collectLatest { scrolling ->
            if (scrolling) {
                wasUserScrubbing = true
            } else if (mayCommitFinishedStripGesture(
                    wasUserScrubbing, false, isViewerScrollOwned(controlledScrollDepth),
                    selectionRequest
                )
            ) {
                wasUserScrubbing = false
                val index = viewerStripCentreIndex(stripState)
                if (index != null && index in items.indices) {
                    heldScrubIndex = index
                    requestViewerSelection(index)
                }
            } else {
                wasUserScrubbing = false
            }
        }
    }

    // PERF-9 (#138): once navigation settles, warm the neighbours the next
    // swipe will land on, with the keys their pages read: the 2400 px base one
    // step away on each side, the 800 px preview two steps away, direction of
    // travel first. A swipe or scrub cancels this effect and every request
    // still running, so fast swipes never build a decode backlog.
    val prefetchEpoch = LocalGalleryPublicationEpoch.current
    val baseBudget = LocalViewerNeighbourBaseBudget.current
    LaunchedEffect(CatalogSourceKey(items), editorReturn, prefetchEpoch, pagerState.currentPage, stripState.isScrollInProgress, pagerState.isScrollInProgress) {
        if (!stripState.isScrollInProgress && !pagerState.isScrollInProgress) {
            delay(120)
            val loader = SingletonImageLoader.get(context)
            val focus = pagerState.currentPage
            val previous = lastPrefetchFocus
            lastPrefetchFocus = focus
            val bases = baseBudget(loader.memoryCache?.maxSize ?: 0L)
            val plan = viewerSwipePrefetchPlan(focus, previous, items.size, bases) {
                items[it].isVideo
            }
            // One stale/corrupt neighbouring URI must not prevent the others
            // from warming; navigation cancels the coroutine.
            prewarmDeclutterPreviewIndices(plan.indices.toList()) { step ->
                val media = items[plan[step].index]
                val fresh = editorReturn.mustReload(media.uri)
                val revision = if (fresh) editorReturn.revision else 0L
                if (plan[step].base) {
                    // A photo without a known revision has no shared base key.
                    viewerBaseRequestOrNull(context, media, prefetchEpoch, fresh, revision,
                        requireKey = true)?.let { loader.execute(it) }
                } else {
                    loader.execute(mediaPreviewRequest(context, media,
                        ViewerInstantPreview.VIEWER_PREVIEW_PIXELS, prefetchEpoch, fresh, revision))
                }
            }
        }
    }

    // A LazyRow removed for immersive viewing must re-center when restored.
    // Its remembered state survives temporary removal from composition.
    LaunchedEffect(chromeVisible, detailsOpen) {
        if (chromeVisible && !detailsOpen && !stripState.isScrollInProgress) {
            controlledScrollDepth = acquireViewerScrollLease(controlledScrollDepth)
            try { stripState.scrollToItem(pagerState.currentPage) }
            finally { controlledScrollDepth = releaseViewerScrollLease(controlledScrollDepth) }
        }
    }
    // Samsung hides the status and navigation bars together with its chrome.
    ViewerSystemBars(visible = chromeVisible)
    // FLOW-6 (#1938): the window already has the format a video surface
    // needs, so mounting the player never relayouts it into a black frame.
    ViewerVideoWindowFormat()
    // BENCH-1 (#572): window HDR only while the focused photo's current
    // revision proved a gain map and no filmstrip scrub preview covers it.
    // Read inside the HDR effect's own scope (a lambda), never here, so a
    // scrub frame does not recompose the whole viewer.
    ViewerHdrWindowMode(focusedHasGainmap = {
        val focusedForHdr = items.getOrNull(pagerState.currentPage)
        viewerFocusedHasGainmap(
            uri = focusedForHdr?.uri, isVideo = focusedForHdr?.isVideo ?: true,
            revision = focusedForHdr?.let {
                viewerHdrRevision(editorReturn.mustReload(it.uri), editorReturn.revision)
            } ?: 0L,
            scrubPreviewShown = scrubOverlayState.value != null,
            facts = gainmapFacts)
    })

    // Live drag transforms are animated back on cancellation and read only by
    // their owning layers, not by the full viewer on each pointer frame.
    val dragOffset = remember { mutableFloatStateOf(0f) }
    // ZOOM-1 (#588): a photo's quick zoom tells this tracker to stand down.
    val quickScaleOwner = remember { ViewerQuickScaleOwner() }
    val dragAnimation = remember { Animatable(0f) }
    var dragAnimationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val dragScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragThresholdPx = with(density) { VERTICAL_SWIPE_DP.dp.toPx() }
    val flingThresholdPx = with(density) { VERTICAL_FLING_DP.dp.toPx() }
    val touchSlopPx = androidx.compose.ui.platform.LocalViewConfiguration.current.touchSlop
    fun cancelViewerDrag() {
        dragAnimationJob?.cancel()
        dragAnimationJob = dragScope.launch {
            dragAnimation.snapTo(dragOffset.floatValue)
            if (AtlasMotion.animationsDisabled(context)) {
                dragAnimation.snapTo(0f)
                dragOffset.floatValue = 0f
            } else {
                // 0.5 px: end when no longer visible, so a new touch never takes over a sub-pixel settle.
                dragAnimation.animateTo(0f, AtlasMotion.elastic(0.5f)) { dragOffset.floatValue = value }
            }
        }
    }
    // #details-motion: one surface, one progress value, one spring. Settling
    // starts from the current position and the release velocity, and a new
    // touch cancels it where it is (interruptible), so the motion never
    // restarts from a fixed point or swaps surfaces.
    val viewerHeightPx = remember { mutableIntStateOf(0) }
    val viewerWidthPx = remember { mutableIntStateOf(0) }
    val focusedReturnSize = remember(pagerState.currentPage, editorReturn.revision) {
        mutableStateOf(IntSize.Zero)
    }
    // Prepare only an idle settled URI, never intermediate scrub frames. The
    // debounce leaves the initial viewer/thumbnail decode path alone on entry:
    // preparing mounts the grid under the viewer, whose thumbnail loads compete
    // with the photo's own decodes, so it also waits for the settled photo's
    // 2400 px base (bounded, so a video or failed decode still prepares).
    // #1605 timing: preparing during the first sharp decode cost ~500 ms.
    val latestPrepareCallback by rememberUpdatedState(onPrepareSettledUri)
    val latestFocusedReturnSize by rememberUpdatedState(focusedReturnSize)
    LaunchedEffect(pagerState, stripState, CatalogSourceKey(items), onPrepareSettledUri != null) {
        if (latestPrepareCallback == null) return@LaunchedEffect
        snapshotFlow {
            if (!pagerState.isScrollInProgress && !stripState.isScrollInProgress &&
                selectionRequest == null && heldScrubIndex == null &&
                pagerState.settledPage == pagerState.currentPage)
                items.getOrNull(pagerState.settledPage) else null
        }.collectLatest { media ->
            if (media != null) {
                delay(350L)
                if (!media.isVideo) withTimeoutOrNull(VIEWER_PREPARE_AFTER_SHARP_MAX_MS) {
                    snapshotFlow { latestFocusedReturnSize.value }.first { it != IntSize.Zero }
                }
                latestPrepareCallback?.invoke(media.uri)
            }
        }
    }
    val latestCommitGestureFrame by rememberUpdatedState(onCommitGestureFrame)
    // DESIGN-8 (#142): where the sheet lies and the photo rests for item [index]. Bars and
    // cutout count while hidden too, so hiding the chrome moves neither.
    val sheetInsets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val keyboardInsets = WindowInsets.ime
    // Read through the updated state: gestures and collectors below outlive the page they started on.
    fun decodedSize(index: Int): IntSize =
        if (index == pagerState.currentPage) latestFocusedReturnSize.value else IntSize.Zero
    fun sheetFrame(index: Int, width: Float, height: Float): ViewerSheetFrame = with(density) {
        val media = items[index.coerceIn(items.indices)]
        viewerSheetFrame(ViewerSheetMetrics(width, height,
            left = sheetInsets.getLeft(density, safeDirection).toFloat(), top = sheetInsets.getTop(density).toFloat(),
            right = sheetInsets.getRight(density, safeDirection).toFloat(),
            bottom = sheetInsets.getBottom(density).toFloat(),
            topRow = VIEWER_TOP_ROW.toPx(), gap = VIEWER_SHEET_GAP.toPx(),
            sideMin = VIEWER_SHEET_SIDE_MIN.toPx(), sideMax = VIEWER_SHEET_SIDE_MAX.toPx(),
            keyboard = if (typedMemory() == null) 0f else keyboardInsets.getBottom(density).toFloat(),
            typing = VIEWER_TARGET.toPx() + VIEWER_TYPED_TEXT.toPx(), photoMin = VIEWER_TYPED_PHOTO.toPx()),
            viewerAspect(viewerOrientedSize(media, decodedSize(index))))
    }
    /** How the sheet at [progress] poses item [index] in a page of [width] x [height] px. */
    fun sheetPose(index: Int, progress: Float, width: Float, height: Float): ViewerPinchExitPose {
        if (progress <= 0f) return ViewerPinchExitPose()
        return viewerDetailsPhotoTransform(progress, width, height, sheetFrame(index, width, height).photo,
            viewerAspect(viewerOrientedSize(items[index.coerceIn(items.indices)], decodedSize(index))))
    }
    fun settledSheetPose(progress: Float = detailsProgress.floatValue) = sheetPose(
        pagerState.settledPage, progress, viewerWidthPx.intValue.toFloat(), viewerHeightPx.intValue.toFloat())
    // The grid's shared photo lands on, and leaves from, the photo's place above the sheet.
    val sharedRestFrame = LocalSharedPhotoRestFrame.current
    if (sharedRestFrame != null) LaunchedEffect(sharedRestFrame) {
        snapshotFlow {
            val media = items[pagerState.settledPage.coerceIn(items.indices)]
            val size = viewerOrientedSize(media, latestFocusedReturnSize.value)
            if (!detailsOpen || media.isVideo) null else sharedPhotoGestureFrame(viewerWidthPx.intValue,
                viewerHeightPx.intValue, size.width, size.height, settledSheetPose(1f))
        }.collect { sharedRestFrame.value = it }
    }
    fun recordGestureFrame(pose: ViewerPinchExitPose) {
        val page = pagerState.settledPage.coerceIn(items.indices)
        val uri = items[page].uri
        val size = if (page == pagerState.currentPage && !pagerState.isScrollInProgress &&
            !items[page].isVideo) latestFocusedReturnSize.value else IntSize.Zero
        latestCommitGestureFrame?.invoke(uri, sharedPhotoGestureFrame(
            viewerWidthPx.intValue, viewerHeightPx.intValue, size.width, size.height, pose))
    }
    /** The sheet's top edge at rest in px: a page swipe takes it toward the next photo's own. */
    fun sheetTop(width: Float, height: Float): Float {
        val offset = pagerState.currentPageOffsetFraction
        val top = sheetFrame(pagerState.currentPage, width, height).sheet.top
        val next = sheetFrame(pagerState.currentPage + if (offset < 0f) -1 else 1, width, height).sheet.top
        return top + (next - top) * abs(offset)
    }
    // "Moved to Trash", Undo: over the photo, above the strip and slab (and a portrait video's
    // play row, or "Can't play this video"), and above or beside the sheet.
    if (messagePlace != null) DisposableEffect(messagePlace, density) {
        messagePlace.value = {
            val width = viewerWidthPx.intValue.toFloat()
            val height = viewerHeightPx.intValue.toFloat()
            val open = max(detailsProgress.floatValue, videoMore.progress.floatValue)
            val safe = sheetInsets.getBottom(density)
            val row = maxOf(if (width <= height) VIEWER_TARGET else 0.dp, with(density) { videoControls.errorPanelPx.toDp() })
            val playRow = if (row > 0.dp && items[pagerState.currentPage.coerceIn(items.indices)].isVideo)
                16.dp + row else 0.dp
            val aboveSlab = safe + with(density) { (chromeHeight + playRow).toPx() }
            var right = sheetInsets.getRight(density, safeDirection).toFloat()
            val bottom = if (width > height) {
                right = max(right, (width - sheetFrame(pagerState.currentPage, width, height).sheet.left) * open)
                aboveSlab + (safe - aboveSlab) * open
            } else max(aboveSlab, (height - sheetTop(width, height)) * open)
            with(density) { PaddingValues.Absolute(
                sheetInsets.getLeft(density, safeDirection).toDp(), 0.dp, right.toDp(), bottom.toDp()) }
        }
        onDispose { messagePlace.value = null }
    }
    // The one test for the landscape layout, the sheet's own: the viewer's shape. In split
    // screen the configuration can still call a wide window upright.
    val landscapeChrome = if (viewerWidthPx.intValue > 0) viewerWidthPx.intValue > viewerHeightPx.intValue
        else windowSize.width > windowSize.height
    /** How far the open sheet travels to leave the screen: one px of finger is one px of sheet. */
    fun detailsPanelPx(): Float {
        val height = viewerHeightPx.intValue.toFloat()
        return height - sheetFrame(pagerState.currentPage, viewerWidthPx.intValue.toFloat(), height).sheet.top
    }
    val detailsFlingPx = with(density) { VIEWER_DETAILS_FLING_DP.dp.toPx() }
    val detailsAnimationsDisabled = LocalViewerAnimationsDisabled.current
    /** [chosen]: the user asked for this, so the next photos open alike. */
    fun settleDetails(open: Boolean, velocityPerSecond: Float = 0f, chosen: Boolean = true) {
        detailsJob?.cancel()
        if (!open) typedMemory()?.let { memories?.finish(it) }
        // #580: 2x ends while its player is still there.
        if (open) videoControls.interrupt()
        detailsOpen = open
        if (open) detailsShown = true
        // A video always starts full screen; only photos remember the choice.
        if (chosen && !items[pagerState.currentPage.coerceIn(items.indices)].isVideo) photoSheet.value = open
        onDetailsOpenChanged?.invoke(open)
        val target = if (open) 1f else 0f
        if (detailsAnimationsDisabled(context)) {
            // System "remove animations": every transition cuts (Quiet Frame Motion).
            detailsProgress.floatValue = target
            detailsShown = open
            return
        }
        detailsJob = dragScope.launch {
            animate(detailsProgress.floatValue, target, velocityPerSecond,
                VIEWER_DETAILS_SPRING) { value, _ -> detailsProgress.floatValue = value }
            detailsShown = open
        }
    }
    /** TIPS-1 (#1650): a drag that really lands open counts as the swipe-up gesture. */
    fun settleDetailsByDrag(open: Boolean, velocityPerSecond: Float) {
        val wasOpen = detailsOpen
        settleDetails(open, velocityPerSecond, chosen = open != wasOpen)
        if (open && !wasOpen && access.details) onGesturePerformed?.invoke(GestureTips.Kind.VIEWER_DETAILS)
    }
    fun openDetails() {
        if (!access.details) return
        // #580: from More on a video the sheet is already there; only its contents change.
        if (videoMore.shown) detailsProgress.floatValue = videoMore.handOver()
        settleDetails(true)
    }
    /** A touch that stopped a settle without dragging: finish it toward its goal. */
    fun resumeDetailsSettle() {
        if (detailsShown && detailsProgress.floatValue != (if (detailsOpen) 1f else 0f))
            settleDetails(detailsOpen, chosen = false)
    }
    // A page change shows the next item the way its kind was left: photos keep the
    // sheet the user chose, a video starts full screen.
    var sheetPage by remember { mutableIntStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState.currentPage) {
        if (sheetPage != pagerState.currentPage) {
            sheetPage = pagerState.currentPage
            val open = access.details && photoSheet.value && !items[sheetPage.coerceIn(items.indices)].isVideo
            if (open != detailsOpen) settleDetails(open, chosen = false)
        }
    }
    // The handle moves the sheet 1:1 with the finger. The rows under it only scroll:
    // their top edge never hides the sheet (board gesture rule 5).
    val sheetHandleDrag = Modifier.draggable(
        rememberDraggableState { dy ->
            detailsProgress.floatValue = viewerDetailsDragProgress(detailsProgress.floatValue, dy, detailsPanelPx())
        },
        Orientation.Vertical,
        onDragStarted = { detailsJob?.cancel() },
        onDragStopped = { velocityY ->
            val panel = detailsPanelPx()
            settleDetailsByDrag(viewerDetailsSettleOpen(detailsOpen, detailsProgress.floatValue, -velocityY, panel,
                detailsFlingPx), if (panel > 0f) -velocityY / panel else 0f)
        })
    fun finishViewerDrag(velocityY: Float, gateOpen: Boolean) {
        if (viewerDownDismissCommits(dragOffset.floatValue, velocityY, dragThresholdPx,
                flingThresholdPx, currentZoom.floatValue, gateOpen)) {
            recordGestureFrame(viewerDownExitPose(dragOffset.floatValue,
                viewerHeightPx.intValue.toFloat()).around(settledSheetPose()))
            onGesturePerformed?.invoke(GestureTips.Kind.VIEWER_CLOSE)
            returnToGallery()
        } else {
            // Once owned by dismissal, reversing is cancellation, never Details.
            cancelViewerDrag()
        }
    }

    // #509 layout, BRAND-V01 (#785) look: the photo is full-bleed on black and
    // the chrome floats over it (plain white glyphs top-left and top-right,
    // the filmstrip, and the one lapis action slab at the bottom). No title,
    // counter text, labels or rails.
    // Share only the focused page's exit pose with the backdrop. Draw/layer
    // reads keep pointer-frequency changes out of the catalogue composition.
    val pinchExitPose = remember(pagerState.currentPage, editorReturn.revision) {
        mutableStateOf(ViewerPinchExitPose())
    }
    val latestExitDrag by rememberUpdatedState(onExitDrag)
    LaunchedEffect(pinchExitPose) {
        try {
            snapshotFlow { dragOffset.floatValue != 0f || pinchExitPose.value != ViewerPinchExitPose() }
                .collect { latestExitDrag?.invoke(it) }
        } finally {
            latestExitDrag?.invoke(false)
        }
    }
    val sharedPhotoViewerAlpha = LocalSharedPhotoViewerAlpha.current
    fun exitBackdropAlpha(): Float {
        val eligible = access == ViewerAccess.LIBRARY &&
            pagerState.currentPage == pagerState.settledPage &&
            returnRevealUri() == items[pagerState.settledPage.coerceIn(items.indices)].uri &&
            !pagerState.isScrollInProgress && !stripState.isScrollInProgress &&
            scrubOverlayState.value == null &&
            detailsProgress.floatValue == (if (detailsOpen) 1f else 0f)
        return viewerExitBackdropAlpha(eligible,
            viewerDownExitPose(dragOffset.floatValue, viewerHeightPx.intValue.toFloat()),
            pinchExitPose.value)
    }
    Box(Modifier.fillMaxSize()
        .drawBehind { drawRect(Color.Black.copy(alpha = exitBackdropAlpha())) }
        .onSizeChanged {
            viewerHeightPx.intValue = it.height
            viewerWidthPx.intValue = it.width
        }
        .semantics {
            this[ViewerReturnRevealReadyKey] =
                returnRevealUri()?.let { it == items.getOrNull(pagerState.settledPage)?.uri } == true
        }
        .testTag("atlas-viewer")) {
        // The photo follows a down-drag and shrinks against a dimming black
        // backdrop. For an up-drag the image scales above the rising details cue.
        // Gesture input precedes the moving layer. Coordinates must remain
        // in a stationary viewport while the photo follows the finger.
        Box(Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    // Read the clock from the first down, not from slop crossing.
                    // Main-pass ownership keeps the viewer gesture ahead of pager
                    // navigation but leaves horizontal scrolling and zoom alone.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false,
                            pass = PointerEventPass.Main)
                        var travelX = 0f
                        var travelY = 0f
                        var previous = down.position
                        var reversedUp = false
                        var downExitEligible = false
                        var tracking = false
                        // #details-motion: an up-drag (or any vertical drag that
                        // grabs a moving sheet) moves the details surface 1:1 with
                        // the finger. #142: from the resting sheet the same up-drag
                        // hides it, so its progress runs the other way.
                        var detailsGesture = false
                        var detailsStartTravel = 0f
                        // Grab a settling surface where it is (interruptible).
                        detailsJob?.cancel()
                        val detailsBase = detailsProgress.floatValue
                        val detailsMoving = detailsBase > 0f && detailsBase < 1f
                        val upOpensDetails = if (detailsMoving) detailsOpen else detailsBase <= 0f
                        val detailsSign = if (upOpensDetails) 1f else -1f
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        // Take over a returning down-drag at its drawn position.
                        // A tap alone cannot commit it: the fresh intent gate below
                        // still starts at zero travel, not at the inherited offset.
                        val dragBase = viewerDownExitRegrabBase(dragOffset.floatValue,
                            dragAnimationJob?.isActive == true, detailsMoving, currentZoom.floatValue)
                        dragAnimationJob?.cancel()
                        dragOffset.floatValue = dragBase
                        tracking = dragBase > 0f
                        // ZOOM-1 (#588): a quick zoom claimed during this gesture
                        // owns it; never close, open Details or page from it.
                        val quickClaimsAtDown = quickScaleOwner.claims

                        var released = false
                        do {
                            val event = awaitPointerEvent(pass = PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: break
                            // Checked on every move and on the release event.
                            if (quickScaleOwner.claims != quickClaimsAtDown) {
                                cancelViewerDrag()
                                break
                            }
                            // The photo child owns an inherited pinch pose in Main pass.
                            // Do not also translate the parent or open Details.
                            if (pinchExitPose.value != ViewerPinchExitPose()) {
                                cancelViewerDrag()
                                break
                            }
                            if (event.changes.size != 1 || currentZoom.floatValue > 1.01f) {
                                cancelViewerDrag()
                                break
                            }
                            // A touch the system takes away puts everything back; only a lift decides.
                            if (event.liftsFinger()) {
                                released = true
                                break
                            }
                            if (!change.pressed) {
                                cancelViewerDrag()
                                break
                            }
                            val delta = change.position - previous
                            previous = change.position
                            travelX += delta.x
                            travelY += delta.y
                            tracker.addPosition(change.uptimeMillis, change.position)
                            // V22: only an *early* upward move cancels the exit;
                            // once the photo follows the finger, release decides.
                            if (!tracking || dragBase > 0f) reversedUp = viewerEarlyUpwardReversal(
                                reversedUp, delta.y, touchSlopPx)
                            val elapsed = change.uptimeMillis - down.uptimeMillis
                            // The V22 ratio applies to the *whole* movement, not an
                            // early vertical segment that later turns diagonal.
                            downExitEligible = viewerMayStartDownExit(
                                travelY, travelX, elapsed, reversedUp, touchSlopPx)
                            if (!tracking && viewerMayTrackVerticalGesture(
                                    travelY, travelX, touchSlopPx, detailsMoving,
                                    downExitEligible)) {
                                tracking = true
                                detailsGesture = access.details && (detailsMoving || travelY < 0f)
                                if (detailsGesture) {
                                    detailsStartTravel = travelY
                                    detailsShown = true
                                }
                            }
                            if (tracking) {
                                if (detailsGesture) {
                                    detailsProgress.floatValue = viewerDetailsDragProgress(
                                        detailsBase, (travelY - detailsStartTravel) * detailsSign,
                                        detailsPanelPx())
                                } else {
                                    dragOffset.floatValue = viewerDownExitTravel(dragBase, travelY)
                                }
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                        if (released && tracking && detailsGesture) {
                            val velocityUp = -tracker.calculateVelocity().y * detailsSign
                            val panel = detailsPanelPx()
                            settleDetailsByDrag(viewerDetailsSettleOpen(detailsOpen, detailsProgress.floatValue,
                                velocityUp, panel, detailsFlingPx),
                                if (panel > 0f) velocityUp / panel else 0f)
                        } else if (released && tracking) {
                            finishViewerDrag(tracker.calculateVelocity().y, downExitEligible)
                        } else if (released) {
                            cancelViewerDrag()
                            if (detailsGesture || detailsBase > 0f) resumeDetailsSettle()
                        } else if (detailsGesture || detailsBase > 0f) {
                            resumeDetailsSettle()
                        } else {
                            cancelViewerDrag()
                        }
                    }
                }
            .graphicsLayer {
            alpha = sharedPhotoViewerAlpha
            val pose = viewerDownExitPose(dragOffset.floatValue, size.height)
            translationY = pose.y
            scaleX = pose.scale; scaleY = pose.scale
        }.testTag("atlas-viewer-drag-photo")
            // #580: with More over a video, TalkBack reads the sheet and the top row only.
            .then(if (videoSheet) Modifier.clearAndSetSemantics { } else Modifier)) {
        HorizontalPager(
            state = pagerState,
            // Item keys can enter Compose saveable state. Never use
            // a private content URI as that key; the enclosing viewer is
            // already scoped by exact catalogue reference and entry (Lane V de53352).
            key = { index -> index },
            beyondViewportPageCount = 1,
            pageSpacing = 12.dp,
            userScrollEnabled = zoomAllowsPaging && !stripState.isScrollInProgress,
            modifier = Modifier.fillMaxSize().testTag("atlas-main-pager")
                // Take ownership as soon as a finger touches the photo; a real
                // swipe must never compete with an in-flight tap-strip animation.
                .pointerInput(pagerState) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false,
                            pass = PointerEventPass.Initial)
                        selectionRequest = null
                    }
                }
                // #509 (Lukas 2026-11-10 00:02Z): like Samsung, swipe up on an
                // unzoomed photo opens its details; swipe down closes the
                // viewer (parity research VIEW:V22, V27). A zoomed photo's own pan
                // consumes these moves first, so they never fight panning.

        ) { page ->
            val media = items[page]
            val focused = page == pagerState.currentPage
            val rapidlyChanging = stripState.isScrollInProgress || pagerState.isScrollInProgress
            val detailsAction = if (!access.details) null else CustomAccessibilityAction(
                if (detailsOpen) "Hide details" else "Show details") { settleDetails(!detailsOpen); true }
            // #details-motion: the photo glides up with the sheet and shrinks only as much
            // as it must to stay whole above it; each page has its own place.
            val pagePose: (Size) -> ViewerPinchExitPose = {
                sheetPose(page, if (media.isVideo && page == pagerState.currentPage)
                    max(detailsProgress.floatValue, videoMore.progress.floatValue)
                    else detailsProgress.floatValue, it.width, it.height) }
            if (media.isVideo) {
                Box(Modifier.fillMaxSize().sheetLayer(pagePose)) { ViewerVideoPage(
                    // Reading Details is not playback. Unmount Media3 to
                    // release audio focus and save the ephemeral resume point;
                    // returning to the video leaves playback paused.
                    media, focused && !detailsOpen,
                    rapidlyChanging, chromeVisible,
                    resumePositionMs = videoPositions.find(media.uri)
                        ?: videoStartPositions[media.uri] ?: 0L,
                    onSavePosition = { videoPositions.save(media.uri, it) },
                    onLivePosition = { reader ->
                        if (reader == null) livePlayback.remove(media.uri)
                        else livePlayback[media.uri] = reader
                    },
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    detailsAction = detailsAction,
                    bottomClearance = bottomClearance,
                    landscape = landscapeChrome,
                    // #961 rev 4: a tap on the picture while the seeker is
                    // open folds it (Samsung onFocusOut) and keeps the chrome.
                    onSurfaceTap = {
                        if (!(chromeVisible && videoScrubBridge.foldSeeker()))
                            chromeVisible = !chromeVisible
                    },
                    playerHost = videoPlayerHost,
                    scrubBridge = videoScrubBridge,
                    controls = videoControls,
                    controlsShown = controlsShown,
                    // #580: a hold or a pinch owns its touch; the viewer's own drag stands down.
                    onTouchClaimed = { quickScaleOwner.claims++ },
                    onEdgePull = { pull, width ->
                        viewerEdgePageTarget(page, items.size, pull, width)?.let { requestViewerSelection(it) }
                    },
                    autoPlayOnLoad = rotationPlayback?.autoPlayUri == media.uri ||
                        videoAutoplayPage == page,
                    onAutoPlayConsumed = {
                        rotationPlayback?.consumeAutoPlay(media.uri)
                        if (videoAutoplayPage == page) videoAutoplayPage = VIEWER_NO_AUTOPLAY_PAGE
                    },
                    autoPlayMayStart = {
                        viewerVideoAutoplayMayStart(
                            scrubbing = videoScrubBridge.scrubbing,
                            zoomed = currentZoom.floatValue > 1.01f,
                            detailsOpen = detailsOpen) && pickerPause.mayStart()
                    }
                ) }
            } else {
                PhotoPage(media, page, items.size, focused, focused && !rapidlyChanging,
                    motion = rememberViewerMotionPhoto(media,
                        if (editorReturn.mustReload(media.uri)) editorReturn.revision else 0L, focused,
                        ready = focused && !rapidlyChanging && atlasEditorUri == null,
                        host = videoPlayerHost, source = motionSource),
                    chromeVisible = chromeVisible,
                    observePreviewLoads = timingProbe != null,
                    motionProbe = motionProbe,
                    faceBoxes = faceHighlights[media.uri].orEmpty(),
                    forceFresh = editorReturn.mustReload(media.uri),
                    refreshRevision = editorReturn.revision,
                    quickScale = quickScaleOwner,
                    onZoomChanged = { level ->
                        if (focused) {
                            currentZoom.floatValue = level
                            // Looking closer needs the whole screen, for this photo only.
                            if (level > 1.01f && detailsOpen) settleDetails(false, chosen = false)
                        }
                    },
                    onZoomGesturePerformed = {
                        if (focused) onGesturePerformed?.invoke(GestureTips.Kind.VIEWER_ZOOM)
                    },
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    detailsAction = detailsAction,
                    detailsOpen = detailsOpen,
                    bottomClearance = bottomClearance,
                    canPinchDismiss = {
                        access == ViewerAccess.LIBRARY &&
                            page == pagerState.settledPage && page == pagerState.currentPage &&
                            !pagerState.isScrollInProgress && !stripState.isScrollInProgress &&
                            scrubOverlayState.value == null &&
                            detailsProgress.floatValue == (if (detailsOpen) 1f else 0f)
                    },
                    takeDragExitPose = {
                        val pose = viewerDownExitPose(dragOffset.floatValue,
                            viewerHeightPx.intValue.toFloat())
                        if (pose != ViewerPinchExitPose()) {
                            dragAnimationJob?.cancel()
                            dragOffset.floatValue = 0f
                            pose
                        } else null
                    },
                    onPinchDismiss = {
                        recordGestureFrame(settledSheetPose().around(pinchExitPose.value))
                        returnToGallery()
                    },
                    focusedReturnSize = if (focused) focusedReturnSize else null,
                    focusedPinchExitPose = if (focused) pinchExitPose else null,
                    onEdgePageRequested = { target ->
                        if (focused && target in items.indices) {
                            requestViewerSelection(target)
                        }
                    },
                    onPreviewReady = if (focused && timingProbe != null) {
                        {
                            timingProbe.firstPreviewReady(page)
                            // Publish completed timing while the viewer is still open.
                            onViewerTimingUpdated?.invoke()
                        }
                    } else null,
                    openingPage = onEntryPage && page == start,
                    onGainmapDecoded = { revision, hasGainmap ->
                        gainmapFacts[viewerHdrFactKey(media.uri, revision)] = hasGainmap
                    },
                    sheetPose = pagePose,
                    sheetSlot = if (detailsOpen) sheetFrame(page, viewerWidthPx.intValue.toFloat(),
                        viewerHeightPx.intValue.toFloat()).photo else null,
                    sheetProgress = { detailsProgress.floatValue })
            }
        }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = sharedPhotoViewerAlpha }) {
            ViewerScrubLayer(items, scrubOverlayState, { liveScrubCentre == null }, editorReturn)
        }
        // Screen readers and tests still get "N of M"; nothing is drawn.
        if (chromeVisible) Box(Modifier.size(0.dp).testTag("atlas-photo-counter")
            .semantics {
                text = AnnotatedString("${displayedIndexState.value + 1} of ${items.size}")
            })
        // Pills follow the settled photo, so a scrub doesn't re-run the face
        // lookup or rebuild the pills on every frame. Details resolves the
        // photo the held scrub overlay shows at tap time instead.
        val current = albums.placed(items[pagerState.currentPage.coerceIn(items.indices)])
        // SHARE-1A (#1123): still photos open "Remove location" before the
        // chooser; videos keep the existing direct single-item handoff.
        var shareLocationFor by remember { mutableStateOf<MediaRecord?>(null) }
        val startShare: (MediaRecord) -> Unit = { media ->
            if (media.isVideo) {
                if (ViewerShareHandoff.launch(context, media) != ViewerShareHandoff.Result.STARTED)
                    Toast.makeText(context, "Sharing unavailable for this item", Toast.LENGTH_SHORT).show()
            } else shareLocationFor = media
        }
        // Bound to the item it was opened for: a different page closes it.
        LaunchedEffect(current.uri) {
            if (shareLocationFor?.hasSameUri(current) == false) shareLocationFor = null
        }
        shareLocationFor?.takeIf { it.hasSameUri(current) }?.let { pending ->
            ViewerShareLocationSheet(pending) { shareLocationFor = null }
        }
        // SAME-SPOT (#1774): earlier visits at this photo's spot, asked off
        // main once the page settles and again whenever more positions are known.
        val sameSpotAnswer by produceState<SameSpotResult?>(null, current.uri, sameSpot) {
            val port = sameSpot ?: return@produceState
            if (current.isVideo) return@produceState
            port.revision.collectLatest {
                value = sameSpotQuietly { port.find(current) }
            }
        }
        val topLabelText = topLabel?.invoke(current)
        val largeChromeText = LocalDensity.current.fontScale > VIEWER_LARGE_TEXT
        // Every action of the item on screen, once: the sheet, the slab and More only draw it.
        val latestCurrent by rememberUpdatedState(current)
        val favourite = favouriteOverrides[current.uri] ?: current.isFavorite
        // #573: a caller's grant is read-only and not ours to pass on.
        val offeredShare = access == ViewerAccess.LIBRARY && ViewerShareHandoff.eligible(current)
        // EDIT-4 (#634): the pencil opens Atlas Editor on the focused photo; Samsung's editor is in More.
        val offeredEdit = onEdit != null && PhotoEditorHandoff.eligible(current)
        val offeredFavourite = access == ViewerAccess.LIBRARY &&
            viewerCanChangeInMediaStore(current.uri, Build.VERSION.SDK_INT)
        val offeredTrash = offeredFavourite && onTrashed != null
        // ORG-2 (#1568): a list album never copies or moves the file, so photos and videos both qualify.
        val albumPort = albums?.takeIf { access == ViewerAccess.LIBRARY }
        // AI Edit is inside the viewer overflow, never another permanent pencil.
        val aiEditOk = onAiEdit != null && !current.isVideo && PhotoEditorHandoff.eligible(current)
        // SYS-1 (#1680): Print is an explicit platform handoff for a LIBRARY still.
        val printOk = onPrint != null && access == ViewerAccess.LIBRARY && !current.isVideo
        // HIDE-1 (#585): Hide/Unhide for a LIBRARY still; a video shows no Hide.
        val hideOk = onHideToggle != null && access == ViewerAccess.LIBRARY && !current.isVideo
        // SHARE-1BC (#1127): Set as wallpaper / Copy image, each shown only when the #1153
        // helper finds the current LIBRARY still eligible; a video, EXTERNAL or SECURE gets neither.
        val imageActions by rememberViewerImageActions(current, access, moreOpens)
        // IDS-11 (#478): Swap person directly under AI Edit, only for a
        // supported still image (hidden, never greyed out, until known).
        val swapPort = swapPerson
        // #1127 review: decided per shown item, not per menu open, so the
        // menu never opens one row short while eligibility is re-read.
        val swapOk by produceState(false, current.uri, swapPort) {
            value = false
            value = swapPort?.eligible?.invoke(current) == true
        }
        val screenReader = rememberScreenReader()
        LaunchedEffect(videoControls, detailsShown, videoSheet) {
            videoControls.cover(detailsShown || videoSheet)
            // The video stands whole beside either sheet, and its paging goes on.
            if (detailsShown || videoSheet) videoControls.zoom.clear()
        }
        // An item, access or sheet change closes the menu with no action.
        LaunchedEffect(current.uri, access, detailsOpen) { moreOpen = false }
        fun toggleFavourite() {
            // Android's own consent dialog; nothing changes on cancel.
            try {
                val request = MediaStore.createFavoriteRequest(
                    context.contentResolver, listOf(Uri.parse(current.uri)), !favourite)
                pendingFavouriteUri = current.uri
                pendingFavouriteValue = !favourite
                favouriteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: Exception) {
                android.util.Log.w("AtlasViewerActions", "favourite request failed", e)
                pendingFavouriteUri = null
                Toast.makeText(context, "Couldn't change favourite", Toast.LENGTH_SHORT).show()
            }
        }
        // Trash is always a request to Android (createTrashRequest), which asks first unless it
        // lets Atlas manage media (#1648); the message with Undo is then the way back.
        // ATLAS never deletes directly. Only RESULT_OK changes anything.
        fun moveToTrash() {
            if (mediaManagement.meantForTheLastPhoto()) return
            try {
                val request = MediaStore.createTrashRequest(
                    context.contentResolver, listOf(Uri.parse(current.uri)), true)
                pendingTrashUri = current.uri
                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: Exception) {
                android.util.Log.w("AtlasViewerActions", "trash request failed", e)
                pendingTrashUri = null
                Toast.makeText(context, "Couldn't move this item to Trash", Toast.LENGTH_SHORT).show()
            }
        }
        /** The frame on screen: the live player position, else where the video was left, else its start. */
        fun videoFrameMs(): Long = (livePlayback[current.uri]?.invoke()
            ?: videoPositions.find(current.uri) ?: videoStartPositions[current.uri] ?: 0L).coerceAtLeast(0L)
        // QUICK-1: the focused item is the selection. Only callable actions
        // enter the shared ordering; MediaStore consent remains at click time.
        val offeredActions = buildSet {
            if (offeredShare) add(MediaAction.SHARE)
            if (offeredEdit) add(MediaAction.EDIT)
            if (current.isVideo) add(MediaAction.SAVE_FRAME)
            if (albumPort != null) add(MediaAction.ADD_TO_ALBUM)
            if (offeredTrash) add(MediaAction.DELETE)
            if (offeredFavourite) add(MediaAction.FAVOURITE)
            if (findSimilar != null) add(MediaAction.FIND_SIMILAR)
            // A caller's item has no actions of ours; its Details button is in the top row.
            if (access == ViewerAccess.LIBRARY && !detailsOpen) add(MediaAction.DETAILS)
        }
        fun actionRow(action: MediaAction): ViewerMoreRow? = when (action) {
            MediaAction.SHARE -> ViewerMoreRow("atlas-share-media", "Share", Icons.Outlined.Share) { startShare(current) }
            MediaAction.EDIT -> ViewerMoreRow("atlas-edit-photo", "Edit", Icons.Outlined.Edit) {
                atlasEditorTapNs = editorOpenStart()
                SharpThumbnails.forget(current)
                atlasEditorUri = current.uri
            }
            MediaAction.SAVE_FRAME -> ViewerMoreRow("atlas-video-save-frame", "Save frame",
                Icons.Outlined.AddPhotoAlternate) { saveVideoFrame(current, videoFrameMs()) }
            MediaAction.ADD_TO_ALBUM -> ViewerMoreRow("atlas-viewer-add-to-album", "Add to album",
                Icons.Outlined.PhotoAlbum) { albumPort?.onAddToAlbum?.invoke(latestCurrent) }
            MediaAction.DELETE -> ViewerMoreRow("atlas-viewer-trash", "Delete", Icons.Outlined.Delete) { moveToTrash() }
            MediaAction.FAVOURITE -> ViewerMoreRow("atlas-viewer-favourite",
                if (favourite) "Remove from favourites" else "Add to favourites",
                if (favourite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder) { toggleFavourite() }
            MediaAction.FIND_SIMILAR -> ViewerMoreRow("atlas-viewer-find-similar", "Find similar",
                Icons.Outlined.ImageSearch) {
                latestFindSimilar?.onFindSimilar?.invoke(current, if (current.isVideo) videoFrameMs() else null)
            }
            MediaAction.DETAILS -> ViewerMoreRow("atlas-viewer-menu-details", "Details",
                Icons.Outlined.Info) { openDetails() }
            else -> null
        }
        fun actionBar(inSheet: Boolean, visibleLimit: Int = 4): ViewerActionBar {
            val actionSet = mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER,
                if (current.isVideo) MediaActionKind.VIDEO else MediaActionKind.PHOTO), offeredActions, visibleLimit)
            val rows = actionSet.more.mapNotNull(::actionRow) + buildList {
                if (aiEditOk && onAiEdit != null) add(ViewerMoreRow("atlas-viewer-ai-edit", "AI Edit", Icons.Outlined.AutoAwesome) {
                    onAiEdit(current) })
                if (aiEditOk && swapPort != null && swapOk)
                    add(ViewerMoreRow("atlas-viewer-swap-person", "Swap person", Icons.Outlined.SwapHoriz) {
                        swapPort.open(current) })
                // Today's public ACTION_EDIT handoff, unchanged (SAMSUNG_EDITOR_HANDOFF.md).
                if (offeredEdit && onEdit != null) add(ViewerMoreRow("atlas-viewer-samsung-editor", "Open in Samsung editor",
                    Icons.AutoMirrored.Outlined.OpenInNew) {
                    SharpThumbnails.forget(latestCurrent)
                    val launched = onEdit(latestCurrent)
                    editorReturn = editorReturn.launched(latestCurrent.uri, launched)
                })
                if (printOk && onPrint != null)
                    add(ViewerMoreRow("atlas-viewer-print", "Print", Icons.Outlined.Print) { onPrint(current) })
                if (hideOk && onHideToggle != null) add(ViewerMoreRow(
                    if (hiddenMode) "atlas-viewer-unhide" else "atlas-viewer-hide",
                    if (hiddenMode) "Unhide" else "Hide",
                    if (hiddenMode) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff) { onHideToggle(current) })
                imageActions.wallpaper?.let { selection ->
                    add(ViewerMoreRow("atlas-viewer-set-wallpaper", "Set as wallpaper", Icons.Outlined.Wallpaper) {
                        imageActionError = runViewerImageAction(context, selection, access, latestCurrent)
                    })
                }
                imageActions.copy?.let { selection ->
                    add(ViewerMoreRow("atlas-viewer-copy-image", "Copy image", Icons.Outlined.ContentCopy) {
                        imageActionError = runViewerImageAction(context, selection, access, latestCurrent)
                    })
                }
            }
            val closing = rows.map { ViewerMoreRow(it.tag, it.label, it.icon) { moreOpen = false; it.onActivate() } }
            // #580: a video always has a speed to choose.
            val asSheet = current.isVideo && !inSheet
            return ViewerActionBar(actionSet.visible.mapNotNull(::actionRow), hasMore = rows.isNotEmpty() || asSheet,
                moreOpen, moreFocus, onMore = { moreLimit = visibleLimit; moreOpens++; moreOpen = true },
                moreMenu = {
                // While one surface leaves and the other arrives, the menu belongs to the one that stays.
                if (moreOpen && inSheet == detailsOpen && closing.isNotEmpty() && !asSheet)
                    ViewerMoreMenu(current, closing, safeWindow, onDismiss = {
                        moreOpen = false
                        // Keyboard users land back on More; touch shows no focus ring.
                        if (inputModes.inputMode == InputMode.Keyboard) runCatching { moreFocus.requestFocus() }
                    })
            }, moreRows = closing, moreTakesFocus = asSheet && screenReader())
        }
        // DESIGN-8 (#142): the top row stays over the photo with the sheet open too; in
        // landscape it ends where the sheet beside the photo begins.
        val topRowSheet = if (!landscapeChrome || !detailsOpen && !videoSheet) 0.dp else with(density) {
            sheetFrame(pagerState.currentPage, viewerWidthPx.intValue.toFloat(),
                viewerHeightPx.intValue.toFloat()).sheet.width.toDp() }
        // VIDEO-1 (#580): over the video, under every control.
        if (current.isVideo) ViewerVideoMarks(videoControls, IntSize(viewerWidthPx.intValue, viewerHeightPx.intValue),
            controlsShown, VIEWER_TOP_ROW, bottomClearance + if (landscapeChrome) (-8).dp else VIEWER_TARGET + 8.dp)
        ViewerVideoMoreBeside(videoMore) { moreOpen = false }
        AnimatedVisibility(chromeVisible && !videoControls.held, Modifier.align(Alignment.TopCenter)
            .graphicsLayer { alpha = exitBackdropAlpha() },
            enter = CHROME_ENTER, exit = chromeExit) { Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(AtlasTokens.Colors.Viewer.ChromeScrimTop, Color.Transparent)))
                .absolutePadding(right = topRowSheet)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("atlas-viewer-top-chrome")
        ) { Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // BRAND-V01 (#785): top chrome is plain white glyphs on the black
            // ground; the lapis slab is reserved for the bottom actions.
            // The arrow does what Android's Back does: the first one only ends a playing clip (#583).
            IconButton(onClick = {
                val clip = motionSource.onScreen
                if (clip?.playing == true) clip.stop() else returnToGallery()
            }, modifier = Modifier.size(VIEWER_TARGET).testTag("atlas-back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBackIos, access.backDescription,
                    tint = Color.White, modifier = Modifier.padding(start = 6.dp))
            }
            if (topLabelText != null && !largeChromeText) {
                ViewerTopLabel(topLabelText, Modifier.padding(start = 4.dp).weight(1f, fill = false))
            }
            Spacer(Modifier.weight(1f))
            val showFindPerson = faceSearch != null && !current.isVideo && run {
                // Off main, once per shown photo (not per recomposition): only a
                // photo with indexed faces offers the action. The host
                // re-checks its grant when the picker opens.
                val hasFaces by produceState(false, current.uri) {
                    value = try { latestFaceSearch?.hasFaces?.invoke(current) == true }
                        catch (stopped: kotlinx.coroutines.CancellationException) { throw stopped }
                        catch (_: Exception) { false }
                }
                hasFaces
            }
            Row(horizontalArrangement = Arrangement.spacedBy(VIEWER_TARGET_GAP),
                verticalAlignment = Alignment.CenterVertically) {
                if (showFindPerson) IconButton(
                    onClick = { latestFaceSearch?.onFindPerson?.invoke(current) },
                    modifier = Modifier.size(VIEWER_TARGET).testTag("atlas-viewer-find-person")
                ) {
                    Icon(Icons.Outlined.Face, "Find this person", tint = Color.White)
                }
                // The way back to the sheet that needs no gesture.
                if (access.details && !detailsOpen) IconButton(
                    onClick = ::openDetails,
                    modifier = Modifier.size(VIEWER_TARGET).testTag("atlas-viewer-details-open")
                ) {
                    Icon(Icons.Outlined.Info, "Photo or video details", tint = Color.White)
                }
            }
        }
        // At large text the label moves below the buttons so they never collide.
        if (topLabelText != null && largeChromeText) {
            ViewerTopLabel(topLabelText, Modifier.padding(start = 8.dp, top = 4.dp))
        }
        } }
        // Only while the slab is up and nothing covers the photo: the cue never sits over the image.
        // Landscape leaves no free band above the slab, so the cue waits for portrait, unspent.
        if (tipOverlay != null && chromeVisible && !detailsShown && scrubOverlayState.value == null &&
            !landscapeChrome) {
            // #583: above the button of a motion photo, and never with the words of a failed clip.
            val motion = motionSource.onScreen
            if (motion?.failure == null) tipOverlay(Modifier.align(Alignment.BottomCenter).then(
                if (motion?.playable == true) Modifier.aboveMotionButton(chromeHeight)
                else Modifier.padding(bottom = bottomClearance + 24.dp)))
        }
        // #961 rev 4: how far the video's slot has widened into the seeker. Kept here, so
        // controls that come back after a hold find it as they left it.
        val seekerExpand = remember(current.uri) { Animatable(0f) }
        AnimatedVisibility(controlsShown && !detailsOpen, Modifier.align(Alignment.BottomCenter)
            .graphicsLayer { alpha = exitBackdropAlpha() },
            enter = CHROME_ENTER, exit = chromeExit) { BoxWithConstraints(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, AtlasTokens.Colors.Viewer.ChromeScrimBottom)))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .testTag("atlas-viewer-bottom-chrome")
        ) {
            // The controls fade in, so the strip may follow the buttons by a frame: together they were a late one.
            val built = rememberBuildSteps(1)
            // #573: one caller-granted item has no strip (never a lone filmstrip tile).
            // VIDEO-V2 (#961): a lone video still gets its frame strip (no tiles).
            val loneVideoStrip = !(access == ViewerAccess.LIBRARY || items.size > 1) && current.isVideo
            val hasStrip = access == ViewerAccess.LIBRARY || items.size > 1 || loneVideoStrip
            // Landscape shares one band: the slab with names when what stands beside it
            // keeps a useful width, else its icons, else as many of them as fit beside the
            // 48 dp play target; the rest is in More, which always stays.
            val bandWidth = (maxWidth - 16.dp).coerceAtLeast(0.dp)
            val besideMin = if (current.isVideo) VIEWER_TRANSPORT_MIN
                else if (hasStrip) STRIP_ITEM_WIDTH * 3 else 0.dp
            val fullBar = actionBar(inSheet = false)
            // Upright the cells share the whole width: measuring the names took 5 ms of the frame the controls came in.
            val namedWidth = if (landscapeChrome && !largeChromeText) viewerSlabNamedWidth(fullBar) else 0.dp
            val namedSlab = !landscapeChrome ||
                !largeChromeText && bandWidth >= namedWidth + 8.dp + besideMin
            val iconRoom = bandWidth - 8.dp - (if (current.isVideo) VIEWER_TARGET + 8.dp else 0.dp)
            // Upright, every named cell keeps a full target too: a narrow window holds fewer.
            val slabCount = if (!landscapeChrome) viewerSlabEqualCells(maxWidth - SLAB_MARGIN * 2)
                else if (namedSlab) fullBar.count
                else generateSequence(fullBar.count) { it - 1 }
                    .first { it <= 1 || viewerSlabIconWidth(it) <= iconRoom }
            val bar = if (slabCount >= fullBar.count) fullBar
                else actionBar(inSheet = false, visibleLimit = slabCount - 1)
            val slabWidth = when {
                bar.isEmpty -> 0.dp
                namedSlab -> namedWidth + 8.dp
                else -> viewerSlabIconWidth(bar.count) + 8.dp
            }
            val besideWidth = (bandWidth - slabWidth).coerceAtLeast(0.dp)
            val stripWidth = if (landscapeChrome) besideWidth else maxWidth
            val stripFits = hasStrip && (!landscapeChrome || stripWidth >= STRIP_ITEM_WIDTH * 3)
            // Landscape video: how tall strip and transport may stand together above the band's
            // 8 dp and still leave the picture's centre free, with 4 dp of air.
            val clearOfCentre = with(density) { (viewerHeightPx.intValue * (1f - VIEWER_CENTRE_BOTTOM) -
                sheetInsets.getBottom(density)).toDp() } - 12.dp
            val filmstrip: @Composable () -> Unit = { BoxWithConstraints(Modifier.width(stripWidth).height(STRIP_HEIGHT)) {
                val contentPad = (maxWidth - STRIP_ITEM_WIDTH) / 2
                // VIDEO-V2 (#961): once a video is current and everything is at
                // rest, its slot expands into the frame strip (Samsung VIEW:V16).
                val videoStripEligible = current.isVideo &&
                    videoScrubBridge.uri == current.uri &&
                    videoScrubBridge.durationMs > 0L &&
                    !stripState.isScrollInProgress && !pagerState.isScrollInProgress &&
                    selectionRequest == null
                // #961 rev 4: the slot widens into the seeker and folds back
                // (tap outside); while folded the strip itself is live.
                val seekerCovering by remember(seekerExpand) {
                    derivedStateOf {
                        videoScrubBridge.seekerOpen || seekerExpand.value > 0f ||
                            videoScrubBridge.pendingNeighbour != null
                    }
                }
                val videoStripShown = videoStripEligible && (loneVideoStrip || seekerCovering)
                val stripCentreSlotPx = with(LocalDensity.current) { STRIP_ITEM_WIDTH.toPx() } / 2f
                val latestStripEligible by rememberUpdatedState(videoStripEligible)
                if (!loneVideoStrip) BuildStep(built, 1) {
                LazyRow(
                    state = stripState,
                    flingBehavior = snapFling,
                    contentPadding = PaddingValues(horizontal = contentPad),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize()
                        .alpha(if (videoStripShown) 0f else 1f)
                        .testTag("atlas-filmstrip")
                        // Cancel even during the held pre-touch-slop phase.
                        // The down isn't consumed: LazyRow drag/fling and tile
                        // click still own their normal gesture handlers.
                        .pointerInput(stripState) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false,
                                    pass = PointerEventPass.Initial)
                                selectionRequest = null
                                // #961 rev 4 (Samsung onViewTouch): a press on the
                                // centred, folded video slot opens its seeker
                                // 180 ms after DOWN unless the finger moves the strip.
                                val folded = latestStripEligible && !videoScrubBridge.seekerOpen
                                if (folded && kotlin.math.abs(down.position.x - size.width / 2f) <=
                                    stripCentreSlotPx) {
                                    var moved = false
                                    val lifted = withTimeoutOrNull(VIDEO_SEEKER_PRESS_MS) {
                                        while (true) {
                                            val change = awaitPointerEvent(PointerEventPass.Initial)
                                                .changes.firstOrNull { it.id == down.id } ?: break
                                            if ((change.position - down.position).getDistance() >
                                                viewConfiguration.touchSlop) { moved = true; break }
                                            if (!change.pressed) break
                                        }
                                    }
                                    if (!moved) videoScrubBridge.openSeeker()
                                    // #580: still held, so the same finger moves through the frames.
                                    if (lifted == null) viewerHoldTileFrames(videoScrubBridge, down.id)
                                }
                            }
                        }
                ) {
                    // Positional keys avoid writing private MediaStore URIs to
                    // LazyRow saveable-state keys. A different catalogue
                    // remounts the parent viewer and cannot reuse old slots.
                    itemsIndexed(items, key = { index, _ -> index }) { index, media ->
                        val selected by remember(index, displayedIndexState) {
                            derivedStateOf { displayedIndexState.value == index }
                        }
                        // BRAND-L4 (#657, Structure 6): each item is a 48 dp wide
                        // target holding a 40 dp tile (8 dp visual gap); the current
                        // item gets a 2 dp white ring.
                        val animated by produceState(false, media.uri) {
                            value = isAnimatedMedia(context, media)
                        }
                        Box(Modifier.size(STRIP_ITEM_WIDTH, STRIP_HEIGHT)
                            .testTag("atlas-thumbnail-$index")
                            .semantics(mergeDescendants = true) {
                                this.selected = selected
                                val kind = when {
                                    media.isVideo -> "Video"
                                    animated -> "Animated image"
                                    else -> "Photo"
                                }
                                contentDescription = "$kind ${index + 1} of ${items.size}: ${media.name}"
                                stateDescription = if (selected) "Currently displayed" else "Not selected"
                                if (media.isVideo && videoScrubBridge.uri == media.uri && !videoScrubBridge.seekerOpen)
                                    customActions = listOf(viewerShowFramesAction { videoScrubBridge.openSeeker() })
                            }
                            .clickable(role = Role.Button) {
                                requestViewerSelection(index, ViewerJumpOrigin.THUMBNAIL)
                            }) {
                            // #961 (Lukas 2026-12-10): the 2 dp ring alone marks the
                            // current item; the sphere above it doubled the mark and
                            // jumped about during a fast scrub.
                            Box(Modifier.align(Alignment.BottomCenter)
                                .size(STRIP_TILE_WIDTH, STRIP_TILE_HEIGHT)
                                .then(if (selected) Modifier.viewerRingKeyline(STRIP_TILE_RADIUS) else Modifier)
                                .clip(RoundedCornerShape(STRIP_TILE_RADIUS))
                                .background(AtlasTokens.Colors.Viewer.FilmstripTrack)
                                .then(if (selected) Modifier.border(AtlasTokens.Sphere.Halo,
                                    AtlasTokens.Colors.Viewer.FilmstripRing,
                                    RoundedCornerShape(STRIP_TILE_RADIUS))
                                    .testTag("atlas-filmstrip-ring") else Modifier)) {
                            MediaPreview(
                                // The parent already announces Photo/Video/Animated image N of M
                                // and filename. Suppress the duplicated Coil
                                // bitmap announcement for one clear focus target.
                                media, Modifier.fillMaxSize().clearAndSetSemantics {},
                                ContentScale.Crop, STRIP_THUMB_PIXELS,
                                forceFresh = editorReturn.mustReload(media.uri),
                                refreshRevision = editorReturn.revision
                            )
                            if (media.isVideo) Icon(Icons.Filled.PlayArrow, null,
                                Modifier.align(Alignment.Center).size(14.dp), tint = Color.White)
                            if (animated) AnimatedImageBadge(
                                Modifier.align(Alignment.BottomEnd), dark = true, availableWidthDp = 48)
                            }
                        }
                    }
                }
                } // #573: a lone caller-granted video shows only its frame strip
                if (videoStripShown) {
                    ViewerVideoFrameStrip(
                        items = items,
                        currentIndex = pagerState.currentPage.coerceIn(items.indices),
                        bridge = videoScrubBridge,
                        expand = seekerExpand,
                        onSelect = { index -> requestViewerSelection(index, ViewerJumpOrigin.THUMBNAIL) },
                        modifier = Modifier.fillMaxSize(),
                        thumbnailPixels = STRIP_THUMB_PIXELS,
                        foldable = !loneVideoStrip
                    )
                }
            } }
            Column(Modifier.fillMaxWidth().onSizeChanged {
                chromeHeight = with(density) { it.height.toDp() }
            }, horizontalAlignment = Alignment.CenterHorizontally) {
            // SAME-SPOT (#1774): one more line of this chrome, above the strip.
            // Gone from the first frame of a zoom, and with the chrome itself.
            sameSpotAnswer?.takeIf {
                it.currentUri == current.uri && zoomAllowsPaging && access == ViewerAccess.LIBRARY
            }?.let { spot ->
                SameSpotChromeRow(spot, onOpenDetails = ::openDetails,
                    onOpenVisit = { visit -> sameSpot?.openVisit(spot, visit) })
            }
            ViewerChromeBand(landscapeChrome, Modifier.fillMaxWidth().then(
                if (landscapeChrome) Modifier.padding(horizontal = 8.dp, vertical = 8.dp) else Modifier)) {
            // Landscape video: play, seek and the times beside the slab, the strip above them where it fits.
            if (landscapeChrome && current.isVideo) ViewerTransportColumn(stripWidth, clearOfCentre,
                strip = filmstrip.takeIf { stripFits }, stripHeight = STRIP_HEIGHT) { stripShown ->
                // #580: without room for the strip the held seek bar shows the frames.
                ViewerVideoTransport(videoScrubBridge, enabled = videoScrubBridge.uri == current.uri,
                    media = current.takeIf { !stripShown })
            } else if (stripFits) filmstrip()
            else if (landscapeChrome) Spacer(Modifier.width(besideWidth))
            if (landscapeChrome) Spacer(Modifier.width(8.dp))
            else Spacer(Modifier.height(10.dp))
            // The one #3448E0 slab (24 dp radius) with the named actions.
            if (!bar.isEmpty) ViewerActionSlab(bar, named = namedSlab, equalCells = !landscapeChrome,
                modifier = if (landscapeChrome) Modifier
                    else Modifier.fillMaxWidth().padding(horizontal = SLAB_MARGIN).padding(bottom = 10.dp))
            else if (!landscapeChrome) Spacer(Modifier.height(10.dp))
            }
            }
        } }
        // VIDEO-1 (#580): More on a video, where the details sheet lies, so the video stays whole.
        if (videoMore.shown || videoSheet) ViewerVideoMoreSheet(videoMore, wanted = videoSheet,
            sheet = { width, height -> sheetFrame(pagerState.currentPage, width, height).sheet },
            beside = landscapeChrome,
            speed = videoControls.speedOf(current.uri),
            ready = videoScrubBridge.uri == current.uri && videoScrubBridge.durationMs > 0L,
            rows = actionBar(inSheet = false, visibleLimit = moreLimit).moreRows,
            onSpeed = { videoControls.choose(current.uri, it); moreOpen = false },
            onClose = { moreOpen = false })
        // A screen reader or keyboard lands back on More, as it does after the menu.
        val sheetWasOpen = remember { mutableStateOf(false) }
        LaunchedEffect(videoSheet) {
            if (!videoSheet && sheetWasOpen.value && !detailsOpen &&
                (screenReader() || inputModes.inputMode == InputMode.Keyboard)) {
                withFrameNanos { }
                runCatching { moreFocus.requestFocus() }
            }
            sheetWasOpen.value = videoSheet
        }
        // #details-motion: the ONE details surface, on screen from the first
        // pixel of a drag (or the Details button) until it is fully hidden.
        // Its position is the shared progress, applied in the layer only, so
        // a drag never recomposes the viewer or the rows. Its tag says whether
        // the user committed (provider reads run) or is still dragging.
        // #142: it follows the pager, so it stays open from photo to photo.
        if (detailsShown) {
            // A touch on the photo ends typing, before the photo itself hears of touches again.
            typedMemory()?.let { typed -> Box(Modifier.fillMaxSize().pointerInput(typed) {
                detectTapGestures { memories?.finish(typed) }
            }) }
            val shownIndex by remember { derivedStateOf {
                viewerVisibleActionIndex(scrubOverlayState.value, pagerState.currentPage, items.size) } }
            // A move can give the file another name than the one typed here before it (#1966).
            val shown = albums.placed(items[shownIndex].let { file ->
                renameController.names[file.uri]?.let { file.copy(name = it) } ?: file })
            // Fast swipes read nothing: a photo's metadata waits until it has settled.
            val settledForReads by produceState(false, shown.uri, detailsOpen) {
                value = false
                if (detailsOpen) { delay(VIEWER_SHEET_READ_DELAY_MS); value = true }
            }
            // ORG-2 (#1568): re-read whenever the albums change (an Add or its Undo).
            val shownAlbums = remember(shown, albums) { albumPort?.inAlbums?.invoke(shown).orEmpty() }
            val sameTime = remember(shownIndex) {
                if (access == ViewerAccess.LIBRARY) viewerSameTime(items, shownIndex) else null }
            val sheetBar = actionBar(inSheet = true)
            ViewerSheetNavigationBar(light = detailsOpen && !(LocalAtlasPhoneDark.current ?: LocalAtlasDark.current))
            ViewerDetailsSurface(
                shown,
                Modifier.layout { measurable, constraints ->
                    val height = constraints.maxHeight.toFloat()
                    val sheet = sheetFrame(pagerState.currentPage, constraints.maxWidth.toFloat(), height).sheet
                    val placeable = measurable.measure(Constraints.fixed(sheet.width.roundToInt(),
                        (height - sheet.top).roundToInt().coerceAtLeast(0)))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeWithLayer(sheet.left.roundToInt(), sheet.top.roundToInt()) {
                            val top = sheetTop(constraints.maxWidth.toFloat(), height)
                            translationY = top - sheet.top + (height - top) * (1f - detailsProgress.floatValue)
                            alpha = exitBackdropAlpha()
                        }
                    }
                }
                    .semantics { paneTitle = "Details" }
                    .testTag(if (detailsOpen) "atlas-viewer-details"
                        else "atlas-details-drag-preview"),
                photoPeople = photoPeople,
                loadMetadata = settledForReads,
                contentAlpha = { viewerDetailsContentAlpha(detailsProgress.floatValue) },
                actionsEnabled = access == ViewerAccess.LIBRARY,
                onOpenFolder = if (access == ViewerAccess.LIBRARY) onOpenDetailsFolder else null,
                onOpenDay = if (access == ViewerAccess.LIBRARY) onOpenDetailsDay else null,
                onRename = if (access == ViewerAccess.LIBRARY && onFileRenamed != null &&
                    Build.VERSION.SDK_INT >= 29 &&
                    viewerCanChangeInMediaStore(shown.uri, Build.VERSION.SDK_INT))
                    renameController.open else null,
                sameSpot = sameSpotAnswer?.takeIf { it.currentUri == shown.uri },
                onOpenSameSpotVisit = sameSpot?.takeIf { access == ViewerAccess.LIBRARY }
                    ?.let { port -> { result, visit -> port.openVisit(result, visit) } },
                inAlbums = shownAlbums,
                onOpenAlbum = albumPort?.onOpenAlbum,
                memory = memories?.let { { PhotoMemorySlot(it, shown, memoryPlace, read = settledForReads) } },
                typing = memories?.draft?.takeIf { it.isOf(shown, memoryPlace) }
                    ?.let { typed -> { PhotoMemoryField(memories, typed, it) } },
                actions = if (sheetBar.isEmpty) null else { { ViewerSheetActions(sheetBar) } },
                sameTime = sameTime?.let { near -> { ViewerSameTimeRow(items, near, shown.uri) { requestViewerSelection(it) } } },
                onHide = { settleDetails(false) },
                handleModifier = sheetHandleDrag,
                beside = landscapeChrome
            )
        }
        ViewerMotionWords(motionSource.onScreen, chromeHeight, overSheet = detailsOpen)
        renameController.dialog()
        // EDIT-4 (#634): Atlas Editor over the viewer, so closing it lands on the same photo and
        // filmstrip position. Composed last: it is on top and its Back wins.
        fun savedInPlace(uri: String) {
            editorReturn = editorReturn.savedInPlace(uri)
            // After a restart the editor is open again, and the photo behind it may have been copied.
            items.getOrNull(pagerState.currentPage)?.takeIf { it.uri == uri }?.let(SharpThumbnails::forget)
        }
        // Strokes on a photo all count; of the swipes made in a hold only the first (#2688).
        val moves = LocalMovesInAHold.current
        if (atlasEditorUri == null) DisposableEffect(moves) {
            moves?.paging(true)
            onDispose { moves?.paging(false) }
        }
        SaysWhatIsOver(if (atlasEditorUri == null) "a photo" else "the editor")
        atlasEditorUri?.let { editing ->
            AtlasEditorHost(
                uri = editing,
                tapNanos = atlasEditorTapNs,
                onPhotoChanged = ::savedInPlace,
                onLibraryChanged = { onLibraryChanged?.invoke() },
                onExit = { exit ->
                    atlasEditorUri = null
                    when (exit) {
                        is EditorExit.SavedInPlace -> savedInPlace(exit.uri)
                        is EditorExit.SavedCopy ->
                            Toast.makeText(context, "Saved as copy", Toast.LENGTH_SHORT).show()
                        EditorExit.Cancelled -> Unit
                    }
                },
                ownWrites = albums?.ownWrites,
            )
        }
    }
}

// BRAND-L4 (#657; #889 geometry): 40 dp tiles on a 48 dp pitch, so every
// item is a 48 dp target that touches but never overlaps its neighbours. The
// current item has a 2 dp white ring in a 1 dp black keyline (#142); no label,
// marker line or second rail.
private val STRIP_ITEM_WIDTH = 48.dp
private val STRIP_TILE_WIDTH = 40.dp
private val STRIP_TILE_HEIGHT = 48.dp
// BRAND-V01 (#785): Quiet Frame v3 photo strips use 8 dp corners.
private val STRIP_TILE_RADIUS = 8.dp
// BRAND-V01 (#785): 48 dp targets sit 4 dp apart; the More menu is the 22 dp
// secondary surface with 56 dp rows.
// Material 3 draws icon buttons at 40 dp and only pads the touch area; the
// viewer pins the button itself to the full 48 dp target the brief measures.
private val VIEWER_TARGET = 48.dp
private val VIEWER_TARGET_GAP = 4.dp
private val VIEWER_MENU_RADIUS = 22.dp
// DESIGN-8 (#142): the photo rests under the 48 dp top row (8 dp above and below it)
// and 12 dp from its sheet; the landscape sheet is 300 to 360 dp wide.
internal val VIEWER_TOP_ROW = VIEWER_TARGET + 16.dp
private val VIEWER_SHEET_GAP = 12.dp
/** While a memory is typed: four lines of it under the grab bar, and what stays of the photo above. */
private val VIEWER_TYPED_TEXT = 100.sp
private val VIEWER_TYPED_PHOTO = 120.dp
private val VIEWER_SHEET_SIDE_MIN = 300.dp
private val VIEWER_SHEET_SIDE_MAX = 360.dp
/** Nothing stands over the middle fifth of a landscape video: its lower edge, from the top. */
private const val VIEWER_CENTRE_BOTTOM = .6f
/** Beside a named slab the landscape transport keeps at least this. */
private val VIEWER_TRANSPORT_MIN = 300.dp
/** Beside the upright slab. */
private val SLAB_MARGIN = 12.dp
/** Provider reads for the sheet start this long after its photo is on screen. */
private const val VIEWER_SHEET_READ_DELAY_MS = 150L
private val STRIP_HEIGHT = 64.dp
private const val STRIP_THUMB_PIXELS = 144
private const val VIDEO_PLAYER_RECOVERIES = 2
// Chrome fades instead of popping (spec §0 Motion).
private val CHROME_ENTER = fadeIn(AtlasMotion.quickIn())
private val CHROME_EXIT = fadeOut(AtlasMotion.quickOut())
/** #580: the controls make room for a held 2x. */
private val VIDEO_HOLD_EXIT = fadeOut(AtlasMotion.rigid(AtlasMotion.RIGID_MS))

// Favourite and Trash go through MediaStore consent requests, which exist from
// API 30 (minSdk is 29) and only accept MediaStore item URIs (not documents,
// files or test fixtures). Below API 30 both buttons stay hidden.
/**
 * BENCH-2 (#573): where the viewer's items came from.
 * - [LIBRARY]: ATLAS's own catalogue; every action the host wires is shown.
 * - [EXTERNAL]: an item another app granted (Open with, camera review). Read-only:
 *   no favourite, share, trash or edit; Details stays (it reads only this item).
 * - [SECURE]: `MediaStore.ACTION_REVIEW_SECURE` over the lock screen. Only the
 *   captured item and in-viewer media controls; no Details, no library, no share.
 */
enum class ViewerAccess(val details: Boolean, val backDescription: String) {
    LIBRARY(details = true, backDescription = "Back to gallery"),
    EXTERNAL(details = true, backDescription = "Back"),
    SECURE(details = false, backDescription = "Back to camera")
}

internal fun viewerCanChangeInMediaStore(uri: String, sdkInt: Int): Boolean =
    sdkInt >= 30 && uri.startsWith("content://media/")

/** A below-fit pose is separate from zoom, whose lower bound remains 1x. */
internal data class ViewerPinchExitPose(
    val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f
)

internal fun viewerMayOwnPinchExit(
    owned: Boolean, eligible: Boolean, zoom: Float, factor: Float
): Boolean = eligible && (owned ||
    (zoom == 1f && factor.isFinite() && factor > 0f && factor < .998f))

/** Regrab only a finite, below-fit pose from an active eligible return. */
internal fun viewerMayRegrabPinchExit(
    pose: ViewerPinchExitPose, returning: Boolean, eligible: Boolean, zoom: Float
): Boolean = returning && eligible && zoom == 1f && pose.scale.isFinite() &&
    pose.scale > 0f && pose.scale < 1f && pose.x.isFinite() && pose.y.isFinite()

/** Only an actively returning, unzoomed exit may be inherited by a fresh touch. */
internal fun viewerDownExitRegrabBase(
    offset: Float, returning: Boolean, detailsActive: Boolean, zoom: Float
): Float = if (returning && !detailsActive && zoom.isFinite() && zoom <= 1.01f &&
    offset.isFinite()) offset.coerceAtLeast(0f) else 0f

internal fun viewerDownExitTravel(base: Float, travel: Float): Float =
    (base + travel).coerceAtLeast(0f)

internal fun viewerDownExitPose(offset: Float, height: Float): ViewerPinchExitPose {
    if (!offset.isFinite() || !height.isFinite() || height <= 0f || offset <= 0f)
        return ViewerPinchExitPose()
    val fraction = (offset / (height * .65f).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return ViewerPinchExitPose(1f - .22f * fraction, 0f, offset)
}

internal fun viewerPinchExitFrame(
    previous: ViewerPinchExitPose, factor: Float, cx: Float, cy: Float,
    width: Int, height: Int, panX: Float = 0f, panY: Float = 0f
): ViewerPinchExitPose {
    if (!factor.isFinite() || factor <= 0f || !cx.isFinite() || !cy.isFinite() ||
        !panX.isFinite() || !panY.isFinite() || previous.scale <= 0f ||
        width <= 0 || height <= 0) return previous
    val scale = (previous.scale * factor).coerceIn(.70f, 1f)
    if (scale == 1f) return ViewerPinchExitPose()
    // Apply the change around the previous centroid of the already drawn pose.
    val ratio = scale / previous.scale
    return ViewerPinchExitPose(scale,
        previous.x * ratio + (cx - width / 2f) * (1f - ratio) + panX,
        previous.y * ratio + (cy - height / 2f) * (1f - ratio) + panY)
}

// Use the same drawn scale for drag and pinch so transferring ownership
// preserves opacity. A stale or missing destination always stays opaque.
internal fun viewerExitBackdropAlpha(eligible: Boolean, drag: ViewerPinchExitPose,
    pinch: ViewerPinchExitPose): Float {
    if (!eligible || !drag.scale.isFinite() || !pinch.scale.isFinite()) return 1f
    return (1f - (1f - minOf(drag.scale, pinch.scale)) / .30f).coerceIn(0f, 1f)
}

// Regrabbing a returning pose must not turn inherited shrink into a new close.
// Track net contraction in this gesture; expansion can undo the fresh intent.
internal fun viewerFreshPinchScale(previous: Float, factor: Float): Float =
    if (factor.isFinite() && factor > 0f) (previous * factor).coerceIn(.01f, 1f)
    else previous

internal fun viewerPinchExitCommits(pose: ViewerPinchExitPose, eligible: Boolean,
    inheritedPose: Boolean = false, freshScale: Float = 1f): Boolean =
    eligible && pose.scale <= .90f && (!inheritedPose || freshScale <= .98f)

internal enum class ViewerVerticalSwipe { DETAILS, CLOSE, NONE }

/** Travel needed for a vertical swipe to open details (up) or close (down). */
private const val VERTICAL_SWIPE_DP = 56
private const val VERTICAL_FLING_DP = 1_100

/** V22: a down-exit is delayed, strongly vertical, and cancelled by early up motion. */
internal fun viewerMayStartDownExit(
    dy: Float, dx: Float, elapsedMs: Long, reversedUp: Boolean, slop: Float
): Boolean = dy.isFinite() && dx.isFinite() && dy > slop &&
    elapsedMs >= 25L && !reversedUp && dy > abs(dx) * 1.4f

internal fun viewerEarlyUpwardReversal(cancelled: Boolean, stepY: Float, slop: Float): Boolean =
    cancelled || (stepY.isFinite() && stepY < -slop / 3f)

/** Details can own an up-drag immediately; dismissal waits for V22 intent. */
internal fun viewerMayTrackVerticalGesture(
    dy: Float, dx: Float, slop: Float, detailsActive: Boolean, downExitEligible: Boolean
): Boolean = dy.isFinite() && dx.isFinite() &&
    abs(dy) > slop && abs(dy) > abs(dx) * 1.4f &&
    (detailsActive || dy < 0f || downExitEligible)

/** An owned downward gesture may only close or restore the viewer. */
internal fun viewerDownDismissCommits(
    dy: Float, velocityY: Float, distancePx: Float, flingPx: Float,
    zoom: Float, gateOpen: Boolean
): Boolean = viewerVerticalRelease(dy, velocityY, distancePx, flingPx, zoom, gateOpen) ==
    ViewerVerticalSwipe.CLOSE

internal fun viewerVerticalRelease(
    dy: Float, velocityY: Float, distancePx: Float, flingPx: Float,
    zoom: Float, gateOpen: Boolean
): ViewerVerticalSwipe = when {
    !gateOpen || !dy.isFinite() || !velocityY.isFinite() || zoom > 1.01f -> ViewerVerticalSwipe.NONE
    dy >= distancePx || (dy > 0f && velocityY >= flingPx) -> ViewerVerticalSwipe.CLOSE
    dy <= -distancePx || (dy < 0f && velocityY <= -flingPx) -> ViewerVerticalSwipe.DETAILS
    else -> ViewerVerticalSwipe.NONE
}

internal fun viewerShouldTickScrub(previous: Int?, current: Int): Boolean =
    previous != null && current != previous

internal fun viewerVisibleActionIndex(overlay: Int?, page: Int, count: Int): Int =
    (overlay ?: page).coerceIn(0, max(0, count - 1))

/** #509: up past the threshold opens details, down closes; zoomed photos pan instead. */
internal fun viewerVerticalSwipe(travelPx: Float, thresholdPx: Float, zoom: Float): ViewerVerticalSwipe =
    when {
        !travelPx.isFinite() || zoom > 1.01f -> ViewerVerticalSwipe.NONE
        travelPx <= -thresholdPx -> ViewerVerticalSwipe.DETAILS
        travelPx >= thresholdPx -> ViewerVerticalSwipe.CLOSE
        else -> ViewerVerticalSwipe.NONE
    }

/** The filmstrip item whose centre is nearest the strip's centre line. */
internal fun viewerStripCentreIndex(state: LazyListState): Int? {
    val info = state.layoutInfo
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
}

/**
 * #509: which item the scrub overlay shows, or null for none. While the strip
 * moves under the user's finger: always its centre item. After release: the
 * held target, until the pager has actually landed on it and stopped.
 */
internal fun viewerScrubOverlayIndex(
    liveCentre: Int?, held: Int?, currentPage: Int, pagerMoving: Boolean
): Int? = when {
    liveCentre != null -> liveCentre
    held != null && (held != currentPage || pagerMoving) -> held
    else -> null
}

/**
 * Only this scope recomposes per scrub frame. Non-skippable so Compose never
 * compares the 150k-item [items] list structurally to decide on skipping.
 */
@androidx.compose.runtime.NonSkippableComposable
@Composable
private fun ViewerScrubLayer(
    items: List<MediaRecord>, overlay: State<Int?>, released: () -> Boolean,
    editorReturn: EditorReturnState
) {
    val index = overlay.value ?: return
    val media = items.getOrNull(index) ?: return
    ViewerScrubPreview(media, settled = released(),
        forceFresh = editorReturn.mustReload(media.uri),
        refreshRevision = editorReturn.revision)
}

/**
 * Scrub frame: first the strip's own (memory-cached) thumbnail so it is
 * on screen in the same frame, then a viewer-size preview once the finger
 * pauses (the same 800px key the photo page uses, so release can't flash).
 */
@Composable
private fun ViewerScrubPreview(
    media: MediaRecord, settled: Boolean, forceFresh: Boolean, refreshRevision: Long
) {
    var sharp by remember(media.uri) { mutableStateOf(false) }
    LaunchedEffect(media.uri, settled) {
        if (!settled) delay(SCRUB_SHARPEN_DELAY_MS)
        sharp = true
    }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("atlas-scrub-preview")
        .clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Fit, STRIP_THUMB_PIXELS,
            forceFresh = forceFresh, refreshRevision = refreshRevision)
        if (sharp) MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Fit, 800,
            forceFresh = forceFresh, refreshRevision = refreshRevision)
        if (media.isVideo) Icon(Icons.Filled.PlayArrow, null, Modifier.size(72.dp),
            tint = Color.White)
    }
}

/** One responsive control band in landscape, preserving the existing portrait stack. */
@Composable
private fun ViewerChromeBand(landscape: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    // Strip, transport and slab differ in height: they share the bottom edge.
    if (landscape) Row(modifier, verticalAlignment = Alignment.Bottom) { content() }
    else Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

/** Samsung waits ~50 ms before loading a cell during a quick scroll (parity research S1). */
private const val SCRUB_SHARPEN_DELAY_MS = 60L

/**
 * #680: the viewer owns a black backdrop behind Android's system navigation
 * area and light bar icons even when entered from the light-themed gallery.
 * Keep this override for the viewer's lifetime, independent of chrome.
 */
@Composable
private fun ViewerSystemBars(visible: Boolean) {
    val view = LocalView.current
    // Compose's LocalView can be hosted by a ContextThemeWrapper. A direct
    // Activity cast silently skipped the entire viewer bar override on the
    // real MainActivity route (API 35 rendered a light navigation band).
    val window = view.context.viewerHostActivity()?.window ?: return
    DisposableEffect(window, view) {
        val controller = WindowCompat.getInsetsController(window, view)
        val oldStatusColor = window.statusBarColor
        val oldNavigationColor = window.navigationBarColor
        val oldNavContrast = window.isNavigationBarContrastEnforced
        val oldLightStatus = controller.isAppearanceLightStatusBars
        val oldLightNavigation = controller.isAppearanceLightNavigationBars
        val oldBehavior = controller.systemBarsBehavior
        // API 35+ can force a transparent navigation bar regardless of
        // navigationBarColor. Paint the window backdrop under its buttons.
        // Replace (not mutate) the drawable so disposal restores it exactly.
        val decor = window.decorView
        val oldDecorBackground = decor.background
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            decor.background = android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK)
        }

        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        // Android can otherwise overlay a light 3-button contrast scrim.
        window.isNavigationBarContrastEnforced = false
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.statusBarColor = oldStatusColor
            window.navigationBarColor = oldNavigationColor
            window.isNavigationBarContrastEnforced = oldNavContrast
            controller.isAppearanceLightStatusBars = oldLightStatus
            controller.isAppearanceLightNavigationBars = oldLightNavigation
            controller.systemBarsBehavior = oldBehavior
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                decor.background = oldDecorBackground
            }
        }
    }
    LaunchedEffect(window, view, visible) {
        val controller = WindowCompat.getInsetsController(window, view)
        if (visible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

internal tailrec fun android.content.Context.viewerHostActivity(): android.app.Activity? =
    when (this) {
        is android.app.Activity -> this
        is android.content.ContextWrapper -> baseContext.viewerHostActivity()
        else -> null
    }

internal fun shouldStartViewerVideoPlayer(
    focused: Boolean, rapidlyChanging: Boolean, settled: Boolean
): Boolean = focused && !rapidlyChanging && settled

/** What one viewer video page draws (PERF-29, #330). */
internal data class ViewerVideoLayers(val player: Boolean, val poster: Boolean)

/**
 * At most the focused, settled page mounts (and prepares) a player. The
 * poster frame stays drawn until Media3 reports its first rendered frame,
 * so a starting player never shows a black surface in between.
 */
internal fun viewerVideoLayers(
    focused: Boolean, rapidlyChanging: Boolean, settled: Boolean,
    firstFrameRendered: Boolean
): ViewerVideoLayers {
    val player = shouldStartViewerVideoPlayer(focused, rapidlyChanging, settled)
    return ViewerVideoLayers(player = player, poster = !player || !firstFrameRendered)
}

/**
 * Video poster while scrubbing, player only after the selected frame is
 * stationary for 180ms. This prevents bursty Media3 allocations during
 * repeated filmstrip taps that may not register as an active scroll.
 */
@Composable
private fun ViewerVideoPage(
    media: MediaRecord, focused: Boolean, rapidlyChanging: Boolean,
    chromeVisible: Boolean, resumePositionMs: Long,
    onSavePosition: (Long) -> Unit, onLivePosition: ((() -> Long)?) -> Unit,
    onToggleChrome: () -> Unit,
    /** #142: "Show details" / "Hide details" for TalkBack; null where Details is not offered. */
    detailsAction: CustomAccessibilityAction?,
    /** Height of the strip and slab under the play control, from the safe bottom edge. */
    bottomClearance: Dp,
    /** The transport shares the viewer's bottom band; else play and time float above the strip. */
    landscape: Boolean,
    playerHost: ViewerVideoPlayerHost<ExoPlayer>? = null,
    scrubBridge: ViewerVideoScrubBridge? = null,
    onSurfaceTap: () -> Unit = onToggleChrome,
    /** VIDEO-1 (#580): what a hold, a double-tap and a pinch on this video do. */
    controls: ViewerVideoControls,
    controlsShown: Boolean = chromeVisible,
    onTouchClaimed: () -> Unit = {},
    onEdgePull: (Float, Int) -> Unit = { _, _ -> },
    autoPlayOnLoad: Boolean = false,
    onAutoPlayConsumed: () -> Unit = {},
    autoPlayMayStart: () -> Boolean = { true }
) {
    var videoSettled by remember(media.uri, focused, rapidlyChanging) {
        mutableStateOf(false)
    }
    LaunchedEffect(media.uri, focused, rapidlyChanging) {
        if (focused && !rapidlyChanging) {
            delay(180)
            videoSettled = true
        }
    }
    // #2037: one poster image for both the page's still and the player's
    // first-frame poster. Mounting the player moves this composition (and its
    // already decoded picture) into VideoPage instead of starting a second
    // image load. A media item without a provider version has no memory-cache
    // key, so a second load decoded the frame again and the mount showed the
    // bare black page for one or more frames.
    val posterImage = remember(media) {
        movableContentOf {
            MediaPreview(media, Modifier.fillMaxSize().clearAndSetSemantics {},
                ContentScale.Fit, 700)
        }
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val catalogueSize = viewerOrientedSize(media, IntSize.Zero)
    val loaded = scrubBridge != null && scrubBridge.uri == media.uri && scrubBridge.durationMs > 0L
    val videoActions = if (!focused) emptyList() else controls.actions(media.uri, loaded && scrubBridge.playing, loaded,
        scope, AtlasMotion.animationsDisabled(context))
    // TalkBack gets a surface action to reveal gallery chrome; the player
    // itself has no native controller children to intercept playback focus.
    Box(Modifier.fillMaxSize().testTag("atlas-video-surface")
        .viewerVideoGestures(media.uri, catalogueSize, controls,
            settled = focused && !rapidlyChanging && videoSettled, onScreen = focused,
            onTap = onSurfaceTap, onClaimed = onTouchClaimed, onEdgePull = onEdgePull)
        .semantics {
            if (focused) {
                contentDescription = "Video viewer: ${media.name}"
                stateDescription = if (chromeVisible)
                    "Gallery controls visible" else "Gallery controls hidden"
                onClick(
                    label = if (chromeVisible) "Hide gallery controls"
                        else "Show gallery controls"
                ) {
                    onToggleChrome()
                    true
                }
                customActions = listOfNotNull(detailsAction) + videoActions
            }
        }) {
        if (viewerVideoLayers(focused, rapidlyChanging, videoSettled,
                firstFrameRendered = false).player) {
            Box(Modifier.fillMaxSize().testTag("atlas-viewer-video-player")) {
                VideoPage(media.uri, resumePositionMs, onSavePosition, onLivePosition,
                    chromeVisible = controlsShown, onToggleChrome = onSurfaceTap,
                    bottomClearance = bottomClearance, landscape = landscape,
                    // The still poster below, moved here with its picture (#2037).
                    poster = { posterImage() },
                    playerHost = playerHost,
                    scrubBridge = scrubBridge,
                    controls = controls,
                    autoPlayOnLoad = autoPlayOnLoad,
                    onAutoPlayConsumed = onAutoPlayConsumed,
                    autoPlayMayStart = autoPlayMayStart)
            }
        } else {
            Box(Modifier.fillMaxSize().testTag("atlas-viewer-video-poster"),
                contentAlignment = Alignment.Center) {
                posterImage()
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(72.dp),
                    tint = Color.White)
            }
        }
    }
}

internal fun shouldRenderLargePhoto(
    focused: Boolean, fullResolution: Boolean, settled: Boolean
): Boolean = focused && fullResolution && settled

/**
 * PERF-9 (#138): the page's 2400 px base, built the same way by the page and
 * by the swipe prefetch so both use one memory-cache key. Null only when
 * [requireKey] is set and the photo has no shared key (no known revision):
 * the page then keeps Coil's own key, as before, and the prefetch skips it.
 */
internal fun viewerBaseRequestOrNull(
    context: android.content.Context, media: MediaRecord, publicationEpoch: Long,
    forceFresh: Boolean, imageRevision: Long, requireKey: Boolean
): ImageRequest? {
    val key = viewerBaseMemoryKey(media.uri, forceFresh, imageRevision) { px ->
        media.presentationCacheKeyOrNull(px, publicationEpoch)
    }
    if (key == null && requireKey) return null
    return ImageRequest.Builder(context).data(media.uri)
        .size(ViewerSwipePrefetch.BASE_PIXELS, ViewerSwipePrefetch.BASE_PIXELS)
        .apply {
            if (key != null) memoryCacheKey(key)
            if (forceFresh) diskCachePolicy(CachePolicy.DISABLED)
        }
        // FLOW-6 (#715): the page owns the one fade (over an opaque preview);
        // Coil's own crossfade would fade the layer twice.
        .crossfade(false).build()
}

/** DESIGN-8 (#142): draws a page where the details sheet leaves room for it. */
private fun Modifier.sheetLayer(pose: (Size) -> ViewerPinchExitPose) = graphicsLayer {
    val at = pose(size)
    translationX = at.x; translationY = at.y
    scaleX = at.scale; scaleY = at.scale
}

@Composable
private fun PhotoPage(
    media: MediaRecord, pageIndex: Int, itemCount: Int,
    focused: Boolean, fullResolution: Boolean,
    motion: ViewerMotionPhoto,
    chromeVisible: Boolean,
    observePreviewLoads: Boolean,
    motionProbe: ViewerFilmstripMotionProbe?,
    faceBoxes: List<IndexedFaceBox>,
    forceFresh: Boolean, refreshRevision: Long,
    quickScale: ViewerQuickScaleOwner,
    onZoomChanged: (Float) -> Unit, onToggleChrome: () -> Unit,
    detailsAction: CustomAccessibilityAction?, detailsOpen: Boolean, bottomClearance: Dp,
    canPinchDismiss: () -> Boolean, onPinchDismiss: () -> Unit,
    takeDragExitPose: () -> ViewerPinchExitPose?,
    focusedPinchExitPose: MutableState<ViewerPinchExitPose>?,
    focusedReturnSize: MutableState<IntSize>?,
    onZoomGesturePerformed: (() -> Unit)? = null,
    onEdgePageRequested: (Int) -> Unit,
    onPreviewReady: (() -> Unit)?,
    openingPage: Boolean = false,
    onGainmapDecoded: (revision: Long, hasGainmap: Boolean) -> Unit = { _, _ -> },
    /** #142: how the details sheet poses the photo, and the photo's own place while it is open. */
    sheetPose: (Size) -> ViewerPinchExitPose, sheetSlot: Rect?, sheetProgress: () -> Float
) {
    val context = LocalContext.current
    SideEffect { motionProbe?.pageComposed(pageIndex) }
    val latestEdgeCallback by rememberUpdatedState(onEdgePageRequested)
    // Gesture loops below are deliberately NOT restarted by recomposition,
    // so they must call the latest callbacks rather than captured ones.
    val latestZoomChanged by rememberUpdatedState(onZoomChanged)
    val latestZoomGesturePerformed by rememberUpdatedState(onZoomGesturePerformed)
    val latestToggleChrome by rememberUpdatedState(onToggleChrome)
    val latestMotion by rememberUpdatedState(motion)
    val latestCanPinchDismiss by rememberUpdatedState(canPinchDismiss)
    val latestPinchDismiss by rememberUpdatedState(onPinchDismiss)
    val latestTakeDragExitPose by rememberUpdatedState(takeDragExitPose)
    // Pager retains neighboring pages to keep swipes fluid. They must not
    // retain a previous zoom/pan when they stop being the focused photo:
    // otherwise shared pager gestures are enabled while an offscreen page
    // still displays a stale magnified transform on returning.
    val imageRevision = if (forceFresh) refreshRevision else 0L
    var zoomPose by remember(media.uri, focused, imageRevision) {
        mutableStateOf(ViewerZoomPosition())
    }
    var viewport by remember(media.uri, focused, imageRevision) {
        mutableStateOf(IntSize.Zero)
    }
    var decodedSize by remember(media.uri, focused, imageRevision) {
        mutableStateOf(IntSize.Zero)
    }
    // PERF-32 (#334): the oriented full size of a photo whose region
    // decoders opened. Only then may a pinch go past today's 5x limit.
    var tiledSize by remember(media.uri, focused, imageRevision) {
        mutableStateOf<IntSize?>(null)
    }
    fun maxZoom(): Float = tiledSize?.let {
        viewerMaxZoom(viewport.width, viewport.height, it.width, it.height)
    } ?: ViewerTileZoom.BASE_MAX_ZOOM
    // Region decoders open on the first zoom, not on every settled page.
    val zoomedIn by remember(media.uri, focused, imageRevision) {
        derivedStateOf { zoomPose.scale > 1.01f }
    }
    var zoomedOnce by remember(media.uri, focused, imageRevision) { mutableStateOf(false) }
    // FLOW-4 (#713): the running double-tap zoom animation, if any. Any new
    // touch on the photo cancels it at its current pose (no snap-back).
    val zoomPoseProbe = LocalViewerZoomPoseProbe.current
    val doubleTapZoom = remember(media.uri, focused, imageRevision) {
        arrayOfNulls<kotlinx.coroutines.Job>(1)
    }
    // #142: Details stand under the whole photo, so a zoomed one returns to fit while they
    // rise. The viewer counts it as whole from the start: paging and the sheet's own drag
    // answer at once, and no report from under way closes the sheet again.
    var fitting by remember(media.uri, focused, imageRevision) { mutableStateOf(false) }
    fun reportZoom() = latestZoomChanged(if (fitting) 1f else zoomPose.scale)
    /** A finger or TalkBack that comes meanwhile finds the photo whole. */
    fun endFitting() {
        if (fitting) { fitting = false; zoomPose = ViewerZoomPosition() }
    }
    val fitWithoutMotion = LocalViewerAnimationsDisabled.current
    LaunchedEffect(detailsOpen, media.uri, focused, imageRevision) {
        if (!detailsOpen || zoomPose == ViewerZoomPosition()) return@LaunchedEffect
        val from = zoomPose
        fitting = true
        doubleTapZoom[0]?.cancel()
        reportZoom()
        try {
            if (!fitWithoutMotion(context)) animate(0f, 1f,
                animationSpec = AtlasMotion.rigid(AtlasMotion.DOUBLE_TAP_ZOOM_MS)) { progress, _ ->
                if (fitting) zoomPose = viewerDoubleTapFrame(from, ViewerZoomPosition(),
                    viewport.width / 2f, viewport.height / 2f, viewport.width, viewport.height,
                    decodedSize.width, decodedSize.height, progress)
            }
        } finally {
            endFitting()
        }
    }
    val localPinchExitPose = remember(media.uri, focused, imageRevision) {
        mutableStateOf(ViewerPinchExitPose())
    }
    var pinchPose by (focusedPinchExitPose ?: localPinchExitPose)
    // Coil's decoded size reflects orientation; never infer it from raw metadata.
    SideEffect { focusedReturnSize?.value = decodedSize }
    val pinchScope = rememberCoroutineScope()
    val pinchReturn = remember(media.uri, focused, imageRevision) {
        arrayOfNulls<kotlinx.coroutines.Job>(1)
    }
    DisposableEffect(pinchReturn) {
        onDispose { pinchReturn[0]?.cancel() }
    }
    fun restorePinchPose() {
        pinchReturn[0]?.cancel()
        val from = pinchPose
        if (AtlasMotion.animationsDisabled(context)) {
            pinchPose = ViewerPinchExitPose()
        } else {
            pinchReturn[0] = pinchScope.launch {
                animate(0f, 1f, animationSpec = AtlasMotion.elastic()) { fraction, _ ->
                    pinchPose = ViewerPinchExitPose(
                        from.scale + (1f - from.scale) * fraction,
                        from.x * (1f - fraction), from.y * (1f - fraction))
                }
            }
        }
    }
    LaunchedEffect(zoomedIn) { if (zoomedIn) { zoomedOnce = true; motion.stop() } }
    /** Accessibility zoom about the centre, inside the same limits as pinch. */
    fun zoomAroundCentre(factor: Float): Boolean {
        doubleTapZoom[0]?.cancel()
        endFitting()
        val previous = zoomPose
        val next = viewerZoomGesture(previous, factor, 0f, 0f,
            viewport.width / 2f, viewport.height / 2f, viewport.width, viewport.height,
            decodedSize.width, decodedSize.height, maxZoom())
        if (next == previous) return false
        zoomPose = next
        latestZoomChanged(next.scale)
        return true
    }
    LaunchedEffect(viewport, decodedSize, tiledSize) {
        zoomPose = viewerReboundZoom(zoomPose, viewport.width, viewport.height,
            decodedSize.width, decodedSize.height, maxZoom())
        reportZoom()
    }
    // The pager retains neighboring pages. Readiness belongs to the
    // *current resolution/focus mode*, not merely the photo URI: when scrub
    // begins, a previously settled page must not decode 2400px for one more
    // frame while the effect cancellation is pending.
    var readyForLarge by remember(media.uri, imageRevision, fullResolution) {
        mutableStateOf(false)
    }
    // PERF-3 (#124): the page the viewer opened on starts its base decode
    // at once; every later page keeps the 110 ms settle (scrub, swipes).
    val instantOpen = openingPage && LocalViewerInstantOpen.current
    // PERF-9 (#138): a base the swipe prefetch already decoded shows at once.
    val epoch = LocalGalleryPublicationEpoch.current
    var settledAt by remember(media.uri, imageRevision) { mutableLongStateOf(0L) }
    LaunchedEffect(media.uri, imageRevision, fullResolution) {
        if (fullResolution) {
            settledAt = System.nanoTime()
            val baseKey = viewerBaseMemoryKey(media.uri, forceFresh, imageRevision) { px ->
                media.presentationCacheKeyOrNull(px, epoch)
            }
            val baseCached = baseKey != null &&
                SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(baseKey)) != null
            val largeDelayMs = viewerBaseDelayMs(instantOpen, baseCached)
            if (largeDelayMs > 0L) delay(largeDelayMs)
            readyForLarge = true
        }
    }
    // PERF-3 timing, published to semantics for the emulator proof only:
    // when the first image (borrowed or decoded) and the sharp base landed.
    var firstFrameAt by remember(media.uri, imageRevision) { mutableLongStateOf(0L) }
    // FLOW-6 (#715): how the focused page's base arrived ("dissolve" over the
    // preview, "cut" onto the black ground of a cold open), for emulator proof.
    var arrival by remember(media.uri, imageRevision) { mutableStateOf("") }
    var sharpAt by remember(media.uri, imageRevision) { mutableLongStateOf(0L) }
    var previewMemoryHit by remember(media.uri, imageRevision) { mutableStateOf(false) }
    // Zoom transforms are intentionally applied only to the photo. Clip its
    // outer viewport so magnified pixels never bleed into the Back toolbar,
    // filmstrip or other adjacent gallery controls.
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        if (media.isVideo) {
            MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Fit, 700,
                forceFresh = forceFresh, refreshRevision = imageRevision)
            Icon(Icons.Filled.PlayArrow, "Video preview", Modifier.size(72.dp), tint = Color.White)
        } else {
            val animatedState = rememberAnimatedViewerState(media.uri)
            // Input, size and semantics modifiers MUST precede graphicsLayer:
            // modifiers after a scaling layer receive inverse-transformed
            // (scaled-down) pointer coordinates. That made a zoomed photo
            // move only 1/scale of the finger travel (0.4x at 2.5x, measured
            // on the API 35 emulator) and offset pinch/double-tap focal
            // points, while ViewerMotionMath expects viewport coordinates.
            Box(Modifier.fillMaxSize().sheetLayer(sheetPose).testTag("atlas-photo-surface")
                .onSizeChanged { viewport = it }
                // Key ONLY on the photo/state-holder identity. Keying on
                // viewport/decodedSize restarted this loop when the HQ decode
                // landed (~0.1-0.5 s after focusing) or chrome toggled, which
                // silently cancelled an in-flight tap, pinch or zoomed pan
                // (reproduced on API 35 emulator). The delegated states are
                // read fresh at every pointer event, so no key is needed.
                .pointerInput(media.uri, imageRevision, focused) {
                    // Unlike detectTransformGestures, do NOT claim ordinary
                    // one-finger movements at scale 1. Pager owns those.
                    // This gesture loop only consumes a real pinch or a pan
                    // while magnified; two-finger transitions remain smooth.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // FLOW-4 (#713): a new touch takes over from the
                        // animated double-tap zoom wherever it has got to.
                        doubleTapZoom[0]?.cancel()
                        endFitting()
                        // ZOOM-1 (#588): no pan or edge paging from a quick zoom.
                        val quickClaimsAtDown = quickScale.claims
                        // A pinch is a single atomic gesture: when its second
                        // finger lifts (or the photo reaches 1x), the remaining
                        // movement must NOT unexpectedly page to another photo.
                        // Freeze an actively returning pinch at its drawn pose even
                        // if the new touch begins with only one pointer.
                        val regrabPinch = viewerMayRegrabPinchExit(pinchPose,
                            pinchReturn[0]?.isActive == true, latestCanPinchDismiss(), zoomPose.scale)
                        if (regrabPinch) pinchReturn[0]?.cancel()
                        var claimed = zoomPose.scale > 1.01f || regrabPinch
                        val poseAtDown = zoomPose
                        var edgeTravelX = 0f
                        var multiTouch = false
                        // Hold sub-slop motion on a potential second tap. If it
                        // rejects as a one-finger drag, replay it into normal pan.
                        var deferredPan = Offset.Zero
                        var pinchOwned = regrabPinch
                        var inheritedPinchPose = regrabPinch
                        var freshPinchScale = 1f
                        var normalRelease = false
                        // False when the system took the touch away: neither a pull nor a pinch counts then.
                        var lifted = false
                        try {
                        do {
                            val event = awaitPointerEvent()
                            // Quick zoom (Initial pass) already handled this event.
                            if (quickScale.pending) {
                                deferredPan += event.calculatePan()
                                continue
                            }
                            if (quickScale.active) {
                                deferredPan = Offset.Zero
                                continue
                            }
                            val activePointers = event.changes.count { it.pressed }
                            claimed = viewerGestureOwned(claimed, activePointers, zoomPose.scale)
                            if (claimed && activePointers > 0) {
                                val centroid = event.calculateCentroid(useCurrent = false)
                                // Pinch takes over at the current pose, without
                                // replaying a reserved one-finger translation.
                                if (activePointers > 1) deferredPan = Offset.Zero
                                val pan = event.calculatePan() + deferredPan
                                deferredPan = Offset.Zero
                                val gestureZoom = event.calculateZoom()
                                val previous = zoomPose
                                if (activePointers > 1) {
                                    multiTouch = true
                                    edgeTravelX = 0f
                                } else if (!multiTouch) {
                                    val direction = viewerEdgeSwipeDirection(
                                        poseAtDown, previous, pan.x, pan.y,
                                        viewport.width, viewport.height,
                                        decodedSize.width, decodedSize.height)
                                    if (direction == 0) {
                                        edgeTravelX = 0f
                                    } else {
                                        if (edgeTravelX * pan.x < 0f) edgeTravelX = 0f
                                        edgeTravelX += pan.x
                                    }
                                }
                                // Main pass reaches the photo before the parent drag.
                                // Transfer the drawn pose before the parent cancels it.
                                if (activePointers > 1 && !pinchOwned && previous.scale == 1f &&
                                    latestCanPinchDismiss()) {
                                    val transferred = latestTakeDragExitPose()
                                    if (transferred != null) {
                                        pinchReturn[0]?.cancel()
                                        pinchPose = transferred
                                        pinchOwned = true
                                        inheritedPinchPose = true
                                    } else if (pinchPose != ViewerPinchExitPose()) {
                                        pinchReturn[0]?.cancel()
                                        pinchOwned = true
                                        inheritedPinchPose = true
                                    }
                                }
                                if (activePointers > 1 && viewerMayOwnPinchExit(pinchOwned, latestCanPinchDismiss(),
                                        previous.scale, gestureZoom)) {
                                    pinchOwned = true
                                    pinchReturn[0]?.cancel()
                                    freshPinchScale = viewerFreshPinchScale(freshPinchScale, gestureZoom)
                                    pinchPose = viewerPinchExitFrame(pinchPose, gestureZoom,
                                        centroid.x, centroid.y, viewport.width, viewport.height, pan.x, pan.y)
                                } else if (pinchOwned && activePointers == 1 && latestCanPinchDismiss()) {
                                    pinchPose = viewerPinchExitFrame(pinchPose, 1f,
                                        centroid.x, centroid.y, viewport.width, viewport.height, pan.x, pan.y)
                                } else if (!pinchOwned) {
                                    val next = viewerZoomGesture(
                                        previous, gestureZoom, pan.x, pan.y,
                                        centroid.x, centroid.y, viewport.width, viewport.height,
                                        decodedSize.width, decodedSize.height, maxZoom())
                                    if (next != previous) {
                                        zoomPose = next
                                        latestZoomChanged(next.scale)
                                    }
                                }
                                // Consume two-pointer translations even when
                                // no scale/offset changed (e.g. at hard limits).
                                // Otherwise the parent pager can steal a pinch.
                                event.changes.forEach {
                                    if (it.positionChanged()) it.consume()
                                }
                            }
                            if (activePointers == 0) {
                                normalRelease = event.changes.all {
                                    !it.previousPressed || it.changedToUpIgnoreConsumed()
                                }
                                lifted = event.liftsFinger()
                            }
                        } while (event.changes.any { it.pressed })
                        } finally {
                            if (pinchOwned && !normalRelease) {
                                pinchReturn[0]?.cancel()
                                pinchPose = ViewerPinchExitPose()
                            }
                        }
                        if (pinchOwned && normalRelease) {
                            if (lifted && viewerPinchExitCommits(pinchPose, latestCanPinchDismiss(),
                                    inheritedPinchPose, freshPinchScale)) {
                                latestPinchDismiss()
                            } else restorePinchPose()
                        }
                        if (!multiTouch && quickScale.claims == quickClaimsAtDown && !pinchOwned) {
                            val target = if (!lifted) null else viewerEdgePageTarget(
                                pageIndex, itemCount, edgeTravelX, viewport.width)
                            if (target != null) latestEdgeCallback(target)
                        }
                    }
                }
                .pointerInput(media.uri, imageRevision, focused) {
                    // Same identity-only key: a pending single tap waits for
                    // the double-tap timeout and must survive the HQ decode.
                    // The animation is a child of this scope, so a page or
                    // focus change (which restarts this block) also ends it.
                    coroutineScope {
                        // #583: with a hold, which plays the clip of a whole, still photo.
                        viewerPhotoPresses({ latestMotion },
                            mayHold = { zoomPose.scale <= 1.01f && pinchPose == ViewerPinchExitPose() &&
                                !quickScale.pending && !quickScale.active },
                            onClaimed = { quickScale.claims++ },
                            // ZOOM-1 (#588): Compose reports a cancelled second tap
                            // as the first tap. A quick zoom cancels it by claiming
                            // the drag (Initial pass, same event), so no toggle then.
                            onTap = { if (!quickScale.active && !quickScale.pending) latestToggleChrome() },
                            onDoubleTap = { tap ->
                                doubleTapZoom[0]?.cancel()
                                val from = zoomPose
                                val to = viewerDoubleTapZoom(from, tap.x, tap.y,
                                    viewport.width, viewport.height,
                                    decodedSize.width, decodedSize.height)
                                if (to != from) latestZoomGesturePerformed?.invoke()
                                if (to == from || AtlasMotion.animationsDisabled(context)) {
                                    // Reduced motion: cut straight to the end pose.
                                    zoomPose = to
                                    latestZoomChanged(to.scale)
                                } else {
                                    // FLOW-4 (#713): 160 ms sine in-out around the
                                    // tapped point (VIEW:V20). Zooming in locks the
                                    // pager at once; zooming out keeps it locked
                                    // until the photo is back at fit.
                                    if (to.scale > from.scale) latestZoomChanged(to.scale)
                                    doubleTapZoom[0] = launch {
                                        try {
                                            animate(0f, 1f, animationSpec = AtlasMotion.rigid(
                                                AtlasMotion.DOUBLE_TAP_ZOOM_MS)
                                            ) { progress, _ ->
                                                zoomPose = viewerDoubleTapFrame(from, to,
                                                    tap.x, tap.y,
                                                    viewport.width, viewport.height,
                                                    decodedSize.width, decodedSize.height,
                                                    progress)
                                            }
                                        } finally {
                                            reportZoom()
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
                .pointerInput(media.uri, imageRevision, focused) {
                    // ZOOM-1 (#588): double-tap, hold, drag vertically. Runs in
                    // the Initial pass, ahead of the tap detector, the pan loop,
                    // the pager and the viewer's close/Details drag, so a claimed
                    // drag is consumed before any of them can act on it. The
                    // ownership rule is documented on ViewerQuickScaleTracker.
                    val quick = ViewerQuickScaleTracker(viewConfiguration.doubleTapTimeoutMillis,
                        viewConfiguration.doubleTapMinTimeMillis, viewConfiguration.touchSlop)
                    val pxPerDp = density
                    awaitEachGesture {
                        val claimsBefore = quickScale.claims
                        val down = awaitFirstDown(requireUnconsumed = false,
                            pass = PointerEventPass.Initial)
                        try {
                            quickScale.pending = quick.down(down.uptimeMillis, down.position.x, down.position.y)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.fastFirstOrNull { it.id == down.id }
                                if (change == null) {
                                    quick.cancel()
                                    break
                                }
                                if (change.changedToUpIgnoreConsumed()) {
                                    if (quick.up(change.uptimeMillis, change.position.x,
                                            change.position.y) == ViewerQuickScaleStep.END) {
                                        change.consume()
                                    }
                                    break
                                }
                                var pressed = 0
                                event.changes.fastForEach { if (it.pressed) pressed++ }
                                val step = quick.move(change.position.x, change.position.y, pressed)
                                quickScale.pending = quick.pending
                                when (step) {
                                    ViewerQuickScaleStep.CLAIM -> {
                                        doubleTapZoom[0]?.cancel()
                                        quickScale.claim()
                                        quick.begin(zoomPose.scale, change.position.y)
                                        event.changes.fastForEach { it.consume() }
                                    }
                                    ViewerQuickScaleStep.SCALE -> {
                                        val target = quick.targetScale(change.position.y, pxPerDp,
                                            1f, maxZoom())
                                        val previous = zoomPose
                                        val next = viewerZoomGesture(previous,
                                            target / previous.scale, 0f, 0f,
                                            quick.pivotX, quick.pivotY,
                                            viewport.width, viewport.height,
                                            decodedSize.width, decodedSize.height, maxZoom())
                                        if (next != previous) {
                                            zoomPose = next
                                            latestZoomChanged(next.scale)
                                        }
                                        event.changes.fastForEach { it.consume() }
                                    }
                                    // A second pointer: pinch takes over at this pose.
                                    ViewerQuickScaleStep.END -> quickScale.active = false
                                    ViewerQuickScaleStep.NONE -> Unit
                                }
                            } while (event.changes.fastAny { it.pressed })
                        } finally {
                            // #583: after a hold the next touch is a first one again.
                            if (quick.pending || quick.scaling || quickScale.claims != claimsBefore) quick.cancel()
                            quickScale.pending = false
                            quickScale.active = false
                        }
                    }
                }
                // Raw pointerInput gestures do not supply TalkBack with an
                // activation action. Expose the same chrome toggle, even in
                // immersive mode where there is no visible toolbar button.
                .semantics(mergeDescendants = true) {
                    if (focused) {
                        contentDescription = "Photo viewer: ${media.name}"
                        this[ViewerPhotoDecodedKey] = decodedSize != IntSize.Zero
                        this[ViewerPhotoFirstFrameAtKey] = firstFrameAt
                        this[ViewerPhotoSharpAtKey] = sharpAt
                        this[ViewerPhotoArrivalKey] = arrival
                        this[ViewerPhotoSettledAtKey] = settledAt
                        if (observePreviewLoads) this[ViewerPhotoPreviewMemoryHitKey] = previewMemoryHit
                        if (zoomPoseProbe) this[ViewerZoomPoseKey] = zoomPose
                        stateDescription = if (chromeVisible)
                            "Gallery controls visible" else "Gallery controls hidden"
                        onClick(label = if (chromeVisible) "Hide gallery controls"
                            else "Show gallery controls") {
                            onToggleChrome()
                            true
                        }
                        // ZOOM-1 (#588): a non-gesture route to the same zoom.
                        customActions = listOfNotNull(if (zoomedIn) null else motion.action(), detailsAction,
                            CustomAccessibilityAction("Zoom in") { zoomAroundCentre(2f) },
                            CustomAccessibilityAction("Zoom out") { zoomAroundCentre(.5f) })
                    }
                }
                // Innermost: transforms only the drawn photo content.
                .graphicsLayer {
                    scaleX = zoomPose.scale * pinchPose.scale
                    scaleY = zoomPose.scale * pinchPose.scale
                    translationX = zoomPose.translationX + pinchPose.x
                    translationY = zoomPose.translationY + pinchPose.y
                }) {
                var previewFailed by remember(media.uri, imageRevision) { mutableStateOf(false) }
                ViewerPhotoPreview(media,
                    Modifier.fillMaxSize().clearAndSetSemantics {},
                    onLoaded = onPreviewReady.takeIf { observePreviewLoads },
                    onMemoryHit = if (observePreviewLoads) { { hit -> previewMemoryHit = hit } } else null,
                    motionProbe = motionProbe, pageIndex = pageIndex,
                    onFirstFrame = {
                        previewFailed = false
                        if (firstFrameAt == 0L) firstFrameAt = System.nanoTime()
                    },
                    onDecodeError = { previewFailed = true },
                    forceFresh = forceFresh, refreshRevision = imageRevision)
                if (shouldRenderLargePhoto(focused, fullResolution, readyForLarge)) {
                    val request = remember(media, epoch, imageRevision) {
                        motionProbe?.baseRequested(pageIndex)
                        viewerBaseRequestOrNull(context, media, epoch, forceFresh, imageRevision,
                            requireKey = false)!!
                    }
                    // FLOW-6 (#715): the base fades in once over the opaque preview
                    // (or borrowed grid bitmap); nothing underneath is ever faded,
                    // so the black ground never shows through. Keyed to this
                    // request: a new photo, revision or focus starts from 0.
                    var hqArrived by remember(request) { mutableStateOf(false) }
                    val hqAlpha = rememberViewerArrivalAlpha(key = request, arrived = hqArrived,
                        lowerPainted = firstFrameAt != 0L, durationMs = AtlasMotion.IMAGE_ARRIVAL_MS)
                    AsyncImage(model = request, contentDescription = media.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = hqAlpha.value }
                            .testTag("atlas-photo-hires")
                            .clearAndSetSemantics {},
                        onSuccess = { result ->
                            previewFailed = false
                            if (!hqArrived) arrival = viewerArrival(true, firstFrameAt != 0L,
                                AtlasMotion.animationsDisabled(context)).name.lowercase()
                            hqArrived = true
                            decodedSize = IntSize(result.result.image.width, result.result.image.height)
                            if (sharpAt == 0L) sharpAt = System.nanoTime()
                            onGainmapDecoded(imageRevision, viewerImageHasGainmap(result.result.image))
                        },
                        // A failed decode is ordinary SDR, never a kept older fact.
                        // hqArrived stays false: the preview stays on screen.
                        onError = { onGainmapDecoded(imageRevision, false) })
                    // PERF-32 (#334): full-resolution tiles over this base
                    // once the photo is magnified past what 2400 px can show.
                    ViewerRegionTileLayer(
                        uri = media.uri, contentRevision = imageRevision,
                        mediaStoreDegrees = media.orientationDegrees,
                        active = zoomedOnce && decodedSize != IntSize.Zero,
                        pose = { zoomPose }, viewport = viewport, baseSize = decodedSize,
                        onTiledSize = { tiledSize = it })
                }
                // A corrupt preview must not look like a black, unfinished page.
                // Keep the pager and its neighbour swipes mounted.
                if (previewFailed && decodedSize == IntSize.Zero && focused) {
                    Box(Modifier.fillMaxSize().testTag("atlas-viewer-decode-error"),
                        contentAlignment = Alignment.Center) {
                        // DESIGN-6 #136: one quiet line in Quiet Frame's dark ink-muted;
                        // the viewer ground is black in both themes.
                        // Its own size also where the sheet makes the page small.
                        Text("Can’t open photo", style = MaterialTheme.typography.bodyMedium,
                            color = AtlasTokens.Colors.Dark.OnSurfaceVariant,
                            modifier = Modifier.graphicsLayer {
                                val steady = 1f / sheetPose(viewport.toSize()).scale
                                scaleX = steady; scaleY = steady
                            })
                    }
                }
                // The still-image path remains mounted as a poster/fallback.
                // Only a settled, foreground page may own a platform animation.
                val animationCandidate by produceState(false, media.uri) {
                    value = isAnimatedMedia(context, media)
                }
                if (animationCandidate && focused && fullResolution) {
                    AnimatedViewerImage(media, animatedState, Modifier.fillMaxSize())
                }
                if (focused) ViewerMotionClip(motion, viewerOrientedSize(media, decodedSize))
                // Inside the zoom layer, so the box follows pinch and pan.
                if (faceBoxes.isNotEmpty()) FaceHighlightOverlay(faceBoxes,
                    viewerOrientedSize(media, decodedSize))
            }
            // #1590: outside the zoom layer and above the filmstrip and action pill
            // (the video controls' slot), clear of the system navigation bar.
            // With the sheet open it stands on the photo's own lower edge (#142).
            if (chromeVisible) {
                AnimatedPlayToggle(animatedState, Modifier.align(Alignment.BottomCenter)
                    .then(if (sheetSlot != null) with(LocalDensity.current) { Modifier.padding(
                        start = sheetSlot.left.toDp(),
                        end = (viewport.width - sheetSlot.right).coerceAtLeast(0f).toDp(),
                        bottom = (viewport.height - sheetSlot.bottom).coerceAtLeast(0f).toDp() + 8.dp) }
                    else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(bottom = bottomClearance)))
            }
            if (focused) ViewerMotionButton(motion, chromeVisible && !zoomedIn,
                viewerOrientedSize(media, decodedSize), bottomClearance - 16.dp, sheetProgress, sheetPose)
        }
    }
}

/**
 * PERF-3 (#124): the viewer page's 800 px preview, showing the sharpest
 * smaller copy already in memory (usually the tapped grid tile) as its
 * placeholder, so the first frame needs no decode. [onFirstFrame] fires once
 * an image is on the page (borrowed or decoded); [onLoaded] keeps the timing
 * probe's meaning (the 800 px preview itself delivered).
 */
@Composable
private fun ViewerPhotoPreview(
    media: MediaRecord, modifier: Modifier,
    onLoaded: (() -> Unit)?, onMemoryHit: ((Boolean) -> Unit)?, onFirstFrame: () -> Unit,
    onDecodeError: () -> Unit,
    forceFresh: Boolean, refreshRevision: Long,
    motionProbe: ViewerFilmstripMotionProbe?, pageIndex: Int
) {
    val context = LocalContext.current
    val epoch = LocalGalleryPublicationEpoch.current
    // An editor return must show its new pixels, never an older copy.
    val instant = LocalViewerInstantOpen.current && !forceFresh
    val request = remember(media, epoch, forceFresh, refreshRevision, instant) {
        motionProbe?.previewRequested(pageIndex)
        val preview = mediaPreviewRequest(context, media, ViewerInstantPreview.VIEWER_PREVIEW_PIXELS,
            epoch, forceFresh, refreshRevision)
        val cache = if (instant) SingletonImageLoader.get(context).memoryCache else null
        val placeholder = cache?.let { memory ->
            viewerPlaceholderKey(
                keyFor = { px -> media.presentationCacheKeyOrNull(px, epoch) },
                isCached = { key -> memory[MemoryCache.Key(key)] != null })
        }
        if (placeholder != null) preview.newBuilder().placeholderMemoryCacheKey(placeholder).build()
        else {
            // The year's cells have no decode of their own to borrow (#2565), only Atlas's small copy.
            val copy = if (instant) MicroThumbnails.cachedCopyOf(media, epoch) else null
            if (copy == null) preview else preview.newBuilder().placeholder(copy.asImage()).build()
        }
    }
    var previewLoaded by remember(request) { mutableStateOf(false) }
    val currentOnLoaded by rememberUpdatedState(onLoaded)
    val currentOnMemoryHit by rememberUpdatedState(onMemoryHit)
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val currentOnDecodeError by rememberUpdatedState(onDecodeError)
    // A neighbouring page may finish while still offscreen; the probe counts
    // it when the page gets focus, without a second decode.
    LaunchedEffect(previewLoaded, onLoaded != null) {
        if (previewLoaded) currentOnLoaded?.invoke()
    }
    AsyncImage(model = request, contentDescription = media.name,
        contentScale = ContentScale.Fit, modifier = modifier,
        onState = { state ->
            when (state) {
                is AsyncImagePainter.State.Loading -> {
                    motionProbe?.previewLoading(pageIndex)
                    if (state.painter != null) currentOnFirstFrame()
                }
                is AsyncImagePainter.State.Success -> {
                    currentOnFirstFrame()
                    currentOnMemoryHit?.invoke(state.result.dataSource == coil3.decode.DataSource.MEMORY_CACHE)
                    previewLoaded = true
                }
                is AsyncImagePainter.State.Error -> {
                    previewLoaded = false
                    currentOnMemoryHit?.invoke(false)
                    currentOnDecodeError()
                }
                else -> Unit
            }
        })
}

/** PERF-3 proof switch: false shows the page without a borrowed first frame. */
internal val LocalViewerInstantOpen = staticCompositionLocalOf { true }

/**
 * PERF-9 (#138): how many neighbour bases may be prefetched for a memory
 * cache of the given size. The before/after emulator test replaces it, since
 * the emulator's small cache stays below the real budget.
 */
internal val LocalViewerNeighbourBaseBudget =
    staticCompositionLocalOf<(Long) -> Int> { ::viewerNeighbourBaseBudget }

/** When the focused page settled (its base became due), nanoTime; 0 before. Emulator proof only. */
internal val ViewerPhotoSettledAtKey = SemanticsPropertyKey<Long>("AtlasViewerPhotoSettledAt")

/** System.nanoTime() when the focused page first showed an image, or 0. */
internal val ViewerPhotoFirstFrameAtKey = SemanticsPropertyKey<Long>("AtlasViewerPhotoFirstFrameAt")

/** FLOW-6 (#715): "dissolve" or "cut" once the focused page's base arrived, else "". */
internal val ViewerPhotoArrivalKey = SemanticsPropertyKey<String>("AtlasViewerPhotoArrival")

/** System.nanoTime() when the focused page's 2400 px base landed, or 0. */
internal val ViewerPhotoSharpAtKey = SemanticsPropertyKey<Long>("AtlasViewerPhotoSharpAt")

/**
 * True on the focused photo surface once its full-resolution decode has set
 * the pan/zoom bounds. Before that, [viewerReboundZoom] re-fits the pose when
 * the decode lands, so a gesture test that zooms earlier races the decode.
 */
internal val ViewerPhotoDecodedKey = SemanticsPropertyKey<Boolean>("AtlasViewerPhotoDecoded")
/** FLOW-3: longest wait for the settled photo's sharp base before preparing a return. */
internal const val VIEWER_PREPARE_AFTER_SHARP_MAX_MS = 1500L

/** FLOW-3 (#593): a measured grid tile for the settled photo sits ready under the viewer. */
internal val ViewerReturnRevealReadyKey = SemanticsPropertyKey<Boolean>("AtlasViewerReturnRevealReady")

/** Emulator proof of the actual preview result source, not a borrowed placeholder. */
internal val ViewerPhotoPreviewMemoryHitKey = SemanticsPropertyKey<Boolean>("AtlasViewerPhotoPreviewMemoryHit")

/**
 * FLOW-4 (#713) emulator proof only: when [LocalViewerZoomPoseProbe] is true,
 * the focused photo surface publishes its live zoom pose, so a test can read
 * the double-tap animation frame by frame. Off in the app, so no frame of a
 * real gesture ever touches semantics for it.
 */
internal val ViewerZoomPoseKey = SemanticsPropertyKey<ViewerZoomPosition>("AtlasViewerZoomPose")
internal val LocalViewerZoomPoseProbe = staticCompositionLocalOf { false }

/** PERF-VIEW-5: opt-in emulator instrumentation; no observer in the real viewer. */
internal class ViewerBodyRecompositionProbe(
    val observeRawZoom: Boolean,
    val onComposed: (Float?) -> Unit
)
internal val LocalViewerBodyRecompositionProbe =
    staticCompositionLocalOf<ViewerBodyRecompositionProbe?> { null }

internal const val SEEK_PREVIEW_LOG_TAG = "AtlasVideoSeek"

internal enum class ViewerSeekPreviewFailureStage {
    OPEN,
    OPEN_CLEANUP,
    DECODE,
    CLOSE
}

internal data class ViewerSeekPreviewFailureRecord(
    val stage: ViewerSeekPreviewFailureStage,
    val timestampMs: Long,
    val gestureId: Long,
    val targetMs: Long?,
    val errorClass: String,
    val errorMessage: String?,
    val stackTrace: String,
    val cleanupErrorClass: String? = null,
    val cleanupErrorMessage: String? = null,
    val cleanupStackTrace: String? = null
) {
    fun formatLogMessage(): String = buildString {
        append("seek_preview_failure stage=").append(stage.name)
        append(" gesture=").append(gestureId)
        if (targetMs != null) append(" targetMs=").append(targetMs)
        append(" error=").append(errorClass)
        if (!errorMessage.isNullOrEmpty()) append(": ").append(errorMessage)
        if (cleanupErrorClass != null) {
            append(" cleanupError=").append(cleanupErrorClass)
            if (!cleanupErrorMessage.isNullOrEmpty()) append(": ").append(cleanupErrorMessage)
        }
        append('\n').append(stackTrace)
        if (!cleanupStackTrace.isNullOrEmpty() && !stackTrace.contains(cleanupStackTrace)) {
            append("\nCleanup trace:\n").append(cleanupStackTrace)
        }
    }
}

/**
 * Omit only private media URI/path/filename values derived from [mediaUri]
 * while preserving the exact exception type, OS/Media3 error codes, message,
 * cause chain, suppressed exceptions, and stack trace (R-SAFE-05).
 */
internal fun stripPrivateMediaUri(text: String?, mediaUri: String?): String? {
    if (text == null || mediaUri.isNullOrBlank()) return text
    fun decodePercent(raw: String): String? = runCatching {
        java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    }.getOrNull()
    val needles = linkedSetOf<String>()
    needles += mediaUri
    decodePercent(mediaUri)?.takeIf { it.isNotBlank() }?.let { needles += it }
    val schemeSep = mediaUri.indexOf("://")
    if (schemeSep >= 0) {
        val afterScheme = mediaUri.substring(schemeSep + 3)
        if (afterScheme.length > 1) needles += afterScheme
        decodePercent(afterScheme)?.takeIf { it.length > 1 }?.let { needles += it }
        val slashAfterAuthority = afterScheme.indexOf('/')
        if (slashAfterAuthority > 0) {
            val pathPart = afterScheme.substring(slashAfterAuthority)
            if (pathPart.length > 1) needles += pathPart
            decodePercent(pathPart)?.takeIf { it.length > 1 }?.let { needles += it }
        }
        val lastSegmentRaw = afterScheme.substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
        val lastSegment = decodePercent(lastSegmentRaw) ?: lastSegmentRaw
        if (lastSegment.contains('.') && lastSegment.length >= 4) {
            needles += lastSegmentRaw
            needles += lastSegment
        }
    }
    var result: String = text
    for (needle in needles.sortedByDescending { it.length }) {
        if (needle.isNotEmpty() && result.contains(needle)) {
            result = result.replace(needle, "<media-uri-omitted>")
        }
    }
    return result
}

internal fun buildViewerSeekPreviewFailureRecord(
    stage: ViewerSeekPreviewFailureStage,
    gestureId: Long,
    targetMs: Long?,
    error: Throwable,
    cleanupError: Throwable? = null,
    mediaUri: String? = null,
    timestampMs: Long = System.currentTimeMillis()
): ViewerSeekPreviewFailureRecord = ViewerSeekPreviewFailureRecord(
    stage = stage,
    timestampMs = timestampMs,
    gestureId = gestureId,
    targetMs = targetMs,
    errorClass = error::class.java.name,
    errorMessage = stripPrivateMediaUri(error.message, mediaUri),
    stackTrace = stripPrivateMediaUri(error.stackTraceToString(), mediaUri) ?: error::class.java.name,
    cleanupErrorClass = cleanupError?.let { it::class.java.name },
    cleanupErrorMessage = stripPrivateMediaUri(cleanupError?.message, mediaUri),
    cleanupStackTrace = cleanupError?.let { stripPrivateMediaUri(it.stackTraceToString(), mediaUri) }
)

/**
 * PERF-VIDEO-1 (#1223): in-process seat-readable failure history for seek-preview
 * open, decode, and cleanup failures. Retains the full non-private failure record
 * after a gesture ends (bounded copy; unbounded stream is logged under [SEEK_PREVIEW_LOG_TAG]).
 */
internal object ViewerSeekPreviewDiagnostics {
    private const val MAX_RETAINED = 64
    private val lock = Any()
    private val records = ArrayDeque<ViewerSeekPreviewFailureRecord>()
    private var droppedCount: Int = 0

    fun record(entry: ViewerSeekPreviewFailureRecord) {
        synchronized(lock) {
            records.addLast(entry)
            while (records.size > MAX_RETAINED) {
                records.removeFirst()
                droppedCount++
            }
        }
    }

    fun snapshot(): List<ViewerSeekPreviewFailureRecord> = synchronized(lock) { records.toList() }

    fun droppedCount(): Int = synchronized(lock) { droppedCount }

    fun clear() {
        synchronized(lock) {
            records.clear()
            droppedCount = 0
        }
    }
}

/** PERF-VIDEO-1 (#1223): opt-in emulator timing probe; null in the real viewer. */
internal class ViewerVideoTimingProbe {
    data class LandingSample(
        val index: Int,
        val compositionMs: Double,
        val playerBuildMs: Double,
        val playerViewCreateMs: Double,
        val attachSwapMs: Double,
        val mountToFirstFrameMs: Double,
        val createdPlayer: Boolean
    )
    data class SeekSample(
        val step: Int,
        val targetMs: Long,
        val openMs: Double,
        val fetchMs: Double,
        val totalMs: Double,
        val openedRetriever: Boolean,
        val gotFrame: Boolean,
        val errorClass: String? = null
    )
    private val landingsList = mutableListOf<LandingSample>()
    private val seekList = mutableListOf<SeekSample>()
    private val seekFailuresList = mutableListOf<ViewerSeekPreviewFailureRecord>()
    val playerCreateCount = java.util.concurrent.atomic.AtomicInteger(0)
    val playerReleaseCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverOpenCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverOpenFailureCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverPartialCleanupCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverDecodeFailureCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverReleaseCount = java.util.concurrent.atomic.AtomicInteger(0)
    val retrieverCleanupFailureCount = java.util.concurrent.atomic.AtomicInteger(0)
    val staleFrameDropCount = java.util.concurrent.atomic.AtomicInteger(0)

    @Synchronized fun recordLanding(sample: LandingSample) { landingsList += sample }
    @Synchronized fun snapshotLandings(): List<LandingSample> = landingsList.toList()
    @Synchronized fun recordSeek(sample: SeekSample) { seekList += sample }
    @Synchronized fun snapshotSeekSamples(): List<SeekSample> = seekList.toList()
    @Synchronized fun recordSeekFailure(record: ViewerSeekPreviewFailureRecord) { seekFailuresList += record }
    @Synchronized fun snapshotSeekFailures(): List<ViewerSeekPreviewFailureRecord> = seekFailuresList.toList()
}
internal val LocalViewerVideoTimingProbe =
    staticCompositionLocalOf<ViewerVideoTimingProbe?> { null }

/**
 * PERF-VIDEO-1 (#1223): viewer-lifetime owner for a single lazily created video
 * player. Construction and all player operations stay on the application main
 * looper (never on a worker thread and never during composition).
 */
internal class ViewerVideoPlayerHost<P>(
    private val createPlayer: () -> P,
    private val loadMedia: (P, uri: String, startPositionMs: Long) -> Unit,
    private val pausePlayer: (P) -> Unit,
    private val stopAndClearPlayer: (P) -> Unit,
    private val releasePlayer: (P) -> Unit,
    private val checkMainThread: () -> Unit = {},
    private val isPlayRequested: (P) -> Boolean = { false },
    private val playPlayer: (P) -> Unit = {}
) {
    data class AcquireResult<P>(
        val player: P,
        val token: Long,
        val created: Boolean,
        val createNanos: Long,
        val swapNanos: Long
    )

    private var player: P? = null
    private var activeToken: Long = 0L
    private var nextToken: Long = 0L
    private var activeForceDetach: ((P) -> Unit)? = null
    private var closed: Boolean = false
    var isBackgrounded: Boolean by mutableStateOf(false)
        private set
    var foregroundEpoch: Int by mutableIntStateOf(0)
        private set

    fun hasPlayer(): Boolean = player != null
    fun isOwner(token: Long): Boolean = token != 0L && activeToken == token && player != null

    fun acquireAndLoad(
        uri: String,
        startPositionMs: Long,
        beforePrepare: (P, Long) -> Unit = { _, _ -> },
        onForceDetach: (P) -> Unit = {}
    ): AcquireResult<P>? {
        checkMainThread()
        if (closed || isBackgrounded) return null
        val existing = player
        if (existing != null && activeToken != 0L) {
            val previousDetach = activeForceDetach
            activeToken = 0L
            activeForceDetach = null
            previousDetach?.invoke(existing)
            stopAndClearPlayer(existing)
        }
        var created = false
        var createNanos = 0L
        val target = player ?: run {
            val t0 = System.nanoTime()
            val built = createPlayer()
            createNanos = System.nanoTime() - t0
            player = built
            created = true
            built
        }
        val token = ++nextToken
        activeToken = token
        activeForceDetach = onForceDetach
        beforePrepare(target, token)
        val swapStart = System.nanoTime()
        loadMedia(target, uri, startPositionMs)
        val swapNanos = System.nanoTime() - swapStart
        return AcquireResult(target, token, created, createNanos, swapNanos)
    }

    fun detach(token: Long, onActiveDetach: (P) -> Unit = {}) {
        checkMainThread()
        val current = player
        if (current == null || activeToken != token || token == 0L) return
        activeToken = 0L
        activeForceDetach = null
        onActiveDetach(current)
        stopAndClearPlayer(current)
    }

    /** True while the bound player is set to play (before any lifecycle pause). */
    fun isPlayRequested(): Boolean {
        checkMainThread()
        return player?.let(isPlayRequested) ?: false
    }

    fun pauseIfActive() {
        checkMainThread()
        player?.let(pausePlayer)
    }

    /** Plays what is loaded; without a page on the player there is nothing to play. */
    fun playIfActive() {
        checkMainThread()
        if (activeToken != 0L) player?.let(playPlayer)
    }

    fun releaseForBackground() {
        checkMainThread()
        isBackgrounded = true
        releaseCurrentPlayer()
    }

    fun onForeground() {
        checkMainThread()
        if (closed) return
        if (isBackgrounded) {
            isBackgrounded = false
            foregroundEpoch++
        }
    }

    fun release() {
        checkMainThread()
        if (closed) return
        closed = true
        releaseCurrentPlayer()
    }

    private fun releaseCurrentPlayer() {
        val current = player ?: return
        val detachHook = activeForceDetach
        activeToken = 0L
        activeForceDetach = null
        player = null
        detachHook?.invoke(current)
        releasePlayer(current)
    }
}

private fun createAndroidViewerVideoPlayerHost(
    appContext: android.content.Context,
    timingProbe: ViewerVideoTimingProbe? = null,
    buildPlayer: ((android.content.Context) -> ExoPlayer)? = null,
    motionSource: ViewerMotionSource? = null
): ViewerVideoPlayerHost<ExoPlayer> = ViewerVideoPlayerHost(
    createPlayer = {
        try {
            nl.atlas.gallery.featureperf.AppTraceSpans.section("atlas_video_player_create") {
                buildPlayer?.invoke(appContext) ?: viewerVideoPlayer(appContext)
            }
        } finally {
            timingProbe?.playerCreateCount?.incrementAndGet()
        }
    },
    loadMedia = { player, uri, startPositionMs ->
        nl.atlas.gallery.featureperf.AppTraceSpans.section("atlas_video_player_swap") {
            player.playWhenReady = false
            // #580: no speed of the last video, and never its held 2x, reaches the next one.
            player.playbackParameters = androidx.media3.common.PlaybackParameters.DEFAULT
            val clip = motionSource?.take(appContext, uri)
            // #583: a clip asks for the sound itself, for as long as it plays (ViewerClipSound).
            player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, clip == null)
            player.volume = 1f
            if (clip != null) player.setMediaSource(clip)
            else player.setMediaItem(MediaItem.fromUri(Uri.parse(uri)), startPositionMs.coerceAtLeast(0L))
            player.prepare()
        }
    },
    pausePlayer = { player -> player.pause() },
    isPlayRequested = { player -> player.playWhenReady },
    playPlayer = { player -> player.play() },
    stopAndClearPlayer = { player ->
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
    },
    releasePlayer = { player ->
        player.release()
        timingProbe?.playerReleaseCount?.incrementAndGet()
    },
    checkMainThread = {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "ViewerVideoPlayerHost requires the application main looper"
        }
    }
)

/**
 * PERF-VIDEO-1 (#1223): gesture-scoped seek-preview retriever session.
 * All methods run on one serialized background worker so allocate, initialize,
 * frame fetches, and release never overlap on native MediaMetadataRetriever.
 */
internal class ViewerSeekPreviewSession<R, F>(
    private val allocate: () -> R,
    private val initialize: (R) -> Unit = {},
    private val decode: (R, Long) -> F?,
    private val close: (R) -> Unit,
    private val onFailure: (FailureEvent) -> Unit = {}
) {
    enum class PartialCleanupStatus {
        NOT_ALLOCATED,
        RELEASED,
        FAILED
    }

    enum class CloseStatus {
        NO_HANDLE,
        RELEASED,
        FAILED
    }

    data class FailureEvent(
        val stage: ViewerSeekPreviewFailureStage,
        val targetMs: Long?,
        val error: Throwable,
        val cleanupError: Throwable? = null
    )

    data class OpenOutcome(
        val openedNow: Boolean,
        val openNanos: Long,
        val error: Throwable? = null,
        val partialCleanupStatus: PartialCleanupStatus = PartialCleanupStatus.NOT_ALLOCATED,
        val cleanupError: Throwable? = null
    )

    data class FetchOutcome<F>(
        val frame: F?,
        val openedNow: Boolean,
        val openNanos: Long,
        val fetchNanos: Long,
        val error: Throwable? = null,
        val partialCleanupStatus: PartialCleanupStatus = PartialCleanupStatus.NOT_ALLOCATED,
        val cleanupError: Throwable? = null,
        val decodeFailed: Boolean = false
    )

    data class CloseOutcome(
        val status: CloseStatus,
        val error: Throwable? = null
    ) {
        val released: Boolean get() = status == CloseStatus.RELEASED
        val failed: Boolean get() = status == CloseStatus.FAILED
    }

    private var retriever: R? = null
    private var openFailed: Boolean = false
    private var closed: Boolean = false
    private val failureLog = mutableListOf<FailureEvent>()
    var lastError: Throwable? = null
        private set
    var lastCloseError: Throwable? = null
        private set

    fun failures(): List<FailureEvent> = failureLog.toList()

    private fun recordFailure(event: FailureEvent) {
        failureLog += event
        onFailure(event)
    }

    fun ensureOpen(): OpenOutcome {
        if (closed || openFailed || retriever != null) {
            return OpenOutcome(
                openedNow = false,
                openNanos = 0L,
                error = if (openFailed) lastError else null
            )
        }
        val t0 = System.nanoTime()
        var allocated: R? = null
        return try {
            val handle = allocate()
            allocated = handle
            initialize(handle)
            retriever = handle
            OpenOutcome(openedNow = true, openNanos = System.nanoTime() - t0)
        } catch (e: Throwable) {
            val isCancellation = e is CancellationException
            if (!isCancellation && e !is Exception) {
                allocated?.let { partial ->
                    try {
                        close(partial)
                    } catch (closeErr: Throwable) {
                        e.addSuppressed(closeErr)
                    }
                }
                throw e
            }
            var cleanupError: Throwable? = null
            val partialCleanupStatus = when (val partial = allocated) {
                null -> PartialCleanupStatus.NOT_ALLOCATED
                else -> try {
                    close(partial)
                    PartialCleanupStatus.RELEASED
                } catch (closeErr: Throwable) {
                    if (closeErr is CancellationException) throw closeErr
                    cleanupError = closeErr
                    e.addSuppressed(closeErr)
                    PartialCleanupStatus.FAILED
                }
            }
            if (isCancellation) {
                if (cleanupError != null) {
                    lastCloseError = cleanupError
                    recordFailure(
                        FailureEvent(
                            stage = ViewerSeekPreviewFailureStage.OPEN_CLEANUP,
                            targetMs = null,
                            error = cleanupError
                        )
                    )
                }
                throw e
            }
            openFailed = true
            lastError = e
            if (cleanupError != null) {
                lastCloseError = cleanupError
            }
            recordFailure(
                FailureEvent(
                    stage = ViewerSeekPreviewFailureStage.OPEN,
                    targetMs = null,
                    error = e,
                    cleanupError = cleanupError
                )
            )
            OpenOutcome(
                openedNow = false,
                openNanos = System.nanoTime() - t0,
                error = e,
                partialCleanupStatus = partialCleanupStatus,
                cleanupError = cleanupError
            )
        }
    }

    fun fetchFrame(timeMs: Long): FetchOutcome<F> {
        if (closed || openFailed) {
            return FetchOutcome(
                frame = null,
                openedNow = false,
                openNanos = 0L,
                fetchNanos = 0L,
                error = lastError
            )
        }
        val opened = ensureOpen()
        val active = retriever ?: return FetchOutcome(
            frame = null,
            openedNow = false,
            openNanos = opened.openNanos,
            fetchNanos = 0L,
            error = opened.error ?: lastError,
            partialCleanupStatus = opened.partialCleanupStatus,
            cleanupError = opened.cleanupError
        )
        val t0 = System.nanoTime()
        return try {
            val frame = decode(active, timeMs)
            FetchOutcome(
                frame = frame,
                openedNow = opened.openedNow,
                openNanos = opened.openNanos,
                fetchNanos = System.nanoTime() - t0
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            lastError = e
            recordFailure(
                FailureEvent(
                    stage = ViewerSeekPreviewFailureStage.DECODE,
                    targetMs = timeMs,
                    error = e
                )
            )
            FetchOutcome(
                frame = null,
                openedNow = opened.openedNow,
                openNanos = opened.openNanos,
                fetchNanos = System.nanoTime() - t0,
                error = e,
                decodeFailed = true
            )
        }
    }

    fun closeSession(): CloseOutcome {
        if (closed) return CloseOutcome(CloseStatus.NO_HANDLE)
        closed = true
        val active = retriever ?: return CloseOutcome(CloseStatus.NO_HANDLE)
        retriever = null
        return try {
            close(active)
            CloseOutcome(CloseStatus.RELEASED)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            lastError = e
            lastCloseError = e
            recordFailure(
                FailureEvent(
                    stage = ViewerSeekPreviewFailureStage.CLOSE,
                    targetMs = null,
                    error = e
                )
            )
            CloseOutcome(CloseStatus.FAILED, error = e)
        }
    }
}

internal fun createAndroidSeekPreviewSession(
    context: android.content.Context,
    uri: String,
    gestureId: Long,
    timingProbe: ViewerVideoTimingProbe? = null,
    allocate: () -> MediaMetadataRetriever = { MediaMetadataRetriever() },
    initialize: (MediaMetadataRetriever) -> Unit = { retriever ->
        nl.atlas.gallery.featureperf.AppTraceSpans.section("atlas_video_seek_open") {
            retriever.setDataSource(context, Uri.parse(uri))
        }
    },
    decode: (MediaMetadataRetriever, Long) -> Bitmap? = { retriever, timeMs ->
        nl.atlas.gallery.featureperf.AppTraceSpans.section("atlas_video_seek_frame") {
            retriever.getScaledFrameAtTime(
                timeMs.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135
            )
        }
    },
    close: (MediaMetadataRetriever) -> Unit = { retriever -> retriever.release() },
    logWarning: (String, String) -> Unit = { tag, msg -> android.util.Log.w(tag, msg) }
): ViewerSeekPreviewSession<MediaMetadataRetriever, Bitmap> =
    ViewerSeekPreviewSession(
        allocate = allocate,
        initialize = initialize,
        decode = decode,
        close = close,
        onFailure = { event ->
            val record = buildViewerSeekPreviewFailureRecord(
                stage = event.stage,
                gestureId = gestureId,
                targetMs = event.targetMs,
                error = event.error,
                cleanupError = event.cleanupError,
                mediaUri = uri
            )
            ViewerSeekPreviewDiagnostics.record(record)
            timingProbe?.recordSeekFailure(record)
            logWarning(SEEK_PREVIEW_LOG_TAG, record.formatLogMessage())
        }
    )

/** Pause when leaving the foreground; never auto-resume on a later event. */
internal fun viewerVideoMustPause(event: Lifecycle.Event): Boolean =
    event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP

/** Clamp user progress before converting to a video time (also used by TalkBack). */
internal fun viewerVideoSeekPosition(durationMs: Long, fraction: Float): Long {
    if (durationMs <= 0 || !fraction.isFinite()) return 0L
    return (durationMs.toDouble() * fraction.coerceIn(0f, 1f)).toLong()
        .coerceIn(0L, durationMs)
}

internal fun viewerVideoTimecode(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1_000L
    val minutes = seconds / 60L
    return if (minutes >= 60L)
        "%d:%02d:%02d".format(minutes / 60L, minutes % 60L, seconds % 60L)
    else "%d:%02d".format(minutes, seconds % 60L)
}

/**
 * Media3 only renders the decoded surface. The small, gallery-owned control
 * row lives above the unchanged filmstrip and bottom action pill, at the same
 * position for every video. Scrub frames are extracted on a single serialized
 * gesture-scoped retriever on IO, only while the seek thumb is held; no
 * thumbnails are persisted or added to MediaStore.
 */
@Composable
internal fun VideoPage(
    uri: String, resumePositionMs: Long = 0L,
    onSavePosition: (Long) -> Unit = {},
    /** Gets a main-thread reader of the playing position while mounted, then null. */
    onLivePosition: ((() -> Long)?) -> Unit = {},
    chromeVisible: Boolean = true,
    onToggleChrome: () -> Unit = {},
    bottomClearance: Dp = 164.dp,
    /** #142: with a [scrubBridge], the viewer's own bottom band has the controls. */
    landscape: Boolean = false,
    /** Drawn over the video surface until Media3 renders its first frame. */
    poster: (@Composable () -> Unit)? = null,
    /** Viewer-lifetime player host; null falls back to a page-scoped lazy host. */
    playerHost: ViewerVideoPlayerHost<ExoPlayer>? = null,
    /**
     * VIDEO-V2 (#961): the viewer's frame-strip link. When set, the filmstrip
     * is the scrubber and the row shows Save frame + a compact play pill;
     * standalone callers (null) keep the seek bar.
     */
    scrubBridge: ViewerVideoScrubBridge? = null,
    /** VIDEO-1 (#580): the viewer reads the touches on this video itself; null keeps the plain tap. */
    controls: ViewerVideoControls? = null,
    /** ROT-1 (#1192): a video that was playing when the phone turned plays again on its first load. */
    autoPlayOnLoad: Boolean = false,
    onAutoPlayConsumed: () -> Unit = {},
    /** VIDEO-AUTO (#1652): read at load; false consumes the start without playing. */
    autoPlayMayStart: () -> Boolean = { true }
) {
    val timingProbe = LocalViewerVideoTimingProbe.current
    val composeStartNanos = if (timingProbe != null) System.nanoTime() else 0L
    android.os.Trace.beginSection("atlas_video_page_compose")
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val activeHost = playerHost ?: remember {
        createAndroidViewerVideoPlayerHost(context.applicationContext, timingProbe)
    }
    // Standalone callers (Declutter, isolated tests) own their lazy host here.
    // Declared before the page detach effect so the page saves its checkpoint first.
    if (playerHost == null) {
        DisposableEffect(activeHost, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (viewerVideoMustPause(event)) {
                    activeHost.pauseIfActive()
                }
                if (event == Lifecycle.Event.ON_STOP) {
                    activeHost.releaseForBackground()
                } else if (event == Lifecycle.Event.ON_START) {
                    activeHost.onForeground()
                }
            }
            lifecycle.lifecycle.addObserver(observer)
            if (!lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                activeHost.releaseForBackground()
            }
            onDispose {
                lifecycle.lifecycle.removeObserver(observer)
                activeHost.release()
            }
        }
    }

    val latestSavePosition by rememberUpdatedState(onSavePosition)
    val latestLivePosition by rememberUpdatedState(onLivePosition)
    val landingRecorder = remember(uri) {
        object {
            val mountNanos = System.nanoTime()
            var compositionNanos = 0L
            var playerBuildNanos = 0L
            var playerViewCreateNanos = 0L
            var attachSwapNanos = 0L
            var createdPlayer = false
            var recordedComposition = false
            var recordedFirstFrame = false
        }
    }

    var boundPlayer by remember(uri, activeHost) { mutableStateOf<ExoPlayer?>(null) }
    var activeOwnerToken by remember(uri, activeHost) { mutableLongStateOf(0L) }
    var activeListener by remember(uri, activeHost) {
        mutableStateOf<androidx.media3.common.Player.Listener?>(null)
    }
    var videoView by remember(uri, activeHost) { mutableStateOf<PlayerView?>(null) }
    var localResumePositionMs by remember(uri) { mutableLongStateOf(resumePositionMs.coerceAtLeast(0L)) }
    // The visible position and play intent follow Media3 (including completion).
    // Reading the player only on main also keeps Find Similar's live reader safe.
    var playbackPositionMs by remember(uri) { mutableLongStateOf(resumePositionMs.coerceAtLeast(0L)) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var playing by remember(uri) { mutableStateOf(false) }
    var firstFrameRendered by remember(uri) { mutableStateOf(false) }
    var actuallyPlaying by remember(uri) { mutableStateOf(false) }
    var playbackFailure by remember(uri, activeHost) {
        mutableStateOf<androidx.media3.common.PlaybackException?>(null)
    }
    var retrying by remember(uri, activeHost) { mutableStateOf(false) }
    var attempt by remember(uri, activeHost) { mutableLongStateOf(0L) }
    var seeking by remember(uri) { mutableStateOf(false) }
    var resumeAfterSeeking by remember(uri) { mutableStateOf(false) }

    var bridgeToken by remember(uri, activeHost) { mutableLongStateOf(0L) }
    var resumeAfterStripScrub by remember(uri) { mutableStateOf(false) }

    fun detachPageState(player: ExoPlayer) {
        controls?.unbind()
        scrubBridge?.detach(bridgeToken)
        bridgeToken = 0L
        player.setScrubbingModeEnabled(false)
        player.setSeekParameters(SeekParameters.EXACT)
        latestLivePosition(null)
        val checkpoint = viewerPlaybackCheckpoint(
            player.currentPosition, player.duration,
            player.playbackState == androidx.media3.common.Player.STATE_ENDED
        )
        localResumePositionMs = checkpoint
        latestSavePosition(checkpoint)
        activeListener?.let { player.removeListener(it) }
        activeListener = null
        ++attempt
        playbackFailure = null
        retrying = false
        seeking = false
        resumeAfterSeeking = false
        videoView?.let { view ->
            if (view.player === player) view.player = null
        }
        boundPlayer = null
        activeOwnerToken = 0L
        firstFrameRendered = false
        actuallyPlaying = false
        playing = false
    }

    // Each attempt owns its listener, including callbacks delivered during prepare().
    fun installAttemptListener(player: ExoPlayer, token: Long) {
        activeListener?.let { player.removeListener(it) }
        val currentAttempt = ++attempt
        fun isCurrent() = activeHost.isOwner(token) && attempt == currentAttempt
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() {
                if (isCurrent()) {
                    firstFrameRendered = true
                    if (timingProbe != null && !landingRecorder.recordedFirstFrame) {
                        landingRecorder.recordedFirstFrame = true
                        timingProbe.recordLanding(
                            ViewerVideoTimingProbe.LandingSample(
                                index = timingProbe.snapshotLandings().size,
                                compositionMs = landingRecorder.compositionNanos / 1_000_000.0,
                                playerBuildMs = landingRecorder.playerBuildNanos / 1_000_000.0,
                                playerViewCreateMs = landingRecorder.playerViewCreateNanos / 1_000_000.0,
                                attachSwapMs = landingRecorder.attachSwapNanos / 1_000_000.0,
                                mountToFirstFrameMs = (System.nanoTime() - landingRecorder.mountNanos) / 1_000_000.0,
                                createdPlayer = landingRecorder.createdPlayer
                            )
                        )
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isCurrent()) {
                    actuallyPlaying = isPlaying
                    if (isPlaying && retrying) {
                        playbackFailure = null
                        retrying = false
                    }
                }
            }
            // #961: a decoder taken back by the system (another app, or
            // thumbnail and frame-strip decodes, can need it) left the page
            // black. Prepare again, twice at most per attempt, before VIDEO-E1
            // shows the error and its Try again action.
            private var recoveries = 0
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val owner = isCurrent()
                val retry = owner && recoveries < VIDEO_PLAYER_RECOVERIES
                android.util.Log.w(
                    "AtlasVideoPlayer",
                    "player error ${error.errorCodeName} (${error.errorCode}) owner=$owner " +
                        "recovery=${recoveries + 1}/$VIDEO_PLAYER_RECOVERIES retry=$retry\n" +
                        stripPrivateMediaUri(error.stackTraceToString(), uri)
                )
                if (!owner) return
                if (retry) {
                    recoveries++
                    player.prepare()
                    return
                }
                playbackFailure = error
                retrying = false
                actuallyPlaying = false
                playing = false
                firstFrameRendered = false
                seeking = false
                resumeAfterSeeking = false
                android.util.Log.w("AtlasVideoPlayback",
                    "Media3 " + error.errorCodeName + ": " +
                        stripPrivateMediaUri(error.stackTraceToString(), uri))
            }
        }
        activeListener = listener
        player.addListener(listener)
    }

    fun retryPlayback() {
        val player = boundPlayer ?: return
        val token = activeOwnerToken
        if (!activeHost.isOwner(token) || playbackFailure == null || retrying) return
        retrying = true
        firstFrameRendered = false
        installAttemptListener(player, token)
        player.prepare()
        if (activeHost.isOwner(token) && retrying) player.play()
    }

    // Lazily acquire or reuse the single viewer ExoPlayer off the composition
    // path on the main looper, attaching the listener before prepare().
    LaunchedEffect(uri, activeHost, activeHost.foregroundEpoch) {
        if (activeHost.isBackgrounded) return@LaunchedEffect
        firstFrameRendered = false
        actuallyPlaying = false
        playing = false
        val result = activeHost.acquireAndLoad(
            uri = uri,
            startPositionMs = localResumePositionMs,
            beforePrepare = { player, token ->
                installAttemptListener(player, token)
                latestLivePosition {
                    if (activeHost.isOwner(token)) player.currentPosition else localResumePositionMs
                }
            },
            onForceDetach = { player -> detachPageState(player) }
        ) ?: return@LaunchedEffect
        landingRecorder.createdPlayer = result.created
        landingRecorder.playerBuildNanos = result.createNanos
        landingRecorder.attachSwapNanos = result.swapNanos
        activeOwnerToken = result.token
        boundPlayer = result.player
        actuallyPlaying = result.player.isPlaying
        controls?.bind(uri, ViewerExoVideoPort(result.player, { activeHost.isOwner(result.token) }, controls::stopped))
        if (autoPlayOnLoad && activeHost.isOwner(result.token)) {
            onAutoPlayConsumed()
            if (autoPlayMayStart()) result.player.play()
        }
    }

    DisposableEffect(uri, activeHost) {
        onDispose {
            val token = activeOwnerToken
            if (token != 0L) {
                activeHost.detach(token) { player -> detachPageState(player) }
            } else {
                scrubBridge?.detach(bridgeToken)
                latestLivePosition(null)
                videoView?.player = null
            }
        }
    }

    // VIDEO-V2 (#961): the bound player drives the viewer's frame strip.
    LaunchedEffect(boundPlayer, activeOwnerToken, scrubBridge) {
        val player = boundPlayer ?: return@LaunchedEffect
        val bridge = scrubBridge ?: return@LaunchedEffect
        val token = activeOwnerToken
        if (!activeHost.isOwner(token)) return@LaunchedEffect
        bridgeToken = bridge.attach(uri, object : ViewerVideoScrubBridge.Controller {
            override fun currentPositionMs(): Long =
                if (activeHost.isOwner(token)) player.currentPosition.coerceAtLeast(0L)
                else playbackPositionMs
            override fun beginScrub() {
                if (!activeHost.isOwner(token)) return
                resumeAfterStripScrub = player.playWhenReady &&
                    player.playbackState != androidx.media3.common.Player.STATE_ENDED
                player.pause()
                // #961 rev 4: Media3 scrubbing mode renders the frame at each
                // seek (not the nearest key frame, which stepped about once a
                // second on phone video) and drops superseded seeks. While it
                // is on, isPlaying reads false; play state here uses playWhenReady.
                player.setSeekParameters(SeekParameters.EXACT)
                player.setScrubbingModeEnabled(true)
            }
            // A scrub to the very end stops just short of it, so the player
            // does not end playback and jump its reported position.
            fun target(positionMs: Long): Long {
                val d = player.duration
                return if (d > 0) positionMs.coerceIn(0L, d - 1) else positionMs.coerceAtLeast(0L)
            }
            override fun scrubTo(positionMs: Long) {
                if (!activeHost.isOwner(token)) return
                val t = target(positionMs)
                player.seekTo(t)
                playbackPositionMs = t
            }
            override fun endScrub(positionMs: Long) {
                if (!activeHost.isOwner(token)) return
                player.setScrubbingModeEnabled(false)
                player.setSeekParameters(SeekParameters.EXACT)
                val t = target(positionMs)
                player.seekTo(t)
                playbackPositionMs = t
                if (resumeAfterStripScrub) player.play()
                resumeAfterStripScrub = false
            }
            override fun togglePlay() {
                if (!activeHost.isOwner(token)) return
                if (player.playWhenReady) player.pause()
                else {
                    if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) player.seekTo(0L)
                    player.play()
                }
            }
        })
    }

    LaunchedEffect(boundPlayer, activeOwnerToken) {
        val player = boundPlayer ?: return@LaunchedEffect
        val token = activeOwnerToken
        while (activeHost.isOwner(token)) {
            if (scrubBridge?.scrubbing != true) {
                playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            }
            durationMs = player.duration.takeIf { it > 0L } ?: 0L
            playing = player.playWhenReady &&
                player.playbackState != androidx.media3.common.Player.STATE_ENDED
            scrubBridge?.let { bridge ->
                if (bridge.isAttached(bridgeToken)) {
                    bridge.durationMs = durationMs
                    bridge.playing = playing
                }
            }
            delay(180)
        }
    }

    var seekFraction by remember(uri) { mutableFloatStateOf(0f) }
    val progress = if (seeking) seekFraction else if (durationMs > 0L)
        (playbackPositionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
        else 0f
    val targetMs = if (seeking) viewerVideoSeekPosition(durationMs, seekFraction) else null
    var seekPreview by remember(uri) { mutableStateOf<Bitmap?>(null) }
    val latestTargetMs = rememberUpdatedState(targetMs)
    val latestDurationMs = rememberUpdatedState(durationMs)
    val latestSeekUri = rememberUpdatedState(uri)
    val latestSeeking = rememberUpdatedState(seeking)
    var seekGestureEpoch by remember { mutableLongStateOf(0L) }

    // One MediaMetadataRetriever per seek gesture: opened once on drag start on
    // a single serialized IO worker, reused across scrub positions, and released
    // on that same serialized worker when the drag ends or the page/URI changes.
    LaunchedEffect(uri, seeking) {
        seekPreview = null
        if (!seeking) return@LaunchedEffect
        val gestureId = ++seekGestureEpoch
        val seekDispatcher = Dispatchers.IO.limitedParallelism(1)
        val session = createAndroidSeekPreviewSession(
            context = context,
            uri = uri,
            gestureId = gestureId,
            timingProbe = timingProbe
        )
        try {
            val earlyOpen = withContext(seekDispatcher) { session.ensureOpen() }
            if (earlyOpen.openedNow) {
                timingProbe?.retrieverOpenCount?.incrementAndGet()
            } else if (earlyOpen.error != null) {
                timingProbe?.retrieverOpenFailureCount?.incrementAndGet()
                when (earlyOpen.partialCleanupStatus) {
                    ViewerSeekPreviewSession.PartialCleanupStatus.RELEASED ->
                        timingProbe?.retrieverPartialCleanupCount?.incrementAndGet()
                    ViewerSeekPreviewSession.PartialCleanupStatus.FAILED ->
                        timingProbe?.retrieverCleanupFailureCount?.incrementAndGet()
                    ViewerSeekPreviewSession.PartialCleanupStatus.NOT_ALLOCATED -> Unit
                }
            }
            var pendingOpenNanos = if (earlyOpen.openedNow) earlyOpen.openNanos else 0L
            var pendingOpenedFlag = earlyOpen.openedNow
            snapshotFlow { latestTargetMs.value }
                .distinctUntilChanged()
                .collectLatest { requestedMs ->
                    val timeMs = requestedMs ?: return@collectLatest
                    if (latestDurationMs.value <= 0L) return@collectLatest
                    delay(100)
                    val outcome = withContext(seekDispatcher) {
                        session.fetchFrame(timeMs)
                    }
                    val totalOpenNanos = pendingOpenNanos + outcome.openNanos
                    val openedHere = pendingOpenedFlag || outcome.openedNow
                    pendingOpenNanos = 0L
                    pendingOpenedFlag = false
                    if (outcome.openedNow) {
                        timingProbe?.retrieverOpenCount?.incrementAndGet()
                    }
                    if (outcome.decodeFailed) {
                        timingProbe?.retrieverDecodeFailureCount?.incrementAndGet()
                    }
                    val stillValid = seekGestureEpoch == gestureId &&
                        latestSeeking.value &&
                        latestSeekUri.value == uri &&
                        latestTargetMs.value == timeMs
                    if (stillValid) {
                        seekPreview = outcome.frame
                        timingProbe?.recordSeek(
                            ViewerVideoTimingProbe.SeekSample(
                                step = timingProbe.snapshotSeekSamples().size,
                                targetMs = timeMs,
                                openMs = totalOpenNanos / 1_000_000.0,
                                fetchMs = outcome.fetchNanos / 1_000_000.0,
                                totalMs = (totalOpenNanos + outcome.fetchNanos) / 1_000_000.0,
                                openedRetriever = openedHere,
                                gotFrame = outcome.frame != null,
                                errorClass = outcome.error?.let { it::class.java.name }
                            )
                        )
                    } else {
                        timingProbe?.staleFrameDropCount?.incrementAndGet()
                    }
                }
        } finally {
            withContext(NonCancellable + seekDispatcher) {
                when (session.closeSession().status) {
                    ViewerSeekPreviewSession.CloseStatus.RELEASED ->
                        timingProbe?.retrieverReleaseCount?.incrementAndGet()
                    ViewerSeekPreviewSession.CloseStatus.FAILED ->
                        timingProbe?.retrieverCleanupFailureCount?.incrementAndGet()
                    ViewerSeekPreviewSession.CloseStatus.NO_HANDLE -> Unit
                }
            }
            if (seekGestureEpoch == gestureId) {
                seekPreview = null
            }
        }
    }

    videoView?.let { PlaybackKeepScreenOn(it, actuallyPlaying) }
    Box(Modifier.fillMaxSize()) {
        val activePlayer = boundPlayer
        if (activePlayer != null) {
            key(uri, activeOwnerToken) {
                AndroidView(
                    factory = { ctx ->
                        val viewStart = System.nanoTime()
                        PlayerView(ctx).apply {
                            useController = false
                            this.player = activePlayer
                        }.also { view ->
                            landingRecorder.playerViewCreateNanos = System.nanoTime() - viewStart
                            videoView = view
                        }
                    },
                    update = { view ->
                        if (view.player !== activePlayer) view.player = activePlayer
                    },
                    onRelease = { view ->
                        view.player = null
                        if (videoView === view) videoView = null
                    },
                    modifier = Modifier.fillMaxSize().viewerVideoZoomLayer(controls)
                )
            }
        }
        // FLOW-6 (#715, VIEW:V17): the poster stays opaque until Media3 has
        // rendered the first frame, then dissolves over it instead of
        // vanishing in one frame (the surface may present a vsync later).
        // A retry or new attempt resets firstFrameRendered: it shows at once.
        val posterAlpha = rememberViewerPosterAlpha(key = uri to activeOwnerToken,
            firstFrame = firstFrameRendered, durationMs = AtlasMotion.VIDEO_FIRST_FRAME_MS)
        // Read the alpha only in the layer below; composition sees one flip.
        val posterFading by remember(posterAlpha) { derivedStateOf { posterAlpha.value > 0f } }
        if (poster != null && (viewerVideoLayers(focused = true, rapidlyChanging = false,
                settled = true, firstFrameRendered = firstFrameRendered).poster || posterFading)) {
            Box(Modifier.fillMaxSize().viewerVideoZoomLayer(controls).graphicsLayer { alpha = posterAlpha.value }
                .testTag("atlas-viewer-video-first-frame-poster")) {
                poster()
            }
        }
        // The Android video surface has no tap action. This transparent
        // Compose layer gives touch users the same chrome toggle as TalkBack
        // without stealing horizontal pager drags. With [controls] the page
        // around it reads the touches (#580); this layer then only keeps them
        // away from the surface.
        Box(Modifier.fillMaxSize().pointerInput(uri, controls == null) {
            if (controls == null) detectTapGestures(onTap = { onToggleChrome() })
        })
        // The error is independent of chrome visibility, and only its retry
        // action handles touches. The poster/black ground and pager stay mounted.
        if (playbackFailure != null || retrying) {
            AtlasGalleryTheme(dark = true) {
                val panel = Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 14.dp, end = 14.dp, bottom = bottomClearance)
                    .fillMaxWidth()
                    .onSizeChanged { controls?.errorPanelPx = it.height }
                    .clip(RoundedCornerShape(AtlasTokens.Radii.Slab))
                    .background(AtlasTokens.Colors.Viewer.MediaTrack)
                    .padding(vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("atlas-video-error-panel")
                if (controls != null) DisposableEffect(controls) { onDispose { controls.errorPanelPx = 0 } }
                if (retrying) {
                    AtlasGalleryLoading(
                        message = "Trying again…", modifier = panel, bottomInset = 0.dp,
                        compact = true
                    )
                } else {
                    AtlasEmptyState(
                        title = "Can't play this video", actionLabel = "Try again",
                        onAction = { retryPlayback() }, modifier = panel,
                        bottomInset = 0.dp, compact = true
                    )
                }
            }
        }
        val separateVideoControls = scrubBridge == null || !landscape
        if (separateVideoControls) AnimatedVisibility(chromeVisible && playbackFailure == null && !retrying,
            modifier = Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(start = 14.dp, end = 14.dp, bottom = bottomClearance),
            enter = CHROME_ENTER, exit = CHROME_EXIT
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (scrubBridge != null) {
                    // VIDEO-V2/V3 (#961): the filmstrip is the scrubber, so no
                    // seek bar, only the compact play pill. #142: Save frame is
                    // one of the named actions below.
                    ViewerVideoCompactRow(
                        playing = playing,
                        positionMs = playbackPositionMs,
                        durationMs = durationMs,
                        enabled = boundPlayer != null,
                        onTogglePlay = { scrubBridge.togglePlay() }
                    )
                } else {
                if (seeking) {
                    Box(Modifier.size(176.dp, 110.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AtlasTokens.Colors.Viewer.MediaTrack)
                        .testTag("atlas-video-seek-preview"),
                        contentAlignment = Alignment.Center) {
                        seekPreview?.let { frame ->
                            Image(frame.asImageBitmap(), contentDescription = null,
                                modifier = Modifier.fillMaxSize()
                                    .testTag("atlas-video-seek-frame"),
                                contentScale = ContentScale.Crop)
                        }
                        Text(viewerVideoTimecode(targetMs ?: 0L),
                            color = Color.White, fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .background(AtlasTokens.Colors.Viewer.Scrim)
                                .padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                // BRAND-V01 (#785): the seek row is not an action slab. It sits
                // on a transparent black scrim so the white time and track stay
                // readable over bright video, with 22 dp secondary corners.
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                    .clip(RoundedCornerShape(VIEWER_MENU_RADIUS))
                    .background(AtlasTokens.Colors.Viewer.Scrim)
                    .padding(horizontal = 4.dp)
                    .testTag("atlas-video-controls"),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val player = boundPlayer ?: return@IconButton
                            if (player.playWhenReady) player.pause()
                            else {
                                if (player.playbackState ==
                                    androidx.media3.common.Player.STATE_ENDED) player.seekTo(0L)
                                player.play()
                            }
                        },
                        modifier = Modifier.size(VIEWER_TARGET).testTag("atlas-video-play-pause")
                    ) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) "Pause video" else "Play video", tint = Color.White)
                    }
                    Text(viewerVideoTimecode(if (seeking) targetMs ?: 0L else playbackPositionMs),
                        color = Color.White, fontSize = 12.sp)
                    Slider(
                        value = progress,
                        onValueChange = { value ->
                            val player = boundPlayer ?: return@Slider
                            if (!seeking) {
                                resumeAfterSeeking = player.playWhenReady
                                player.pause()
                                seeking = true
                            }
                            seekFraction = value.coerceIn(0f, 1f)
                        },
                        onValueChangeFinished = {
                            val player = boundPlayer
                            if (seeking) {
                                if (player != null) {
                                    val atMs = viewerVideoSeekPosition(durationMs, seekFraction)
                                    player.seekTo(atMs)
                                    playbackPositionMs = atMs
                                    if (resumeAfterSeeking) player.play()
                                }
                                seeking = false
                            }
                        },
                        enabled = durationMs > 0L && boundPlayer != null,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = AtlasTokens.Colors.Viewer.SeekInactive),
                        modifier = Modifier.weight(1f)
                            .testTag("atlas-video-seek")
                            .semantics { contentDescription = "Seek video" }
                    )
                    Text(viewerVideoTimecode(durationMs),
                        color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 8.dp))
                }
                }
            }
        }
    }
    if (timingProbe != null && !landingRecorder.recordedComposition) {
        landingRecorder.recordedComposition = true
        landingRecorder.compositionNanos = System.nanoTime() - composeStartNanos
    }
    android.os.Trace.endSection()
}

/** Keep only the playback host awake, never the whole Activity or a background player. */
@Composable
internal fun PlaybackKeepScreenOn(view: View, playing: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle, playing) {
        fun reconcile() {
            view.keepScreenOn = playing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        val observer = LifecycleEventObserver { _, event ->
            // Clear synchronously even before the playback state recomposes.
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY) {
                view.keepScreenOn = false
            } else {
                reconcile()
            }
        }
        lifecycle.addObserver(observer)
        reconcile()
        onDispose {
            lifecycle.removeObserver(observer)
            view.keepScreenOn = false
        }
    }
}

/**
 * VS-S2b (#468): the viewer's "Find similar" hook, supplied by the host. It
 * gets the shown item and, for a video, the frame time on screen (ms).
 */
class ViewerFindSimilar(val onFindSimilar: (MediaRecord, Long?) -> Unit)

/** IDS-11 (#478): the viewer's "Swap person" hook, supplied by the host. */
class ViewerSwapPerson(
    /** Off main: true when this photo is a supported still image (SwapPersonEligibility). */
    val eligible: suspend (MediaRecord) -> Boolean,
    val open: (MediaRecord) -> Unit
)

/** VS-F2b (#468): the viewer's "Find this person" hook, supplied by the host. */
class ViewerFaceSearch(
    /** Off main: true when [MediaRecord] has indexed faces under the live grant. */
    val hasFaces: suspend (MediaRecord) -> Boolean,
    val onFindPerson: (MediaRecord) -> Unit
)

/**
 * The displayed (EXIF-oriented) pixel size of [media]: the full decode once
 * it landed, else MediaStore's size with a 90/270 rotation applied. Face boxes
 * are normalised to the same oriented frame the face decoder read.
 */
internal fun viewerOrientedSize(media: MediaRecord, decoded: IntSize): IntSize = when {
    decoded.width > 0 && decoded.height > 0 -> decoded
    media.widthPixels <= 0 || media.heightPixels <= 0 -> IntSize.Zero
    media.orientationDegrees % 180 != 0 -> IntSize(media.heightPixels, media.widthPixels)
    else -> IntSize(media.widthPixels, media.heightPixels)
}

/** Height / width, or 0 while unknown. */
internal fun viewerAspect(size: IntSize): Float =
    if (size.width > 0 && size.height > 0) size.height.toFloat() / size.width else 0f

/** Box (normalised to the image) mapped into a ContentScale.Fit viewport, in px. */
internal fun fitFaceRect(
    box: IndexedFaceBox, viewportW: Float, viewportH: Float, imageW: Int, imageH: Int
): Rect? {
    if (imageW <= 0 || imageH <= 0 || viewportW <= 0f || viewportH <= 0f) return null
    val scale = minOf(viewportW / imageW, viewportH / imageH)
    val w = imageW * scale
    val h = imageH * scale
    val left = (viewportW - w) / 2f
    val top = (viewportH - h) / 2f
    return Rect(left + box.left.coerceIn(0f, 1f) * w, top + box.top.coerceIn(0f, 1f) * h,
        left + box.right.coerceIn(0f, 1f) * w, top + box.bottom.coerceIn(0f, 1f) * h)
}

@Composable
private fun FaceHighlightOverlay(boxes: List<IndexedFaceBox>, image: IntSize) {
    if (image == IntSize.Zero) return
    Canvas(Modifier.fillMaxSize().testTag("atlas-viewer-face-highlight")
        .semantics { contentDescription = "${boxes.size} matched face highlighted" }) {
        val stroke = 3.dp.toPx()
        for (box in boxes) {
            val r = fitFaceRect(box, size.width, size.height, image.width, image.height) ?: continue
            drawRoundRect(AtlasTokens.Colors.Viewer.SelectionAccent, topLeft = r.topLeft, size = r.size,
                cornerRadius = CornerRadius(stroke * 2), style = Stroke(width = stroke))
        }
    }
}

/** SAME-SPOT (#1774): "Same spot" over the visit's month, white and ink-secondary. */
@Composable
private fun ViewerTopLabel(label: Pair<String, String>, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}.testTag("atlas-viewer-top-label")) {
        Text(label.first, color = Color.White, maxLines = 2,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        Text(label.second, color = AtlasTokens.Colors.Dark.InkSecondary, maxLines = 2,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp))
    }
}

@Composable
private fun rememberViewerFileRename(
    items: List<MediaRecord>,
    access: ViewerAccess,
    onFileRenamed: ((MediaRecord, String) -> Unit)?
): ViewerFileRenameController {
    val context = LocalContext.current
    // ALBUM-M1d: keep the file rename state out of the large viewer composable.
    // The pending exact URI and target survive Activity recreation around Android consent.
    // The consent UI is owned by Android and may outlive this Activity. Preserve
    // the selected row snapshot as well as the request fields, so the result
    // callback does not depend on the gallery list having finished reloading.
    var renameSource by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.listSaver<MediaRecord?, Any>(
            save = { source ->
                if (source == null) emptyList()
                else listOf(source.id, source.uri, source.name, source.relativePath,
                    source.sizeBytes, source.takenAtMillis, source.isVideo,
                    source.durationMillis, source.volumeName)
            },
            restore = { saved ->
                if (saved.isEmpty()) null else MediaRecord(
                    id = saved[0] as Long,
                    uri = saved[1] as String,
                    name = saved[2] as String,
                    relativePath = saved[3] as String,
                    sizeBytes = saved[4] as Long,
                    takenAtMillis = saved[5] as Long,
                    isVideo = saved[6] as Boolean,
                    durationMillis = saved[7] as Long,
                    volumeName = saved[8] as String
                )
            }
        )
    ) { mutableStateOf<MediaRecord?>(null) }
    var renameBase by rememberSaveable { mutableStateOf("") }
    var renameBusy by rememberSaveable { mutableStateOf(false) }
    var renameError by rememberSaveable { mutableStateOf<String?>(null) }
    var renamedNames by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.listSaver<Map<String, String>, String>(
            save = { names -> names.entries.flatMap { listOf(it.key, it.value) } },
            restore = { pairs ->
                pairs.chunked(2).mapNotNull { pair ->
                    if (pair.size == 2) pair[0] to pair[1] else null
                }.toMap()
            }
        )
    ) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val renameScope = rememberCoroutineScope()
    val latestFileRenamed by rememberUpdatedState(onFileRenamed)
    var pendingRenameUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRenameOriginal by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRenameTarget by rememberSaveable { mutableStateOf<String?>(null) }
    // A restored busy flag with no pending Android consent means the prepare/apply job
    // died with the old composition (recreation): free the dialog instead of locking it.
    LaunchedEffect(Unit) {
        if (renameBusy && pendingRenameUri == null) {
            renameBusy = false
            renameError = "Rename was interrupted; check the name in Details and try again"
            android.util.Log.w("AtlasFileRename", "Rename job interrupted by recreation; busy flag reset")
        }
    }

    fun completeRename(result: FileRenameOutcome) {
        renameBusy = false
        when (result) {
            is FileRenameOutcome.Confirmed -> {
                val uri = result.source.uri
                renamedNames = renamedNames + (uri to result.actualName)
                renameSource = null
                renameError = null
                latestFileRenamed?.invoke(result.source, result.actualName)
                Toast.makeText(context, "File renamed", Toast.LENGTH_SHORT).show()
            }
            is FileRenameOutcome.Refused -> {
                renameError = result.reason
                android.util.Log.w("AtlasFileRename", result.reason, result.error)
                Toast.makeText(context, "Couldn't rename file: ${result.reason}",
                    Toast.LENGTH_LONG).show()
            }
            is FileRenameOutcome.Consent -> {
                renameError = "Android consent is required again"
                android.util.Log.w("AtlasFileRename", "Android consent is required again")
            }
        }
    }

    val renameLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uri = pendingRenameUri
        val oldName = pendingRenameOriginal
        val target = pendingRenameTarget
        pendingRenameUri = null
        pendingRenameOriginal = null
        pendingRenameTarget = null
        val source = uri?.let { exact ->
            (renameSource?.takeIf { it.uri == exact } ?: items.firstOrNull { it.uri == exact })
                ?.let { original ->
                    if (oldName == null || (original.name != oldName &&
                        renamedNames[original.uri] != oldName)) null
                    else original.copy(name = oldName)
                }
        }
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            renameBusy = false
            renameSource = null
            renameError = "Android rename consent was canceled"
            Toast.makeText(context, "Rename canceled", Toast.LENGTH_SHORT).show()
            android.util.Log.i("AtlasFileRename", "Android rename consent was canceled")
        } else if (source == null || oldName == null || target == null ||
            !viewerCanChangeInMediaStore(source.uri, Build.VERSION.SDK_INT)) {
            renameBusy = false
            renameSource = null
            renameError = "Selected file changed while Android consent was open"
            Toast.makeText(context, "Couldn't rename file: $renameError", Toast.LENGTH_LONG).show()
            android.util.Log.w("AtlasFileRename", renameError!!)
        } else {
            renameScope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    MediaStoreFileRename.apply(context, source, target)
                }
                completeRename(outcome)
            }
        }
    }

    fun startRename(source: MediaRecord, typedBase: String) {
        val knownName = source.name
        if (renameBusy || access != ViewerAccess.LIBRARY || onFileRenamed == null ||
            !viewerCanChangeInMediaStore(source.uri, Build.VERSION.SDK_INT)) return
        val draft = planFileNameRename(knownName, typedBase, emptySet())
        if (draft !is FileNameRenameDecision.Ready) {
            renameError = (draft as FileNameRenameDecision.Refused).reason
            return
        }
        renameSource = source
        renameBusy = true
        renameError = null
        renameScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                MediaStoreFileRename.prepare(context, source, draft.targetName)
            }
            when (prepared) {
                is FileRenameOutcome.Consent -> {
                    pendingRenameUri = source.uri
                    pendingRenameOriginal = knownName
                    pendingRenameTarget = draft.targetName
                    try {
                        renameLauncher.launch(IntentSenderRequest.Builder(prepared.sender).build())
                    } catch (failure: Exception) {
                        pendingRenameUri = null
                        pendingRenameOriginal = null
                        pendingRenameTarget = null
                        completeRename(FileRenameOutcome.Refused(
                            "Android rename consent could not open: ${failure.message}", failure))
                    }
                }
                is FileRenameOutcome.Confirmed -> completeRename(prepared)
                is FileRenameOutcome.Refused -> completeRename(prepared)
            }
        }
    }


    return ViewerFileRenameController(
        names = renamedNames,
        open = { photo ->
            if (!renameBusy) {
                renameSource = photo
                renameBase = fileRenameStem(photo.name)
                renameError = null
            }
        },
        dialog = {
                    val sourceToRename = renameSource
                    if (sourceToRename != null) {
                        val currentName = sourceToRename.name
                        FileRenameDialog(
                            currentName = currentName, base = renameBase,
                            onBase = { renameBase = it; renameError = null },
                            busy = renameBusy, error = renameError,
                            onSave = { startRename(sourceToRename, renameBase) },
                            onClose = { if (!renameBusy) renameSource = null }
                        )
                    }
        }
    )
}

private class ViewerFileRenameController(
    val names: Map<String, String>,
    val open: (MediaRecord) -> Unit,
    val dialog: @Composable () -> Unit
)
