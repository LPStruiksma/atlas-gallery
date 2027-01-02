package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.atOwnEnd
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import androidx.compose.runtime.CompositionLocalProvider
import nl.atlas.gallery.featuredesign.scrolledFromTop
import nl.atlas.gallery.featuredesign.AtlasHeaderOverGrid
import nl.atlas.gallery.featuredesign.rememberAtlasHeaderMotion
import nl.atlas.gallery.featuredesign.rememberOpenHeaderHeight
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import androidx.compose.animation.core.animate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import nl.atlas.gallery.featureorganization.groupFullySelected
import nl.atlas.gallery.featureorganization.toggleGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.featuremedia.GridThumbnailPrefetch
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.AnimatedImageBadge
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.featuremedia.isAnimatedMedia
import nl.atlas.gallery.featuremedia.mayBeAnimated
import nl.atlas.gallery.SharedPhotoOrigins
import nl.atlas.gallery.measureViewerReturn
import nl.atlas.gallery.timelineSort
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.onClick
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.pow

private const val TIMELINE_PREFS = "atlas_featuregrid_density"
private const val TIMELINE_HEADER_CONTENT_TYPE = 0
private const val TIMELINE_MEDIA_CONTENT_TYPE = 1

// Instrumentation waits on the mounted plan, not a tag from the previous publication.
internal val TimelineAnchorPublication = SemanticsPropertyKey<Long>("AtlasTimelineAnchorPublication")
private var SemanticsPropertyReceiver.timelineAnchorPublication by TimelineAnchorPublication

/** Accessibility action label that replaces the removed "Original" button (#494). */
const val ORIGINAL_PROPORTIONS_ACTION = "Original proportions"
/** TalkBack density actions that replace the removed "View as" chip row (#514). */
const val LARGER_TILES_ACTION = "Larger tiles"
const val SMALLER_TILES_ACTION = "Smaller tiles"

private class TimelinePlan(
    val source: List<MediaRecord>,
    val publication: GridCatalogIdentity,
    val sort: TimelineSort,
    val density: GridDensity,
    val bounds: GridViewportGeometry,
    val geometry: TimelineGridGeometry,
    /** What else decides which photo stands where; the current day only renames headings. */
    val grouping: List<Any?>,
    val incrementalScrollTarget: TimelineScrollTarget? = null
)

/**
 * #507: sideways offset (drawn px) that keeps the photo under the fingers at
 * the same screen x when the column count changes at commit. Its new layout
 * left is [newLeftPx] with side [newCellPx]; it was drawn with the focus
 * [fractionX] of the way across it; [visualScale] is the layer scale.
 */
internal fun zoomHandoffShiftPx(focusX: Float, fractionX: Float, newLeftPx: Float,
    newCellPx: Float, visualScale: Float): Float =
    visualScale * (focusX - newLeftPx - fractionX.coerceIn(0f, 1f) * newCellPx)

/**
 * FLOW-1 (#711): one two-layer pinch, from its first sample until it has
 * settled. Screen coordinates are the grid composable's own.
 */
private class CrossPinch(
    /** The level (density ordinal) the live grid shows; the pinch is measured from it. */
    val baseLevel: Int,
    val anchorIndex: Int,
    val anchorKey: String,
    val fractionX: Float,
    val fractionY: Float,
    /** Finger focus when the pinch started; the anchor point stays here. */
    val focus: Offset,
    /** The anchor photo's rectangle in the live grid at rest. */
    val baseAnchor: Rect,
    val startPaddingPx: Int,
    val topPaddingPx: Int
) {
    /** Release animation running: further samples are ignored. Main thread only. */
    var settling: Boolean = false
    /** Where the pinched point ends when the fingers moved it; null = where it started. */
    var commitFocusY: Float? = null
    /** #1441: this is no pinch but the way into a visit of the seven columns, or back out of one. */
    var enters: PrecisionVisit? = null
    var returns: PrecisionVisit? = null
}

private const val CROSS_MAX_LEVEL = 4 // GridDensity.YEAR.ordinal

/** What a tap on a photo does, in TalkBack's words. */
private fun tileAction(media: MediaRecord, selecting: Boolean) = (if (selecting) "Select " else "Open ") + media.name

/** #1912: the ladder's stop at density level [level]; the one-photo rows are level -1. */
private fun stopAtLevel(level: Int): GalleryZoomStop =
    GalleryZoomStop.entries[(level + 1).coerceIn(0, GalleryZoomStop.entries.lastIndex)]

/**
 * #2209: request sizes of every timeline level except [ownPixels], the
 * neighbouring levels first, then further ones by distance (the lower level
 * first on a tie), so the closest decoded copy wins.
 */
internal fun timelineTileFallbackPixels(level: Int, ownPixels: Int, levelPixels: (Int) -> Int): IntArray =
    (0..CROSS_MAX_LEVEL).filter { it != level }
        .sortedWith(compareBy<Int>({ kotlin.math.abs(it - level) }, { it }))
        .map(levelPixels).filter { it != ownPixels }.distinct().toIntArray()
private const val CROSS_IDLE_PREFETCH_DELAY_MS = 600L

private data class PendingTimelineFocus(
    val sourceEpoch: GridCatalogIdentity,
    val mediaKey: String,
    val mediaIndex: Int,
    val fractionY: Float,
    val focusYPx: Float
)

/**
 * Optional timeline route for I to integrate after native verification.
 * The existing AtlasFeatureGrid remains a fully ungrouped fallback; the host
 * alone decides which sort/context enables date headers and navigation.
 *
 * - Rebuilds header/media index and row geometry on Dispatchers.Default.
 * - No stale photos from a superseded inventory are shown while planning.
 * - A pinch keeps the focal MEDIA key through day↔month header reflow.
 * - Slider uses media count, never header count; dates are suppressed for
 *   Largest/Random or a catalogue whose chronological order is stale.
 * - No new dependencies, MediaStore writes, or image cache ownership.
 */
@Composable
fun AtlasTimelineGallery(
    items: List<MediaRecord>,
    sort: TimelineSort,
    gridState: LazyGridState,
    relativeDayRevision: Int = 0,
    onOpen: (MediaRecord) -> Unit,
    modifier: Modifier = Modifier,
    viewKey: String = "photos",
    busy: Boolean = false,
    /** Pass permission/publication epoch to prevent stale grouped rows or scrubs. */
    catalogueEpoch: Long = 0L,
    /** Only for a same-grant observer publication; never for a regrant. */
    preserveScrollOnIncremental: Boolean = false,
    /**
     * VIEW-R2 (#2241): the media access and order the host shows these photos
     * under. When the timeline mounts again for an equal value (Back from a photo,
     * a tab switch) and the library changed meanwhile, it opens on the photos that
     * were on screen, at the height they had. Null: the raw position, as before.
     */
    keepPlaceFor: Any? = null,
    /** #642: consecutive part-row days in one month share a header (person page). */
    mergeSparseDays: Boolean = false,
    /**
     * Optional Lane I host hook: receives the exact displayed timeline (or null
     * while planning, revoked or disposed). Lazy keys are positional, so a host
     * resolves a visible slot index through these slots instead of parsing
     * private URIs out of LazyGrid keys.
     */
    onDisplayedSlots: ((TimelineDisplayedSlots?) -> Unit)? = null,
    /** Optional transition to G's already existing justified original-proportion grid. */
    onOriginalProportionsRequested: ((GalleryZoomRequest) -> Unit)? = null,
    /** Host may initialise the first mounted grid after returning from ratio rows. */
    entryDensity: GridDensity? = null,
    /**
     * Host-owned batch selection: null means not selecting. While non-null a
     * tap toggles instead of opening the viewer. The grid stores no selection.
     */
    selectedMediaUris: Set<String>? = null,
    /** When the order of choosing matters: the number each chosen photo shows in its circle. Null: a tick. */
    pickNumbers: Map<String, Int>? = null,
    /**
     * Samsung selection (#556): a long press, then a drag without lifting,
     * a date header's check circle all report the whole new URI set here.
     * The host starts or replaces its selection holder. Null: no selection.
     */
    onSelectionChange: ((Set<String>) -> Unit)? = null,
    /** A pointer range drag extended beyond its anchor; ordinary taps never call this. */
    onRangeDragSelection: ((Set<String>) -> Unit)? = null,
    /** A pinch committed a new square-tile size; never called by the layout-switch paths. */
    onSquareResizePerformed: (() -> Unit)? = null,
    /** Fired only after the user activates a dated selection header. */
    onDayGroupSelection: (() -> Unit)? = null,
    onMediaToggle: ((MediaRecord) -> Unit)? = null,
    /** Selection mode keeps the host header (the selection top bar) on screen. */
    pinHeader: Boolean = false,
    /**
     * Samsung shell (#514/#506): the host's header is drawn over the top of
     * the grid and scrolls away with it; it comes back at the top or on any
     * upward scroll. The grid keeps its measured size, so nothing replans.
     */
    header: (@Composable () -> Unit)? = null,
    /** Tests and screenshots: keep the fast-scroll handle shown and grabbable. */
    fastScrollAlwaysShown: Boolean = false,
    mediaSort: nl.atlas.gallery.MediaSort? = null,
    /** Launch the exact source-ordered range behind a displayed month header. */
    onDeclutterMonth: ((TimelineSlot.Header, List<MediaRecord>) -> Unit)? = null,
    /**
     * BRAND-L8 (#661): Pictures shows LARGE and MEDIUM as real-shape day rows,
     * so a pinch or TalkBack step onto them goes through
     * [onOriginalProportionsRequested] with that stop as destination.
     */
    realShapeDayStops: Boolean = false,
    /** Pictures owns its versioned preference; only explicit settled choices reach this sink. */
    onExplicitDensityChange: ((GridDensity) -> Unit)? = null,
    /** Only the Pictures host opts in; checked again on publication and jump. */
    picturesAtlasAccess: (() -> Boolean)? = null,
    /** #1920: what an empty page says when a search emptied it; null says there are no photos yet,
     * and blank nothing: the line under the search field has said it. */
    emptyTitle: String? = null,
    /** #2028: the day rows a pinch passes stand under a headline that names their month, as on their own screen. */
    monthInHeadline: Boolean = false,
    /**
     * #2749: the photos are still being read, and this shows under the header meanwhile. A host that mounts the
     * page with it has one header from the first frame on, also under a finger. Null: [items] are what there is.
     */
    loading: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    // #435: application context reuses the file StartupPreferenceWarmup loaded off Main.
    val prefs = remember(context) {
        context.applicationContext.getSharedPreferences(TIMELINE_PREFS, Context.MODE_PRIVATE)
    }
    var density by rememberSaveable(viewKey) {
        mutableStateOf(entryDensity ?: GridDensity.fromColumns(
            prefs.getInt(viewKey, GridDensity.MEDIUM.columns)
        ))
    }
    // #1441: a visit of the seven columns is no choice of a size, so neither the host nor the store hears of it.
    val precision = rememberPrecisionSelection(gridState, viewKey to keepPlaceFor)
    remember(precision) { if (density != PRECISION_LEVEL) precision.visit = null }
    // The host supplies a one-shot large-tile return from original proportions.
    // An already restored SaveableState must not override that explicit gesture.
    LaunchedEffect(viewKey, entryDensity) {
        if (entryDensity != null && density != entryDensity && precision.visit == null) density = entryDensity
    }
    LaunchedEffect(precision, precision.ended) {
        val visit = precision.visit
        if (precision.ended > 0 && visit != null) {
            precision.visit = null
            density = entryDensity ?: visit.level
        }
    }
    LaunchedEffect(viewKey, density, onExplicitDensityChange == null) {
        if (onExplicitDensityChange == null && precision.visit == null) prefs.edit().putInt(viewKey, density.columns).apply()
    }
    val explicitDensityCurrent by rememberUpdatedState(onExplicitDensityChange)
    val sourceKey = GridCatalogIdentity(items, catalogueEpoch)
    // Capture the actual visible photo, not a raw LazyGrid index: inserting
    // headers or rows above it otherwise jumps the viewport. The prior plan
    // is retained only as a non-rendered anchor while the new plan computes.
     val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val currentDay = java.time.LocalDate.now(zone)
    val localDensity = LocalDensity.current
    val gapPx = with(localDensity) { 3.dp.roundToPx() }
    val headerHeightPx = with(localDensity) { 42.dp.roundToPx() }
    val openCurrent by rememberUpdatedState(onOpen)
    val displayedSlotsSink by rememberUpdatedState(onDisplayedSlots)
    val originalCurrent by rememberUpdatedState(onOriginalProportionsRequested)
    val selectionCurrent by rememberUpdatedState(selectedMediaUris)
    val selectionChangeCurrent by rememberUpdatedState(onSelectionChange)
    val rangeDragSelectionCurrent by rememberUpdatedState(onRangeDragSelection)
    val dayGroupSelectionCurrent by rememberUpdatedState(onDayGroupSelection)
    val squareResizeCurrent by rememberUpdatedState(onSquareResizePerformed)
    val haptics = LocalHapticFeedback.current
    val frameScope = rememberCoroutineScope()
    val toggleCurrent by rememberUpdatedState(onMediaToggle)
    val declutterCurrent by rememberUpdatedState(onDeclutterMonth)
    // #2592: what the tiles need to know of the host's callbacks. The callbacks themselves are new after every
    // run of the host; read inside the list they ran all its tiles again, also out of sight under the viewer.
    val canSelect = onSelectionChange != null
    val canToggle = onMediaToggle != null
    val canDeclutter = onDeclutterMonth != null
    // Never leave a host holding slots of a timeline that is no longer mounted.
    DisposableEffect(Unit) { onDispose { displayedSlotsSink?.invoke(null) } }
    var latestPlan by remember { mutableStateOf<TimelinePlan?>(null, androidx.compose.runtime.referentialEqualityPolicy()) }
    // Tracks the layout actually selected for the grid, including an immediate
    // cache hit before the asynchronous latestPlan pointer is updated.
    var displayedPlan by remember { mutableStateOf<TimelinePlan?>(null, androidx.compose.runtime.referentialEqualityPolicy()) }
    // Async sorting briefly supplies an empty list before a new publication's
    // sorted/hidden-photo projection lands. Carry the captured anchor over
    // that transient state without ever rendering an obsolete media plan.
    val retainedIncrementalFocus = remember { arrayOfNulls<List<PlaceMark>>(1) }
    /** The media tiles on screen in reading order, or null when [former] is not what is measured. */
    fun visibleMarks(former: TimelinePlan?): List<PlaceMark>? {
        val layout = gridState.layoutInfo
        if (former == null || former.geometry.timeline.slots.size != layout.totalItemsCount ||
            !former.bounds.matchesMeasuredViewport(
                layout.viewportSize.width, layout.viewportSize.height)) return null
        return layout.visibleItemsInfo.mapNotNull { visible ->
            val slot = former.geometry.timeline.slots.getOrNull(visible.index)
                as? TimelineSlot.Media ?: return@mapNotNull null
            former.source.getOrNull(slot.mediaIndex)?.let { PlaceMark(it.uri, visible.offset.y) }
        }.takeIf { it.isNotEmpty() }
    }
    val incrementalFocus = remember(sourceKey) {
        if (!preserveScrollOnIncremental) {
            retainedIncrementalFocus[0] = null
            null
        } else retainedIncrementalFocus[0] ?: run {
            val former = displayedPlan
            if (former == null || former.source === items ||
                former.density != density || former.sort != sort ||
                !gridState.canScrollBackward) null
            else visibleMarks(former)?.also { retainedIncrementalFocus[0] = it }
        }
    }
    // VIEW-R2 (#2241): the grid leaves the screen while a photo is open, and its
    // state then only remembers a slot number. Keep the photos themselves.
    val leftPlace = remember { arrayOfNulls<GridPlace>(1) }
    val keepPlaceCurrent by rememberUpdatedState(keepPlaceFor)
    DisposableEffect(gridState) {
        leftPlace[0] = GridPlaces.take(gridState, keepPlaceFor, density,
            gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
        onDispose {
            val plan = displayedPlan
            val scope = keepPlaceCurrent
            GridPlaces.leave(gridState, when {
                scope == null || !gridState.scrolledFromTop() -> null
                // Left again before the changed library was laid out: still the same place.
                leftPlace[0] != null -> leftPlace[0]
                plan == null -> null
                else -> (retainedIncrementalFocus[0] ?: visibleMarks(plan))?.let { marks ->
                    GridPlace(scope, plan.density, gridState.firstVisibleItemIndex,
                        gridState.firstVisibleItemScrollOffset, marks, plan.source)
                }
            })
        }
    }
    var lastReanchoredPublication by remember {
        mutableStateOf<GridCatalogIdentity?>(null)
    }
    var pending by remember { mutableStateOf<PendingTimelineFocus?>(null) }
    // FLOW-1 (#711) two-layer pinch (Samsung GRID:G2-G7). While a pinch runs
    // and settles, the live grid and the neighbouring level(s) are drawn
    // together, crossfading around the photo under the fingers. The position
    // is per-frame state read only in draw-phase graphicsLayer blocks and in
    // a derived level pair, so a gesture frame never recomposes the grid.
    var cross by remember { mutableStateOf<CrossPinch?>(null) }
    val crossPosition = remember { mutableFloatStateOf(0f) }
    // How far the fingers' centre has moved since the pinch began: the photo
    // under them follows it. Read only while drawing (no recomposition).
    val crossShift = remember { mutableStateOf(Offset.Zero) }
    val crossJob = remember { arrayOfNulls<Job>(1) }
    // Bumped when a neighbouring level's plan lands in the cache.
    var plansVersion by remember { mutableIntStateOf(0) }
    // #1442: the displayed plan whose neighbour levels are warmed for the
    // current idle position (null while scrolling, pinching or warming).
    var neighboursWarmedFor by remember { mutableStateOf<Any?>(null) }
    // #1912: where the host shows the larger stops as real-shape day rows, they
    // are levels of this ladder too (LARGE 0, MEDIUM 1, one photo per row -1).
    val dayLadder = realShapeDayStops && onOriginalProportionsRequested != null && mediaSort != null
    val minLevel = if (dayLadder) -1 else 0
    var handedOver by remember { mutableStateOf<StopLanding?>(null) }
    KeepLayersWhileLeaving(handedOver) { handedOver = null; cross = null; crossShift.value = Offset.Zero }
    // A commit whose level had no plan yet: keep showing the old level meanwhile.
    var densityHandoff by remember { mutableStateOf(false) }
    // Exact scroll for the level a pinch just committed, applied before its first measure.
    var commitScroll by remember { mutableStateOf<Pair<GridDensity, TimelineScrollTarget>?>(null) }
    val reduceMotion = remember(context) { nl.atlas.gallery.featuredesign.AtlasMotion.animationsDisabled(context) }
    // Plain State holders: the fast-scroll layer reads them per frame in its
    // own small scope, so a drag never recomposes the whole gallery (§0).
    val draggingState = remember { mutableStateOf<Float?>(null) }
    var draggingFraction by draggingState
    val pendingScrubState = remember { mutableStateOf<TimelineScrubCommit?>(null) }
    var pendingScrub by pendingScrubState

    /**
     * Only the exact currently mounted plan may supply an anchor. If the layout
     * is changing, the host still receives a null focus and must not guess an
     * index from header-inclusive LazyGrid positions.
     */
    fun requestOriginal(focusX: Float, focusY: Float, candidate: TimelinePlan?,
        destination: GalleryZoomStop = GalleryZoomStop.ORIGINAL, fromPinch: Boolean = false) {
        val info = gridState.layoutInfo
        val matching = candidate?.takeIf {
            it.source === items && it.publication == sourceKey &&
                it.density == density && it.sort == sort &&
                it.geometry.timeline.slots.size == info.totalItemsCount &&
                it.bounds.matchesMeasuredViewport(
                    info.viewportSize.width, info.viewportSize.height)
        }
        val cells = matching?.let { plan ->
            info.visibleItemsInfo.mapNotNull { cell ->
                val slot = plan.geometry.timeline.slots.getOrNull(cell.index)
                    as? TimelineSlot.Media ?: return@mapNotNull null
                val media = items.getOrNull(slot.mediaIndex) ?: return@mapNotNull null
                GridVisibleCell(media.uri, slot.mediaIndex, cell.offset.x, cell.offset.y,
                    cell.size.width, cell.size.height)
            }
        }.orEmpty()
        originalCurrent?.invoke(GalleryZoomRequest(
            // Cells count from the first row's line, the fingers from the top of the header over it.
            focalGridAnchor(cells, focusX, focusY + info.viewportStartOffset), focusY, catalogueEpoch,
            destination = destination, fromPinch = fromPinch
        ))
    }

    /**
     * Density change from TalkBack (Samsung has no visible "View as" row; the
     * sighted route is pinch). Anchors on the centre photo like before.
     */
    var crossChoose: ((GridDensity) -> Boolean)? = null
    fun chooseDensity(next: GridDensity) {
        val dayStop = GalleryZoomStop.forDensity(next)
        if (realShapeDayStops && originalCurrent != null && dayStop.isDayStop()) {
            val info = gridState.layoutInfo
            requestOriginal(info.viewportSize.width / 2f, info.viewportSize.height / 2f,
                displayedPlan, dayStop)
            return
        }
        // FLOW-1: the same animated, anchored commit as a pinch, on the centre photo.
        if (next != density && crossChoose?.invoke(next) == true) return
        // The grid is measured by its own BoxWithConstraints below; choose a
        // stable visible focal cell, not an index derived from header counts.
        if (next != density) {
            val info = gridState.layoutInfo
            // Called from accessibility, so the last
            // completed timeline can outlive a rotation/resized viewport.
            // Do not capture focal coordinates from a differently sized
            // layout while its replacement geometry is still planning.
            val plan = displayedPlan?.takeIf {
                it.source === items && it.publication == sourceKey &&
                    it.density == density && it.sort == sort &&
                    it.geometry.timeline.slots.size == info.totalItemsCount &&
                    it.bounds.matchesMeasuredViewport(
                        info.viewportSize.width, info.viewportSize.height)
            }
            if (plan != null) {
                val focusX = info.viewportSize.width / 2f
                val focusY = info.viewportSize.height / 2f
                val cells = info.visibleItemsInfo.mapNotNull { cell ->
                    val slot = plan.geometry.timeline.slots.getOrNull(cell.index) as? TimelineSlot.Media
                        ?: return@mapNotNull null
                    val media = items.getOrNull(slot.mediaIndex) ?: return@mapNotNull null
                    GridVisibleCell(media.uri, slot.mediaIndex, cell.offset.x, cell.offset.y,
                        cell.size.width, cell.size.height)
                }
                val anchor = focalGridAnchor(cells, focusX, focusY)
                pending = anchor?.let { PendingTimelineFocus(sourceKey, it.mediaKey, it.itemIndex, it.fractionY, focusY) }
            } else pending = null
            precision.visit = null
            density = next
            explicitDensityCurrent?.invoke(next)
        }
    }

    // #1912: a pinch that began on the day rows and settled on one of these stops.
    // #1681: or newer photos this screen has laid out before showing them.
    val landing = remember(sourceKey) { LadderHandoff.take(day = false, items, catalogueEpoch) }
    // VIEW-R2 (#2241): the open height outlives the grid, which mounts again
    // scrolled (header folded) after a photo or another tab.
    val openHeader = rememberOpenHeaderHeight(gridState,
        if (picturesAtlasAccess != null) "pictures" else viewKey)
    remember(landing) { landing?.let { openHeader.landOn(it.topPaddingPx, it.plan.atTop) } }
    val shellHeaderPx = openHeader.px
    val headerMotion = rememberAtlasHeaderMotion(gridState, openHeader)
    val precisionOffered = canSelect && canToggle
    /** The lower edge of what the header covers now, from the top of the grid. */
    fun headerBottomPx(): Int = if (header == null) 0 else headerMotion.coveredPx().roundToInt()
    // The atlas hint makes the header taller: after a pinch from the rows it waits
    // for the first scroll, so it never pushes away the photo under the fingers.
    var hintDue by remember { mutableStateOf(landing == null) }
    if (!hintDue) LaunchedEffect(Unit) { snapshotFlow { gridState.scrolledFromTop() }.first { it }; hintDue = true }
    val atlasAccess by rememberUpdatedState(picturesAtlasAccess)
    val atlasHost = picturesAtlasAccess != null
    val atlasEnabled = atlasHost && !busy && selectedMediaUris == null && !pinHeader
    val atlasEnabledCurrent by rememberUpdatedState(atlasEnabled)
    // A long press enters selection while the finger is still down. Removing
    // an ancestor PointerInput node cancels its descendant grid drag hit path.
    // Keep the observer mounted for this Pictures host; gate its actions
    // rather than changing the hit path at the selection-bar transition.
    val atlas = remember(sourceKey, atlasHost) {
        PicturesAtlasPullController(
            with(localDensity) { 232.dp.toPx() },
            prefs.getBoolean("pictures_atlas_used", false),
            authorized = { atlasEnabledCurrent && atlasAccess?.invoke() == true },
            markUsed = { prefs.edit().putBoolean("pictures_atlas_used", true).apply() }
        )
    }
    // A prior displayedPlan is retained for incremental re-anchoring. It
    // must not authorize a jump while ready is null or a new plan is mounting.
    val atlasMountedPlan = remember(sourceKey, atlasEnabled) { arrayOfNulls<TimelinePlan>(1) }
    val atlasNow = YearMonth.now(zone)
    var atlasMonths by remember(sourceKey, atlasNow, zone) { mutableStateOf<AtlasMonths?>(null) }
    val atlasShowing by remember(atlas, atlasEnabled) {
        derivedStateOf { atlasEnabled && atlas.fraction > 0f }
    }
    LaunchedEffect(sourceKey, atlasEnabled, atlasShowing, atlasNow, zone) {
        if (!atlasEnabled) {
            atlas.close()
            return@LaunchedEffect
        }
        if (!atlasShowing || atlasMonths != null || atlasAccess?.invoke() != true)
            return@LaunchedEffect
        val jobContext = coroutineContext
        val result = withContext(Dispatchers.Default) {
            buildAtlasMonths(items, catalogueEpoch, atlasNow, zone) { jobContext.ensureActive() }
        }
        jobContext.ensureActive()
        if (result.isCurrent(items, catalogueEpoch, atlasAccess?.invoke() == true)) {
            atlasMonths = result
        } else atlas.close()
    }
    val atlasModifier = if (atlasHost) Modifier.picturesAtlasPull(atlas) {
        atlasEnabledCurrent && !gridState.canScrollBackward && cross == null && draggingState.value == null
    } else Modifier
    // #1681: one pinch detector for the whole timeline, on a node no catalogue
    // republish replaces (the grid below is keyed on the plan and leaves while
    // a new publication is planned), so a pinch in flight is never dropped.
    // #494: Initial-pass parent detector; tiles can't swallow it.
    val pinch = rememberGalleryPinchLadder()
    val headingFade = remember { mutableStateOf<androidx.compose.runtime.State<Float>?>(null) }
    val dragSelect = rememberDragSelectHold(items, enabled = onSelectionChange != null)
    /** The same rows that are laid out, with a photo of [which] among them: also while its picture still loads. */
    fun photoLaidOut(which: (LazyGridItemInfo, LazyGridLayoutInfo) -> Boolean): Boolean {
        val slots = displayedPlan?.geometry?.timeline?.slots
        val info = gridState.layoutInfo
        return slots != null && slots.size == info.totalItemsCount &&
            info.visibleItemsInfo.any { slots.getOrNull(it.index) is TimelineSlot.Media && which(it, info) }
    }
    val resultClearance = LocalAtlasResultClearance.current
    val barAtFootPx = with(localDensity) { LocalAtlasBottomChrome.current.roundToPx() }
    val precisionShown by remember(gridState) { derivedStateOf { photoLaidOut { _, _ -> true } } }
    // A visit opens on a photo that is in view: not one behind the header or the bar at the foot.
    val precisionInView by remember(gridState, headerMotion, barAtFootPx) {
        derivedStateOf {
            photoLaidOut { cell, info ->
                inPrecisionView(info.beforeContentPadding + cell.offset.y, cell.size.height, headerBottomPx(),
                    info.viewportSize.height - barAtFootPx)
            }
        }
    }
    val visiting = precision.visit
    val precisionPill = precisionOffered && items.isNotEmpty() && precisionShown && !atlasShowing &&
        (density.isOverview() && precision.canEnter && precisionInView || visiting != null)
    LaunchedEffect(selectedMediaUris == null) { if (selectedMediaUris == null) precision.pressed = null }
    val gridPlace = remember { arrayOfNulls<LayoutCoordinates>(1) }
    SpokenFocus(precisionPill && visiting == null) { action, read ->
        val grid = gridPlace[0]?.takeIf { it.isAttached } ?: return@SpokenFocus
        val at = grid.localPositionOf(grid.findRootCoordinates(), read.center)
        val info = gridState.layoutInfo
        // By its name, for the area read out is not the tile's own; the nearest one where two have that name.
        // The button, which TalkBack passes on the way, has none.
        val slots = displayedPlan?.geometry?.timeline?.slots ?: return@SpokenFocus
        info.visibleItemsInfo.mapNotNull { cell ->
            val media = (slots.getOrNull(cell.index) as? TimelineSlot.Media)?.let { items.getOrNull(it.mediaIndex) }
            if (media == null || action != tileAction(media, false) && action != tileAction(media, true)) null
            else media to (at - Offset(cell.offset.x + cell.size.width / 2f,
                info.beforeContentPadding + cell.offset.y + cell.size.height / 2f)).getDistanceSquared()
        }.minByOrNull { it.second }?.let { precision.spoken = it.first.uri }
    }
    PrecisionBackHandler(enabled = visiting != null) {
        precision.leave?.invoke() ?: precision.visit?.let {
            precision.visit = null
            density = it.level
        }
    }
    Box(modifier.then(if (header != null) Modifier.clipToBounds() else Modifier).then(atlasModifier)
        .then(if (precisionPill) Modifier.semantics { isTraversalGroup = true } else Modifier)) {
        BoxWithConstraints(Modifier.fillMaxSize().galleryPinchLadder(pinch)
            .dragSelectHold(dragSelect, frameScope)) {
            val widthPx = with(localDensity) { maxWidth.roundToPx() }
            val heightPx = with(localDensity) { maxHeight.roundToPx() }
            val barPx = with(localDensity) { LocalAtlasBottomChrome.current.roundToPx() }
            val pillRoomPx = if (precisionOffered) with(localDensity) { precisionPillRoom().roundToPx() } else 0
            // #1441: where the button stands, the rows keep room for it at their end.
            fun endPaddingFor(level: GridDensity, visit: Boolean): Int =
                barPx + if (level.isOverview() || visit && level == PRECISION_LEVEL) pillRoomPx else 0
            val ladderColumns = squareStopColumns(widthPx, heightPx, gapPx)
            fun columnsFor(level: GridDensity): Int = ladderColumns[level.ordinal]
            if (widthPx < 64 || heightPx <= 0) return@BoxWithConstraints
            fun boundsOf(count: Int) = GridViewportGeometry(widthPx, heightPx, gapPx, gapPx, count)
            // #2722: where the photos stand follows from the width and the columns. The height only says how many
            // rows are on screen and how far down the list goes, and that is asked of [heightPx]. With the height in
            // here every frame of the keyboard coming up laid the library out again, on an empty page.
            val bounds = remember(sourceKey, widthPx, gapPx, ladderColumns) { boundsOf(items.size) }
            // Seven-column thumbnails should never request the same decode
            // footprint as three-column tiles; stay near measured physical cells.
            val sidePx = bounds.cellSidePx(columnsFor(density))
            val previewPixels = gridPreviewRequestPixels(sidePx, sidePx)
            val copyOnly = MicroThumbnails.enoughFor(sidePx)
            // #555: while the fast-scroll handle is dragged, tiles show their
            // micro thumbnail only (Samsung's scrub thumbnails); on release the
            // sharp tile draws over it, never over grey.
            val scrubbing by remember { derivedStateOf { draggingState.value != null } }
            // Reuse only completed plans for this exact authorized inventory,
            // viewport, sort, locale and time zone. Remember invalidates the
            // entire bounded cache on a new catalogue/grant or layout geometry.
            val recentPlans = remember(sourceKey, sort, mediaSort, bounds, ladderColumns, headerHeightPx, locale, zone, currentDay, relativeDayRevision) {
                // FLOW-1: the shown level plus the two a pinch can enter.
                RecentGridDensityPlans<TimelinePlan>(capacity = 3)
            }
            val grouping = listOf(mediaSort, headerHeightPx, locale, zone)
            // #1912: open with the plan and scroll the pinch's last layer was drawn from.
            remember(landing) {
                val squares = landing?.plan as? StopPlan.Squares
                when {
                    landing == null -> Unit
                    squares != null && landing.stop.squareDensityOrNull() == density &&
                        squares.geometry.viewport.sameRowsAs(bounds) &&
                        squares.geometry.columns == columnsFor(density) -> {
                        recentPlans.putCompleted(density,
                            TimelinePlan(items, sourceKey, sort, density, bounds, squares.geometry, grouping))
                        commitScroll = density to squares.target
                    }
                    // Another window size after all: re-plan around the pinched photo.
                    else -> pending = PendingTimelineFocus(sourceKey, landing.anchorKey, landing.anchorIndex,
                        landing.fractionY, landing.focusY - landing.topPaddingPx)
                }
            }
            // #1912: the real-shape stops beside these squares, laid out as the rows' own screen does.
            val dayHeadingPx = dayHeadingPx(localDensity, mediaSort?.dateMillisOf() != null)
            val dayPlans = remember(sourceKey, mediaSort, widthPx, localDensity.density, dayHeadingPx, zone,
                relativeDayRevision) { HashMap<GalleryZoomStop, RatioLayout>() }
            fun isDayLevel(level: Int) = dayLadder && level < GridDensity.SMALL.ordinal
            // One level's complete plan. Neighbouring levels (FLOW-1) are planned
            // the same way, without the incremental re-anchor target.
            suspend fun buildPlan(level: GridDensity, place: List<PlaceMark>?): TimelinePlan {
                val parent = coroutineContext
                return withContext(Dispatchers.Default) {
                    // PERF-6 (#127): no TimelineMedia projection and no URI
                    // string per row (planSquareStop). Slots read keys from `items` on demand.
                    val anchor = if (place == null) null else placeAnchorOrNull(place, items.size,
                        { items[it].uriHashCodeWithoutAllocation() }, { items[it].uri }) {
                        parent.ensureActive()
                    }
                    val geometry = planSquareStop(items, sort, mediaSort, level, columnsFor(level), bounds,
                        headerHeightPx, zone, locale, mergeSparseDays) { parent.ensureActive() }
                    val scrollTarget = anchor?.let { geometry.placeMedia(it.mediaIndex, it.topPx) }
                    TimelinePlan(items, sourceKey, sort, level, bounds, geometry, grouping, scrollTarget)
                }
            }
            fun matchingPlanFor(plan: TimelinePlan, level: GridDensity): Boolean =
                plan.source === items && plan.publication == sourceKey &&
                plan.density == level && plan.sort == sort && plan.bounds.sameRowsAs(bounds) &&
                plan.geometry.columns == columnsFor(level)
            fun matchingPlan(plan: TimelinePlan): Boolean = matchingPlanFor(plan, density)
            LaunchedEffect(sourceKey, sort, mediaSort, density, recentPlans, headerHeightPx, locale, zone, currentDay, relativeDayRevision) {
                draggingFraction = null
                val cached = recentPlans.get(density)
                if (cached != null) {
                    latestPlan = cached
                    return@LaunchedEffect
                }
                // No stale plan while 150k rows are replanned. #2260: a new day keeps every
                // photo where it is, so the shown plan stays until its successor is ready;
                // clearing it emptied the page at midnight.
                if (latestPlan?.let { matchingPlan(it) && it.grouping == grouping } != true) latestPlan = null
                val computed = buildPlan(density, incrementalFocus ?: leftPlace[0]?.marksFor(items))
                recentPlans.putCompleted(density, computed)
                latestPlan = computed
            }
            // A repeat density can show its cached layout on the very first
            // composition, instead of flashing "Arranging timeline…" while an
            // effect waits for its first frame.
            // #507: while the next level is replanned, keep showing the level
            // the pinch left (same items, sort and viewport, only the density
            // differs) instead of flashing "Arranging timeline…".
            val ready = currentOrCachedGridPlan(
                latestPlan, recentPlans.peek(density), ::matchingPlan
            ) ?: displayedPlan?.takeIf {
                // During a density handoff, keep only the preceding mounted
                // plan. An unrelated state recomposition must not resurrect
                // an old density once its gesture has settled.
                densityHandoff &&
                    it.source === items && it.publication == sourceKey && it.sort == sort &&
                    it.bounds.sameRowsAs(bounds) && it.geometry.columns == columnsFor(it.density) &&
                    it.density != density
            }
            if (densityHandoff && ready?.density == density) SideEffect { densityHandoff = false }
            // #507: arriving from original rows, start at their drawn photo size.
            val entryZoom = rememberZoomEntry(false, catalogueEpoch, ready != null)
            // FLOW-1: the levels the pinch is between. Changes only when the
            // gesture crosses a level, never per frame.
            val crossLevels by remember(minLevel) {
                val pair = CrossPair()
                derivedStateOf {
                    pair.at(if (cross == null) null
                        else crossFrame(crossPosition.floatValue, CROSS_MAX_LEVEL, minLevel))
                }
            }
            // FLOW-1: plan the levels a pinch can reach before the fingers move:
            // one either side of the shown level while idle, and the pair a
            // running pinch is between. Completed plans only (bounded cache).
            val idleLevel = ready?.density?.takeIf { ready.density == density }
            suspend fun buildDayPlan(stop: GalleryZoomStop): RatioLayout {
                val parent = coroutineContext
                val options = dayLayoutOptions(stop, widthPx, heightPx, localDensity.density, dayHeadingPx)
                return withContext(Dispatchers.Default) {
                    planDayRows(dayProjection(items, { it.displayAspectRatioOrNull() }, emptyMap(),
                        mediaSort?.dateMillisOf(), zone, DayHeroes.forApp(context)) { parent.ensureActive() }, options) { parent.ensureActive() }
                }
            }
            fun plannedLevel(level: Int): Boolean =
                if (isDayLevel(level)) dayPlans[stopAtLevel(level)] != null
                else recentPlans.peek(GridDensity.entries[level]) != null
            // [recentPlans] starts empty on a new day while the shown level stays (#2260).
            LaunchedEffect(sourceKey, sort, mediaSort, bounds, headerHeightPx, locale, zone,
                recentPlans, idleLevel, crossLevels, dayPlans) {
                val base = idleLevel ?: return@LaunchedEffect
                val pair = crossLevels
                val wanted = (if (pair != null) listOf(pair.first, pair.second)
                    else listOf(base.ordinal - 1, base.ordinal + 1))
                    .filter { it in minLevel..CROSS_MAX_LEVEL && it != base.ordinal }.distinct()
                for (ordinal in wanted) {
                    if (plannedLevel(ordinal)) continue
                    // While idle, let the shown level settle (first frames, start-up
                    // work) before planning; a running pinch needs its pair now.
                    if (pair == null) kotlinx.coroutines.delay(CROSS_IDLE_PREFETCH_DELAY_MS)
                    if (isDayLevel(ordinal)) {
                        val stop = stopAtLevel(ordinal)
                        dayPlans[stop] = buildDayPlan(stop)
                        plansVersion++
                        continue
                    }
                    val level = GridDensity.entries[ordinal]
                    val plan = buildPlan(level, null)
                    // Never evict the shown level or a neighbour this loop already found.
                    val protect = (listOf(base.ordinal) + wanted.filter { !isDayLevel(it) })
                        .mapTo(HashSet()) { GridDensity.entries[it] }
                    recentPlans.putCompleted(level, plan, protect)
                    plansVersion++
                }
            }
            // Test hook (FLOW-1 evidence): both neighbouring levels are planned, so a
            // pinch from here draws the entered level from a real plan.
            val neighboursPlanned = ready != null && plansVersion >= 0 &&
                listOf(ready.density.ordinal - 1, ready.density.ordinal + 1)
                    .filter { it in minLevel..CROSS_MAX_LEVEL }.all(::plannedLevel)
            // Toolbar and slider must use what the grid actually displays, not
            // a prior-density latestPlan while a completed cache hit is shown.
            // SideEffect only publishes after a successful composition.
            SideEffect {
                // Planning takes a moment; a tap on Pictures in the meantime
                // already moved the grid to the top, and that wins.
                val scrolledSince = leftPlace[0]?.stillAt(gridState.firstVisibleItemIndex,
                    gridState.firstVisibleItemScrollOffset) == false
                // Keep the previous plan available only for capturing a new
                // source's anchor. It is NEVER rendered after source change.
                if (ready != null) displayedPlan = ready
                atlasMountedPlan[0] = if (atlasEnabled) ready else null
                if (ready != null && ready.source.isNotEmpty()) {
                    retainedIncrementalFocus[0] = null
                    leftPlace[0] = null
                }
                val target = ready?.incrementalScrollTarget
                if (target != null && ready.publication == sourceKey &&
                    lastReanchoredPublication != sourceKey) {
                    lastReanchoredPublication = sourceKey
                    if (!scrolledSince) gridState.requestScrollToItem(
                        target.firstSlotIndex, target.firstSlotScrollOffsetPx
                    )
                }
            }
            // Lane I hook: publish exactly the displayed slots once per ready
            // instance (null while replanning), never once per frame.
            LaunchedEffect(ready) {
                displayedSlotsSink?.invoke(ready?.let {
                    TimelineDisplayedSlots(it.source, catalogueEpoch, it.geometry.timeline, it.density, it.sort)
                })
            }
            // A Slider drag is a single navigation command. An effect scoped to
            // the *current measured plan* is cancelled on permission, density,
            // sort or viewport changes. Unlike rememberCoroutineScope.launch it
            // cannot resume an old seek against a newly mounted catalogue.
            LaunchedEffect(pendingScrub, ready, sourceKey) {
                val command = pendingScrub ?: return@LaunchedEffect
                withFrameNanos { }
                // 'ready' may be an authorized completed cache hit published
                // before latestPlan has caught up. Effect keys + the command's
                // exact catalogue/layout/slot admission are the authority here;
                // checking the secondary latestPlan pointer loses valid seeks.
                if (ready != null &&
                    command.isCurrent(sourceKey, ready.geometry.timeline,
                        gridState.layoutInfo.totalItemsCount)) {
                    gridState.scrollToItem(command.slotIndex)
                }
                if (pendingScrub === command) pendingScrub = null
            }
            // DESIGN-6 #136: an empty library plans an empty grid too; show the
            // quiet line there, centred in the same box, instead of nothing.
            if (ready == null || items.isEmpty()) {
                SideEffect { precision.enter = null; precision.canEnter = false; if (items.isEmpty()) precision.leave = null }
                // The shared quiet state centres itself above the nav pill;
                // while busy the box stays empty (state 7: no spinner wall).
                // It starts under the open header: at a large font a header with a
                // headline reaches past the middle of the screen (#660).
                Box(Modifier.fillMaxSize()
                    .padding(top = with(localDensity) { shellHeaderPx.toDp() })) {
                    if (loading != null) loading()
                    else if (items.isEmpty() && !busy) {
                        if (emptyTitle == null) AtlasEmptyState(title = "No photos yet",
                            titleTag = "atlas-timeline-empty")
                        else if (emptyTitle.isNotBlank()) AtlasEmptyState(title = emptyTitle,
                            titleTag = "atlas-timeline-empty")
                    }
                }
            } else {
                // #507: a pinch commit swaps in a new grid that would first be
                // measured at the old level's index (a one-frame vertical jump).
                // Ask for the anchored position before that first measure; the
                // effect below still validates and settles it.
                val earlyFocus = pending
                if (earlyFocus != null && ready.density == density &&
                    earlyFocus.sourceEpoch == sourceKey) {
                    val index = currentFocalIndexOrNull(
                        earlyFocus.mediaIndex, earlyFocus.mediaKey, items.size) { items[it].uri }
                    if (index != null) {
                        val target = ready.geometry.targetMedia(index, earlyFocus.fractionY, earlyFocus.focusYPx,
                            viewportHeightPx = heightPx)
                        SideEffect {
                            if (pending === earlyFocus) gridState.requestScrollToItem(
                                target.firstSlotIndex, target.firstSlotScrollOffsetPx)
                        }
                    }
                }
                // The pending gesture anchor is applied after the matching header
                // layout has been published. An old photo cannot map to a new key.
                LaunchedEffect(ready, pending) {
                    val focus = pending ?: return@LaunchedEffect
                    // The fallback level shown during a replan is not the
                    // destination; keep the anchor for the real layout.
                    if (ready.density != density) return@LaunchedEffect
                    // A recycled media URI on a new grant/publication is not
                    // permission to carry the prior gesture anchor forward.
                    if (focus.sourceEpoch != sourceKey) {
                        pending = null
                        return@LaunchedEffect
                    }
                    val index = currentFocalIndexOrNull(
                        focus.mediaIndex, focus.mediaKey, items.size) { items[it].uri }
                    if (index != null) {
                        val target = ready.geometry.targetMedia(index, focus.fractionY, focus.focusYPx,
                            viewportHeightPx = heightPx)
                        withFrameNanos { }
                        // Do not scroll a republished or not-yet-mounted header index.
                        // A cached ready layout is real and already shown,
                        // even while latestPlan still references the old density.
                        // LaunchedEffect(ready,pending) cancels on reflow; the
                        // exact visible slot count prevents wrong-layout jumps.
                        if (pending === focus &&
                            gridState.layoutInfo.totalItemsCount == ready.geometry.timeline.slots.size) {
                            gridState.scrollToItem(target.firstSlotIndex, target.firstSlotScrollOffsetPx)
                        }
                    }
                    pending = null
                }
                // FLOW-1 (#711): geometry shared by the live grid and its pinch layers.
                val startPadPx = gapPx
                val contentWidthPx = widthPx - 2 * startPadPx
                fun levelPixels(level: Int): Int {
                    val side = bounds.cellSidePx(columnsFor(GridDensity.entries[level.coerceIn(0, CROSS_MAX_LEVEL)]))
                    return gridPreviewRequestPixels(side, side)
                }
                // A tile of this level whose own size is still decoding shows the
                // copy another level already decoded: no grey blink at a pinch
                // commit, and none when scrolling back after one. #2209: every
                // level, nearest size first, not only the two neighbours. A pinch
                // can pass several stops at once (rows -> year), and the level it
                // left (or the one the page opened on) is then the only one
                // decoded; memory lookups only, so a miss costs nothing.
                val tileFallback = remember(bounds, ready.density) {
                    // #1912: first the copies the rows showed, when a pinch came from there.
                    ((landing?.tilePixels ?: IntArray(0)) +
                        timelineTileFallbackPixels(ready.density.ordinal, previewPixels, ::levelPixels))
                        .distinct().toIntArray()
                }
                // #1442 (GRID:G7): once both neighbours are planned and the grid is
                // idle, warm the photos a pinch to either would show, so the entered
                // level is drawn from cached tiles. A scroll or pinch cancels it at
                // once (nothing is decoded mid-gesture); the next idle warms again.
                val warmContext = LocalContext.current
                val warmEpoch = LocalGalleryPublicationEpoch.current
                val heightNow by rememberUpdatedState(heightPx)
                LaunchedEffect(ready, neighboursPlanned, bounds, warmEpoch) {
                    neighboursWarmedFor = null
                    if (!neighboursPlanned || !ThumbnailPipeline.enabled || warmEpoch < 0L) return@LaunchedEffect
                    val levels = listOf(ready.density.ordinal - 1, ready.density.ordinal + 1)
                        .filter { it in 0..CROSS_MAX_LEVEL && !isDayLevel(it) }.map { ordinal ->
                            val columns = columnsFor(GridDensity.entries[ordinal])
                            NeighbourWarmLevel(columns, bounds.cellSidePx(columns), levelPixels(ordinal))
                        }
                    snapshotFlow { gridState.isScrollInProgress || cross != null }.collectLatest { busy ->
                        neighboursWarmedFor = null
                        if (busy) return@collectLatest
                        val slots = ready.geometry.timeline.slots
                        val shown = gridState.layoutInfo.visibleItemsInfo
                            .mapNotNull { (slots.getOrNull(it.index) as? TimelineSlot.Media)?.mediaIndex }
                        if (shown.isNotEmpty()) warmNeighbourLevels(warmContext, items, warmEpoch,
                            shown.min(), shown.max(), heightNow, previewPixels, levels)
                        // #1912: and the photos the day rows beside this level would show.
                        val dayPlan = (ready.density.ordinal - 1).takeIf { it >= minLevel && isDayLevel(it) }
                            ?.let { dayPlans[stopAtLevel(it)] }
                        if (dayPlan != null) {
                            val info = gridState.layoutInfo
                            val anchors = info.visibleItemsInfo.mapNotNull { cell ->
                                (slots.getOrNull(cell.index) as? TimelineSlot.Media)?.mediaIndex
                                    ?.let { it to info.beforeContentPadding + cell.offset.y + cell.size.height / 2f }
                            }
                            val targets = LinkedHashMap<Int, Int>()
                            if (anchors.isNotEmpty()) for ((index, y) in
                                listOf(anchors.first(), anchors[anchors.size / 2], anchors.last()))
                                dayPlan.ladderGhost(index, .5f, y, info.beforeContentPadding, barPx)?.warmTargets(targets)
                            warmMediaTiles(warmContext, items, warmEpoch, targets, intArrayOf(previewPixels),
                                "#1912 squares")
                        }
                        neighboursWarmedFor = ready
                        if (shown.isNotEmpty() && ready.density.ordinal < GridDensity.YEAR.ordinal - 1)
                            warmYearStop(warmContext, items, warmEpoch, shown.min(), shown.max(), heightNow,
                                previewPixels, columnsFor(GridDensity.YEAR), bounds)
                    }
                }
                // The stop at [level] with the pinched photo's point at screen y [focusY].
                fun ghostFor(c: CrossPinch, level: Int, focusY: Float = c.focus.y): LadderGhost? {
                    if (c.anchorIndex !in items.indices) return null
                    if (isDayLevel(level)) return dayPlans[stopAtLevel(level)]
                        ?.ladderGhost(c.anchorIndex, c.fractionY, focusY, c.topPaddingPx, barPx)
                    val d = GridDensity.entries.getOrNull(level) ?: return null
                    return recentPlans.peek(d)?.takeIf { matchingPlanFor(it, d) }?.geometry
                        ?.ladderGhost(c.anchorIndex, c.fractionY, focusY, c.topPaddingPx,
                            endPaddingFor(d, visit = c.enters != null), heightPx)
                }
                val crossNow = cross
                val pair = crossLevels
                val ghosts: Map<Int, LadderGhost> = remember(crossNow, pair, plansVersion, ready, heightPx) {
                    PinchCrossTiming.measure("geometry") { if (crossNow == null || pair == null) emptyMap() else buildMap {
                        for (level in listOf(pair.first, pair.second).distinct()) {
                            if (level == crossNow.baseLevel) continue
                            ghostFor(crossNow, level)?.let { put(level, it) }
                        }
                    } }
                }
                fun restRect(c: CrossPinch, level: Int): Rect =
                    if (level == c.baseLevel) c.baseAnchor
                    else ghosts[level]?.anchor ?: if (isDayLevel(level))
                        // Not planned yet: about the size one step out, in the photo's own place.
                        scaleRectAbout(c.baseAnchor, c.focus, CROSS_STOP_ZOOM.pow(c.baseLevel - level))
                    else estimatedAnchorRect(c.focus, c.fractionX, c.fractionY,
                        bounds.cellSidePx(columnsFor(GridDensity.entries[level.coerceIn(0, CROSS_MAX_LEVEL)])).toFloat())
                fun drawable(c: CrossPinch, level: Int) = level == c.baseLevel || ghosts.containsKey(level)
                fun lookAt(c: CrossPinch, level: Int, v: Float): CrossLayerLook? =
                    ladderLook(level, c.baseLevel, crossFrame(v, CROSS_MAX_LEVEL, minLevel)) { drawable(c, it) }
                fun poseAt(c: CrossPinch, level: Int, v: Float): LayerPose {
                    val anchorNow = crossAnchorAt(crossFrame(v, CROSS_MAX_LEVEL, minLevel), { restRect(c, it) }, c.focus)
                        .translate(crossShift.value)
                    return poseOnto(restRect(c, level), anchorNow)
                }
                fun headingAlpha(c: CrossPinch, level: Int, v: Float): Float =
                    ladderHeadingAlpha(level, crossFrame(v, CROSS_MAX_LEVEL, minLevel)) { drawable(c, it) }
                // The grid's own headings, in eighths: each new value redraws the grid's picture.
                val liveHeadingAlpha = remember(crossNow, ghosts) {
                    derivedStateOf {
                        val c = crossNow
                        if (c == null) 1f else crossHeadingStep(headingAlpha(c, c.baseLevel, crossPosition.floatValue))
                    }
                }
                SideEffect { headingFade.value = liveHeadingAlpha }
                val liveOnTop by remember(crossNow, ghosts) {
                    derivedStateOf {
                        val c = crossNow
                        c != null && lookAt(c, c.baseLevel, crossPosition.floatValue)?.onTop == true
                    }
                }
                // The photos the live grid shows now, where they are on the screen; null while it is changing.
                fun shownCells(): List<GridVisibleCell>? {
                    val info = gridState.layoutInfo
                    if (ready.density != density ||
                        info.totalItemsCount != ready.geometry.timeline.slots.size) return null
                    val topPad = info.beforeContentPadding
                    return info.visibleItemsInfo.mapNotNull { cell ->
                        val slot = ready.geometry.timeline.slots.getOrNull(cell.index)
                            as? TimelineSlot.Media ?: return@mapNotNull null
                        val media = items.getOrNull(slot.mediaIndex) ?: return@mapNotNull null
                        // Item offsets exclude the content padding; pointers do not.
                        GridVisibleCell(media.uri, slot.mediaIndex, cell.offset.x + startPadPx,
                            cell.offset.y + topPad, cell.size.width, cell.size.height)
                    }
                }
                fun crossOn(cell: GridVisibleCell, anchor: GridFocalAnchor, focus: Offset) =
                    CrossPinch(ready.density.ordinal, anchor.itemIndex, anchor.mediaKey,
                        anchor.fractionX, anchor.fractionY, focus,
                        Rect(cell.x.toFloat(), cell.y.toFloat(), (cell.x + cell.width).toFloat(),
                            (cell.y + cell.height).toFloat()), startPadPx, gridState.layoutInfo.beforeContentPadding)
                // The photo under the fingers.
                fun beginCross(focus: Offset): CrossPinch? {
                    val cells = shownCells() ?: return null
                    val anchor = focalGridAnchor(cells, focus.x, focus.y) ?: return null
                    return crossOn(cells.first { it.itemIndex == anchor.itemIndex }, anchor, focus)
                }
                // #1441: as a pinch held on the middle of one photo.
                fun beginCrossOn(cell: GridVisibleCell): CrossPinch =
                    crossOn(cell, GridFocalAnchor(cell.mediaKey, cell.itemIndex, .5f, .5f),
                        Offset(cell.x + cell.width / 2f, cell.y + cell.height / 2f))
                // A real-shape stop: the rows' screen opens on this layer, which stays up until it has.
                fun leaveForRows(c: CrossPinch, stop: GalleryZoomStop, ghost: LadderGhost?, focusY: Float) {
                    if (ghost != null) {
                        StopLanding(items, catalogueEpoch, stop, ghost.plan, c.topPaddingPx, c.anchorIndex,
                            c.anchorKey, c.fractionY, focusY, intArrayOf(previewPixels) + tileFallback)
                            .let { LadderHandoff.offer(it); handedOver = it }
                    } else {
                        // No plan yet: the rows start at the size the fingers left here (#507).
                        ZoomEntryHandoff.offer(true, catalogueEpoch, crossAnchorAt(crossFrame(
                            crossPosition.floatValue, CROSS_MAX_LEVEL, minLevel), { restRect(c, it) }, c.focus).height,
                            Offset(c.focus.x, focusY))
                        cross = null
                    }
                    originalCurrent?.invoke(GalleryZoomRequest(
                        GridFocalAnchor(c.anchorKey, c.anchorIndex, c.fractionX, c.fractionY), focusY,
                        catalogueEpoch, destination = stop, landed = ghost != null, fromPinch = true))
                }
                fun finishCross(c: CrossPinch, target: Int) {
                    val focusY = c.commitFocusY ?: c.focus.y
                    // A pinch during a visit is a choice of its own: it ends there.
                    if (target != c.baseLevel) precision.visit = c.enters
                    if (target != c.baseLevel && isDayLevel(target)) {
                        leaveForRows(c, stopAtLevel(target), ghostFor(c, target, focusY), focusY)
                        return
                    }
                    if (target != c.baseLevel) {
                        val level = GridDensity.entries[target]
                        val squares = ghostFor(c, target, focusY)?.plan as? StopPlan.Squares
                        val back = c.returns
                        if (back != null) {
                            commitScroll = level to TimelineScrollTarget(back.firstIndex, back.firstOffsetPx, false)
                            densityHandoff = squares == null
                        } else if (squares != null) {
                            // The new grid opens exactly where its pinch layer was drawn,
                            // including where the fingers moved it.
                            commitScroll = level to squares.target
                        } else {
                            pending = PendingTimelineFocus(sourceKey, c.anchorKey, c.anchorIndex,
                                c.fractionY, focusY - c.topPaddingPx)
                            densityHandoff = true
                        }
                        density = level
                        if (c.enters == null && back == null) explicitDensityCurrent?.invoke(level)
                    }
                    cross = null
                }
                // [endY]: where the middle of the photo ends on the screen; where it is drawn now when null.
                fun settleCross(target: Int, endY: Float? = null) {
                    val c = cross ?: return
                    c.settling = true
                    val from = crossPosition.floatValue
                    val to = target.toFloat()
                    // The photo stays where the fingers left it, as far as the new
                    // level's rows allow: columns are fixed (x settles back) and
                    // the library's ends clamp the scroll.
                    val shiftFrom = crossShift.value
                    var shiftTo = Offset.Zero
                    // An asked height holds too when that level is not planned yet.
                    c.commitFocusY = endY
                    if (target != c.baseLevel && (shiftFrom != Offset.Zero || endY != null)) {
                        val toY = endY ?: (c.focus.y + shiftFrom.y)
                        val at = ghostFor(c, target)
                        val moved = ghostFor(c, target, toY)
                        if (at != null && moved != null) {
                            shiftTo = Offset(0f, moved.anchor.top - at.anchor.top)
                            c.commitFocusY = toY
                        }
                    }
                    val ms = if (reduceMotion) 0 else crossSettleMillis(from, to,
                        nl.atlas.gallery.featuredesign.AtlasMotion.PINCH_SETTLE_MS,
                        nl.atlas.gallery.featuredesign.AtlasMotion.PINCH_SETTLE_MIN_MS).let {
                        if (it == 0 && shiftFrom != shiftTo)
                            nl.atlas.gallery.featuredesign.AtlasMotion.PINCH_SETTLE_MIN_MS else it
                    }
                    crossJob[0]?.cancel()
                    crossJob[0] = frameScope.launch {
                        if (ms > 0) animate(0f, 1f, animationSpec = nl.atlas.gallery.featuredesign.AtlasMotion.layout(ms)) { t, _ ->
                            crossPosition.floatValue = from + (to - from) * t
                            crossShift.value = androidx.compose.ui.geometry.lerp(shiftFrom, shiftTo, t)
                        }
                        crossPosition.floatValue = to
                        crossShift.value = shiftTo
                        if (cross === c) {
                            finishCross(c, target)
                            // Handed over: the layer stays where it settled.
                            if (handedOver == null) crossShift.value = Offset.Zero
                        }
                    }
                }
                // TalkBack "Larger tiles" / "Smaller tiles": the same anchored,
                // animated commit as a pinch, on the photo in the middle.
                crossChoose = choose@{ next ->
                    if (cross != null) return@choose false
                    val info = gridState.layoutInfo
                    val c = beginCross(Offset(info.viewportSize.width / 2f,
                        info.viewportSize.height / 2f)) ?: return@choose false
                    crossPosition.floatValue = c.baseLevel.toFloat()
                    crossShift.value = Offset.Zero
                    cross = c
                    settleCross(next.ordinal)
                    true
                }
                fun goPrecisely(c: CrossPinch, target: GridDensity, endY: Float? = null) {
                    // A fling stops here, or the photos would move on under the change.
                    if (gridState.isScrollInProgress) gridState.requestScrollToItem(
                        gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
                    crossPosition.floatValue = c.baseLevel.toFloat()
                    crossShift.value = Offset.Zero
                    cross = c
                    settleCross(target.ordinal, endY)
                }
                // #1441: to the seven columns at one photo, and back to the overview exactly as it was.
                fun enterPrecisely() {
                    if (cross != null || precision.visit != null || !density.isOverview()) return
                    val cells = shownCells() ?: return
                    val photo = precisionFocus(cells, widthPx, headerBottomPx(), heightPx - barPx,
                        precision.spoken ?: precision.pressed)
                        ?: return
                    val c = beginCrossOn(photo)
                    c.enters = PrecisionVisit(density, columnsFor(density), gridState.firstVisibleItemIndex,
                        gridState.firstVisibleItemScrollOffset, visibleMarks(ready).orEmpty(), photo.mediaKey,
                        c.focus.y, sourceKey, bounds)
                    precision.spoken = null
                    // At its own height, but not at the foot, where the button and the result cards lie over it.
                    val lowest = heightPx - endPaddingFor(PRECISION_LEVEL, visit = true) - resultClearance.heightPxNow() -
                        bounds.cellSidePx(columnsFor(PRECISION_LEVEL)) / 2f
                    goPrecisely(c, PRECISION_LEVEL, lowest.takeIf { c.focus.y > it })
                }
                fun leavePrecisely() {
                    val visit = precision.visit ?: return
                    if (cross != null || crossJob[0]?.isActive == true) return
                    if (!visit.isExactFor(sourceKey, bounds, columnsFor(visit.level))) {
                        // Another library or window by now: the photos that were on screen, where they were.
                        crossJob[0] = frameScope.launch {
                            val plan = buildPlan(visit.level, visit.marks)
                            if (precision.visit !== visit || displayedPlan?.publication != sourceKey) return@launch
                            recentPlans.putCompleted(visit.level, plan)
                            commitScroll = plan.incrementalScrollTarget?.let { visit.level to it }
                            precision.visit = null
                            density = visit.level
                        }
                        return
                    }
                    val photo = shownCells()?.firstOrNull { it.mediaKey == visit.focusUri }
                    if (photo != null) {
                        goPrecisely(beginCrossOn(photo).also { it.returns = visit }, visit.level, visit.focusY)
                        return
                    }
                    // Scrolled away from it: nothing on screen is at the other end of a movement.
                    commitScroll = visit.level to TimelineScrollTarget(visit.firstIndex, visit.firstOffsetPx, false)
                    densityHandoff = recentPlans.peek(visit.level) == null
                    precision.visit = null
                    density = visit.level
                }
                SideEffect {
                    precision.enter = ::enterPrecisely
                    precision.canEnter = true
                    precision.leave = ::leavePrecisely
                }
                // A committed level opens at its pinch layer's exact scroll before
                // its first measure, so the handover is pixel-identical.
                val commit = commitScroll
                if (commit != null && ready.density == commit.first) {
                    SideEffect {
                        if (commitScroll === commit) {
                            gridState.requestScrollToItem(commit.second.firstSlotIndex,
                                commit.second.firstSlotScrollOffsetPx)
                            commitScroll = null
                        }
                    }
                }
                // #1681: newer photos are laid out here first, then replace these in place.
                KeepPictures(busy = {
                    cross != null || handedOver != null || commitScroll != null ||
                        draggingState.value != null || dragSelect.selecting || gridState.isScrollInProgress ||
                        dragSelect.touched
                }, place = {
                    Triple(density, gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
                }) { next ->
                    val info = gridState.layoutInfo
                    val marks = if (!gridState.scrolledFromTop()) emptyList() else info.visibleItemsInfo.mapNotNull {
                        val slot = ready.geometry.timeline.slots.getOrNull(it.index) as? TimelineSlot.Media
                            ?: return@mapNotNull null
                        items.getOrNull(slot.mediaIndex)?.let { media -> PictureMark(media, slot.mediaIndex,
                            info.beforeContentPadding + it.offset.y + it.size.height / 2f) }
                    }
                    val level = density
                    val stop = GalleryZoomStop.forDensity(level)
                    val same = next.items === items && next.publicationEpoch == catalogueEpoch
                    prepareNewer(context, next, warmEpoch, stop, info.beforeContentPadding, marks, same) { index, fraction, y ->
                        withContext(Dispatchers.Default) {
                            // #2453: in their own order, which may not be the one of the photos on screen.
                            planSquareStop(next.items, next.order?.timelineSort() ?: TimelineSort.RANDOM, next.order,
                                level, columnsFor(level), boundsOf(next.items.size),
                                headerHeightPx, zone, locale, mergeSparseDays) { ensureActive() }
                        }.ladderGhost(index, fraction, y, info.beforeContentPadding,
                            endPaddingFor(level, visit = precision.visit != null))
                    }
                }
                // #555: warm the rows the grid is about to show.
                GridThumbnailPrefetch(gridState, columnsFor(ready.density), previewPixels,
                    layoutKey = ready, scrubbing = scrubbing, copyOnly = copyOnly) { slot ->
                    (ready.geometry.timeline.slots.getOrNull(slot) as? TimelineSlot.Media)
                        ?.let { items.getOrNull(it.mediaIndex) }
                }
                // Current layout and grant scope the positional saved-state keys.
                // Header/media URIs must never reach LazyGrid saveable keys.
                CompositionLocalProvider(LocalGridTileFallbackPixels provides tileFallback) {
                Box(Modifier.fillMaxSize().clipToBounds()) {
                // #1681: the detector sits above the keyed grid; it calls these.
                pinch.Bind(GalleryPinchCallbacks(newTracker = { slop ->
                            GalleryPinchTracker(GalleryZoomStop.forDensity(density), slop,
                                allowOriginal = originalCurrent != null)
                        }, onProgress = { progress, focusPoint ->
                            if (cross == null && crossJob[0]?.isActive != true) {
                                cross = beginCross(focusPoint)?.also {
                                    crossPosition.floatValue = it.baseLevel.toFloat()
                                    crossShift.value = Offset.Zero
                                }
                            }
                            val c = cross
                            if (c != null && !c.settling) {
                                crossShift.value = focusPoint - c.focus
                                val before = kotlin.math.floor(crossPosition.floatValue)
                                val v = c.baseLevel + progress
                                crossPosition.floatValue = v
                                // Parity spec Haptics: a light tick on each level change.
                                if (kotlin.math.floor(v) != before)
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }, onCancelled = {
                            // Same level: settle back onto it.
                            cross?.let { settleCross(it.baseLevel) }
                        }) { next, focusPoint ->
                            if (dayLadder && next.isDayStop() && cross != null) {
                                settleCross(next.ordinal - 1)
                            } else if (next == GalleryZoomStop.ORIGINAL ||
                                (realShapeDayStops && next.isDayStop())) {
                                // Original rows start drawn at the size the fingers left.
                                val c = cross
                                if (c != null) {
                                    val drawn = crossAnchorAt(crossFrame(crossPosition.floatValue,
                                        CROSS_MAX_LEVEL), { restRect(c, it) }, c.focus).width
                                    ZoomEntryHandoff.offer(true, catalogueEpoch, drawn, focusPoint)
                                }
                                crossJob[0]?.cancel()
                                cross = null
                                crossShift.value = Offset.Zero
                                // The existing ratio destination owns its own lazy state
                                // and metadata. No 150k source rescan on the UI thread.
                                requestOriginal(focusPoint.x, focusPoint.y, ready, next, fromPinch = true)
                            } else {
                                val target = checkNotNull(next.squareDensityOrNull())
                                // No photo to anchor on (empty grid): just change level.
                                if (cross != null) settleCross(target.ordinal) else if (target != density) {
                                    precision.visit = null
                                    density = target
                                    explicitDensityCurrent?.invoke(target)
                                }
                                squareResizeCurrent?.invoke()
                            }
                        })
                // #556 Samsung long-press drag selection with edge auto-scroll.
                // #2250: timed above the keyed grid too, so a new list never drops it.
                val slots = ready.geometry.timeline.slots
                dragSelect.Bind(if (onSelectionChange == null) null else gridDragSelect(
                    items = items,
                    gridState = gridState,
                    mediaAt = { (slots.getOrNull(it) as? TimelineSlot.Media)?.mediaIndex },
                    selected = { selectionCurrent.orEmpty() },
                    onStart = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        dragSelect.press?.photo?.let { precision.pressed = it; precision.spoken = null }
                    },
                    onSelectionChange = { selectionChangeCurrent?.invoke(it) },
                    onRangeEnd = { rangeDragSelectionCurrent?.invoke(it) }
                ))
                key(sourceKey, sort, ready, columnsFor(ready.density)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnsFor(ready.density)),
                    state = gridState,
                    contentPadding = PaddingValues(start = 3.dp, end = 3.dp,
                        top = with(localDensity) { shellHeaderPx.toDp() },
                        bottom = with(localDensity) { endPaddingFor(ready.density, visiting != null).toDp() })
                        .aboveResultCards(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.zIndex(if (liveOnTop) 1f else 0f)
                        .fillMaxSize().testTag("atlas-timeline-grid")
                        .onPlaced { gridPlace[0] = it }
                        .dragSelectPress(dragSelect)
                        // Non-gesture route into original proportions for TalkBack
                        // (Lukas removed the visible button, #494).
                        .semantics {
                            stateDescription = "${columnsFor(ready.density)} columns"
                            timelineAnchorPublication = catalogueEpoch
                            crossNeighboursPlanned = neighboursPlanned
                            if (precisionPill) isTraversalGroup = true
                            crossNeighboursWarmed = neighboursPlanned && neighboursWarmedFor === ready
                            customActions = buildList {
                                if (originalCurrent != null) add(
                                    CustomAccessibilityAction(ORIGINAL_PROPORTIONS_ACTION) {
                                        val info = gridState.layoutInfo
                                        requestOriginal(info.viewportSize.width / 2f,
                                            info.viewportSize.height / 2f, ready)
                                        true
                                    })
                                GridDensity.entries.getOrNull(density.ordinal - 1)?.let { larger ->
                                    add(CustomAccessibilityAction(LARGER_TILES_ACTION) {
                                        chooseDensity(larger); true })
                                }
                                GridDensity.entries.getOrNull(density.ordinal + 1)?.let { smaller ->
                                    add(CustomAccessibilityAction(SMALLER_TILES_ACTION) {
                                        chooseDensity(smaller); true })
                                }
                            }
                        }
                        // #507: drawn scaled around the fingers while zooming. Inside the
                        // pointer modifiers, so pinch input is never scaled. Draw-phase
                        // reads only: no recomposition, layout or decode per frame.
                        .zoomEntryLayer(entryZoom) { bounds.cellSidePx(columnsFor(ready.density)).toFloat() }
                        // FLOW-1: only while a pinch runs or settles (a fling never
                        // draws through an extra layer). Draw-phase reads only.
                        .then(if (crossNow == null) Modifier else Modifier.graphicsLayer { PinchCrossTiming.measure("pose") {
                            val v = crossPosition.floatValue
                            placeCrossLayer(poseAt(crossNow, crossNow.baseLevel, v),
                                lookAt(crossNow, crossNow.baseLevel, v))
                        } })
                ) {
                    val timeline = ready.geometry.timeline
                    items(timeline.slotCount,
                        key = { gridLazySaveablePositionKey(it) },
                        span = { if (timeline.isHeader(it)) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                        contentType = {
                            if (timeline.isHeader(it)) TIMELINE_HEADER_CONTENT_TYPE
                            else TIMELINE_MEDIA_CONTENT_TYPE
                        }
                    ) { index ->
                        when (val slot = timeline.slots[index]) {
                            // PERF-FLING-2 (#2158): a named, timed frame-path part while a grid scrolls.
                            is TimelineSlot.Header -> nl.atlas.gallery.featureperf.GridFramePath.measureComposition(
                                nl.atlas.gallery.featureperf.GridFramePath.HEADER) {
                                val selectingNow = selectedMediaUris != null && canSelect
                                val reviewableMonth = !selectingNow && canDeclutter &&
                                    slot.stableKey.startsWith("header:MONTH:")
                                // T6: the circle fills by itself once every item is selected.
                                val groupChecked = selectingNow && groupFullySelected(
                                    slot.firstMediaIndex, slot.mediaCount,
                                    selectedMediaUris.orEmpty()) { items.getOrNull(it)?.uri }
                                val toggleHeader = {
                                    val current = selectionCurrent
                                    if (current != null) {
                                        selectionChangeCurrent?.invoke(toggleGroup(
                                            slot.firstMediaIndex, slot.mediaCount, current
                                        ) { items.getOrNull(it)?.uri })
                                        dayGroupSelectionCurrent?.invoke()
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().height(with(localDensity) { headerHeightPx.toDp() })
                                        .layout { measurable, constraints ->
                                            GridFramePath.measure(GridFramePath.HEADER_LAYOUT) {
                                                val child = measurable.measure(constraints)
                                                layout(child.width, child.height) { child.place(0, 0) }
                                            }
                                        }
                                        // #1912: read while drawing, only during a pinch.
                                        .graphicsLayer { alpha = headingFade.value?.value ?: 1f }
                                        .then(if (selectingNow) Modifier.semantics {
                                            selected = groupChecked
                                            onClick(label = if (groupChecked) "Deselect ${slot.label}"
                                                else "Select ${slot.label}") {
                                                toggleHeader()
                                                true
                                            }
                                        }.clickable(role = Role.Checkbox, onClick = toggleHeader) else Modifier)
                                        .padding(start = 8.dp)
                                        .testTag("atlas-timeline-header-${slot.stableKey}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (selectingNow) {
                                        SelectionCheckCircle(groupChecked, size = 20, onPage = true)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    val detail = slot.detail
                                    Text(slot.label, modifier = Modifier.weight(1f, fill = detail == null),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = if (detail == null) Int.MAX_VALUE else 1,
                                        overflow = TextOverflow.Ellipsis)
                                    if (detail != null) Text(detail, modifier = Modifier.padding(start = 8.dp, end = 16.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    if (reviewableMonth) {
                                        // Only this label opens Declutter, so a stray tap on the
                                        // month row never starts a review. The row keeps its 42 dp
                                        // planned height (timeline geometry is unchanged); Compose
                                        // extends this target's touch bounds to 48 dp.
                                        Box(
                                            Modifier.fillMaxHeight()
                                                .clickable(
                                                    role = Role.Button,
                                                    onClickLabel = "Review ${slot.label} with Declutter"
                                                ) {
                                                    val end = slot.firstMediaIndex + slot.mediaCount
                                                    if (slot.firstMediaIndex >= 0 && slot.mediaCount > 0 &&
                                                        end <= items.size) {
                                                        declutterCurrent?.invoke(
                                                            slot, items.subList(slot.firstMediaIndex, end))
                                                    }
                                                }
                                                .padding(horizontal = 16.dp)
                                                .testTag("atlas-timeline-declutter-${slot.stableKey}"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("Review",
                                                color = MaterialTheme.colorScheme.primary,
                                                style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                            // PERF-FLING-2 (#2158): a named, timed frame-path part while a grid scrolls.
                            is TimelineSlot.Media -> nl.atlas.gallery.featureperf.GridFramePath.measureComposition(
                                nl.atlas.gallery.featureperf.GridFramePath.TILE) {
                                val media = items[slot.mediaIndex]
                                val mediaUri = remember(media) { media.uri }
                                // #1441: in a visit every tap selects, also the first.
                                val visit = precision.visit
                                val selecting = (selectedMediaUris != null || visit != null && canSelect) && canToggle
                                val isSelected = selecting && mediaUri in selectedMediaUris.orEmpty()
                                val tileCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
                                val handleClick: () -> Unit = {
                                    // Read live state at click time: a stale frame
                                    // must never open the viewer mid-selection.
                                    val toggle = toggleCurrent
                                    if (selectionCurrent != null && toggle != null) toggle(media)
                                    else if (precision.visit != null) selectionChangeCurrent?.invoke(setOf(mediaUri))
                                    else {
                                        val bounds = tileCoordinates[0]?.takeIf { it.isAttached }?.boundsInWindow()
                                        SharedPhotoOrigins.offer(media, catalogueEpoch, bounds)
                                        openCurrent(media)
                                    }
                                }
                                val copy = if (copyOnly) rememberCopyCell(media, mediaUri, previewPixels) else null
                                val mayMove = mayBeAnimated(media)
                                // Cutting the corners takes a layer per tile: only for what does not draw them itself.
                                val cut = copy == null || selecting || mayMove
                                Box(Modifier.aspectRatio(1f).then(if (cut) Modifier.clip(GridTileShape) else Modifier)
                                    .background(MaterialTheme.colorScheme.surfaceVariant,
                                        if (cut) RectangleShape else GridTileShape)
                                    .onPlaced { tileCoordinates[0] = it }
                                    .measureViewerReturn(media, catalogueEpoch)
                                    .then(if (copy == null) Modifier else Modifier.drawBehind { with(copy) { draw() } })
                                    // The pointer long press belongs to the grid's drag
                                    // detector; TalkBack gets the same start as an action.
                                    // Labels stay inside semantics so flings do not build them per frame (#1216).
                                    .semantics {
                                        onClick(label = tileAction(media, selecting)) {
                                            handleClick()
                                            true
                                        }
                                        if (canSelect && !selecting) {
                                            onLongClick(tileAction(media, true)) {
                                                precision.pressed = mediaUri
                                                selectionChangeCurrent?.invoke(
                                                    selectionCurrent.orEmpty() + mediaUri)
                                                true
                                            }
                                        }
                                        if (selecting) selected = isSelected
                                        // TalkBack reads the photo of a visit right after its button.
                                        if (visit?.focusUri == mediaUri) traversalIndex = -1f
                                        // What MediaPreview and VideoTileMark say.
                                        if (copy != null) set(SemanticsProperties.ContentDescription,
                                            if (media.isVideo) listOf(media.name, "Video") else listOf(media.name))
                                    }
                                    .clickable(onClick = handleClick)
                                    .testTag("atlas-timeline-media-${media.id}")) {
                                    if (copy == null) {
                                        MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Crop, previewPixels,
                                            gridTile = true, sharp = !scrubbing, copyOnly = copyOnly, mediaUri = mediaUri)
                                        if (media.isVideo) VideoTileMark(Modifier.align(Alignment.BottomEnd))
                                    }
                                    if (mayMove) {
                                        val animated by androidx.compose.runtime.produceState(false, mediaUri) {
                                            value = isAnimatedMedia(warmContext, media)
                                        }
                                        if (animated) AnimatedImageBadge(Modifier.align(Alignment.BottomEnd),
                                            availableWidthDp = with(localDensity) { bounds.cellSidePx(columnsFor(ready.density)).toDp().value.toInt() })
                                    }
                                    if (visit?.focusUri == mediaUri) Box(Modifier.fillMaxSize().precisionFocusEdge())
                                    // Samsung: every tile shows its circle while selecting.
                                    if (selecting) SelectionCheckCircle(isSelected,
                                        Modifier.align(Alignment.TopStart).padding(5.dp),
                                        order = pickNumbers?.get(mediaUri))
                                }
                            }
                        }
                    }
                }
                } // Current authorized timeline's remembered-item scope.
                // FLOW-1: the level(s) the pinch is flowing into, as still layers.
                if (crossNow != null) for ((level, ghost) in ghosts) key(level) {
                    val onTop by remember(crossNow, ghosts) {
                        derivedStateOf { lookAt(crossNow, level, crossPosition.floatValue)?.onTop == true }
                    }
                    val candidates = remember(ghost, crossNow.baseLevel, bounds) {
                        ladderCandidatePixels(ghost.cells, intArrayOf(levelPixels(level), previewPixels) + tileFallback)
                    }
                    LadderGhostLayer(ghost, items, mediaSort?.dateMillisOf(), candidates, selectedMediaUris,
                        selectedMediaUris != null && onMediaToggle != null, onTop,
                        motion = { crossPosition.floatValue },
                        headingAlpha = { headingAlpha(crossNow, level, crossPosition.floatValue) },
                        monthInHeadline = monthInHeadline, pickNumbers = pickNumbers) {
                        PinchCrossTiming.measure("pose") {
                            val v = crossPosition.floatValue
                            placeCrossLayer(poseAt(crossNow, level, v), lookAt(crossNow, level, v))
                        }
                    }
                }
                } // FLOW-1 layer box
                } // Tile fallback provider
            }
        }
        if (header != null) {
            // #641, #2353: its bar stays, the rest leaves with the photos.
            AtlasHeaderOverGrid(headerMotion, pinned = false,
                // #1441: read out before the button, and that before the photos.
                modifier = if (precisionPill) Modifier.semantics { isTraversalGroup = true; traversalIndex = -2f }
                    else Modifier, keepsRoom = pinHeader) {
                Column {
                    Column(Modifier.zIndex(1f)) { header() } // Its bar lies over the hint that leaves.
                    // Measure the hint with the header, rather than overlaying
                    // and stealing the first row's touch targets.
                    if (atlasHost) PicturesAtlasHintAtTop(gridState, openHeader,
                        wanted = !busy && !atlas.used && hintDue, hidden = selectedMediaUris != null || pinHeader)
                }
            }
        }
        if (items.size > 1) {
            val planCurrent by rememberUpdatedState(displayedPlan)
            TimelineFastScrollLayer(
                items = items,
                sort = sort,
                mediaSort = mediaSort,
                gridState = gridState,
                sourceKey = sourceKey,
                timelineFor = { info ->
                    planCurrent?.takeIf {
                        it.source === items && it.publication == sourceKey &&
                            it.density == density && it.sort == sort &&
                            it.geometry.timeline.slots.size == info.totalItemsCount &&
                            it.bounds.matchesMeasuredViewport(
                                info.viewportSize.width, info.viewportSize.height)
                    }?.geometry?.timeline
                },
                draggingState = draggingState,
                pendingScrubState = pendingScrubState,
                alwaysShown = fastScrollAlwaysShown,
                topInset = with(localDensity) { shellHeaderPx.toDp() },
                onThumbTap = if (atlasEnabled) ({ atlas.open() }) else null
            )
        }
        // Above the bar at the foot of the screen, where the grid keeps room for it: a photo under it scrolls free.
        if (precisionOffered) PrecisionPill(precisionPill, visiting?.columns, Modifier.align(Alignment.BottomStart)
            .padding(PaddingValues(bottom = LocalAtlasBottomChrome.current).aboveResultCards())) {

            val go = if (precision.visit == null) precision.enter else precision.leave
            go?.invoke()
        }
        if (atlasEnabled) {
            PicturesAtlasMonthPanel(
                controller = atlas,
                months = atlasMonths,
                topInset = with(localDensity) { shellHeaderPx.toDp() },
                onMonth = { target ->
                    val info = gridState.layoutInfo
                    val plan = atlasMountedPlan[0]?.takeIf {
                        it.source === items && it.publication == sourceKey &&
                            it.density == density && it.sort == sort &&
                            it.bounds.matchesMeasuredViewport(info.viewportSize.width, info.viewportSize.height)
                    }
                    val displayed = plan?.let {
                        TimelineDisplayedSlots(items, catalogueEpoch, it.geometry.timeline, it.density, it.sort)
                    }
                    val authorized = atlasAccess?.invoke() == true
                    val slot = resolveAtlasTimelineSlot(target, displayed, items,
                        catalogueEpoch, authorized, info.totalItemsCount)
                    if (slot != null) {
                        pendingScrub = null
                        gridState.requestScrollToItem(slot)
                        atlas.close()
                    } else if (!authorized) atlas.close()
                }
            )
        }
    }
}

/**
 * Fast-scroll host in its own composition scope: it alone reads the grid's
 * per-frame scroll state, through derived values that change per photo or
 * per bucket, not per pixel (§0 frame budget).
 */
@Composable
private fun TimelineFastScrollLayer(
    items: List<MediaRecord>,
    sort: TimelineSort,
    mediaSort: nl.atlas.gallery.MediaSort?,
    gridState: LazyGridState,
    sourceKey: GridCatalogIdentity,
    timelineFor: (LazyGridLayoutInfo) -> GridTimelineIndex?,
    draggingState: MutableState<Float?>,
    pendingScrubState: MutableState<TimelineScrubCommit?>,
    alwaysShown: Boolean,
    topInset: androidx.compose.ui.unit.Dp,
    onThumbTap: (() -> Unit)? = null
) {
    val timelineForCurrent by rememberUpdatedState(timelineFor)
    val timeline by remember { derivedStateOf { timelineForCurrent(gridState.layoutInfo) } }
    val clearance = LocalAtlasResultClearance.current
    val currentFraction by remember(clearance) {
        derivedStateOf {
            timeline?.thumbFraction(gridState.firstVisibleItemIndex, gridState.atOwnEnd(clearance)) ?: 0f
        }
    }
    val scrolling by remember { derivedStateOf { gridState.isScrollInProgress } }
    var draggingFraction by draggingState
    var pendingScrub by pendingScrubState
    val tl = timeline
    // Hold the released thumb/bubble while the deferred seek is in flight;
    // otherwise clearing draggingFraction on release flashes the old position.
    // A stale grant, regroup, or unmounted grid is never preview-authorized.
    val shownFraction = draggingFraction ?: pendingScrub?.heldPreviewFractionOrNull(
        sourceKey, tl, gridState.layoutInfo.totalItemsCount) ?: currentFraction
    val destination = tl?.scrubTarget(shownFraction)
    // The bubble follows the ACTIVE sort: dates, size buckets or position.
    val label = destination?.let { target ->
        val media = items.getOrNull(target.mediaIndex)
        if (mediaSort != null) fastScrollBubbleLabel(mediaSort, target.dateLabel,
            media?.sizeBytes ?: 0L, media?.name.orEmpty(), target.mediaIndex, items.size)
        else fastScrollBubbleLabel(sort, target.dateLabel,
            media?.sizeBytes ?: 0L, target.mediaIndex, items.size)
    }
    // BRAND-L4: the sphere shows the short month for date sorts only.
    val sphereLabel = destination?.let { target ->
        val media = items.getOrNull(target.mediaIndex) ?: return@let null
        val usesDates = mediaSort?.usesDateHeaders
            ?: (sort == TimelineSort.NEWEST || sort == TimelineSort.OLDEST)
        val millis = if (mediaSort?.key == nl.atlas.gallery.MediaSortKey.DATE_MODIFIED)
            media.modifiedAtSeconds * 1_000L else media.takenAtMillis
        nl.atlas.gallery.featuredesign.fastScrollSphereLabel(usesDates, millis)
    }
    TimelineFastScroller(
        fraction = shownFraction,
        label = label,
        sphereLabel = sphereLabel,
        enabled = tl != null,
        gridScrolling = scrolling,
        alwaysShown = alwaysShown,
        topInset = topInset,
        onThumbTap = onThumbTap,
        onDrag = {
            // A fresh drag supersedes any unfinished jump.
            pendingScrub = null
            draggingFraction = it
            // Follow the thumb live (#493); requestScrollToItem is
            // measure-safe and jumps straight there on long moves.
            tl?.liveScrubSlotOrNull(it, gridState.layoutInfo.totalItemsCount)
                ?.let { slot -> gridState.requestScrollToItem(slot) }
        },
        onRelease = {
            val requested = draggingFraction ?: currentFraction
            val target = tl?.scrubTarget(requested)
            if (target != null && tl != null) {
                pendingScrub = TimelineScrubCommit(
                    sourceKey, tl, target.slotIndex, tl.slots.size,
                    requestedFraction = requested
                )
            }
            draggingFraction = null
        }
    )
}
