package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.atOwnEnd
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.animate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import nl.atlas.gallery.SharedPhotoOrigins
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import kotlin.math.pow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import nl.atlas.gallery.PathStage
import nl.atlas.gallery.StartupEffectProbe
import nl.atlas.gallery.StartupPlanSlot
import nl.atlas.gallery.StartupWork
import nl.atlas.gallery.featureperf.LocalStartupPath
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.featureperf.LocalPerfA1DebugWitness
import nl.atlas.gallery.featureperf.LocalPerfA1PhotoDraw
import nl.atlas.gallery.KeepDayHeroes
import nl.atlas.gallery.KeepDayPlaces
import nl.atlas.gallery.featureplaces.DayPlaces
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.startupStage
import nl.atlas.gallery.timelineSort
import nl.atlas.gallery.featuremedia.AnimatedImageBadge
import nl.atlas.gallery.featuremedia.isAnimatedMedia
import nl.atlas.gallery.featuremedia.mayBeAnimated
import androidx.compose.ui.platform.LocalContext
import nl.atlas.gallery.measureViewerReturn
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import kotlin.coroutines.coroutineContext
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasHeaderOverGrid
import nl.atlas.gallery.featuredesign.rememberAtlasHeaderMotion
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.featuredesign.OpenHeaderHeight
import nl.atlas.gallery.featuredesign.OpenHeaderHeights
import nl.atlas.gallery.featuredesign.scrolledFromTop

/**
 * Original-proportion preview, deliberately independent of Lane M's unmerged record API.
 * I passes `it.displayAspectRatioOrNull()` after M is integrated; in the meantime
 * `aspectRatioOf` can be synthetic-only. Every image is centre-cropped into its
 * justified cell (#504), so cells never show letterbox bars. A null ratio (MediaStore
 * WIDTH/HEIGHT missing) starts as a cropped neutral cell; the decoded preview then
 * reports its oriented size and the rows are re-planned around it (#527), keeping
 * the photo at the top of the screen in place. The on-device picture bytes never
 * leave MediaPreview.
 *
 * The host reaches it by pinching out past the largest square stop (#494; no button)
 * and owns switching square ↔ ratio mode; RatioLayout.scrollTarget restores a focal image.
 * Only enable on chronological lists until the host defines grouping for LARGEST/RANDOM.
 */
/** Accessibility action label for leaving original rows without a pinch. */
const val SQUARE_GRID_ACTION = "Square grid"

@Composable
fun AtlasRatioGallery(
    items: List<MediaRecord>,
    aspectRatioOf: (MediaRecord) -> Float?,
    onOpen: (MediaRecord) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    relativeDayRevision: Int = 0,
    onLayoutReady: (RatioLayout) -> Unit = {},
    /** The host publication epoch, including grant changes on a reused list. */
    catalogueEpoch: Long = 0L,
    /** The host publication epoch that zoom requests and zoom-entry handoffs are
     * fenced with. Pictures keys the plan on its catalogue epoch (kept across an
     * unchanged scan) while the host and the square timeline check requests
     * against the publication epoch, which every scan bumps (#1641). */
    publicationEpoch: Long = catalogueEpoch,
    /** Pinch inward from original rows to the adjacent large square grid stop. */
    onCompactGridRequested: ((GalleryZoomRequest) -> Unit)? = null,
    /** Live batch selection (null outside selection mode), as on the square grid. */
    selectedMediaUris: Set<String>? = null,
    /** Long-press (and drag) selection; null turns selection off. */
    onSelectionChange: ((Set<String>) -> Unit)? = null,
    /** A tap while selecting toggles the tile instead of opening it. */
    onMediaToggle: ((MediaRecord) -> Unit)? = null,
    /**
     * BRAND-L8 (#661): Pictures' real-shape day stop (ORIGINAL, LARGE or
     * MEDIUM). The host owns it so it survives the viewer; a pinch between day
     * stops asks [onDayStopChange] and keeps the pinched photo under the
     * fingers. Null keeps the older single original-rows level (albums of a
     * person, the plain grid).
     */
    dayStop: GalleryZoomStop? = null,
    onDayStopChange: ((GalleryZoomStop) -> Unit)? = null,
    /** Capture time for day headings and the sphere's month; null for undated sorts. */
    dateMillisOf: ((MediaRecord) -> Long)? = null,
    /** Tests and screenshots: keep the fast-scroll handle shown and grabbable. */
    fastScrollAlwaysShown: Boolean = false,
    /** Pictures startup only: render the exact first viewport before the full index. */
    allowFirstViewportPrefix: Boolean = false,
    /** Optional Pictures shell: the slim bar stays over the scrolling rows. */
    header: (@Composable () -> Unit)? = null,
    pinHeader: Boolean = false,
    /**
     * #1912: the order of the square stops behind these day rows. With it a pinch
     * runs on into the squares (7, 12 and 28 columns) on this screen and hands
     * the one it settles on to [onCompactGridRequested]. Null: rows only.
     */
    squareStopSort: MediaSort? = null,
    /** VIEW-R2 (#2241): as on the timeline; the rows open on the photos that were on screen. */
    keepPlaceFor: Any? = null,
    /**
     * #2673: the photo the host is about to bring to the middle of these rows, its place in [items] and its
     * address. The rows wait for their whole plan and open on it, instead of showing other photos first.
     */
    openOn: Pair<Int, String>? = null,
    /** #1920: what an empty page says when a search emptied it; null says nothing. */
    emptyTitle: String? = null,
    /** EDITORIAL-1 (#2028): [header] takes the month on screen as its headline ([LocalPicturesMonth]). */
    monthInHeadline: Boolean = false,
    /** #2569: everything Pictures shows when nothing is searched: its days say where they were. */
    placesFrom: List<MediaRecord>? = null,
    /** #2749: as on the timeline: the photos are still being read, and this shows under the header meanwhile. */
    loading: (@Composable () -> Unit)? = null
) {
    val dayMode = dayStop != null && dayStop.isDayStop()
    val appContext = LocalContext.current.applicationContext
    val heroes = remember(appContext) { DayHeroes.forApp(appContext) }
    val places = remember(appContext) { DayPlaces.forApp(appContext) }
    val dayStopChangeCurrent by rememberUpdatedState(onDayStopChange)
    val dateOfCurrent by rememberUpdatedState(dateMillisOf)
    // A day-stop pinch: the photo and the point inside it to restore after re-plan.
    val stopAnchor = remember(GridCatalogIdentity(items, catalogueEpoch)) { arrayOfNulls<PendingStopAnchor>(1) }
    val selectionCurrent by rememberUpdatedState(selectedMediaUris)
    val selectionChangeCurrent by rememberUpdatedState(onSelectionChange)
    val toggleCurrent by rememberUpdatedState(onMediaToggle)
    // #2592: the callbacks are new after every run of the host; read inside the list they ran all its tiles again.
    val canSelect = onSelectionChange != null
    val canToggle = onMediaToggle != null
    val haptics = LocalHapticFeedback.current
    val currentOpen by rememberUpdatedState(onOpen)
    val currentAspect by rememberUpdatedState(aspectRatioOf)
    val currentLayoutReady by rememberUpdatedState(onLayoutReady)
    val compactCurrent by rememberUpdatedState(onCompactGridRequested)
    // VIEW-R2 (#2241): the rows leave the screen while a photo is open, or stay for a
    // changed library; keep the photos, not a row number.
    val leftPlace = remember { arrayOfNulls<GridPlace>(1) }
    // The kept place these rows opened at: left again without a scroll it is the same place,
    // so turning the phone back returns to it exactly.
    val openedAt = remember { arrayOfNulls<GridPlace>(1) }
    val shownRows = remember { arrayOfNulls<ShownRows>(1) }
    val dayStopCurrent by rememberUpdatedState(dayStop)
    // #576: as on the square grids, reading files in the background waits while the rows scroll.
    LaunchedEffect(state) {
        try {
            snapshotFlow { state.isScrollInProgress }.collect { ThumbnailPipeline.gridScrolling = it }
        } finally {
            ThumbnailPipeline.gridScrolling = false
        }
    }
    fun placeNow(): GridPlace? {
        if (!state.scrolledFromTop()) return null
        // Left again before the changed library was laid out: still the same place.
        leftPlace[0]?.let { return it }
        val shown = shownRows[0] ?: return null
        val scope = shown.scope ?: return null
        val row = state.firstVisibleItemIndex
        val offset = state.firstVisibleItemScrollOffset
        openedAt[0]?.takeIf { it.scope == scope && it.layout == shown.dayStop && it.stillAt(row, offset) }
            ?.let { return it }
        if (shown.rows.rows.size != state.layoutInfo.totalItemsCount) return null
        // From the first row line on; the rows under the header count last.
        val seen = state.layoutInfo.visibleItemsInfo.partition { it.index >= row }
        val marks = (seen.first + seen.second).flatMap { visible ->
            val inRow = shown.rows.rows[visible.index]
            (0 until inRow.mediaCount).mapNotNull { at ->
                shown.items.getOrNull(inRow.mediaIndexAt(at))?.let { PlaceMark(it.uri, visible.offset + inRow.headerPx) }
            }
        }
        return GridPlace(scope, shown.dayStop, row, offset, marks, shown.items)
    }
    DisposableEffect(state) {
        leftPlace[0] = GridPlaces.take(state, keepPlaceFor, dayStop,
            state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        onDispose { GridPlaces.leave(state, placeNow()) }
    }
    remember(GridCatalogIdentity(items, catalogueEpoch)) {
        if (shownRows[0] != null) {
            leftPlace[0] = placeNow()?.takeIf { it.scope == keepPlaceFor && it.layout == dayStop }
            openedAt[0] = null
        }
    }
    var pinchZoom by remember { mutableFloatStateOf(1f) }
    var pinchFocus by remember { mutableStateOf(Offset.Zero) }
    // Layer only while pinching or springing back; set at start and end only.
    var pinching by remember { mutableStateOf(false) }
    val pinchJob = remember { arrayOfNulls<Job>(1) }
    val pinchScope = rememberCoroutineScope()
    // #1912: a pinch that began on the squares and settled on one of these stops.
    // #1681: or newer photos this screen has laid out before showing them.
    val landing = remember(GridCatalogIdentity(items, catalogueEpoch)) {
        LadderHandoff.take(day = true, items, publicationEpoch)
    }
    // The Pictures header lies over the rows, as over the square timeline: the
    // same page at every zoom stop. The rows keep the open header's height as
    // their top padding, so folding the headline never moves a photo.
    val openHeader = rememberRowsHeaderHeight(state, if (allowFirstViewportPrefix) "pictures" else "album")
    remember(landing) { landing?.let { openHeader.landOn(it.topPaddingPx, it.plan.atTop) } }
    val shellHeaderPx = if (header == null) 0 else openHeader.px
    // PINCH-FLOW-1 (#1912): the FLOW-1 two-layer pinch from these rows. While
    // it runs, the live rows and the stop(s) it passes, rows or squares, are
    // drawn as still layers posed on the pinched photo and crossfaded; nothing
    // re-plans or cuts until the settle has finished on the new stop's exact scroll.
    var dayCross by remember { mutableStateOf<DayCrossPinch?>(null) }
    val dayCrossPos = remember { mutableFloatStateOf(0f) }
    // How far the fingers' centre moved since the pinch began: the photo goes
    // along (as on the squares). Read only while drawing.
    val dayShift = remember { mutableStateOf(Offset.Zero) }
    var handedOver by remember { mutableStateOf<StopLanding?>(null) }
    KeepLayersWhileLeaving(handedOver) { handedOver = null; dayCross = null; dayShift.value = Offset.Zero }
    val lastStop = if (dayMode && squareStopSort != null && onCompactGridRequested != null)
        GalleryZoomStop.YEAR.ordinal else DAY_CROSS_LAST
    var dayCommit by remember { mutableStateOf<DayCrossCommit?>(null) }
    // The plan whose neighbour day stops' tiles are warm (null while busy or warming).
    var dayNeighboursWarmedFor by remember { mutableStateOf<Any?>(null) }
    val crossContext = LocalContext.current
    val reduceMotion = remember(crossContext) {
        nl.atlas.gallery.featuredesign.AtlasMotion.animationsDisabled(crossContext)
    }
    // #1681: one detector above the plan-ready branch and the keyed rows, so a
    // catalogue republish mid-pinch neither restarts nor removes it.
    val pinch = rememberGalleryPinchLadder()
    val headingFade = remember { mutableStateOf<androidx.compose.runtime.State<Float>?>(null) }
    val dragSelect = rememberDragSelectHold(items, enabled = onSelectionChange != null)
    BoxWithConstraints(modifier.fillMaxSize()
        .then(if (header != null) Modifier.clipToBounds() else Modifier)
        .then(if (onCompactGridRequested == null) Modifier else Modifier.galleryPinchLadder(pinch))
        .dragSelectHold(dragSelect, pinchScope)) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.roundToPx() }
        val heightPx = with(density) { maxHeight.roundToPx() }
        val gapPx = with(density) { RATIO_GAP_DP.dp.roundToPx() }
        val endPaddingPx = with(density) { LocalAtlasBottomChrome.current.roundToPx() }
        val surface = if (allowFirstViewportPrefix && dayMode && nl.atlas.gallery.startupTrace != null)
            LocalStartupPath.current?.takeIf { it.catalogue == catalogueEpoch && it.ticket == publicationEpoch }
        else null
        val constraints = surface?.step(PathStage.CONSTRAINTS)
        // Prevent a narrow multi-window/fold layout from reaching
        // RatioLayoutOptions with physically impossible space for a photo.
        if (!canPlanRatioViewport(widthPx, heightPx, 0, gapPx))
            return@BoxWithConstraints
        // Height only clamps a restored scroll target. A height-only change
        // (the selection bars swapping in) must not re-plan 150k rows: that
        // blanked the list and cancelled the long-press drag under the finger.
        // BRAND-L8: a day heading band grows with the font scale (200 % stays legible).
        val dated = dayMode && dateMillisOf != null
        val headerPx = dayHeadingPx(density, dated)
        val namesMonth = monthInHeadline && header != null && dated
        val dayOptions = if (!dayMode) null else remember(widthPx, density.density, dayStop, headerPx) {
            dayLayoutOptions(checkNotNull(dayStop), widthPx, heightPx, density.density, headerPx)
        }
        val options = if (dayOptions != null) remember(dayOptions) { dayOptions.asRatioOptions() }
            else remember(widthPx, density.density) {
                samsungRatioLayoutOptions(widthPx, heightPx, density.density)
            }
        // Re-plan whenever the geometry changes; a day-stop change keeps the old rows
        // on screen until the new plan lands, so a pinch never flashes a placeholder.
        val planInputs: Any = dayOptions ?: options
        // Spacing in the composition comes from the same physical-pixel plan.
        val gapDp = with(density) { options.gapPx.toDp() }
        val pageInset = with(density) { options.horizontalInsetPx.toDp() }
        // Never compare 150k MediaRecord values on every recomposition; new
        // immutable catalogue generations invalidate layout even if value-equal.
        val catalogEpoch = GridCatalogIdentity(items, catalogueEpoch)
        // #1912: the stop a pinch from the squares settled on opens with the plan
        // and scroll its layer was drawn from, on the very first frame.
        val landedUsed = remember(catalogEpoch) { booleanArrayOf(false) }
        val landed = remember(catalogEpoch, widthPx, density.density) {
            landing?.takeIf { it.stop == (dayStop ?: GalleryZoomStop.ORIGINAL) }
                ?.let { it.plan as? StopPlan.Day }
                ?.takeIf { it.layout.options == options && it.layout.mediaCount == items.size }
        }
        val planZone = remember(relativeDayRevision) { java.time.ZoneId.systemDefault() }
        // #2673: only as these rows open. The same place as the host's own seek, which then moves nothing.
        remember {
            if (landing == null && openOn != null && items.getOrNull(openOn.first)?.uri == openOn.second)
                stopAnchor[0] = PendingStopAnchor(openOn.first, openOn.second, .5f,
                    options.viewportHeightPx / 2f - shellHeaderPx)
        }
        // #603: the rows of the first screens take 1 or 2 ms, whatever the size of the library. Worked
        // out here they are in the pass that brings the photos; asked from another thread they missed
        // it, and came only after that whole frame was drawn. Further down, or under a pinch, the
        // whole plan is needed.
        val firstScreens = remember(catalogEpoch, widthPx, density.density, planZone) {
            if (!allowFirstViewportPrefix || dayOptions == null || items.isEmpty() || landing != null) null
            else Snapshot.withoutReadObservation {
                // #2028: not read yet, and never read here: then the rows come from the other thread.
                val chosen = heroes.ready
                if (chosen == null || stopAnchor[0] != null || state.firstVisibleItemIndex != 0 ||
                    state.firstVisibleItemScrollOffset != 0) null
                else startupStage("first_rows", { items.size }) {
                    planDayRowsFirstViewport(dayMediaOf(items, currentAspect, emptyMap(),
                        if (dayOptions.dayHeaderPx > 0) dateOfCurrent else null, planZone, chosen), dayOptions)
                }
            }
        }
        var plan by remember(catalogEpoch, widthPx, density.density) {
            mutableStateOf(landed?.layout ?: firstScreens)
        }
        remember(landing) {
            if (landed != null) dayCommit = DayCrossCommit(landed.layout, landed.target)
            else if (landing != null) stopAnchor[0] = PendingStopAnchor(landing.anchorIndex, landing.anchorKey,
                landing.fractionY, landing.focusY - landing.topPaddingPx)
        }
        // #527: ratios learned from decoded previews, for media whose provider
        // WIDTH/HEIGHT is missing. Scoped to this publication: a new catalogue
        // or grant epoch starts empty, so nothing leaks across revisions.
        val learned = remember(catalogEpoch) { mutableStateMapOf<String, Float>() }
        var learnedGeneration by remember(catalogEpoch) { mutableIntStateOf(0) }
        // #1912: every day stop's plan for this catalogue, viewport and learned
        // ratios, so a pinch draws the stop it enters from a real plan and the
        // commit shows that same plan without re-planning.
        // HABIT-1 (review on #1825): day rows group photos by local day in the
        // zone they were planned in. A time-zone change (the host's day pulse
        // ticks on ACTION_TIMEZONE_CHANGED) drops every cached day plan and
        // re-plans the shown one, so a day the new zone splits never keeps the
        // old grouping under a refreshed heading.
        // Keyed on the zone itself, never on the stop, so moving between stops
        // keeps the cache exactly as before (a pinch reuses its planned stops).
        val dayPlans = remember(catalogEpoch, widthPx, density.density, headerPx, learnedGeneration, planZone) {
            mutableStateMapOf<GalleryZoomStop, RatioLayout>().apply {
                // Once: a later map (new ratios, another time zone) starts empty.
                if (landed != null && dayStop != null && !landedUsed[0]) put(dayStop, landed.layout)
                landedUsed[0] = true
            }
        }
        // #1912: the square stops behind the rows, laid out exactly as their own
        // screen does it (same planner, bounds and heading height).
        val squareGapPx = with(density) { SQUARE_GAP_DP.dp.roundToPx() }
        val squareHeadingPx = with(density) { SQUARE_HEADING_DP.dp.roundToPx() }
        val ladderColumns = squareStopColumns(widthPx, heightPx, squareGapPx)
        fun squareColumns(level: GridDensity) = ladderColumns[level.ordinal]
        // #2722: as in the squares' own screen, another height alone moves no photo.
        val squareBounds = remember(catalogEpoch, widthPx, squareGapPx, ladderColumns) {
            GridViewportGeometry(widthPx, heightPx, squareGapPx, squareGapPx, items.size)
        }
        val locale = java.util.Locale.getDefault()
        val inputs = constraints?.step(PathStage.INPUTS)
        val slot = if (surface != null) remember(catalogEpoch, widthPx, density.density) { StartupPlanSlot() } else null
        val squarePlans = remember(catalogEpoch, squareStopSort, squareBounds, ladderColumns, squareHeadingPx, locale, planZone,
            java.time.LocalDate.now(planZone)) { RecentGridDensityPlans<TimelineGridGeometry>(capacity = 3) }
        // Bumped when a square stop's plan lands in the cache.
        var squarePlanned by remember(squarePlans) { mutableIntStateOf(0) }
        fun squarePlan(stop: GalleryZoomStop): TimelineGridGeometry? =
            stop.squareDensityOrNull()?.let { squarePlans.peek(it) }
        fun planned(stop: GalleryZoomStop): Boolean =
            if (stop.isDayStop()) dayPlans[stop] != null else squarePlanned >= 0 && squarePlan(stop) != null
        val crossPair by remember(lastStop) {
            val pair = CrossPair()
            derivedStateOf {
                pair.at(if (dayCross == null) null else dayCrossFrame(dayCrossPos.floatValue, lastStop))
            }
        }
        LaunchedEffect(catalogEpoch) {
            inputs?.step(PathStage.RELEARN)
            // Batch a screenful of decodes into one re-plan, not one per tile.
            // #1912 (review on #1914): never re-plan under a day-stop pinch.
            relearnWhenIdle(snapshotFlow { learned.size },
                snapshotFlow { dayCross == null && dayCommit == null && !state.isScrollInProgress }) {
                learnedGeneration = it
            }
        }
        val traceStartupPlan = allowFirstViewportPrefix && dayMode && LocalPerfA1DebugWitness.current
        // Keyed like the planning effect, so it holds the INPUTS node that effect captures.
        val entryBefore = if (inputs == null) null else remember(catalogEpoch, planInputs, learnedGeneration, planZone) {
            StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE) { callback ->
                android.view.Choreographer.getInstance().postFrameCallback { callback(it) }
            }
        }
        // The first screens' rows and the whole plan that goes on from them: one list, so
        // the whole plan arriving never stops a scroll that has begun (#1641).
        val begun = remember(catalogEpoch, widthPx, density.density) { arrayOfNulls<RatioLayout>(2) }
        LaunchedEffect(catalogEpoch, planInputs, learnedGeneration, planZone) {
            val effect = inputs?.step(PathStage.EFFECT)
            entryBefore?.entered()
            if (effect != null) coroutineContext.job.invokeOnCompletion { cause ->
                if (cause is kotlinx.coroutines.CancellationException) effect.step(PathStage.CANCELLED)
            }
            // #1912: a day stop a pinch already planned (and committed) is reused as is.
            // #1681: and so are rows that were laid out before these photos were shown.
            val cached = if (dayOptions == null) landed?.layout?.takeIf { it === plan && learnedGeneration == 0 }
                else dayPlans[dayOptions.stop]?.takeIf { it.options == dayOptions.asRatioOptions() }
            if (cached != null) {
                val reused = effect?.step(PathStage.REUSED, cached.mediaCount)
                val pinched = stopAnchor[0]
                stopAnchor[0] = null
                if (plan !== cached) {
                    plan = cached
                    slot?.publish(cached, cached.mediaCount, reused)
                    currentLayoutReady(cached)
                    if (pinched != null && pinched.mediaIndex < cached.mediaCount &&
                        items.getOrNull(pinched.mediaIndex)?.uri == pinched.mediaKey) {
                        val target = cached.scrollTarget(pinched.mediaIndex, pinched.fractionY, pinched.focusY)
                        state.requestScrollToItem(target.firstRowIndex, target.firstRowScrollOffsetPx)
                    }
                } else currentLayoutReady(cached)
                return@LaunchedEffect
            }
            // Heavy 150k catalogue planning must never block gesture/UI composition.
            val capturedAspect = currentAspect
            val capturedDate = if (dayOptions?.dayHeaderPx?.let { it > 0 } == true) dateOfCurrent else null
            val learnedNow = if (learnedGeneration == 0) emptyMap() else learned.toMap()
            // Also on the list the rows left: the shapes learned from decoded previews went with
            // them, so the same row number can hold other photos.
            val leftMarks = if (plan == null) leftPlace[0]?.marks else null
            var leftAnchor: PlaceAnchor? = null
            val parentContext = coroutineContext
            // Shown already, in the pass that brought the photos.
            if (firstScreens != null && plan === firstScreens && learnedGeneration == 0 &&
                firstScreens.options == options) {
                currentLayoutReady(firstScreens)
                if (firstScreens.mediaCount == items.size) return@LaunchedEffect
            }
            // A restored deep scroll must wait for its real row, never clamp to a prefix.
            // Only a fresh top-of-list day surface takes the startup path.
            if (allowFirstViewportPrefix && dayOptions != null && plan == null && stopAnchor[0] == null &&
                state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
                val work = effect?.step(PathStage.PREFIX)?.let { StartupWork(it) }
                val prefix = withContext(Dispatchers.Default) {
                    work?.mark(PathStage.WORKER)
                    val chosen = heroes.load()
                    startupStage("first_rows", { items.size }) {
                        planDayRowsFirstViewport(dayMediaOf(items, capturedAspect, learnedNow, capturedDate, planZone,
                            chosen), dayOptions) { parentContext.ensureActive() }
                    }.also { work?.mark(PathStage.FINISHED) }
                }
                val returned = work?.mark(PathStage.RETURNED)
                plan = prefix
                slot?.publish(prefix, prefix.mediaCount, returned)
                currentLayoutReady(prefix)
                if (prefix.mediaCount == items.size) return@LaunchedEffect
            }
            val work = effect?.step(PathStage.COMPLETE)?.let { StartupWork(it) }
            val computed = withContext(Dispatchers.Default) {
                work?.mark(PathStage.WORKER)
                if (leftMarks != null) leftAnchor = placeAnchorOrNull(leftMarks, items.size,
                    { items[it].uriHashCodeWithoutAllocation() }, { items[it].uri }) {
                    parentContext.ensureActive()
                }
                startupStage("all_rows", { items.size }) {
                    planRows(items, dayOptions, options, capturedAspect, learnedNow, capturedDate, planZone,
                        heroes)
                }.also { work?.mark(PathStage.FINISHED) }
            }
            val returned = work?.mark(PathStage.RETURNED)
            if (plan?.beginsLike(computed) == true) {
                begun[0] = plan
                begun[1] = computed
                plan = computed
                slot?.publish(computed, computed.mediaCount, returned)
                if (dayOptions != null) dayPlans[dayOptions.stop] = computed
                currentLayoutReady(computed)
                return@LaunchedEffect
            }
            // Only learned ratios differ: a list that moves gets its new rows when it rests.
            if (stopAnchor[0] == null && plan?.options == computed.options) snapshotFlow {
                state.isScrollInProgress || dayCross != null || dayCommit != null
            }.first { !it }
            val previous = plan
            val pinched = stopAnchor[0]
            stopAnchor[0] = null
            // A re-plan may move rows; keep the photo at the top of the screen
            // where it was instead of jumping (first plan: host restores focus).
            // VIEW-R2 (#2241): after a photo the rows mount again; when the library
            // changed meanwhile, their raw row number shows other photos.
            val anchor = if (previous == null) null else {
                val firstRow = previous.rows.getOrNull(state.firstVisibleItemIndex)
                firstRow?.let { it.mediaIndexAt(0) to state.firstVisibleItemScrollOffset }
            }
            plan = computed
            slot?.publish(computed, computed.mediaCount, returned)
            if (dayOptions != null) dayPlans[dayOptions.stop] = computed
            currentLayoutReady(computed)
            if (pinched != null && pinched.mediaIndex < computed.mediaCount &&
                items.getOrNull(pinched.mediaIndex)?.uri == pinched.mediaKey) {
                // BRAND-L8: the pinched photo keeps its height under the fingers.
                val target = computed.scrollTarget(pinched.mediaIndex, pinched.fractionY,
                    pinched.focusY)
                // Deferred: the new rows are not mounted yet, so an immediate scroll would
                // clamp against the old row count and lose the pinched photo.
                state.requestScrollToItem(target.firstRowIndex, target.firstRowScrollOffsetPx)
            } else if (anchor != null && anchor.first < computed.mediaCount) {
                state.requestScrollToItem(computed.rowIndexOf(anchor.first), anchor.second)
            } else if (leftPlace[0]?.stillAt(state.firstVisibleItemIndex,
                    state.firstVisibleItemScrollOffset) == true) leftAnchor?.let { place ->
                val target = computed.placeMedia(place.mediaIndex, place.topPx)
                state.requestScrollToItem(target.firstRowIndex, target.firstRowScrollOffsetPx)
                openedAt[0] = leftPlace[0]?.movedTo(target.firstRowIndex, target.firstRowScrollOffsetPx, items)
            }
        }
        val ready = plan
        KeepDayHeroes(items.takeIf { namesMonth && ready?.mediaCount == it.size }, dateMillisOf, planZone, publicationEpoch)
        val namesPlaces = namesMonth && placesFrom != null && dateMillisOf === takenMillis
        KeepDayPlaces(placesFrom.takeIf { namesPlaces && ready?.mediaCount == items.size }, planZone)
        SideEffect {
            if (ready != null) {
                shownRows[0] = ShownRows(ready, items, dayStopCurrent, keepPlaceFor)
                if (items.isNotEmpty()) leftPlace[0] = null
            }
        }
        // #1912: while idle, plan the stops a pinch from here can enter, and while
        // one runs the pair it is between (Default dispatcher, after the shown
        // stop has settled; until a plan lands the pinch shows its partner alone).
        // Only once the shown plan is this stop's own (a re-plan may still be pending).
        // Never from a startup prefix: a pinch layer needs the whole stop.
        if (dayMode && ready != null && dayOptions != null &&
            ready.mediaCount == items.size && ready.options == dayOptions.asRatioOptions()) {
            val shownStop = checkNotNull(dayStop)
            LaunchedEffect(ready, shownStop, dayPlans, squarePlans, crossPair) {
                dayPlans[shownStop] = ready
                val pair = crossPair
                val wanted = (if (pair != null) listOf(pair.first, pair.second)
                    else listOf(shownStop.ordinal - 1, shownStop.ordinal + 1))
                    .filter { it in DAY_CROSS_FIRST..lastStop && it != shownStop.ordinal }.distinct()
                    .map { GalleryZoomStop.entries[it] }
                if (wanted.all(::planned)) return@LaunchedEffect
                if (pair == null) delay(DAY_CROSS_IDLE_PLAN_DELAY_MS)
                val capturedAspect = currentAspect
                val capturedDate = if (headerPx > 0) dateOfCurrent else null
                val learnedNow = if (learnedGeneration == 0) emptyMap() else learned.toMap()
                val parentContext = coroutineContext
                for (stop in wanted) {
                    if (planned(stop)) continue
                    val square = stop.squareDensityOrNull()?.takeUnless { stop.isDayStop() }
                    if (square != null) {
                        val order = squareStopSort ?: continue
                        val built = withContext(Dispatchers.Default) {
                            planSquareStop(items, order.timelineSort(), order, square, squareColumns(square),
                                squareBounds, squareHeadingPx, planZone, locale) { parentContext.ensureActive() }
                        }
                        squarePlans.putCompleted(square, built,
                            wanted.mapNotNullTo(HashSet()) { it.squareDensityOrNull() })
                        squarePlanned++
                        continue
                    }
                    val options = dayLayoutOptions(stop, widthPx, heightPx, density.density, headerPx)
                    val built = withContext(Dispatchers.Default) {
                        planDayRows(dayProjection(items, capturedAspect, learnedNow, capturedDate, planZone, heroes) {
                            parentContext.ensureActive()
                        }, options) { parentContext.ensureActive() }
                    }
                    dayPlans[stop] = built
                }
            }
        }
        // #507: arriving from the square grid, start at the photo size the
        // fingers left there; while pinching here, the rows follow the fingers.
        val entryZoom = rememberZoomEntry(true, publicationEpoch, ready != null)
        if (ready == null) {
            // The day rows are the start screen: quiet until the first rows are there.
            if (!dayMode) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Arranging original proportions…", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (ready.rows.isEmpty() && leftPlace[0] != null) {
            // Async sorting briefly supplies an empty list. A mounted empty list resets the
            // position to the top: right for an album or a search that opens on these rows,
            // wrong for the photos that are about to come back.
            Box(Modifier.fillMaxSize())
        } else {
            val usable = if (surface != null && ready.rows.isNotEmpty()) remember(ready) {
                slot?.observe(ready, ready.mediaCount, surface)
            } else null
            val completePlan = ready.mediaCount == items.size
            // Observe only the active rows while pinching. The host checks the
            // request's permission epoch before entering the square timeline.
            fun requestCompact(destination: GalleryZoomStop, focusX: Float, focusY: Float,
                fromPinch: Boolean = false) {
                val visible = state.layoutInfo.visibleItemsInfo.map {
                    RatioVisibleRow(it.index, it.offset)
                }
                val anchor = focalRatioAnchor(
                    ready, visible, focusX, focusY + state.layoutInfo.viewportStartOffset
                ) { index -> items.getOrNull(index)?.uri }
                compactCurrent?.invoke(GalleryZoomRequest(
                    anchor, focusY, publicationEpoch, destination = destination, fromPinch = fromPinch
                ))
            }
            fun springBack() {
                pinchJob[0]?.cancel()
                pinchJob[0] = pinchScope.launch {
                    animate(pinchZoom, 1f, animationSpec = AtlasMotion.elastic()) { v, _ -> pinchZoom = v }
                    pinching = false
                }
            }
            // BRAND-L8: another day stop re-plans here, anchored on the pinched photo.
            fun changeDayStop(next: GalleryZoomStop, focusX: Float, focusY: Float): Boolean {
                val sink = dayStopChangeCurrent ?: return false
                val visible = state.layoutInfo.visibleItemsInfo.map {
                    RatioVisibleRow(it.index, it.offset)
                }
                val contentFocusY = focusY + state.layoutInfo.viewportStartOffset
                val anchor = focalRatioAnchor(ready, visible, focusX, contentFocusY) { index ->
                    items.getOrNull(index)?.uri
                }
                stopAnchor[0] = anchor?.let {
                    PendingStopAnchor(it.itemIndex, it.mediaKey, it.fractionY, contentFocusY)
                }
                sink(next)
                return true
            }
            val currentStop = if (dayMode) checkNotNull(dayStop) else GalleryZoomStop.ORIGINAL
            // A spread can only land somewhere when a larger day stop exists.
            val largerStopExists = dayMode &&
                GalleryZoomStop.entries.getOrNull(currentStop.ordinal - 1)?.isDayStop() == true
            // ---- #1912 cross pinch from the rows (FLOW-1 method on every stop) ----
            // Content y at the very top of the screen, so under the header.
            fun liveScrollTop(): Long = ready.scrollTopFor(state.firstVisibleItemIndex,
                state.firstVisibleItemScrollOffset) - shellHeaderPx
            fun beginDayCross(focus: Offset): DayCrossPinch? {
                // The first viewport's plan has no neighbours yet: the old path anchors on release.
                if (!dayMode || !completePlan) return null
                val visible = state.layoutInfo.visibleItemsInfo.map { RatioVisibleRow(it.index, it.offset) }
                val anchor = focalRatioAnchor(ready, visible, focus.x,
                    focus.y + state.layoutInfo.viewportStartOffset) { items.getOrNull(it)?.uri }
                    ?: return null
                val baseRect = runCatching { ready.dayCrossAnchorRect(anchor.itemIndex, liveScrollTop()) }
                    .getOrNull() ?: return null
                return DayCrossPinch(currentStop.ordinal, ready, anchor.itemIndex, anchor.mediaKey,
                    anchor.fractionX, anchor.fractionY, focus, baseRect, dayPlans)
            }
            val crossNow = dayCross
            // The stop at [level] with the pinched photo's point at screen y [focusY].
            fun ghostAt(c: DayCrossPinch, level: Int, focusY: Float): LadderGhost? {
                val stop = GalleryZoomStop.entries.getOrNull(level) ?: return null
                if (items.getOrNull(c.anchorIndex)?.uri != c.anchorKey) return null
                return if (stop.isDayStop()) c.plans[stop]?.ladderGhost(c.anchorIndex, c.fractionY, focusY, shellHeaderPx, endPaddingPx)
                    else squarePlan(stop)?.ladderGhost(c.anchorIndex, c.fractionY, focusY, shellHeaderPx, endPaddingPx, heightPx)
            }
            // Day plans come from the map the pinch started with (review on #1914): a
            // re-plan elsewhere can never swap a layer's geometry mid-pinch.
            val dayGhosts: Map<Int, LadderGhost> = remember(crossNow, crossPair, shellHeaderPx,
                crossNow?.plans?.size, squarePlanned, heightPx) {
                val c = crossNow
                val pair = crossPair
                PinchCrossTiming.measure("geometry") { if (c == null || pair == null) emptyMap() else buildMap {
                    for (level in listOf(pair.first, pair.second).distinct()) {
                        if (level != c.baseLevel) ghostAt(c, level, c.focus.y)?.let { put(level, it) }
                    }
                } }
            }
            fun dayRest(c: DayCrossPinch, level: Int): Rect =
                if (level == c.baseLevel) c.baseAnchor
                else dayGhosts[level]?.anchor
                    ?: scaleRectAbout(c.baseAnchor, c.focus, CROSS_STOP_ZOOM.pow((c.baseLevel - level).toFloat()))
            fun dayDrawable(c: DayCrossPinch, level: Int) = level == c.baseLevel || dayGhosts.containsKey(level)
            fun dayLook(c: DayCrossPinch, level: Int, v: Float): CrossLayerLook? =
                ladderLook(level, c.baseLevel, dayCrossFrame(v, lastStop)) { dayDrawable(c, it) }
            fun dayAnchorNow(c: DayCrossPinch, v: Float): Rect {
                val at = crossAnchorAt(dayCrossFrame(v, lastStop), { dayRest(c, it) }, c.focus)
                // FEEL-1 (#1803): spreading past the largest level gives with
                // resistance, then settles back; past the last stop the rows follow.
                val overshoot = dayCrossOvershootScale(v, lastStop).let {
                    if (v < DAY_CROSS_FIRST) AtlasMotion.pinchPastEnd(it, canGrow = false, canShrink = true) else it
                }
                return if (overshoot == 1f) at else scaleRectAbout(at, c.focus, overshoot)
            }
            fun dayPose(c: DayCrossPinch, level: Int, v: Float): LayerPose =
                poseOnto(dayRest(c, level), dayAnchorNow(c, v).translate(dayShift.value))
            fun headingAlpha(c: DayCrossPinch, level: Int, v: Float): Float =
                ladderHeadingAlpha(level, dayCrossFrame(v, lastStop)) { dayDrawable(c, it) }
            // The rows' own headings, in eighths: each new value redraws the rows' picture.
            val liveHeadingAlpha = remember(crossNow, dayGhosts) {
                derivedStateOf {
                    val c = crossNow
                    if (c == null) 1f else crossHeadingStep(headingAlpha(c, c.baseLevel, dayCrossPos.floatValue))
                }
            }
            SideEffect { headingFade.value = liveHeadingAlpha }
            val liveOnTop by remember(crossNow, dayGhosts) {
                derivedStateOf {
                    val c = crossNow
                    c != null && dayLook(c, c.baseLevel, dayCrossPos.floatValue)?.onTop == true
                }
            }
            // A square stop: the other screen opens on this layer, which stays up until it has.
            fun leaveForSquares(c: DayCrossPinch, stop: GalleryZoomStop, ghost: LadderGhost?, focusY: Float) {
                if (ghost != null) {
                    val live = ready.dayCrossVisibleCells(liveScrollTop(), heightPx)
                    StopLanding(items, publicationEpoch, stop, ghost.plan, shellHeaderPx, c.anchorIndex,
                        c.anchorKey, c.fractionY, focusY, ladderCandidatePixels(live, IntArray(0)))
                        .let { LadderHandoff.offer(it); handedOver = it }
                } else {
                    // No plan yet: the grid starts at the size the fingers left here (#507).
                    ZoomEntryHandoff.offer(false, publicationEpoch, dayAnchorNow(c, dayCrossPos.floatValue).height,
                        Offset(c.focus.x, focusY))
                    dayCross = null
                }
                compactCurrent?.invoke(GalleryZoomRequest(
                    GridFocalAnchor(c.anchorKey, c.anchorIndex, c.fractionX, c.fractionY), focusY,
                    publicationEpoch, destination = stop, landed = ghost != null, fromPinch = true))
            }
            fun finishDayCross(c: DayCrossPinch, target: Int) {
                val stop = GalleryZoomStop.entries[target]
                val sink = dayStopChangeCurrent
                if (target == c.baseLevel || (stop.isDayStop() && sink == null)) {
                    dayCross = null
                    return
                }
                val focusY = c.commitFocusY ?: c.focus.y
                val ghost = ghostAt(c, target, focusY)
                if (!stop.isDayStop()) {
                    leaveForSquares(c, stop, ghost, focusY)
                    return
                }
                val day = ghost?.plan as? StopPlan.Day
                if (day != null) {
                    // The new stop opens exactly where its layer was drawn.
                    dayCommit = DayCrossCommit(day.layout, day.target)
                    plan = day.layout
                    sink?.invoke(stop)
                } else {
                    // No plan yet: the old re-plan path, anchored on the pinched photo.
                    stopAnchor[0] = PendingStopAnchor(c.anchorIndex, c.anchorKey, c.fractionY,
                        focusY - shellHeaderPx)
                    dayCross = null
                    sink?.invoke(stop)
                }
            }
            fun settleDayCross(target: Int) {
                val c = dayCross ?: return
                c.settling = true
                val from = dayCrossPos.floatValue
                val to = target.toFloat()
                // The photo stays where the fingers left it, as far as the new stop's
                // rows allow (x settles into its row, the library's ends clamp the scroll).
                val shiftFrom = dayShift.value
                var shiftTo = Offset.Zero
                c.commitFocusY = null
                if (target != c.baseLevel && shiftFrom != Offset.Zero) {
                    val at = ghostAt(c, target, c.focus.y)
                    val moved = ghostAt(c, target, c.focus.y + shiftFrom.y)
                    if (at != null && moved != null) {
                        shiftTo = Offset(0f, moved.anchor.top - at.anchor.top)
                        c.commitFocusY = c.focus.y + shiftFrom.y
                    }
                }
                val ms = if (reduceMotion) 0 else crossSettleMillis(from, to,
                    nl.atlas.gallery.featuredesign.AtlasMotion.PINCH_SETTLE_MS,
                    nl.atlas.gallery.featuredesign.AtlasMotion.PINCH_SETTLE_MIN_MS)
                    .let { if (it == 0 && shiftFrom != shiftTo) AtlasMotion.PINCH_SETTLE_MIN_MS else it }
                pinchJob[0]?.cancel()
                pinchJob[0] = pinchScope.launch {
                    if (ms > 0) animate(0f, 1f, animationSpec = AtlasMotion.layout(ms)) { t, _ ->
                        dayCrossPos.floatValue = from + (to - from) * t
                        dayShift.value = androidx.compose.ui.geometry.lerp(shiftFrom, shiftTo, t)
                    }
                    dayCrossPos.floatValue = to
                    dayShift.value = shiftTo
                    if (dayCross === c) {
                        finishDayCross(c, target)
                        // Handed over: the layer stays where it settled.
                        if (handedOver == null) dayShift.value = Offset.Zero
                    }
                }
            }
            // The committed stop is composed with its plan: scroll it before its
            // first measure, then drop the layers (the list draws the same picture).
            val commit = dayCommit
            val liveIsCommitted = commit != null && ready === commit.plan
            if (liveIsCommitted) SideEffect {
                if (dayCommit === commit) {
                    state.requestScrollToItem(commit.target.firstRowIndex, commit.target.firstRowScrollOffsetPx)
                    dayCommit = null
                    dayCross = null
                }
            }
            // The access pictures are kept in memory under (#1209), not the publication.
            val imageScope = LocalGalleryPublicationEpoch.current
            // #1681: newer photos are laid out here first, then replace these in place.
            val fastScrollAt = remember(ready) { mutableStateOf<Float?>(null) }
            KeepPictures(busy = {
                dayCross != null || dayCommit != null || handedOver != null || pinching || state.isScrollInProgress ||
                    fastScrollAt.value != null || dragSelect.selecting || dragSelect.touched
            }, place = {
                Triple(currentStop, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
            }) { next ->
                val marks = if (!state.scrolledFromTop()) emptyList() else
                    ready.dayCrossVisibleCells(liveScrollTop(), heightPx).filter { !it.header }.mapNotNull { cell ->
                        items.getOrNull(cell.slotIndex)?.let { PictureMark(it, cell.slotIndex, cell.top + cell.height / 2f) }
                    }
                val same = next.items === items && next.catalogueEpoch == catalogueEpoch
                val aspect = currentAspect
                val learnedNow = learned.toMap()
                prepareNewer(crossContext, next, imageScope, currentStop, shellHeaderPx, marks, same) { index, fraction, y ->
                    // #2453: with the headings of their own order, which may not be the one of the photos on screen.
                    val dates = next.order?.dateMillisOf()
                    val rows = dayOptions?.copy(dayHeaderPx = dayHeadingPx(density, dates != null))
                    val layout = if (same && completePlan) ready
                        else planRows(next.items, rows, options, aspect, learnedNow, dates, planZone, heroes)
                    layout.ladderGhost(index, fraction, y, shellHeaderPx, endPaddingPx)
                }
            }
            // #494: original rows are the most zoomed-in stop of the same ladder;
            // pinching in walks back down it (LARGE, or further on a big pinch).
            // #1681: bound here, called by the detector on the BoxWithConstraints
            // above, which no republish replaces.
            if (onCompactGridRequested != null && dayMode) pinch.Bind(GalleryPinchCallbacks(newTracker = { slop ->
                    GalleryPinchTracker(currentStop, slop)
                }, onProgress = { progress, focus ->
                    if (dayCross == null && pinchJob[0]?.isActive != true && dayCommit == null) {
                        dayCross = beginDayCross(focus)?.also {
                            dayCrossPos.floatValue = it.baseLevel.toFloat()
                            dayShift.value = Offset.Zero
                        }
                    }
                    val c = dayCross
                    if (c != null && !c.settling) {
                        dayShift.value = focus - c.focus
                        val before = kotlin.math.floor(dayCrossPos.floatValue)
                        val v = c.baseLevel + progress
                        dayCrossPos.floatValue = v
                        if (kotlin.math.floor(v) != before && v <= lastStop + 1)
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                }, onCancelled = {
                    dayCross?.let { settleDayCross(it.baseLevel) }
                }) { next, focus ->
                    val c = dayCross
                    if (c != null && next.ordinal <= lastStop) settleDayCross(next.ordinal)
                    else if (next.isDayStop()) changeDayStop(next, focus.x, focus.y)
                    else {
                        // Past MEDIUM: the square grid takes over, starting at the
                        // row height the fingers left here (#507).
                        val drawn = if (c != null) dayAnchorNow(c, dayCrossPos.floatValue).height
                            else options.targetRowHeightPx.toFloat()
                        ZoomEntryHandoff.offer(false, publicationEpoch, drawn, focus)
                        requestCompact(next, focus.x, focus.y, fromPinch = true)
                        pinchJob[0]?.cancel()
                        dayCross = null
                    }
                })
            else if (onCompactGridRequested != null) pinch.Bind(GalleryPinchCallbacks(newTracker = { slop ->
                    GalleryPinchTracker(currentStop, slop)
                }, onZoom = { zoom, focus ->
                    pinchJob[0]?.cancel()
                    pinching = true
                    pinchFocus = focus
                    // FEEL-1 (#1803): past the largest level the rows give a
                    // little with resistance (Elastic), then spring back.
                    pinchZoom = AtlasMotion.pinchPastEnd(zoom, canGrow = largerStopExists,
                        canShrink = true)
                }, onCancelled = { springBack() }) { next, focus ->
                    if (dayMode && next.isDayStop()) {
                        changeDayStop(next, focus.x, focus.y)
                    } else if (next != GalleryZoomStop.ORIGINAL) {
                        // The square grid starts drawn at the size left here.
                        ZoomEntryHandoff.offer(false, publicationEpoch,
                            options.targetRowHeightPx * pinchZoom, focus)
                        requestCompact(next, focus.x, focus.y, fromPinch = true)
                    }
                    // Back to rest if the host keeps original rows on screen.
                    springBack()
                })
            val neighbourStops = listOf(currentStop.ordinal + 1, currentStop.ordinal - 1)
                .filter { it in DAY_CROSS_FIRST..lastStop }.map { GalleryZoomStop.entries[it] }
            val dayNeighboursPlanned = dayMode && neighbourStops.all(::planned)
            // #1912 (Codex on #1914): once the neighbouring stops are planned
            // and the rows are idle, warm the photos a pinch to either would
            // show from the top, middle or bottom of the screen, so the entering
            // layer draws cached tiles. A scroll or pinch cancels it at once.
            LaunchedEffect(ready, dayNeighboursPlanned, imageScope, currentStop, shellHeaderPx) {
                dayNeighboursWarmedFor = null
                if (!dayNeighboursPlanned || !ThumbnailPipeline.enabled || imageScope < 0L) return@LaunchedEffect
                snapshotFlow { state.isScrollInProgress || dayCross != null }.collectLatest { busy ->
                    dayNeighboursWarmedFor = null
                    if (busy) return@collectLatest
                    val top = liveScrollTop()
                    val shown = ready.dayCrossVisibleCells(top, heightPx).filter { !it.header }
                    if (shown.isEmpty()) return@collectLatest
                    val anchors = listOf(shown.first(), shown[shown.size / 2], shown.last())
                        .distinct().map { it.slotIndex to (it.top + it.height / 2f) }
                    val livePixels = shown.map { gridPreviewRequestPixels(it.width, it.height) }
                        .distinct().toIntArray()
                    val targets = LinkedHashMap<Int, Int>()
                    for (stop in neighbourStops) for ((index, centreY) in anchors) {
                        (if (stop.isDayStop()) dayPlans[stop]?.ladderGhost(index, .5f, centreY, shellHeaderPx, endPaddingPx)
                            else squarePlan(stop)?.ladderGhost(index, .5f, centreY, shellHeaderPx, endPaddingPx, heightPx))
                            ?.warmTargets(targets)
                    }
                    warmMediaTiles(crossContext, items, imageScope, targets, livePixels, "#1912 day")
                    dayNeighboursWarmedFor = ready
                    if (lastStop == GalleryZoomStop.YEAR.ordinal) warmYearStop(crossContext, items, imageScope,
                        shown.minOf { it.slotIndex }, shown.maxOf { it.slotIndex }, heightPx, livePixels.max(),
                        squareColumns(GridDensity.YEAR), squareBounds)
                }
            }
            val zoomOutModifier = if (onCompactGridRequested == null) Modifier else
                Modifier.semantics {
                    if (dayMode) stateDescription = dayStopDescription(currentStop)
                    // Test hook (#1912 evidence): the stops a pinch from here enters are planned.
                    if (dayMode) crossNeighboursPlanned = dayNeighboursPlanned
                    if (dayMode) crossNeighboursWarmed = dayNeighboursPlanned && dayNeighboursWarmedFor === ready
                    customActions = buildList {
                        // Day stops: the square grid is the 7-column stop after MEDIUM.
                        val square = if (dayMode) GalleryZoomStop.SMALL else GalleryZoomStop.LARGE
                        add(CustomAccessibilityAction(SQUARE_GRID_ACTION) {
                            val viewport = state.layoutInfo.viewportSize
                            requestCompact(square, viewport.width / 2f, viewport.height / 2f)
                            true
                        })
                        if (dayMode) {
                            GalleryZoomStop.entries.getOrNull(currentStop.ordinal - 1)?.let { larger ->
                                add(CustomAccessibilityAction(LARGER_TILES_ACTION) {
                                    val viewport = state.layoutInfo.viewportSize
                                    changeDayStop(larger, viewport.width / 2f, viewport.height / 2f)
                                })
                            }
                            GalleryZoomStop.entries.getOrNull(currentStop.ordinal + 1)
                                ?.takeIf { it.isDayStop() }?.let { smaller ->
                                    add(CustomAccessibilityAction(SMALLER_TILES_ACTION) {
                                        val viewport = state.layoutInfo.viewportSize
                                        changeDayStop(smaller, viewport.width / 2f, viewport.height / 2f)
                                    })
                                }
                        }
                    }
                }
            val listKey = begun[0]?.takeIf { ready === begun[1] } ?: ready
            // Samsung long-press drag selection, as on the square grid.
            // #2250: timed above the keyed rows too, so a new list never drops it.
            val readingOrder = remember(ready, items) { ready.inReadingOrder(items) }
            dragSelect.Bind(if (onSelectionChange == null) null else DragSelectGrid(
                items = readingOrder,
                source = items,
                hitSlot = { x, y -> state.ratioHitMedia(ready, x, y) },
                mediaAt = { it },
                visibleTop = { shellHeaderPx.toFloat() },
                scrollBy = { state.scrollBy(it) },
                selected = { selectionCurrent.orEmpty() },
                onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                onSelectionChange = { selectionChangeCurrent?.invoke(it) }
            ))
            // Layout and grant changes remount positional remembered cells;
            // never serialize a raw MediaStore URI as a lazy saveable key.
            key(catalogEpoch, options, listKey) {
            val parentPhotoDraw = LocalPerfA1PhotoDraw.current
            val planDrawLogged = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
            fun logPlanDrawn() {
                val stage = if (completePlan) "full" else "prefix"
                val anchorIndex = ready.rows.getOrNull(state.firstVisibleItemIndex)?.mediaIndexAt(0) ?: -1
                android.util.Log.i("ATLAS_PICTURES_PLAN",
                    "pid=${android.os.Process.myPid()} stage=$stage epoch=$publicationEpoch " +
                        "media=${ready.mediaCount} total=${items.size} " +
                        "anchor=$anchorIndex offset=${state.firstVisibleItemScrollOffset}")
            }
            // The whole plan takes over the photos the prefix has drawn; they are not drawn again.
            if (traceStartupPlan) LaunchedEffect(ready) {
                if (completePlan && planDrawLogged.get()) logPlanDrawn()
            }
            // Observe the decoded tile, not the moment a planner publishes a list.
            // Only the instrumented Pictures subtree supplies a parent witness.
            val planPhotoDraw: ((nl.atlas.gallery.PhotoDraw) -> Unit)? = if (parentPhotoDraw != null &&
                traceStartupPlan) { photo ->
                parentPhotoDraw(photo)
                if (photo.scope == imageScope && planDrawLogged.compareAndSet(false, true)) logPlanDrawn()
            } else parentPhotoDraw
            // A tile still decoding its own size shows the copy a square stop decoded.
            val tileFallback = remember(squareBounds, ladderColumns, landing) {
                ((landing?.tilePixels?.toList().orEmpty()) + GridDensity.entries.map { level ->
                    squareBounds.cellSidePx(squareColumns(level)).let { gridPreviewRequestPixels(it, it) }
                }).distinct().toIntArray()
            }
            CompositionLocalProvider(LocalPerfA1PhotoDraw provides planPhotoDraw,
                LocalGridTileFallbackPixels provides if (lastStop > DAY_CROSS_LAST) tileFallback else null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(zoomOutModifier)
                    .dragSelectPress(dragSelect)
                    .testTag("atlas-ratio-gallery")
                    .zoomEntryLayer(entryZoom) { options.targetRowHeightPx.toFloat() }
                    // Draw-phase reads only; pointer input above stays unscaled.
                    // Clip outside the layer: it bounds the scaled rows, so
                    // they never spill over the header above.
                    .then(if (crossNow == null || liveIsCommitted) Modifier else Modifier
                        .zIndex(if (liveOnTop) 1f else 0f).clipToBounds().graphicsLayer {
                            PinchCrossTiming.measure("pose") {
                                val v = dayCrossPos.floatValue
                                placeCrossLayer(dayPose(crossNow, crossNow.baseLevel, v),
                                    dayLook(crossNow, crossNow.baseLevel, v))
                            }
                        })
                    .then(if (!pinching) Modifier else Modifier.clipToBounds().graphicsLayer {
                        scaleX = pinchZoom
                        scaleY = pinchZoom
                        if (size.width > 0f && size.height > 0f) {
                            transformOrigin = TransformOrigin(
                                (pinchFocus.x / size.width).coerceIn(0f, 1f),
                                (pinchFocus.y / size.height).coerceIn(0f, 1f))
                        }
                    }),
                state = state,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = with(density) { shellHeaderPx.toDp() },
                    bottom = LocalAtlasBottomChrome.current).aboveResultCards(),
                verticalArrangement = Arrangement.spacedBy(gapDp)
            ) {
                itemsIndexed(ready.rows, key = { index, _ -> gridLazySaveablePositionKey(index) }) { rowIndex, row ->
                    val rowPath = usable?.step(PathStage.ROW)
                    Column(Modifier.fillMaxWidth()) {
                    if (row.headerPx > 0) {
                        val first = items[row.firstMediaIndex]
                        DayHeading(
                            millis = dateOfCurrent?.invoke(first) ?: 0L,
                            group = row.day ?: DayGroup(row.mediaCount, 0),
                            showMonth = !namesMonth || row.day?.newMonth == true,
                            places = places.takeIf { namesPlaces },
                            inset = pageInset,
                            relativeDayRevision = relativeDayRevision,
                            heightDp = with(density) { row.headerPx.toDp() },
                            selecting = completePlan && selectedMediaUris != null && canSelect,
                            daySelected = completePlan && selectedMediaUris != null && run {
                                val range = ready.dayMediaRange(rowIndex)
                                range.all { items.getOrNull(it)?.uri in selectedMediaUris }
                            },
                            onToggleDay = {
                                val sink = selectionChangeCurrent
                                val now = selectionCurrent
                                if (completePlan && sink != null && now != null) {
                                    val uris = ready.dayMediaRange(rowIndex)
                                        .mapNotNull { items.getOrNull(it)?.uri }
                                    sink(toggleDaySelection(now, uris))
                                }
                            },
                            fade = headingFade
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = pageInset + with(density) { row.leadingPx.toDp() }),
                        horizontalArrangement = Arrangement.spacedBy(gapDp)
                    ) {
                        for (inRow in 0 until row.mediaCount) GridFramePath.measureComposition(GridFramePath.TILE) {
                            val cell = rowPath?.step(PathStage.CELL)
                            val media = items[row.mediaIndexAt(inRow)]
                            val mediaUri = remember(media) { media.uri }
                            val selecting = selectedMediaUris != null && canToggle
                            val isSelected = selecting && mediaUri in selectedMediaUris.orEmpty()
                            val cellWidth = with(density) { row.cellWidthsPx[inRow].toDp() }
                            val cellHeight = with(density) { row.heightPx.toDp() }
                            // Keep LayoutCoordinates outside Compose state and compute window
                            // bounds only on tap, not on every scroll frame (#1216).
                            val tileCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
                            val handleClick = {
                                // Live state at click time: never open mid-selection.
                                // The viewer checks the publication, which an unchanged scan renews.
                                val toggle = toggleCurrent
                                if (selectionCurrent != null && toggle != null) toggle(media)
                                else {
                                    val bounds = tileCoordinates[0]?.takeIf { it.isAttached }?.boundsInWindow()
                                    SharedPhotoOrigins.offer(media, publicationEpoch, bounds)
                                    currentOpen(media)
                                }
                            }
                            Box(
                                // #504: no placeholder box; the photo fills its cell edge
                                // to edge. #2028: a day page rounds the corners a little.
                                Modifier.width(cellWidth).height(cellHeight)
                                    .then(if (dayMode) Modifier.clip(DayPhotoShape) else Modifier.clipToBounds())
                                    .onPlaced { tileCoordinates[0] = it }
                                    .measureViewerReturn(media, publicationEpoch)
                                    // The pointer long press belongs to the list's drag
                                    // detector; TalkBack gets the same start as an action.
                                    // Labels stay inside semantics so flings do not build them per frame (#1216).
                                    .semantics {
                                        onClick(label = if (selecting) "Select ${media.name}"
                                            else "Open ${media.name}") {
                                            handleClick()
                                            true
                                        }
                                        if (canSelect && !selecting) {
                                            onLongClick("Select ${media.name}") {
                                                selectionChangeCurrent?.invoke(
                                                    selectionCurrent.orEmpty() + mediaUri)
                                                true
                                            }
                                        }
                                        if (selecting) selected = isSelected
                                    }
                                    .clickable(onClick = handleClick)
                                    .testTag("atlas-ratio-media-${media.id}-${if (media.isVideo) "video" else "photo"}")
                            ) {
                                // Physical tile bounds, rather than a fixed 900 px decode,
                                // determine preview size. MediaPreview still owns authorized
                                // loading and cache revision/permission epoch.
                                val requestPixels = gridPreviewRequestPixels(
                                    row.cellWidthsPx[inRow], row.heightPx
                                )
                                // Only cells planned without a provider ratio ask
                                // for the decoded size; the rest stay callback-free.
                                val needsRatio = currentAspect(media) == null &&
                                    !learned.containsKey(mediaUri)
                                val focusY = if (row.isHero) heroes.focusOf(media) else null
                                val ratio = if (focusY == null) null else currentAspect(media)
                                MediaPreview(media, Modifier.fillMaxSize().then(if (focusY == null || ratio == null) Modifier
                                    else Modifier.cropAround(ratio, focusY)), ContentScale.Crop,
                                    requestPixels,
                                    onImageSize = if (!needsRatio) null else { w, h ->
                                        learnedRatioOrNull(w, h)?.let { learned[mediaUri] = it }
                                    }, gridTile = true, mediaUri = mediaUri, startupCell = cell?.id ?: 0)
                                if (media.isVideo) VideoTileMark(Modifier.align(Alignment.BottomEnd))
                                if (mayBeAnimated(media)) {
                                    val context = LocalContext.current
                                    val animated by androidx.compose.runtime.produceState(false, mediaUri) {
                                        value = isAnimatedMedia(context, media)
                                    }
                                    if (animated) AnimatedImageBadge(Modifier.align(Alignment.BottomEnd),
                                        availableWidthDp = cellWidth.value.toInt())
                                }
                                // Samsung: every tile shows its circle while selecting.
                                if (selecting) SelectionCheckCircle(isSelected,
                                    Modifier.align(Alignment.TopStart).padding(5.dp))
                            }
                        }
                    }
                    }
                }
            }
            } // Scoped decoded-tile witness.
            } // Scoped to this authorized ratio layout.
            // #1912: the stop(s) the pinch is flowing into, as still layers.
            if (crossNow != null && !liveIsCommitted) for ((level, ghost) in dayGhosts) key(level) {
                val onTop by remember(crossNow, dayGhosts) {
                    derivedStateOf { dayLook(crossNow, level, dayCrossPos.floatValue)?.onTop == true }
                }
                val candidates = remember(ghost, crossNow) {
                    ladderCandidatePixels(ghost.cells, ladderCandidatePixels(crossNow.basePlan.dayCrossVisibleCells(
                        crossNow.basePlan.scrollTopFor(state.firstVisibleItemIndex,
                            state.firstVisibleItemScrollOffset) - shellHeaderPx, heightPx), intArrayOf(900)))
                }
                LadderGhostLayer(ghost, items, dateMillisOf, candidates, selectedMediaUris,
                    selectedMediaUris != null && onMediaToggle != null, onTop,
                    motion = { dayCrossPos.floatValue },
                    headingAlpha = { headingAlpha(crossNow, level, dayCrossPos.floatValue) },
                    monthInHeadline = namesMonth) {
                    PinchCrossTiming.measure("pose") {
                        val v = dayCrossPos.floatValue
                        placeCrossLayer(dayPose(crossNow, level, v), dayLook(crossNow, level, v))
                    }
                }
            }
            // BRAND-L8: fast scroll and the held sphere work the same as on the squares.
            if (dayMode && completePlan && ready.rows.size > 1) {
                DayRowsFastScroll(items, ready, state, fastScrollAt, dateOfCurrent, fastScrollAlwaysShown,
                    with(density) { shellHeaderPx.toDp() })
            }
        }
        // Under the open header, as on the timeline.
        if (loading != null || items.isEmpty() && emptyTitle != null) Box(Modifier.fillMaxSize()
            .padding(top = with(density) { shellHeaderPx.toDp() })) {
            if (loading != null) loading()
            else if (emptyTitle != null) AtlasEmptyState(title = emptyTitle, titleTag = "atlas-timeline-empty")
        }
        if (header != null) {
            // Above the pinch layers, which are raised while they cross.
            // #2353: its bar stays, the rest leaves with the rows.
            // The page's headline follows the rows: read here, so a new month redraws the header alone.
            val motion = rememberAtlasHeaderMotion(state, openHeader)
            val month = if (!namesMonth) null else remember(items, ready, state, motion, planZone, locale) {
                MonthOnScreen(items, {
                    // The rows start under the open header: more of them are in view once it has left.
                    val row = state.layoutInfo.run {
                        val covered = viewportStartOffset + motion.coveredPx()
                        visibleItemsInfo.firstOrNull { it.offset + it.size > covered }?.index
                    } ?: state.firstVisibleItemIndex
                    ready?.rows?.getOrNull(row)?.firstMediaIndex ?: if (row == 0) 0 else -1
                }, { media -> dateOfCurrent?.invoke(media) ?: 0L }, planZone, locale)
            }
            CompositionLocalProvider(LocalPicturesMonth provides month) {
                AtlasHeaderOverGrid(motion, pinned = false, Modifier.zIndex(2f), keepsRoom = pinHeader, header)
            }
        }
        // Last line of this subcomposition body: same keys as the effect, observed on apply.
        val entryAfter = if (inputs == null) null else remember(catalogEpoch, planInputs, learnedGeneration, planZone) {
            StartupEffectProbe(inputs, StartupEffectProbe.Edge.AFTER)
        }
    }
}

/**
 * The rows of [items]: those of a day stop, or the original rows without one. Heavy 150k catalogue
 * planning must never block gesture/UI composition; it stops when the caller's work is cancelled.
 */
private suspend fun planRows(
    items: List<MediaRecord>,
    dayOptions: DayLayoutOptions?,
    options: RatioLayoutOptions,
    aspectOf: (MediaRecord) -> Float?,
    learned: Map<String, Float>,
    dateOf: ((MediaRecord) -> Long)?,
    zone: java.time.ZoneId,
    heroes: DayHeroes
): RatioLayout {
    val caller = coroutineContext
    return withContext(Dispatchers.Default) {
        if (dayOptions != null) planDayRows(dayProjection(items, aspectOf, learned,
            dateOf.takeIf { dayOptions.dayHeaderPx > 0 }, zone, heroes) { caller.ensureActive() }, dayOptions) {
            caller.ensureActive()
        } else {
            val projection = ArrayList<RatioMedia>(items.size)
            items.forEachIndexed { index, media ->
                if ((index and 511) == 0) caller.ensureActive()
                projection.add(RatioMedia(media.uri, aspectOf(media) ?: learned[media.uri]))
            }
            planRatioRows(projection, options) { caller.ensureActive() }
        }
    }
}

/**
 * The open height of the header over these rows, kept with [state] and shared
 * with the square timeline's Pictures page: the rows leave the
 * screen under an open photo and come back scrolled, header already folded.
 */
@Composable
private fun rememberRowsHeaderHeight(state: LazyListState, screen: String): OpenHeaderHeight {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val window = "${config.screenWidthDp}x${config.screenHeightDp}|${config.densityDpi}|${config.fontScale}"
    return remember(state, screen, window) {
        // The rows show no hint under their header (#1439): no room is kept for one.
        OpenHeaderHeights.open(state, screen, window).also { it.hasHint = false }
    }
}

/** Debounce for re-planning after decoded previews report missing ratios. */
internal const val RATIO_RELEARN_BATCH_MS = 150L

/**
 * Hands the learned-ratio count to [apply] one batch at a time, and only while
 * [idle] says no day-stop pinch is running (#1912, review on #1914): the live
 * rows and the pinch layers keep the geometry they started with, and the
 * ratios learned meanwhile apply once the pinch has settled.
 */
internal suspend fun relearnWhenIdle(sizes: Flow<Int>, idle: Flow<Boolean>, apply: (Int) -> Unit) {
    sizes.collectLatest { size ->
        if (size == 0) return@collectLatest
        delay(RATIO_RELEARN_BATCH_MS)
        idle.first { it }
        apply(size)
    }
}

/**
 * A decoded preview's size is already EXIF-oriented by the image loader, so
 * no MediaStore ORIENTATION is applied here. Nonsense sizes learn nothing.
 */
internal fun learnedRatioOrNull(width: Int, height: Int): Float? =
    if (width <= 0 || height <= 0) null
    else (width.toFloat() / height.toFloat()).takeIf { it.isFinite() }

/** The rows on screen, their photos and what [GridPlace] asks of them. */
private class ShownRows(val rows: RatioLayout, val items: List<MediaRecord>, val dayStop: GalleryZoomStop?, val scope: Any?)

/** BRAND-L8: the photo a day-stop pinch started on, restored after the re-plan. */
internal class PendingStopAnchor(
    val mediaIndex: Int,
    val mediaKey: String,
    val fractionY: Float,
    val focusY: Float
)

/** TalkBack state of a day stop, alongside the squares' "N columns". */
internal fun dayStopDescription(stop: GalleryZoomStop): String = when (stop) {
    GalleryZoomStop.ORIGINAL -> "One photo per row, real shape"
    GalleryZoomStop.LARGE -> "Large rows, real shape"
    GalleryZoomStop.MEDIUM -> "Medium rows, real shape"
    else -> "${stop.squareDensityOrNull()?.columns ?: 0} columns"
}

private val DayPhotoShape = androidx.compose.foundation.shape.RoundedCornerShape(DAY_CORNER_DP.dp)

@Composable
private fun DayHeading(
    millis: Long,
    group: DayGroup,
    showMonth: Boolean,
    /** #2569: where the days were; null outside Pictures. */
    places: DayPlaces?,
    inset: androidx.compose.ui.unit.Dp,
    relativeDayRevision: Int,
    heightDp: androidx.compose.ui.unit.Dp,
    selecting: Boolean,
    daySelected: Boolean,
    onToggleDay: () -> Unit,
    /** #1912: how visible the headings are while a pinch passes to another stop. Read while drawing. */
    fade: androidx.compose.runtime.State<androidx.compose.runtime.State<Float>?>
) {
    val locale = java.util.Locale.getDefault()
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val names = places?.table
    val lede = remember(millis, group, showMonth, locale, zone, today, relativeDayRevision, names) {
        epochDayOrNull(millis, zone)?.let { dayLedeText(it, group, showMonth, today, locale, names?.of(it)) }
    }
    val label = lede?.spoken.orEmpty()
    Box(
        Modifier.fillMaxWidth().height(heightDp)
            .graphicsLayer { alpha = fade.value?.value ?: 1f }
            .then(if (selecting) Modifier.clickable(onClickLabel =
                if (daySelected) "Deselect $label" else "Select $label") { onToggleDay() }
                else Modifier)
            .semantics(mergeDescendants = true) {}
            .testTag("atlas-day-heading")
    ) {
        if (lede != null) DayLede(lede, heightDp, inset, if (selecting) daySelected else null)
    }
}

/**
 * Fast scroll over day rows: the thumb follows the first visible row, the
 * bubble names its month (or position for undated sorts) and the held sphere
 * shows the short month, as on the square timeline. Reads scroll state only
 * through per-row derived values.
 */
@Composable
private fun DayRowsFastScroll(
    items: List<MediaRecord>,
    layout: RatioLayout,
    state: LazyListState,
    held: MutableState<Float?>,
    dateOf: ((MediaRecord) -> Long)?,
    alwaysShown: Boolean,
    topInset: androidx.compose.ui.unit.Dp
) {
    val rowCount = layout.rows.size
    val clearance = LocalAtlasResultClearance.current
    val current by remember(layout, clearance) {
        derivedStateOf {
            dayRowsThumbFraction(state.firstVisibleItemIndex, rowCount, state.atOwnEnd(clearance))
        }
    }
    val scrolling by remember { derivedStateOf { state.isScrollInProgress } }
    var dragging by held
    val scope = rememberCoroutineScope()
    val shown = dragging ?: current
    val mediaIndex = layout.rows[dayRowsRowAt(shown, rowCount)].firstMediaIndex
    val media = items.getOrNull(mediaIndex)
    val locale = java.util.Locale.getDefault()
    val millis = media?.let { dateOf?.invoke(it) } ?: 0L
    val zone = java.time.ZoneId.systemDefault()
    val label = if (dateOf != null && millis > 0L) remember(millis, zone, locale) {
        dayRowsMonthLabel(millis, zone, locale)
    } else fastScrollPositionLabel(mediaIndex, items.size)
    TimelineFastScroller(
        fraction = shown,
        label = label,
        sphereLabel = nl.atlas.gallery.featuredesign.fastScrollSphereLabel(dateOf != null, millis),
        enabled = true,
        gridScrolling = scrolling,
        alwaysShown = alwaysShown,
        topInset = topInset,
        onDrag = { fraction ->
            dragging = fraction
            state.requestScrollToItem(dayRowsRowAt(fraction, rowCount))
        },
        onRelease = {
            val requested = dragging
            dragging = null
            if (requested != null) scope.launch { state.scrollToItem(dayRowsRowAt(requested, rowCount)) }
        }
    )
}

/** #1912: idle wait before planning the neighbouring day stops (same as FLOW-1's square levels). */
internal const val DAY_CROSS_IDLE_PLAN_DELAY_MS = 600L

/** #1912: one pinch that began on the rows, from its first sample until its settle has committed. */
internal class DayCrossPinch(
    /** Ordinal of the day stop the live rows show; the pinch is measured from it. */
    val baseLevel: Int,
    val basePlan: RatioLayout,
    val anchorIndex: Int,
    val anchorKey: String,
    val fractionX: Float,
    val fractionY: Float,
    /** Finger centre when the pinch started; the photo keeps this row (brief rev 2). */
    val focus: Offset,
    /** The pinched photo's rectangle in the live rows at the start. */
    val baseAnchor: Rect,
    /** The day stops' plans of the catalogue and viewport the pinch started on; it may gain stops, never swap one. */
    val plans: Map<GalleryZoomStop, RatioLayout>
) {
    var settling: Boolean = false
    /** Where the pinched point ends when the fingers moved it; null = where it started. */
    var commitFocusY: Float? = null
}

/** A fading heading redraws the picture it is part of; eight steps look the same as sixty. */
internal fun crossHeadingStep(alpha: Float): Float = kotlin.math.round(alpha * 8f) / 8f

/** #1912: a settled day stop whose list must open at [target] before the layers go. */
internal class DayCrossCommit(val plan: RatioLayout, val target: RatioScrollTarget)

/** As [dayProjection], for a planner that stops after a few rows: a photo is asked for when it is its turn. */
private fun dayMediaOf(
    items: List<MediaRecord>,
    aspectOf: (MediaRecord) -> Float?,
    learned: Map<String, Float>,
    dateOf: ((MediaRecord) -> Long)?,
    zone: java.time.ZoneId,
    chosen: DayHeroTable
): List<DayMedia> = object : AbstractList<DayMedia>() {
    override val size: Int get() = items.size
    override fun get(index: Int): DayMedia {
        val media = items[index]
        return DayMedia(media.uri, aspectOf(media) ?: learned[media.uri],
            dateOf?.let { epochDayOrNull(it(media), zone) }, media.isVideo, chosen.of(media) != null)
    }
}

/** #1912: the planner input for [items], as the plan effect above builds it. */
internal fun dayProjection(
    items: List<MediaRecord>,
    aspectOf: (MediaRecord) -> Float?,
    learned: Map<String, Float>,
    dateOf: ((MediaRecord) -> Long)?,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    heroes: DayHeroes? = null,
    checkpoint: () -> Unit
): List<DayMedia> {
    val chosen = heroes?.load() ?: DayHeroTable.NONE
    val out = ArrayList<DayMedia>(items.size)
    items.forEachIndexed { index, media ->
        if ((index and 511) == 0) checkpoint()
        out.add(DayMedia(media.uri, aspectOf(media) ?: learned[media.uri],
            dateOf?.let { epochDayOrNull(it(media), zone) }, media.isVideo,
            chosen.of(media) != null))
    }
    return out
}
