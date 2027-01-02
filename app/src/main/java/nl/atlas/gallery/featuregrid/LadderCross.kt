package nl.atlas.gallery.featuregrid

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureplaces.DayPlaces
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.albumTimelineIndex
import nl.atlas.gallery.featuredesign.AtlasMotion
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/*
 * PINCH-FLOW-1 part 2 (#1912): one pinch through all six zoom stops.
 *
 * The three largest stops are real-shape day rows (AtlasRatioGallery), the
 * other three are squares (AtlasTimelineGallery). They are two screens with
 * their own lists, but one ladder under the fingers: the screen a pinch starts
 * on draws every stop it passes as a still layer (PinchCrossLayer), also the
 * other screen's stops, from the planners that screen itself uses. When the
 * pinch settles on such a stop, the plan, the scroll and the header height go
 * along in [LadderHandoff], so the other screen's first frame is the layer the
 * pinch ended on. The leaving screen keeps showing that layer until the host
 * lets go of it (HoldLeavingScreen).
 */

internal val takenMillis: (MediaRecord) -> Long = { it.takenAtMillis }
private val modifiedMillis: (MediaRecord) -> Long = { media ->
    if (media.modifiedAtSeconds > 0L && media.modifiedAtSeconds <= Long.MAX_VALUE / 1000L)
        media.modifiedAtSeconds * 1000L else media.takenAtMillis
}

/** The date headings go by in this order; null when it has none. */
internal fun MediaSort.dateMillisOf(): ((MediaRecord) -> Long)? = when (key) {
    MediaSortKey.DATE_CREATED -> takenMillis
    MediaSortKey.DATE_MODIFIED -> modifiedMillis
    else -> null
}

internal const val SQUARE_GAP_DP = 3
internal const val SQUARE_HEADING_DP = 42

/** One square stop's complete layout; the only planner of the square timeline and of its pinch layers. */
internal fun planSquareStop(
    items: List<MediaRecord>, sort: TimelineSort, mediaSort: MediaSort?, level: GridDensity, columns: Int,
    bounds: GridViewportGeometry, headerHeightPx: Int, zone: ZoneId, locale: Locale,
    mergeSparseDays: Boolean = false, checkpoint: () -> Unit
): TimelineGridGeometry {
    // #2530: under the names of the albums at every tile size.
    if (mediaSort?.key == MediaSortKey.ALBUM)
        return planTimelineVisualRows(albumTimelineIndex(items, checkpoint), columns, bounds, headerHeightPx, checkpoint)
    // PERF-6 (#127): slots read dates and keys from `items` on demand.
    val dateOf = if (mediaSort?.key == MediaSortKey.DATE_MODIFIED) modifiedMillis else takenMillis
    val index = buildGridTimelineIndex(items.size, { dateOf(items[it]) }, { items[it].uri }, sort, level, zone,
        locale, mergeSparseDaysBelow = if (mergeSparseDays) columns else 0, cancellationCheckpoint = checkpoint)
    return planTimelineVisualRows(index, columns, bounds, headerHeightPx, checkpoint)
}

/** A stop's complete layout with the scroll it opens at. */
internal sealed interface StopPlan {
    /** It opens at the very top of the page. */
    val atTop: Boolean

    class Day(val layout: RatioLayout, val target: RatioScrollTarget) : StopPlan {
        override val atTop get() = target.firstRowIndex == 0 && target.firstRowScrollOffsetPx == 0
    }
    class Squares(val geometry: TimelineGridGeometry, val target: TimelineScrollTarget) : StopPlan {
        override val atTop get() = target.firstSlotIndex == 0 && target.firstSlotScrollOffsetPx == 0
    }
}

/** A stop as a still pinch layer: what its own screen would show with the pinched photo under the fingers. */
internal class LadderGhost(val plan: StopPlan, val cells: List<CrossCell>, val anchor: Rect) {
    fun mediaIndexAt(slot: Int): Int? = when (plan) {
        is StopPlan.Day -> slot
        is StopPlan.Squares -> (plan.geometry.timeline.slots.getOrNull(slot) as? TimelineSlot.Media)?.mediaIndex
    }

    /** Request sizes of its photos, for the memory cache. */
    fun warmTargets(into: MutableMap<Int, Int>) {
        for (cell in cells) if (!cell.header) mediaIndexAt(cell.slotIndex)
            ?.let { into.putIfAbsent(it, gridPreviewRequestPixels(cell.width, cell.height)) }
    }
}

/**
 * [topPaddingPx]: the header drawn over the list, [bottomPaddingPx]: the bar under its end, where
 * the last rows scroll clear of it; [focusY] is a screen y.
 */
internal fun RatioLayout.ladderGhost(
    mediaIndex: Int, fractionY: Float, focusY: Float, topPaddingPx: Int, bottomPaddingPx: Int
): LadderGhost? = dayCrossGhost(mediaIndex, fractionY, focusY, topPaddingPx, bottomPaddingPx)
        ?.let { LadderGhost(StopPlan.Day(this, it.target), it.cells, it.anchor) }

internal fun TimelineGridGeometry.ladderGhost(
    mediaIndex: Int, fractionY: Float, focusY: Float, topPaddingPx: Int, bottomPaddingPx: Int,
    viewportHeightPx: Int = viewport.heightPx
): LadderGhost? {
    if (mediaIndex !in 0 until timeline.mediaCount || !fractionY.isFinite() || !focusY.isFinite()) return null
    val target = targetMedia(mediaIndex, fractionY, focusY - topPaddingPx, topPaddingPx + bottomPaddingPx, viewportHeightPx)
    val scrollTop = scrollTopFor(target)
    val inset = viewport.horizontalInsetPx
    val width = viewport.widthPx - 2 * inset
    val slots = composeGridColumnSlots(width, viewport.gapPx, columns)
    return LadderGhost(StopPlan.Squares(this, target),
        crossVisibleCells(this, slots, scrollTop, inset, topPaddingPx, width, viewportHeightPx),
        crossAnchorRect(this, slots, mediaIndex, scrollTop, inset, topPaddingPx))
}

/**
 * The two levels a pinch is between. Exactly on a level it stays the pair the
 * pinch came from: the last frame of a settle must not lay out the stop behind
 * the one it settled on, which nobody will see.
 */
internal class CrossPair {
    private var held: Pair<Int, Int>? = null

    fun at(frame: CrossFrame?): Pair<Int, Int>? {
        if (frame == null) { held = null; return null }
        held?.let { if (frame.fraction == 0f && (frame.lower == it.first || frame.lower == it.second)) return it }
        return (frame.lower to frame.upper).also { held = it }
    }
}

/**
 * Opacity and draw order of [level] at [frame]; null = not drawn. A level with
 * no plan yet is skipped and its partner shows fully, so the screen never has
 * an empty band.
 */
internal inline fun ladderLook(
    level: Int, baseLevel: Int, frame: CrossFrame, drawable: (Int) -> Boolean
): CrossLayerLook? {
    val lowerOk = drawable(frame.lower)
    val upperOk = drawable(frame.upper)
    return when {
        lowerOk && upperOk -> crossLayerLook(level, frame) { AtlasMotion.SineInOut80.transform(it) }
        lowerOk || upperOk ->
            if (level == (if (lowerOk) frame.lower else frame.upper)) CrossLayerLook(1f, false) else null
        else -> if (level == baseLevel) CrossLayerLook(1f, false) else null
    }
}

/**
 * Date headings change over in turn (brief rev 2): the leaving stop's go in
 * the first half of a step, the entering stop's come in the second half, so
 * a date never shows twice.
 */
internal inline fun ladderHeadingAlpha(level: Int, frame: CrossFrame, drawable: (Int) -> Boolean): Float = when {
    frame.lower == frame.upper || !drawable(frame.lower) || !drawable(frame.upper) -> 1f
    level == frame.lower -> (1f - 2f * frame.fraction).coerceIn(0f, 1f)
    level == frame.upper -> (2f * frame.fraction - 1f).coerceIn(0f, 1f)
    else -> 0f
}

/**
 * Places a pinch layer (the live list or a still one). Its picture is drawn
 * once and kept: every further frame only moves, scales and fades it, however
 * many photos it holds.
 */
internal fun GraphicsLayerScope.placeCrossLayer(pose: LayerPose, look: CrossLayerLook?) {
    compositingStrategy = CompositingStrategy.Offscreen
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = pose.scale
    scaleY = pose.scale
    translationX = pose.translationX
    translationY = pose.translationY
    alpha = look?.alpha ?: 0f
}

/** Memory-cache sizes a layer may find its photos at: its own cells', then those on screen now. */
internal fun ladderCandidatePixels(cells: List<CrossCell>, livePixels: IntArray): IntArray {
    val own = java.util.TreeSet<Int>(compareByDescending { it })
    for (cell in cells) if (!cell.header) own.add(gridPreviewRequestPixels(cell.width, cell.height))
    return (own + livePixels.toList()).distinct().toIntArray()
}

/** Draws [ghost]; [place] moves and fades it per frame without a recomposition. */
@Composable
internal fun LadderGhostLayer(
    ghost: LadderGhost,
    items: List<MediaRecord>,
    dateOf: ((MediaRecord) -> Long)?,
    candidatePixels: IntArray,
    selectedMediaUris: Set<String>?,
    selecting: Boolean,
    onTop: Boolean,
    motion: () -> Float,
    headingAlpha: () -> Float,
    /** Day rows: the page's headline says the month of the first day. */
    monthInHeadline: Boolean = false,
    /** See AtlasTimelineGallery: the numbers of an ordered choice. */
    pickNumbers: Map<String, Int>? = null,
    place: GraphicsLayerScope.() -> Unit
) {
    val dateCurrent by rememberUpdatedState(dateOf)
    val context = LocalContext.current
    // A name says where the photos taken on a day were, not where those changed on it were.
    val places = if (monthInHeadline && dateOf === takenMillis) DayPlaces.forApp(context).table else null
    val mediaAt = remember(ghost, items) { { slot: Int -> ghost.mediaIndexAt(slot)?.let { items.getOrNull(it) } } }
    val headerAt = remember(ghost, items, monthInHeadline, places) { { slot: Int ->
        when (val plan = ghost.plan) {
            is StopPlan.Squares -> (plan.geometry.timeline.slots.getOrNull(slot) as? TimelineSlot.Header)?.toCrossHeader()
            is StopPlan.Day -> plan.layout.rows.getOrNull(slot)?.takeIf { it.headerPx > 0 }?.let { row ->
                val zone = ZoneId.systemDefault()
                val lede = row.day?.let { group -> items.getOrNull(row.firstMediaIndex)
                    ?.let { dateCurrent?.invoke(it) }?.let { epochDayOrNull(it, zone) }
                    ?.let { dayLedeText(it, group, group.newMonth || !monthInHeadline, LocalDate.now(zone), Locale.getDefault(),
                        places?.of(it)) } }
                val range = plan.layout.dayMediaRange(slot)
                CrossHeader(lede?.spoken.orEmpty(), range.first, range.last - range.first + 1, lede = lede)
            }
        }
    } }
    val day = ghost.plan is StopPlan.Day
    val heroes = remember(context) { DayHeroes.forApp(context) }
    val dayInsetPx = (ghost.plan as? StopPlan.Day)?.layout?.options?.horizontalInsetPx ?: 0
    Box(Modifier.zIndex(if (onTop) 1f else 0f).fillMaxSize().clipToBounds()) {
        PinchCrossLayer(ghost.cells, mediaAt, headerAt, candidatePixels, selectedMediaUris, selecting,
            motion = motion,
            pickNumbers = pickNumbers,
            mediaUriAt = { items.getOrNull(it)?.uri },
            ledeInsetPx = dayInsetPx,
            cornerDp = if (day) DAY_CORNER_DP else 3f,
            focusOf = { if (day) heroes.focusOf(it) else null },
            photoLayer = Modifier.graphicsLayer(place),
            headingLayer = Modifier.graphicsLayer {
                place()
                // A few words: cheaper to draw again than to keep a screen-sized picture of.
                compositingStrategy = CompositingStrategy.Auto
                alpha *= headingAlpha()
            },
            modifier = Modifier.fillMaxSize())
    }
}

/**
 * A pinch that settled on a stop of the other screen: that stop's plan, scroll
 * and header height, and the photo it is anchored on should the plan not fit
 * the arriving screen after all (another window size).
 */
internal class StopLanding(
    val items: List<MediaRecord>,
    val epoch: Long,
    val stop: GalleryZoomStop,
    val plan: StopPlan,
    val topPaddingPx: Int,
    val anchorIndex: Int,
    val anchorKey: String,
    val fractionY: Float,
    /** Screen y of the pinched point. */
    val focusY: Float,
    /** Sizes the leaving screen's photos are cached at, for tiles still decoding their own. */
    val tilePixels: IntArray,
    val atMillis: Long = SystemClock.uptimeMillis()
)

/** One waiting [StopLanding], taken at most once. Main thread only. Decides no navigation or permission. */
internal object LadderHandoff {
    private var pending: StopLanding? = null

    /** Whether a landing, with its whole list and plan, is kept in memory now. */
    val waiting: Boolean get() = pending != null

    fun offer(landing: StopLanding) {
        pending = landing
        // The page may be left just then, and nobody comes for it.
        Handler(Looper.getMainLooper()).postDelayed({ withdraw(landing) }, MAX_AGE_MS + 1)
    }

    /** The landing for a screen of day rows ([day]) or squares showing [items] at [epoch]; null if there is none. */
    fun take(
        day: Boolean, items: List<MediaRecord>, epoch: Long, nowMillis: Long = SystemClock.uptimeMillis()
    ): StopLanding? {
        // By its plan, not its stop: a folder has squares of 3 and 4 columns too, where Pictures has rows.
        val landing = pending?.takeIf { (it.plan is StopPlan.Day) == day } ?: return null
        pending = null
        return landing.takeIf {
            it.items === items && it.epoch == epoch && nowMillis - it.atMillis in 0..MAX_AGE_MS
        }
    }

    fun withdraw(landing: StopLanding) { if (pending === landing) pending = null }

    const val MAX_AGE_MS = 2_500L
}

/** True while HoldLeavingScreen keeps this screen up only until the arriving one can draw. */
internal val LocalScreenHeld = compositionLocalOf { false }

/**
 * After [landing] was handed over, this screen keeps its settled layers for as
 * long as the host holds it. If the host stays on, or returns to, this screen,
 * [onStayed] drops the layers so its own list shows again.
 */
@Composable
internal fun KeepLayersWhileLeaving(landing: StopLanding?, onStayed: () -> Unit) {
    val held = LocalScreenHeld.current
    val stayed by rememberUpdatedState(onStayed)
    LaunchedEffect(landing, held) {
        if (landing == null || held) return@LaunchedEffect
        // The host switches screens in the next composition.
        repeat(HANDOVER_FRAMES) { withFrameNanos { } }
        LadderHandoff.withdraw(landing)
        stayed()
    }
}

private const val HANDOVER_FRAMES = 3
