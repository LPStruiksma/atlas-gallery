package nl.atlas.gallery

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import nl.atlas.gallery.featuredesign.LocalAtlasPhoneDark

/*
 * VIDEO-1 (#580): More on a video. It lies where the details sheet of #142 lies,
 * under or beside the video, so the video stays whole and goes on playing while a
 * speed is chosen. Photos keep the menu on the More button.
 */

private val ROW = 56.dp
private val ROW_ICON = 22.dp
/** From the row's start to its words: the icon and 14 dp. */
private val ROW_INDENT = 36.dp
private val EDGE_MIN = 20.dp
private val PILL_MIN = 64.dp
private val PILL_PADDING = 16.dp
internal const val VIDEO_SPEED_NOT_READY = "Available when the video has loaded"

/** Position and drag of the sheet; the same turning points and spring as the details sheet. */
@Stable
internal class ViewerVideoMoreState(private val scope: CoroutineScope, private val cut: () -> Boolean) {
    /** 0 hidden to 1 open; read only while laying out and drawing. */
    val progress = mutableFloatStateOf(0f)
    /** On screen, from the first moment it opens until it is fully away. */
    var shown by mutableStateOf(false)
        private set
    private var open = false
    private var job: Job? = null
    /** How far the sheet travels, and the speed (px/s) that decides by itself. */
    internal var panelPx: () -> Float = { 0f }
    internal var flingPx = 0f

    fun settle(to: Boolean, velocity: Float = 0f) {
        if (open == to && job?.isActive == true) return
        open = to
        job?.cancel()
        val target = if (to) 1f else 0f
        if (to) shown = true
        if (cut() || progress.floatValue == target) {
            progress.floatValue = target
            shown = to
            return
        }
        job = scope.launch {
            animate(progress.floatValue, target, velocity, VIEWER_DETAILS_SPRING) { value, _ -> progress.floatValue = value }
            shown = to
        }
    }

    /** Details takes this sheet's place where it stands: no closing and opening again. */
    fun handOver(): Float {
        val at = progress.floatValue
        job?.cancel()
        open = false
        progress.floatValue = 0f
        shown = false
        return at
    }

    internal fun drag(onClose: () -> Unit) = object : NestedScrollConnection {
        private fun moveBy(y: Float): Float {
            val panel = panelPx()
            if (panel <= 0f) return 0f
            job?.cancel()
            val from = progress.floatValue
            progress.floatValue = (from - y / panel).coerceIn(0f, 1f)
            return (from - progress.floatValue) * panel
        }
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (source != NestedScrollSource.UserInput || available.y >= 0f || progress.floatValue >= 1f) Offset.Zero
            else Offset(0f, moveBy(available.y))
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (source != NestedScrollSource.UserInput || available.y <= 0f) Offset.Zero
            else Offset(0f, moveBy(available.y))
        override suspend fun onPreFling(available: Velocity): Velocity {
            val panel = panelPx()
            if (progress.floatValue >= 1f || panel <= 0f) return Velocity.Zero
            job?.cancel()
            val stay = viewerDetailsSettleOpen(true, progress.floatValue, -available.y, panel, flingPx)
            settle(stay, -available.y / panel)
            if (!stay) onClose()
            return available
        }
    }
}

@Composable
internal fun rememberViewerVideoMore(): ViewerVideoMoreState {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val disabled by rememberUpdatedState(LocalViewerAnimationsDisabled.current)
    return remember { ViewerVideoMoreState(scope) { disabled(context) } }
}

/** Whether TalkBack (or another explorer by touch) reads the screen now. */
@Composable
internal fun rememberScreenReader(): () -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        { manager?.isTouchExplorationEnabled == true }
    }
}

/** Everything behind the open sheet is out of reach; a tap there closes it. */
@Composable
internal fun ViewerVideoMoreBeside(state: ViewerVideoMoreState, onClose: () -> Unit) {
    if (!state.shown) return
    val close by rememberUpdatedState(onClose)
    Box(Modifier.fillMaxSize().testTag("atlas-video-more-beside").pointerInput(Unit) { detectTapGestures { close() } })
}

/** [sheet] is where #142's details sheet lies for this item in a window of the given size. */
@Composable
internal fun ViewerVideoMoreSheet(
    state: ViewerVideoMoreState,
    /** More was asked for; false lets the sheet leave. */
    wanted: Boolean,
    sheet: (width: Float, height: Float) -> Rect,
    beside: Boolean,
    speed: Float,
    ready: Boolean,
    rows: List<ViewerMoreRow>,
    onSpeed: (Float) -> Unit,
    onClose: () -> Unit
) {
    LaunchedEffect(wanted) { state.settle(wanted) }
    state.flingPx = with(LocalDensity.current) { VIEWER_DETAILS_FLING_DP.dp.toPx() }
    if (!state.shown) return
    val close by rememberUpdatedState(onClose)
    val drag = remember(state) { state.drag { close() } }
    BackHandler(enabled = wanted) { onClose() }
    AtlasGalleryTheme(dark = LocalAtlasPhoneDark.current ?: LocalAtlasDark.current) {
        val ground = AtlasPageColor
        val line = MaterialTheme.colorScheme.outlineVariant
        ViewerSheetNavigationBar(light = wanted && !LocalAtlasDark.current)
        Column(Modifier.layout { measurable, constraints ->
            val at = sheet(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val panel = constraints.maxHeight - at.top
            state.panelPx = { panel }
            val placeable = measurable.measure(Constraints.fixed(at.width.roundToInt().coerceAtLeast(0),
                panel.roundToInt().coerceAtLeast(0)))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeWithLayer(at.left.roundToInt(), at.top.roundToInt()) {
                    translationY = panel * (1f - state.progress.floatValue)
                }
            }
        }
            .nestedScroll(drag)
            .semantics { paneTitle = "More" }
            .testTag("atlas-viewer-more-menu")
            .drawBehind {
                // Past the bottom edge, so only the upper corners show.
                val whole = Size(size.width, size.height * 2f)
                val corner = CornerRadius(AtlasTokens.Radii.Slab.toPx())
                drawRoundRect(ground, size = whole, cornerRadius = corner)
                drawRoundRect(line, Offset(.5f, .5f), Size(whole.width - 1f, whole.height), corner, Stroke(1.dp.toPx()))
            }) {
            // Without rows of its own to scroll, the bar hands its drag to the sheet.
            ViewerSheetHandle(onClose, Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical),
                label = "Close More")
            VideoMoreRows(beside, speed, ready, rows, onSpeed, Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class) // systemBarsIgnoringVisibility
@Composable
private fun VideoMoreRows(
    beside: Boolean, speed: Float, ready: Boolean, rows: List<ViewerMoreRow>, onSpeed: (Float) -> Unit, modifier: Modifier
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bars = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val edges = WindowInsets.systemGestures.union(bars)
    // No row starts under the finger of a Back swipe.
    val left = if (beside) EDGE_MIN else with(density) { maxOf(EDGE_MIN, edges.getLeft(density, direction).toDp()) }
    val right = with(density) { maxOf(EDGE_MIN, edges.getRight(density, direction).toDp()) }
    val bottom = with(density) { bars.getBottom(density).toDp() }
    val scroll = rememberScrollState()
    var choosing by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val reader = rememberScreenReader()
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Box(modifier.padding(bottom = bottom)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = left, end = right)) {
            SpeedRow(speed, ready, choosing, Modifier.focusRequester(first).focusable(enabled = reader())) { choosing = !choosing }
            if (choosing && ready) SpeedChoices(speed, onSpeed)
            rows.forEach { row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PlainRow(row)
            }
        }
        // The fade is as strong as there is still to scroll: words that nearly fit stay readable.
        if (scroll.canScrollForward) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
            .graphicsLayer { alpha = ((scroll.maxValue - scroll.value) / 28.dp.toPx()).coerceIn(0f, 1f) }
            .background(Brush.verticalGradient(listOf(AtlasPageColor.copy(alpha = 0f), AtlasPageColor))))
        if (scroll.maxValue > 0) SheetScrollCue(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight()
            .padding(vertical = 8.dp).offset(x = -(right - 11.dp).coerceAtLeast(4.dp)))
    }
}

@Composable
private fun rowStyle(weight: FontWeight = FontWeight.Normal): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = weight)

@Composable
private fun PlainRow(row: ViewerMoreRow) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().heightIn(min = ROW).testTag(row.tag)
        .clickable(role = Role.Button, onClick = row.onActivate).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        row.icon?.let { Icon(it, null, Modifier.size(ROW_ICON), tint = ink) }
        Text(row.label, Modifier.padding(start = if (row.icon == null) ROW_INDENT else ROW_INDENT - ROW_ICON),
            color = ink, style = rowStyle())
    }
}

/**
 * The speed in use stands at the row's end. When the words need the room it moves
 * to a line of its own, and the icon goes before the name is ever cut.
 */
@Composable
private fun SpeedRow(speed: Float, ready: Boolean, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val name = "Playback speed"
    val value = viewerSpeedLabel(speed)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = if (ready) MaterialTheme.colorScheme.onSurface else quiet
    val nameStyle = rowStyle(FontWeight.SemiBold)
    val valueStyle = rowStyle().copy(fontSize = 14.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun width(text: String, style: TextStyle): Dp = with(density) {
        measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp() }
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = ROW).testTag("atlas-video-speed")
        .clickable(enabled = ready, role = Role.Button, onClick = onToggle,
            onClickLabel = if (open) "Close the speeds" else "Show the speeds")
        .semantics(mergeDescendants = true) {
            stateDescription = if (ready) viewerSpeedState(speed) else VIDEO_SPEED_NOT_READY
            if (ready && open) collapse { onToggle(); true } else if (ready) expand { onToggle(); true }
        }, contentAlignment = Alignment.CenterStart) {
        val fits = width(name, nameStyle) + 8.dp + ROW_ICON
        val withIcon = ROW_INDENT + fits <= maxWidth
        val oneLine = withIcon && ROW_INDENT + fits + width(value, valueStyle) + 8.dp <= maxWidth
        val indent = if (withIcon) ROW_INDENT else 0.dp
        // The words of the state are the row's own; TalkBack has them already.
        val below = if (!ready) VIDEO_SPEED_NOT_READY else value.takeIf { !open && !oneLine }
        // Two lines stand closer together, so four rows still fit beside the video at 200 % text.
        val space = if (below == null) 8.dp else 4.dp
        Column(Modifier.fillMaxWidth().padding(vertical = space)) {
            Row(Modifier.heightIn(min = ROW - 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (withIcon) Icon(Icons.Outlined.Speed, null, Modifier.size(ROW_ICON), tint = ink)
                Text(name, Modifier.padding(start = if (withIcon) indent - ROW_ICON else 0.dp).weight(1f), color = ink, style = nameStyle)
                if (ready && !open && oneLine) Text(value, Modifier.padding(start = 8.dp, end = 8.dp)
                    .testTag("atlas-video-speed-value").clearAndSetSemantics { }, color = quiet, style = valueStyle, maxLines = 1)
                if (ready) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(ROW_ICON), tint = quiet)
            }
            if (below != null) Text(below, Modifier.padding(start = indent).testTag("atlas-video-speed-value")
                .clearAndSetSemantics { }, color = quiet, style = valueStyle)
        }
    }
}

/** Three rows of three, the same place for the same speed at every size. */
@Composable
private fun ColumnScope.SpeedChoices(speed: Float, onSpeed: (Float) -> Unit) {
    val cell = if (LocalDensity.current.fontScale > VIEWER_LARGE_TEXT) 56.dp else 48.dp
    Column(Modifier.fillMaxWidth().selectableGroup().testTag("atlas-video-speeds")) {
        VIEWER_VIDEO_SPEEDS.chunked(3).forEach { three ->
            Row(Modifier.fillMaxWidth()) { three.forEach { SpeedCell(it, it == speed, Modifier.weight(1f).height(cell)) { onSpeed(it) } } }
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SpeedCell(speed: Float, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val label = viewerSpeedLabel(speed)
    val style = rowStyle(if (chosen) FontWeight.SemiBold else FontWeight.Normal)
    val measurer = rememberTextMeasurer()
    val words = remember(label, style, LocalDensity.current) { measurer.measure(label, style, maxLines = 1, softWrap = false).size.width }
    val fill = if (LocalAtlasDark.current) AtlasTokens.Colors.Dark.BrandFill else AtlasTokens.Colors.Light.BrandFill
    Box(modifier.testTag("atlas-video-speed-${viewerSpeedLabel(speed, Locale.ROOT).dropLast(1)}")
        .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
        .semantics { contentDescription = viewerSpeedSpoken(speed) }
        .drawBehind {
            if (!chosen) return@drawBehind
            val w = max(PILL_MIN.toPx(), words + PILL_PADDING.toPx() * 2f).coerceAtMost(size.width)
            val h = size.height - 8.dp.toPx()
            drawRoundRect(fill, Offset((size.width - w) / 2f, (size.height - h) / 2f), Size(w, h), CornerRadius(h / 2f))
        }, contentAlignment = Alignment.Center) {
        Text(label, Modifier.clearAndSetSemantics { }, color = if (chosen) Color.White else MaterialTheme.colorScheme.onSurface,
            style = style, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
    }
}

/** More rows below: a thin track in the colour of a line, a thumb in the handle's colour. Decorative. */
@Composable
private fun SheetScrollCue(scroll: ScrollState, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val thumb = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.width(3.dp)) {
        val whole = size.height + scroll.maxValue
        if (whole <= 0f) return@Canvas
        fun bar(colour: Color, width: Float, top: Float, height: Float) = drawRoundRect(colour,
            Offset((size.width - width) / 2f, top), Size(width, height), CornerRadius(width / 2f))
        bar(track, 2.dp.toPx(), 0f, size.height)
        val length = size.height * size.height / whole
        bar(thumb, 3.dp.toPx(), (size.height - length) * scroll.value / scroll.maxValue.coerceAtLeast(1), length)
    }
}
