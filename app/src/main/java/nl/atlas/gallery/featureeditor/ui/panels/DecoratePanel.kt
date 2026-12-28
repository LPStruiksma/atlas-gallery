package nl.atlas.gallery.featureeditor.ui.panels

import android.app.Activity
import nl.atlas.gallery.featureeditor.ui.LocalStageCompare
import android.content.ContextWrapper
import android.util.Log
import android.view.WindowManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.FoldedRecipe
import nl.atlas.gallery.featureeditor.engine.Matrix3
import nl.atlas.gallery.featureeditor.engine.OverlayLayer
import nl.atlas.gallery.featureeditor.engine.Point2
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RenderPlan
import nl.atlas.gallery.featureeditor.overlay.DecorationCodec
import nl.atlas.gallery.featureeditor.overlay.DecorationGeometry
import nl.atlas.gallery.featureeditor.overlay.DecorationLayer
import nl.atlas.gallery.featureeditor.overlay.DecorationPlacement
import nl.atlas.gallery.featureeditor.overlay.DecorationSpace
import nl.atlas.gallery.featureeditor.overlay.EmojiLayer
import nl.atlas.gallery.featureeditor.overlay.InkPoint
import nl.atlas.gallery.featureeditor.overlay.ShapeLayer
import nl.atlas.gallery.featureeditor.overlay.ShapeType
import nl.atlas.gallery.featureeditor.overlay.StickerLayer
import nl.atlas.gallery.featureeditor.overlay.StrokeLayer
import nl.atlas.gallery.featureeditor.overlay.StrokeMode
import nl.atlas.gallery.featureeditor.overlay.TextAlign
import nl.atlas.gallery.featureeditor.overlay.TextBackground
import nl.atlas.gallery.featureeditor.overlay.TextFace
import nl.atlas.gallery.featureeditor.overlay.DecorationRasterizer
import nl.atlas.gallery.featureeditor.overlay.TextLayer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import nl.atlas.gallery.featuredesign.restoreSoftInputMode

/*
 * EDIT-16 (#917): the M4 Decorate panel. It owns no history and no Save: every user action is
 * handed to the shared editor history as ONE batch of EDIT-1 overlay operations through
 * [DecoratePanel]'s onEdit, and every layer it shows is decoded from that history's recipe
 * (EDIT-9 DecorationCodec), so layers stay editable after Undo, Save and reload.
 *
 * Coordinates: the stage box shows the rendered output at its output aspect ratio. Layers live
 * in source space (EDIT-9), so handles, hit tests and new ink go through the recipe's full
 * source-to-output geometry ([DecorateStageMap]): a crop, rotation or flip keeps every layer on
 * the pixels it was drawn on.
 *
 * Diagnostics: a failed edit shows short copy to the user and keeps the original exception,
 * with its trace, in logcat under [DECORATE_LOG_TAG].
 */

internal const val DECORATE_LOG_TAG = "AtlasDecorate"

/**
 * Normalized source (0..1) to normalized output (0..1) for the recipe as it stands, plus the
 * output size. Falls back to identity (and logs why) when the recipe cannot be planned.
 */
internal class DecorateStageMap(val outputWidth: Int, val outputHeight: Int, val normalizedSourceToOutput: Matrix3) {
    private val inverse: Matrix3 by lazy { normalizedSourceToOutput.inverse() }

    fun toOutput(source: Point2): Point2 = normalizedSourceToOutput.map(source)
    fun toSource(output: Point2): Point2 = inverse.map(output)

    /** Source pixels to stage pixels for a stage of [w] x [h]. */
    fun sourcePxToStage(srcW: Int, srcH: Int, w: Double, h: Double): Matrix3 =
        Matrix3.scale(w, h) * normalizedSourceToOutput * Matrix3.scale(1.0 / srcW, 1.0 / srcH)

    companion object {
        fun of(recipe: EditRecipe): DecorateStageMap = try {
            val plan = RenderPlan.build(recipe)
            DecorateStageMap(plan.outputWidth, plan.outputHeight, plan.normalizedSourceToOutput)
        } catch (e: RuntimeException) {
            Log.w(DECORATE_LOG_TAG, "stage geometry unavailable for ${recipe.sourceWidth}x${recipe.sourceHeight} " +
                "with ${recipe.operations.size} operations; showing source space", e)
            DecorateStageMap(recipe.sourceWidth, recipe.sourceHeight, Matrix3.IDENTITY)
        }
    }
}

/** Creation tools in the order of the design brief; Layers is its own header control. */
internal enum class DecorateTool(val label: String, val tag: String) {
    PEN("Pen", "pen"),
    HIGHLIGHTER("Highlighter", "highlighter"),
    ERASER("Eraser", "eraser"),
    SHAPE("Shape", "shape"),
    TEXT("Text", "text"),
    EMOJI("Emoji", "emoji"),
    STICKER("Sticker", "sticker"),
}

/** A user-made or open-licence sticker already in the content-addressed asset store. */
internal data class DecorateSticker(val contentHash: String, val label: String, val aspect: Double = 1.0)

/** A layer as the panel sees it; [layer] is null when the stored props cannot be decoded. */
internal data class DecorateEntry(val raw: OverlayLayer, val layer: DecorationLayer?) {
    val id: String get() = raw.layerId
}

/** User colours for ink and text (content, not chrome). */
internal val DECORATE_COLOURS = listOf(
    "White" to 0xFFFFFFFF.toInt(), "Black" to 0xFF000000.toInt(), "Red" to 0xFFE53935.toInt(),
    "Yellow" to 0xFFFDD835.toInt(), "Blue" to 0xFF1E88E5.toInt(), "Green" to 0xFF43A047.toInt(),
)

private const val MAX_POINTS = 10_000
private const val TEXT_SIZE = 0.06

/** Widest new text box: 90 % of the photo's short side, so a new caption stays on the photo. */
private const val MAX_TEXT_BOX = 0.9

/** Pure, testable builders for the operation batches the panel emits. */
internal object DecorateEdits {
    fun entries(history: EditHistory): List<DecorateEntry> =
        FoldedRecipe.of(history.current).overlays.map { raw ->
            DecorateEntry(raw, runCatching { DecorationCodec.decode(raw) }
                .onFailure { Log.w(DECORATE_LOG_TAG, "overlay decode failed: layer ${raw.layerId} kind ${raw.kind}", it) }
                .getOrNull())
        }

    /** Operation ids unique in [history] for one batch: base, base.1, base.2, ... */
    class Ids(history: EditHistory) {
        private val base = history.nextId("deco")
        private var n = 0
        val layerId: String get() = "layer-$base"
        fun next(): String = if (n++ == 0) base else "$base.${n - 1}"
    }

    fun add(history: EditHistory, build: (String) -> DecorationLayer): Pair<String, List<EditOperation>> {
        val ids = Ids(history)
        val layer = build(ids.layerId)
        return layer.placement.layerId to listOf(EditOperation.OverlayAdd(ids.next(), DecorationCodec.encode(layer)))
    }

    fun update(history: EditHistory, layer: DecorationLayer): List<EditOperation> =
        listOf(EditOperation.OverlayUpdate(Ids(history).next(), DecorationCodec.encode(layer)))

    fun delete(history: EditHistory, layerId: String): List<EditOperation> =
        listOf(EditOperation.OverlayRemove(Ids(history).next(), layerId))

    /**
     * Forward (towards the top) or Back by one place. EDIT-1 folds overlays in insertion order
     * and an update keeps its slot, so every layer from the lower of the two swapped places
     * upward is removed and re-added in the new order (as DecorationGeometry.bringToFront).
     */
    fun reorder(history: EditHistory, layerId: String, forward: Boolean): List<EditOperation> {
        val layers = FoldedRecipe.of(history.current).overlays
        val i = layers.indexOfFirst { it.layerId == layerId }
        val j = if (forward) i + 1 else i - 1
        if (i < 0 || j !in layers.indices) return emptyList()
        val order = layers.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
        val ids = Ids(history)
        return order.drop(min(i, j)).flatMap {
            listOf(EditOperation.OverlayRemove(ids.next(), it.layerId), EditOperation.OverlayAdd(ids.next(), it))
        }
    }

    /** Ink from normalized source points (stage input already mapped back through the geometry) into an EDIT-9 stroke layer. */
    fun stroke(
        layerId: String, mode: StrokeMode, colour: Int, width: Double, normalized: List<Offset>,
        sourceWidth: Int, sourceHeight: Int,
    ): StrokeLayer {
        val step = max(1, (normalized.size + MAX_POINTS - 1) / MAX_POINTS)
        val pts = normalized.filterIndexed { i, _ -> i % step == 0 || i == normalized.lastIndex }
        val cx = (pts.minOf { it.x } + pts.maxOf { it.x }) / 2.0
        val cy = (pts.minOf { it.y } + pts.maxOf { it.y }) / 2.0
        val short = min(sourceWidth, sourceHeight).toDouble()
        val ink = pts.map {
            InkPoint(((it.x - cx) * sourceWidth / short).coerceIn(-4.0, 4.0),
                ((it.y - cy) * sourceHeight / short).coerceIn(-4.0, 4.0))
        }
        val opacity = if (mode == StrokeMode.HIGHLIGHTER) 0.45 else 1.0
        return StrokeLayer(DecorationPlacement(layerId, cx, cy, opacity = opacity), mode, colour, width, ink)
    }

    fun shape(
        layerId: String, type: ShapeType, colour: Int, width: Double, a: Offset, b: Offset,
        sourceWidth: Int, sourceHeight: Int,
    ): ShapeLayer {
        val cx = (a.x + b.x) / 2.0; val cy = (a.y + b.y) / 2.0
        val short = min(sourceWidth, sourceHeight).toDouble()
        fun local(p: Offset) = Point2(((p.x - cx) * sourceWidth / short).coerceIn(-4.0, 4.0),
            ((p.y - cy) * sourceHeight / short).coerceIn(-4.0, 4.0))
        return ShapeLayer(DecorationPlacement(layerId, cx, cy), type, local(a), local(b), colour, width)
    }

    fun text(
        layerId: String, text: String, style: TextStyleChoice, at: DecorationPlacement? = null,
        centre: Point2 = Point2(0.5, 0.5),
    ): TextLayer {
        val (size, box) = textFit(text, style.face)
        val p = at ?: DecorationPlacement(layerId, centre.x, centre.y)
        return TextLayer(p, text, style.face, size, style.colour, style.align, box,
            style.background, if (style.background == TextBackground.NONE) 0 else 0xCC000000.toInt())
    }

    /**
     * Text size and box width (local units) from the measured advance of the widest line in the
     * typeface the rasterizer draws with (#2089 review: wide glyphs such as "WWWW" overflowed the
     * old 0.62-per-character estimate and were clipped). A caption wider than [MAX_TEXT_BOX] keeps
     * every character by shrinking to fit; the resize handle makes it larger again.
     */
    fun textFit(text: String, face: TextFace, size: Double = TEXT_SIZE): Pair<Double, Double> {
        val measured = DecorationRasterizer.measureText(text, face, size).takeIf { it > 0 }
            ?: (size * 0.62 * text.split('\n').maxOf { it.length }.coerceAtLeast(1)) // JVM tests: Paint is stubbed
        val pad = 2 * size * DecorationRasterizer.TEXT_PAD
        val wanted = measured * 1.02 + pad
        if (wanted <= MAX_TEXT_BOX) return size to wanted.coerceAtLeast(0.12)
        val k = MAX_TEXT_BOX / wanted
        return (size * k).coerceAtLeast(0.005) to MAX_TEXT_BOX
    }

    fun withPlacement(layer: DecorationLayer, p: DecorationPlacement): DecorationLayer = when (layer) {
        is StrokeLayer -> layer.copy(placement = p)
        is ShapeLayer -> layer.copy(placement = p)
        is TextLayer -> layer.copy(placement = p)
        is EmojiLayer -> layer.copy(placement = p)
        is StickerLayer -> layer.copy(placement = p)
    }

    fun name(entry: DecorateEntry): String = when (val l = entry.layer) {
        null -> "Unreadable layer"
        is StrokeLayer -> when (l.mode) {
            StrokeMode.PEN -> "Pen stroke"; StrokeMode.HIGHLIGHTER -> "Highlighter stroke"
            StrokeMode.ERASER -> "Eraser stroke"
        }
        is ShapeLayer -> l.shape.name.lowercase().replaceFirstChar { it.uppercase() }
        is TextLayer -> "Text · " + l.text.lineSequence().first().take(24)
        is EmojiLayer -> "Emoji · " + l.glyph
        is StickerLayer -> "Sticker"
    }

    /** Local-unit bounds (minX, minY, maxX, maxY) around the layer pivot, for handles. */
    fun localBounds(layer: DecorationLayer): FloatArray {
        val pad: Double
        val xs: List<Double>; val ys: List<Double>
        when (layer) {
            is StrokeLayer -> { pad = layer.width / 2; xs = layer.points.map { it.x }; ys = layer.points.map { it.y } }
            is ShapeLayer -> { pad = layer.width / 2; xs = listOf(layer.start.x, layer.end.x); ys = listOf(layer.start.y, layer.end.y) }
            is TextLayer -> { pad = 0.0; xs = listOf(-layer.boxWidth / 2, layer.boxWidth / 2); ys = listOf(-layer.boxHeight / 2, layer.boxHeight / 2) }
            is EmojiLayer -> { pad = 0.0; xs = listOf(-layer.size / 2, layer.size / 2); ys = xs }
            is StickerLayer -> { pad = 0.0; xs = listOf(-layer.width / 2, layer.width / 2); ys = listOf(-layer.height / 2, layer.height / 2) }
        }
        val p = max(pad, 0.015)
        return floatArrayOf((xs.min() - p).toFloat(), (ys.min() - p).toFloat(), (xs.max() + p).toFloat(), (ys.max() + p).toFloat())
    }
}

internal data class TextStyleChoice(
    val face: TextFace = TextFace.SANS,
    val align: TextAlign = TextAlign.CENTER,
    val colour: Int = DECORATE_COLOURS[0].second,
    val background: TextBackground = TextBackground.NONE,
)

private enum class Drag { NONE, INK, SHAPE, MOVE }

/**
 * The Decorate panel: photo stage with selection handles above a deck of tools, options and the
 * Layers list. [photo] is the shell's rendered working preview (decorations included).
 * [onEdit] receives one user action as one batch; the host applies it to the shared history and
 * Undo reverts the whole batch. [onPreview] carries a live, uncommitted drag (null cancels).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DecoratePanel(
    history: EditHistory,
    onEdit: (List<EditOperation>) -> Unit,
    modifier: Modifier = Modifier,
    stickers: List<DecorateSticker> = emptyList(),
    onImportSticker: (() -> Unit)? = null,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    onDismissError: () -> Unit = {},
    onPreview: (EditOperation?) -> Unit = {},
    photo: @Composable BoxScope.() -> Unit = {},
) {
    DecorateResizeWindowForIme()
    val entries = DecorateEdits.entries(history)
    val srcW = history.base.sourceWidth
    val srcH = history.base.sourceHeight
    val stageMap = remember(history.current) { DecorateStageMap.of(history.current) }
    // New text, emoji, stickers and quick shapes land in the middle of what the user sees.
    val mid = stageMap.toSource(Point2(0.5, 0.5)).let { Point2(it.x.coerceIn(0.0, 1.0), it.y.coerceIn(0.0, 1.0)) }
    var tool by remember { mutableStateOf<DecorateTool?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var deletedId by remember { mutableStateOf<String?>(null) }
    var layersOpen by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var inkColour by remember { mutableStateOf(DECORATE_COLOURS[2].second) }
    var inkWidth by remember { mutableFloatStateOf(0.012f) }
    var shapeType by remember { mutableStateOf(ShapeType.RECTANGLE) }
    var textStyle by remember { mutableStateOf(TextStyleChoice()) }
    var draft by remember { mutableStateOf("") }

    // Undo of a Delete restores the layer, its z-order (by history) and its selection (here).
    if (selectedId != null && entries.none { it.id == selectedId }) selectedId = null
    if (selectedId == null && deletedId != null && entries.any { it.id == deletedId }) {
        selectedId = deletedId; deletedId = null
    }
    val selected = entries.firstOrNull { it.id == selectedId }

    fun emit(ops: List<EditOperation>) {
        if (ops.isNotEmpty()) { localError = null; onEdit(ops) }
    }
    fun safely(what: String, block: () -> Unit) {
        try { block() } catch (e: IllegalArgumentException) {
            Log.w(DECORATE_LOG_TAG, what, e)
            localError = what
        }
    }
    fun openText(forTool: DecorateTool) {
        val l = selected?.layer
        draft = when {
            forTool == DecorateTool.TEXT && l is TextLayer -> l.text.also {
                textStyle = TextStyleChoice(l.face, l.align, l.colorArgb, l.background)
            }
            forTool == DecorateTool.EMOJI && l is EmojiLayer -> l.glyph
            else -> ""
        }
        tool = forTool
    }
    fun commitText() {
        val l = selected?.layer
        val value = draft
        if (tool == DecorateTool.TEXT) {
            if (value.isBlank()) { localError = "Type some text first"; return }
            if (value.length > 4096 || value.count { it == '\n' } > 100) {
                localError = "Text is too long. Keep it under 4,096 characters and 100 lines."; return
            }
            safely("This text could not be added") {
                if (l is TextLayer) emit(DecorateEdits.update(history, DecorateEdits.text(l.placement.layerId, value, textStyle, l.placement)))
                else DecorateEdits.add(history) { DecorateEdits.text(it, value, textStyle, centre = mid) }
                    .also { (id, ops) -> emit(ops); selectedId = id }
            }
        } else if (tool == DecorateTool.EMOJI) {
            val glyph = value.trim()
            if (glyph.isEmpty() || glyph.length > 64) { localError = "Pick one emoji from your keyboard"; return }
            safely("This emoji could not be added") {
                if (l is EmojiLayer) emit(DecorateEdits.update(history, l.copy(glyph = glyph)))
                else DecorateEdits.add(history) { EmojiLayer(DecorationPlacement(it, mid.x, mid.y), glyph, 0.15) }
                    .also { (id, ops) -> emit(ops); selectedId = id }
            }
        }
        draft = ""
        tool = null
    }

    val imeOpen = WindowInsets.isImeVisible
    val keyboard = LocalSoftwareKeyboardController.current
    val textEditing = tool == DecorateTool.TEXT || tool == DecorateTool.EMOJI
    // System Back closes the IME first by itself; the next Back leaves text entry, keeping the
    // layer selected; then Back clears the active tool before the shell sees it.
    BackHandler(enabled = tool != null) { if (textEditing) { draft = ""; tool = null } else tool = null }

    // The host pads for the keyboard (the editor shell's safeDrawing insets include the IME):
    // padding here too counted it twice and squeezed the stage to nothing while typing (#2089 review).
    Column(modifier.fillMaxSize().testTag("decorate-panel")) {
        // Compare shows the original (no crop, no layers): the stage takes its shape, and the
        // handles and gestures step aside until release brings the selection back.
        val comparing = history.comparing
        val aspectMap = if (comparing) remember(history.displayed) { DecorateStageMap.of(history.displayed) } else stageMap
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().padding(8.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(aspectMap.outputWidth.toFloat() / aspectMap.outputHeight, matchHeightConstraintsFirst = false)
                .testTag("decorate-stage")) {
                photo()
                if (!comparing) DecorateStage(
                    entries = entries, selected = selected, tool = tool, srcW = srcW, srcH = srcH, stageMap = stageMap,
                    inkColour = inkColour, inkWidth = inkWidth.toDouble(), shapeType = shapeType,
                    onSelect = { selectedId = it },
                    onCommit = { ops, newId -> emit(ops); if (newId != null) selectedId = newId },
                    onPreview = onPreview,
                    history = history,
                    onError = { localError = it },
                )
                LocalStageCompare.current?.invoke(Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp).testTag("decorate-deck")) {
            val shownError = error ?: localError
            if (shownError != null) {
                ErrorRow(shownError, onRetry = if (error != null) onRetry else null,
                    onDismiss = { if (error != null) onDismissError() else localError = null })
            }
            if (textEditing) {
                TextEntry(
                    emoji = tool == DecorateTool.EMOJI, value = draft, onValue = { draft = it },
                    editing = selected?.layer is TextLayer || selected?.layer is EmojiLayer,
                    style = textStyle, onStyle = { textStyle = it },
                    onDone = { keyboard?.hide(); commitText() },
                )
            } else {
                ToolOptions(
                    tool = tool, inkColour = inkColour, onInkColour = { inkColour = it },
                    inkWidth = inkWidth, onInkWidth = { inkWidth = it },
                    shapeType = shapeType, onShapeType = { shapeType = it },
                    stickers = stickers,
                    onImportSticker = onImportSticker,
                    onSticker = { s ->
                        safely("This sticker could not be added") {
                            val h = 0.3; val w = (h * s.aspect).coerceIn(0.01, 4.0)
                            DecorateEdits.add(history) { StickerLayer(DecorationPlacement(it, mid.x, mid.y), s.contentHash, w, h) }
                                .also { (id, ops) -> emit(ops); selectedId = id }
                        }
                    },
                )
            }
            if (!imeOpen && !textEditing) {
                LayersHeader(count = entries.size, open = layersOpen, onToggle = { layersOpen = !layersOpen })
                if (entries.isEmpty()) {
                    EmptyLayers(
                        onAddText = { openText(DecorateTool.TEXT) },
                        onAddShape = {
                            safely("This shape could not be added") {
                                DecorateEdits.add(history) {
                                    DecorateEdits.shape(it, ShapeType.RECTANGLE, inkColour, 0.01,
                                        Offset((mid.x - 0.15).toFloat(), (mid.y - 0.15).toFloat()),
                                        Offset((mid.x + 0.15).toFloat(), (mid.y + 0.15).toFloat()), srcW, srcH)
                                }.also { (id, ops) -> emit(ops); selectedId = id }
                            }
                        },
                        onDraw = { tool = DecorateTool.PEN },
                    )
                } else {
                    if (selected != null) SelectedActions(
                        entries = entries, selected = selected,
                        onEdit = { if (selected.layer is TextLayer) openText(DecorateTool.TEXT) else openText(DecorateTool.EMOJI) },
                        onForward = { emit(DecorateEdits.reorder(history, selected.id, forward = true)) },
                        onBack = { emit(DecorateEdits.reorder(history, selected.id, forward = false)) },
                        onDelete = { deletedId = selected.id; emit(DecorateEdits.delete(history, selected.id)); selectedId = null },
                    )
                    if (layersOpen) LayersList(entries, selectedId) { selectedId = it }
                }
                ToolRow(tool) { picked ->
                    if (picked == DecorateTool.TEXT || picked == DecorateTool.EMOJI) openText(picked)
                    else tool = if (tool == picked) null else picked
                }
            }
        }
    }
}

@Composable
private fun DecorateStage(
    entries: List<DecorateEntry>,
    selected: DecorateEntry?,
    tool: DecorateTool?,
    srcW: Int, srcH: Int,
    stageMap: DecorateStageMap,
    inkColour: Int, inkWidth: Double, shapeType: ShapeType,
    onSelect: (String?) -> Unit,
    onCommit: (List<EditOperation>, String?) -> Unit,
    onPreview: (EditOperation?) -> Unit,
    history: EditHistory,
    onError: (String) -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var livePlacement by remember { mutableStateOf<DecorationPlacement?>(null) }
    var dragBase by remember { mutableStateOf<DecorationPlacement?>(null) }
    var ink by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var shapeEnd by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val space = if (size.width > 0 && size.height > 0)
        DecorationSpace(srcW, srcH, stageMap.sourcePxToStage(srcW, srcH, size.width.toDouble(), size.height.toDouble())) else null
    val selLayer = selected?.layer
    val placement = livePlacement?.takeIf { it.layerId == selected?.id } ?: selLayer?.placement
    val drawing = tool == DecorateTool.PEN || tool == DecorateTool.HIGHLIGHTER || tool == DecorateTool.ERASER
    val mode = when (tool) { DecorateTool.HIGHLIGHTER -> StrokeMode.HIGHLIGHTER; DecorateTool.ERASER -> StrokeMode.ERASER; else -> StrokeMode.PEN }
    val brand = MaterialTheme.colorScheme.primary
    val onBrand = MaterialTheme.colorScheme.onPrimary

    // Gesture detectors live across recompositions (a live preview changes the history), so they
    // read the latest inputs instead of restarting and cancelling the drag.
    val now by rememberUpdatedState(StageNow(entries, selLayer, tool, drawing, mode, space, stageMap, inkColour, inkWidth,
        shapeType, history, onSelect, onCommit, onPreview, onError))

    /** Stage pixels to normalized source coordinates (inverse of the recipe geometry). */
    fun toSource(px: Offset): Offset {
        val w = size.width.toDouble().coerceAtLeast(1.0); val h = size.height.toDouble().coerceAtLeast(1.0)
        val s = now.stageMap.toSource(Point2(px.x / w, px.y / h))
        return Offset(s.x.toFloat(), s.y.toFloat())
    }

    fun corners(p: DecorationPlacement, l: DecorationLayer): List<Offset> {
        val s = space ?: return emptyList()
        val b = DecorateEdits.localBounds(l)
        return listOf(Point2(b[0].toDouble(), b[1].toDouble()), Point2(b[2].toDouble(), b[1].toDouble()),
            Point2(b[2].toDouble(), b[3].toDouble()), Point2(b[0].toDouble(), b[3].toDouble()))
            .map { s.localToOutput(p, it).let { o -> Offset(o.x.toFloat(), o.y.toFloat()) } }
    }
    // Composition passes its own stageMap; gesture callbacks pass now.stageMap. Reading `now`
    // during composition would recompose forever (it is rewritten on every composition).
    fun centre(p: DecorationPlacement, map: DecorateStageMap): Offset {
        val o = map.toOutput(Point2(p.centerX, p.centerY))
        return Offset((o.x * size.width).toFloat(), (o.y * size.height).toFloat())
    }
    fun startDrag() { livePlacement = null; dragBase = now.selLayer?.placement }
    fun cancelDrag() { livePlacement = null; dragBase = null; now.onPreview(null) }
    fun commitPlacement(p: DecorationPlacement) {
        val l = now.selLayer ?: return
        livePlacement = null; dragBase = null
        now.onPreview(null)
        try { now.onCommit(DecorateEdits.update(now.history, DecorateEdits.withPlacement(l, p)), null) }
        catch (e: IllegalArgumentException) {
            Log.w(DECORATE_LOG_TAG, "placement commit refused for ${l.placement.layerId}: $p", e)
            now.onError("That position is outside the photo; the layer was put back")
        }
    }
    fun finishDrag() { val p = livePlacement; if (p != null) commitPlacement(p) else cancelDrag() }
    fun preview(p: DecorationPlacement) {
        val l = now.selLayer ?: return
        livePlacement = p
        runCatching { now.onPreview(DecorateEdits.update(now.history, DecorateEdits.withPlacement(l, p)).single()) }
            .onFailure { Log.w(DECORATE_LOG_TAG, "live preview refused for ${l.placement.layerId}: $p", it) }
    }
    fun moveBy(dx: Float, dy: Float) {
        val p0 = dragBase ?: return
        val to = toSource(centre(p0, now.stageMap) + Offset(dx, dy))
        preview(p0.moved(to.x.toDouble().coerceIn(-1.0, 2.0), to.y.toDouble().coerceIn(-1.0, 2.0)))
    }

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }
        .semantics { contentDescription = if (drawing) "Photo. Drag to draw with ${tool?.label}" else "Photo with decoration layers" }
        .pointerInput(Unit) {
            detectTapGestures { pos ->
                val n = now
                val s = n.space ?: return@detectTapGestures
                if (n.drawing) return@detectTapGestures
                val readable = n.entries.filter { it.layer != null }.map { it.raw }
                n.onSelect(runCatching { DecorationGeometry.hitTopmost(readable, Point2(pos.x.toDouble(), pos.y.toDouble()), s, 24.0) }
                    .onFailure { Log.w(DECORATE_LOG_TAG, "hit test failed at $pos", it) }.getOrNull())
            }
        }
        .pointerInput(Unit) {
            var drag = Drag.NONE
            var start = Offset.Zero
            var current = Offset.Zero
            detectDragGestures(
                onDragStart = { pos ->
                    start = pos; current = pos
                    val n = now
                    val s = n.space
                    val sel = n.selLayer
                    drag = when {
                        n.drawing -> Drag.INK.also { ink = listOf(pos) }
                        n.tool == DecorateTool.SHAPE -> Drag.SHAPE.also { shapeEnd = pos to pos }
                        s != null && sel != null &&
                            runCatching { DecorationGeometry.hitTest(sel, Point2(pos.x.toDouble(), pos.y.toDouble()), s, 24.0) }
                                .onFailure { Log.w(DECORATE_LOG_TAG, "hit test failed at $pos", it) }.getOrDefault(false) ->
                            Drag.MOVE.also { startDrag() }
                        else -> Drag.NONE
                    }
                },
                onDrag = { change, amount ->
                    current += amount
                    when (drag) {
                        Drag.INK -> { change.consume(); ink = ink + current }
                        Drag.SHAPE -> { change.consume(); shapeEnd = start to current }
                        Drag.MOVE -> { change.consume(); moveBy(current.x - start.x, current.y - start.y) }
                        Drag.NONE -> Unit
                    }
                },
                onDragEnd = {
                    val n = now
                    when (drag) {
                        Drag.INK -> {
                            val pts = ink.map { toSource(it) }
                            ink = emptyList()
                            try {
                                val ops = DecorateEdits.add(n.history) {
                                    DecorateEdits.stroke(it, n.mode, n.inkColour, n.inkWidth, pts, srcW, srcH)
                                }.second
                                n.onCommit(ops, null)
                            } catch (e: IllegalArgumentException) {
                                Log.w(DECORATE_LOG_TAG, "stroke refused: ${pts.size} points, mode ${n.mode}", e)
                                n.onError("That stroke could not be added")
                            }
                        }
                        Drag.SHAPE -> {
                            val (a, b) = shapeEnd ?: (start to current)
                            shapeEnd = null
                            try {
                                val (id, ops) = DecorateEdits.add(n.history) {
                                    DecorateEdits.shape(it, n.shapeType, n.inkColour, n.inkWidth,
                                        toSource(a), toSource(b), srcW, srcH)
                                }
                                n.onCommit(ops, id)
                            } catch (e: IllegalArgumentException) {
                                Log.w(DECORATE_LOG_TAG, "shape refused: ${n.shapeType} from $a to $b", e)
                                n.onError("That shape could not be added")
                            }
                        }
                        Drag.MOVE -> finishDrag()
                        Drag.NONE -> Unit
                    }
                    drag = Drag.NONE
                },
                onDragCancel = { drag = Drag.NONE; ink = emptyList(); shapeEnd = null; cancelDrag() },
            )
        }
        .testTag("decorate-stage-input")
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (ink.size > 1) {
                val path = Path().apply { moveTo(ink[0].x, ink[0].y); ink.drop(1).forEach { lineTo(it.x, it.y) } }
                val px = (inkWidth * min(this.size.width, this.size.height)).toFloat().coerceAtLeast(2f)
                val c = if (mode == StrokeMode.ERASER) Color.White.copy(alpha = 0.6f)
                    else Color(inkColour).copy(alpha = if (mode == StrokeMode.HIGHLIGHTER) 0.45f else 1f)
                drawPath(path, c, style = Stroke(px, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            shapeEnd?.let { (a, b) ->
                drawRect(Color(inkColour), topLeft = Offset(min(a.x, b.x), min(a.y, b.y)),
                    size = Size(abs(b.x - a.x), abs(b.y - a.y)), style = Stroke(3f))
            }
            if (placement != null && selLayer != null) {
                val c = corners(placement, selLayer)
                if (c.size == 4) {
                    val outline = Path().apply { moveTo(c[0].x, c[0].y); c.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                    // Two-tone outline stays visible on dark and light photos.
                    drawPath(outline, Color.Black.copy(alpha = 0.55f), style = Stroke(5f))
                    drawPath(outline, Color.White, style = Stroke(2.5f))
                }
            }
        }
        if (placement != null && selLayer != null && selected != null && space != null && !drawing) {
            val c = corners(placement, selLayer)
            val density = LocalDensity.current
            val half = with(density) { 24.dp.toPx() }
            val ctr = centre(placement, stageMap)
            val top = if (c.size == 4) Offset((c[0].x + c[1].x) / 2, (c[0].y + c[1].y) / 2) else ctr
            val dir = (top - ctr).let { d -> val len = hypot(d.x, d.y).coerceAtLeast(1f); Offset(d.x / len, d.y / len) }
            val rotatePos = top + dir * with(density) { 40.dp.toPx() }
            val name = DecorateEdits.name(selected)
            val p = selLayer.placement
            c.forEachIndexed { i, corner ->
                Handle("decorate-handle-resize-$i", "Resize $name", corner, half, brand, onBrand,
                    onStart = ::startDrag,
                    onDrag = { from, to ->
                        val p0 = dragBase ?: return@Handle
                        val c0 = centre(p0, now.stageMap)
                        val ratio = hypot(to.x - c0.x, to.y - c0.y) / hypot(from.x - c0.x, from.y - c0.y).coerceAtLeast(1f)
                        preview(p0.transformed(newScale = (p0.scale * ratio).coerceIn(0.05, 20.0)))
                    },
                    onEnd = ::finishDrag, onCancel = ::cancelDrag,
                    actions = listOf(
                        CustomAccessibilityAction("Make larger") { commitPlacement(p.transformed(newScale = (p.scale * 1.2).coerceAtMost(20.0))); true },
                        CustomAccessibilityAction("Make smaller") { commitPlacement(p.transformed(newScale = (p.scale / 1.2).coerceAtLeast(0.05))); true },
                    ))
            }
            Handle("decorate-handle-rotate", "Rotate $name", rotatePos, half, brand, onBrand,
                onStart = ::startDrag,
                onDrag = { from, to ->
                    val p0 = dragBase ?: return@Handle
                    val c0 = centre(p0, now.stageMap)
                    val delta = Math.toDegrees(atan2((to.y - c0.y).toDouble(), (to.x - c0.x).toDouble()) -
                        atan2((from.y - c0.y).toDouble(), (from.x - c0.x).toDouble()))
                    preview(p0.transformed(degrees = ((p0.rotationDegrees + delta + 540) % 360) - 180))
                },
                onEnd = ::finishDrag, onCancel = ::cancelDrag,
                actions = listOf(
                    CustomAccessibilityAction("Rotate 15 degrees clockwise") { commitPlacement(p.transformed(degrees = p.rotationDegrees + 15)); true },
                    CustomAccessibilityAction("Rotate 15 degrees counter-clockwise") { commitPlacement(p.transformed(degrees = p.rotationDegrees - 15)); true },
                ))
            // Move handle at the pivot: an explicit ≥48dp target with TalkBack nudge actions.
            Handle("decorate-handle-move", "Move $name", ctr, half, brand, onBrand, visible = false,
                onStart = ::startDrag,
                onDrag = { from, to -> moveBy(to.x - from.x, to.y - from.y) },
                onEnd = ::finishDrag, onCancel = ::cancelDrag,
                actions = listOf("left" to Offset(-0.05f, 0f), "right" to Offset(0.05f, 0f),
                    "up" to Offset(0f, -0.05f), "down" to Offset(0f, 0.05f)).map { (label, d) ->
                    CustomAccessibilityAction("Move $label") {
                        commitPlacement(p.moved((p.centerX + d.x).coerceIn(-1.0, 2.0), (p.centerY + d.y).coerceIn(-1.0, 2.0))); true
                    }
                })
        }
    }
}

private class StageNow(
    val entries: List<DecorateEntry>, val selLayer: DecorationLayer?, val tool: DecorateTool?, val drawing: Boolean,
    val mode: StrokeMode, val space: DecorationSpace?, val stageMap: DecorateStageMap, val inkColour: Int, val inkWidth: Double, val shapeType: ShapeType,
    val history: EditHistory, val onSelect: (String?) -> Unit, val onCommit: (List<EditOperation>, String?) -> Unit,
    val onPreview: (EditOperation?) -> Unit, val onError: (String) -> Unit,
)

/** A ≥48dp logical handle with a smaller visible grip; drag reports (start, current) in stage px. */
@Composable
private fun Handle(
    tag: String, label: String, at: Offset, halfPx: Float, fill: Color, ring: Color,
    onStart: () -> Unit, onDrag: (Offset, Offset) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit,
    actions: List<CustomAccessibilityAction>, visible: Boolean = true,
) {
    val latestAt by rememberUpdatedState(at)
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    Box(Modifier.offset { IntOffset((at.x - halfPx).roundToInt(), (at.y - halfPx).roundToInt()) }
        .size(48.dp)
        .semantics { contentDescription = label; customActions = actions }
        .pointerInput(tag) {
            var from = Offset.Zero
            // The handle follows the finger, so local positions shift under it: report positions
            // in stage coordinates (local position + the handle's current placement).
            fun inStage(local: Offset) = local + Offset(latestAt.x - halfPx, latestAt.y - halfPx)
            detectDragGestures(
                onDragStart = { pos -> from = inStage(pos); start() },
                onDrag = { change, _ -> change.consume(); drag(from, inStage(change.position)) },
                onDragEnd = { end() }, onDragCancel = { cancel() },
            )
        }
        .testTag(tag), contentAlignment = Alignment.Center) {
        if (visible) Box(Modifier.size(16.dp).background(fill, CircleShape).border(2.dp, ring, CircleShape))
    }
}

@Composable
private fun ErrorRow(message: String, onRetry: (() -> Unit)?, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
        .padding(start = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("decorate-error"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodyMedium)
        if (onRetry != null) TextButton(onRetry, Modifier.heightIn(min = 48.dp).testTag("decorate-error-retry")) { Text("Retry") }
        TextButton(onDismiss, Modifier.heightIn(min = 48.dp).testTag("decorate-error-dismiss")) { Text("Dismiss") }
    }
    Spacer(Modifier.size(8.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextEntry(
    emoji: Boolean, value: String, onValue: (String) -> Unit, editing: Boolean,
    style: TextStyleChoice, onStyle: (TextStyleChoice) -> Unit, onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(emoji) { runCatching { focus.requestFocus() } }
    Text(if (editing) "Edit ${if (emoji) "emoji" else "text"} · layer selected" else if (emoji) "Add emoji" else "Add text",
        style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("decorate-text-title"))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value, onValueChange = onValue,
            modifier = Modifier.weight(1f).focusRequester(focus).testTag("decorate-text-field"),
            label = { Text(if (emoji) "Emoji from your keyboard" else "Text") },
            singleLine = emoji,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
        )
        Spacer(Modifier.width(8.dp))
        Button(onDone, Modifier.heightIn(min = 48.dp).widthIn(min = 88.dp).testTag("decorate-done")) { Text("Done") }
    }
    if (!emoji) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Chip("Font: ${style.face.name.lowercase()}", "decorate-text-font") {
                onStyle(style.copy(face = TextFace.entries[(style.face.ordinal + 1) % TextFace.entries.size]))
            }
            Chip("Align: ${style.align.name.lowercase()}", "decorate-text-align") {
                onStyle(style.copy(align = TextAlign.entries[(style.align.ordinal + 1) % TextAlign.entries.size]))
            }
            val ci = DECORATE_COLOURS.indexOfFirst { it.second == style.colour }.coerceAtLeast(0)
            Chip("Colour: ${DECORATE_COLOURS[ci].first}", "decorate-text-colour") {
                onStyle(style.copy(colour = DECORATE_COLOURS[(ci + 1) % DECORATE_COLOURS.size].second))
            }
            Chip("Background: ${style.background.name.lowercase()}", "decorate-text-background") {
                onStyle(style.copy(background = TextBackground.entries[(style.background.ordinal + 1) % TextBackground.entries.size]))
            }
        }
    }
}

@Composable
private fun Chip(label: String, tag: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
        .selectable(selected = selected, role = Role.Button, onClick = onClick)
        .padding(vertical = 4.dp)
        .background(if (selected) c.primary else c.surfaceVariant, RoundedCornerShape(22.dp))
        .then(if (selected) Modifier.border(2.dp, c.onSurface, RoundedCornerShape(22.dp)) else Modifier)
        .padding(horizontal = 14.dp, vertical = 8.dp)
        .testTag(tag), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) c.onPrimary else c.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolOptions(
    tool: DecorateTool?, inkColour: Int, onInkColour: (Int) -> Unit, inkWidth: Float, onInkWidth: (Float) -> Unit,
    shapeType: ShapeType, onShapeType: (ShapeType) -> Unit, stickers: List<DecorateSticker>, onSticker: (DecorateSticker) -> Unit,
    onImportSticker: (() -> Unit)?,
) {
    when (tool) {
        DecorateTool.PEN, DecorateTool.HIGHLIGHTER, DecorateTool.ERASER, DecorateTool.SHAPE -> {
            if (tool == DecorateTool.ERASER) Text("Eraser removes pen and highlighter strokes only, never the photo",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("decorate-eraser-note"))
            if (tool == DecorateTool.SHAPE) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ShapeType.entries.forEach { t ->
                    Chip(t.name.lowercase().replaceFirstChar { it.uppercase() }, "decorate-shape-${t.name.lowercase()}", t == shapeType) { onShapeType(t) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Width", style = MaterialTheme.typography.labelLarge)
                Slider(inkWidth, onInkWidth, Modifier.weight(1f).padding(horizontal = 8.dp)
                    .semantics { stateDescription = "${(inkWidth * 1000).roundToInt()} of 60" }.testTag("decorate-width"),
                    valueRange = 0.002f..0.06f)
            }
            if (tool != DecorateTool.ERASER) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DECORATE_COLOURS.forEach { (name, argb) ->
                    Box(Modifier.size(48.dp).selectable(argb == inkColour, role = Role.RadioButton) { onInkColour(argb) }
                        .semantics { contentDescription = "Colour $name" }.testTag("decorate-colour-${name.lowercase()}"),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(if (argb == inkColour) 32.dp else 26.dp).background(Color(argb), CircleShape)
                            .border(if (argb == inkColour) 3.dp else 1.dp, MaterialTheme.colorScheme.onSurface, CircleShape))
                    }
                }
            }
        }
        DecorateTool.STICKER -> {
            if (stickers.isEmpty() && onImportSticker == null) Text("No stickers yet. Stickers you make or import appear here.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp).testTag("decorate-stickers-empty"))
            else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // EDIT-16 review: the user's own image becomes a sticker (stored by its SHA-256).
                if (onImportSticker != null) Chip("+ Your image", "decorate-sticker-import") { onImportSticker() }
                stickers.forEachIndexed { i, s -> Chip(s.label, "decorate-sticker-$i") { onSticker(s) } }
            }
        }
        else -> Unit
    }
}

@Composable
private fun LayersHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Decorate", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Chip(if (count == 0) "Layers" else "Layers ($count)", "decorate-layers-toggle", open, onToggle)
    }
}

@Composable
private fun EmptyLayers(onAddText: () -> Unit, onAddShape: () -> Unit, onDraw: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("decorate-empty")) {
        Text("No decoration layers", style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onAddText, Modifier.heightIn(min = 48.dp).testTag("decorate-empty-text")) { Text("Add text") }
            OutlinedButton(onAddShape, Modifier.heightIn(min = 48.dp).testTag("decorate-empty-shape")) { Text("Add shape") }
            OutlinedButton(onDraw, Modifier.heightIn(min = 48.dp).testTag("decorate-empty-draw")) { Text("Start drawing") }
        }
    }
}

@Composable
private fun SelectedActions(
    entries: List<DecorateEntry>, selected: DecorateEntry, onEdit: () -> Unit,
    onForward: () -> Unit, onBack: () -> Unit, onDelete: () -> Unit,
) {
    val index = entries.indexOf(selected)
    val position = entries.size - index
    Column(Modifier.fillMaxWidth().testTag("decorate-selected")) {
        Text("${DecorateEdits.name(selected)} · ${position} of ${entries.size}", maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected.layer is TextLayer || selected.layer is EmojiLayer) Chip("Edit", "decorate-edit-layer", onClick = onEdit)
            if (index < entries.lastIndex) Chip("Forward", "decorate-forward", onClick = onForward)
            if (index > 0) Chip("Back", "decorate-back", onClick = onBack)
            Chip("Delete", "decorate-delete", onClick = onDelete)
        }
    }
}

@Composable
private fun LayersList(entries: List<DecorateEntry>, selectedId: String?, onPick: (String) -> Unit) {
    val top = entries.asReversed()
    val listState = rememberLazyListState()
    val c = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp).testTag("decorate-layers"), state = listState) {
        itemsIndexed(top, key = { _, e -> e.id }) { i, e ->
            val isSel = e.id == selectedId
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(isSel, enabled = e.layer != null, role = Role.Button) { onPick(e.id) }
                .background(if (isSel) c.primaryContainer else Color.Transparent, RoundedCornerShape(8.dp))
                .semantics { stateDescription = (if (isSel) "Selected, " else "") + "layer ${i + 1} of ${top.size}" }
                .testTag("decorate-layer-row-${e.id}"),
                verticalAlignment = Alignment.CenterVertically) {
                // Non-colour focus cue: a leading bar and bold name on the selected row.
                Box(Modifier.width(4.dp).heightIn(min = 32.dp).background(if (isSel) c.onSurface else Color.Transparent))
                Text(DecorateEdits.name(e), Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                    color = if (e.layer == null) c.error else if (isSel) c.onPrimaryContainer else c.onSurface)
                Text("${i + 1}/${top.size}", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ToolRow(tool: DecorateTool?, onPick: (DecorateTool) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).semantics { contentDescription = "Decorate tools, swipe for more" }
        .testTag("decorate-tools"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DecorateTool.entries.forEach { t -> Chip(t.label, "decorate-tool-${t.tag}", t == tool) { onPick(t) } }
    }
}

/**
 * Review of #2089: the default soft-input mode pans the whole window up when the text field
 * takes focus, and the host's safe-drawing inset then pads for the keyboard as well, so the
 * photo slid under the status bar with an empty band above the keyboard. While Decorate is
 * mounted the window resizes for the IME instead (same pattern as AI Edit), and the previous
 * mode comes back on exit.
 */
@Suppress("DEPRECATION")
@Composable
private fun DecorateResizeWindowForIme() {
    val window = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull()?.window
    DisposableEffect(window) {
        if (window == null) {
            Log.w(DECORATE_LOG_TAG, "no activity window: keyboard may pan the decorate stage")
            onDispose { }
        } else {
            val previous = window.attributes.softInputMode
            window.setSoftInputMode(
                (previous and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
            onDispose { window.restoreSoftInputMode(previous) }
        }
    }
}
