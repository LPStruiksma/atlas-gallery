package nl.atlas.gallery.featurecreate

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasHeldSphere
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import kotlin.math.roundToInt

/*
 * CREATE-1 (#1596): Create sheet, Collage page and GIF page, drawn to the passed design
 * frames (docs/design/CREATE1_PREFLIGHT.md, Design: PASS issuecomment-7560314597).
 * Nothing here writes media: saving goes through CreateRenderer + CreateSaver.
 */

private val Gap = 16.dp
private val PreviewCorner = 12.dp

private val brandText: Color
    @Composable get() = if (LocalAtlasDark.current) AtlasTokens.Colors.Dark.BrandText else AtlasTokens.Colors.Light.BrandText
private val ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
private val inkSecondary: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val mist: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow

/** Shared off-main thumbnail decode for the sheet, picker tiles and previews. */
@Composable
private fun rememberBitmaps(photos: List<MediaRecord>, maxSide: Int): Map<String, ImageBitmap> {
    val context = LocalContext.current
    var bitmaps by remember(photos, maxSide) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(photos, maxSide) {
        val renderer = CreateRenderer(context.contentResolver)
        for (photo in photos) {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    if (maxSide <= 256) context.contentResolver.loadThumbnail(Uri.parse(photo.uri), Size(maxSide, maxSide), null)
                    else renderer.decode(Uri.parse(photo.uri), maxSide)
                }.getOrNull()
            } ?: continue
            bitmaps = bitmaps + (photo.uri to bitmap.asImageBitmap())
        }
    }
    return bitmaps
}

/** Centre-cropped photo in a box; a quiet mist block while it decodes. */
@Composable
private fun PhotoFill(bitmap: ImageBitmap?, modifier: Modifier) {
    if (bitmap == null) Box(modifier.background(mist))
    else Image(bitmap, contentDescription = null, modifier = modifier.testTag("atlas-create-photo"), contentScale = ContentScale.Crop)
}

/** The layout drawn with the user's photos: sheet thumbnail, picker tile and the preview. */
@Composable
private fun CollageRender(layout: CollageLayout, order: List<MediaRecord>, bitmaps: Map<String, ImageBitmap>,
                          gap: androidx.compose.ui.unit.Dp, modifier: Modifier,
                          cellModifier: @Composable (Int) -> Modifier = { Modifier }) {
    BoxWithConstraints(modifier.background(Color.White)) {
        val w = maxWidth; val h = maxHeight
        layout.cells.forEachIndexed { k, cell ->
            val photo = order.getOrNull(k) ?: return@forEachIndexed
            val l = w * cell.left + if (cell.left > 0f) gap / 2 else 0.dp
            val t = h * cell.top + if (cell.top > 0f) gap / 2 else 0.dp
            val r = w * (cell.left + cell.width) - if (cell.left + cell.width < 0.999f) gap / 2 else 0.dp
            val b = h * (cell.top + cell.height) - if (cell.top + cell.height < 0.999f) gap / 2 else 0.dp
            Box(Modifier.offset(l, t).size(r - l, b - t).then(cellModifier(k))) {
                PhotoFill(bitmaps[photo.uri], Modifier.fillMaxSize())
            }
        }
    }
}

// ------------------------------------------------------------------ sheet

/** One sheet to choose (One Atlas): Collage first for 2 to 6 photos, GIF only for 7 to 50. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateSheet(photos: List<MediaRecord>, onPick: (CreateKind) -> Unit, onDismiss: () -> Unit) {
    val kinds = CreateEligibility.kinds(photos.size, photos.any { it.isVideo })
    val thumbs = rememberBitmaps(photos.take(6), 192)
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("atlas-create-sheet")) {
        CompositionLocalProvider(LocalDensity provides density) {
            Column(Modifier.fillMaxWidth().padding(bottom = Gap)) {
                Text("Create", Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold))
                kinds.forEach { kind ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp)
                        .clickable(role = Role.Button, onClickLabel = "Open") { onPick(kind) }
                        .testTag(if (kind == CreateKind.COLLAGE) "atlas-create-collage" else "atlas-create-gif")
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp)) {
                            if (kind == CreateKind.COLLAGE) {
                                val layout = CollageLayouts.ordered(photos.size, aspects(photos)).first()
                                CollageRender(layout, photos, thumbs, 1.5.dp,
                                    Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)))
                            } else {
                                for (d in 2 downTo 0) {
                                    val photo = photos.getOrNull(d) ?: continue
                                    PhotoFill(thumbs[photo.uri], Modifier.offset((d * 4).dp, (4 - d * 4).dp + 0.dp)
                                        .size(40.dp).clip(RoundedCornerShape(8.dp))
                                        .border(1.dp, mist, RoundedCornerShape(8.dp)))
                                }
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Text(if (kind == CreateKind.COLLAGE) "Collage" else "GIF",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp))
                    }
                }
            }
        }
    }
}

internal fun aspects(photos: List<MediaRecord>): List<Float> = photos.map {
    val rotated = it.orientationDegrees % 180 != 0
    val w = if (rotated) it.heightPixels else it.widthPixels
    val h = if (rotated) it.widthPixels else it.heightPixels
    if (w > 0 && h > 0) w.toFloat() / h else 0f
}

// ------------------------------------------------------------------ shared page parts

@Composable
private fun CreateHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-create-back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
        }
        Spacer(Modifier.width(12.dp))
        Text(title, color = brandText,
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 22.sp, lineHeight = 28.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 0.sp))
    }
}

private sealed interface SaveState {
    data object Idle : SaveState
    data class Saving(val done: Int, val total: Int) : SaveState
    data class NoSpace(val free: Long, val needed: Long) : SaveState
    data class Failed(val reason: String) : SaveState
    data object Cancelled : SaveState
}

@Composable
private fun PrimaryButton(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = AtlasHeldSphere.fill, contentColor = Color.White)) {
        Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
    }
}

@Composable
private fun ProgressLine(label: String, done: Int, total: Int, onCancel: () -> Unit) {
    Surface(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("atlas-create-progress"),
        shape = RoundedCornerShape(22.dp), color = mist) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AtlasLoadingArc(progress = if (total > 0) done.toFloat() / total else null)
            Spacer(Modifier.width(12.dp))
            Text("$label, $done of $total", Modifier.weight(1f)
                .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-create-cancel")) {
                Text("Cancel", color = brandText, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** One message line (mist, 22 dp). Retry sits beside the text, or under it when the text is long. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageLine(text: String, action: String?, onAction: () -> Unit) {
    Surface(Modifier.fillMaxWidth().testTag("atlas-create-message"), shape = RoundedCornerShape(22.dp), color = mist) {
        FlowRow(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.Center) {
            Text(text, Modifier.padding(vertical = 8.dp).align(Alignment.CenterVertically)
                .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge)
            if (action != null) {
                Box(Modifier.weight(1f, fill = false))
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-create-retry")) {
                    Text(action, color = brandText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * The bottom block every Create page shares: message line, then Save (or Free up space),
 * or the progress line while saving. Returns nothing; the caller places it under its controls.
 */
@Composable
private fun SaveBlock(state: SaveState, saveLabel: String, label: String, saveTag: String,
                      onSave: () -> Unit, onCancel: () -> Unit, onFreeUpSpace: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            is SaveState.NoSpace -> MessageLine(notEnoughSpaceMessage(state.free, state.needed), "Try again", onSave)
            is SaveState.Failed -> MessageLine("Not saved: ${state.reason}", "Try again", onSave)
            SaveState.Cancelled -> MessageLine("Cancelled. Nothing was saved.", null) {}
            else -> Unit
        }
        when (state) {
            is SaveState.Saving -> ProgressLine(label, state.done, state.total, onCancel)
            is SaveState.NoSpace -> PrimaryButton("Free up space", true, "atlas-create-free-space", onFreeUpSpace)
            else -> PrimaryButton(saveLabel, true, saveTag, onSave)
        }
    }
}

/** Runs one save at a time; Cancel and Back stop it and leave nothing behind. */
@Stable
private class SaveRunner(private val scope: kotlinx.coroutines.CoroutineScope) {
    var state by mutableStateOf<SaveState>(SaveState.Idle)
    private var job: Job? = null
    val saving get() = state is SaveState.Saving

    fun run(total: Int, work: suspend (progress: (Int) -> Unit) -> Uri, onSaved: (Uri) -> Unit) {
        if (job?.isActive == true) return
        state = SaveState.Saving(0, total)
        job = scope.launch {
            try {
                val uri = work { done -> state = SaveState.Saving(done.coerceAtMost(total), total) }
                state = SaveState.Idle
                onSaved(uri)
            } catch (cancelled: CancellationException) {
                state = SaveState.Cancelled
            } catch (noSpace: CreateNotEnoughSpaceException) {
                state = SaveState.NoSpace(noSpace.freeBytes, noSpace.neededBytes)
            } catch (failure: Throwable) {
                // The original reason, never a generic label (owner rule: raw diagnostics).
                state = SaveState.Failed(failure.message ?: failure.javaClass.name)
            }
        }
    }

    fun cancel() { job?.cancel() }
}

private const val PREFS = "atlas_create"
private const val HINT_SEEN = "collage_swap_hint_seen"

// ------------------------------------------------------------------ collage page

@Composable
fun CollagePage(photos: List<MediaRecord>, onBack: () -> Unit, onSaved: (Uri) -> Unit, onFreeUpSpace: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { SaveRunner(scope) }
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var hintSeen by remember { mutableStateOf(prefs.getBoolean(HINT_SEEN, false)) }
    val layouts = remember(photos) { CollageLayouts.ordered(photos.size, aspects(photos)) }
    var layoutIndex by rememberSaveable { mutableIntStateOf(0) }
    var orderUris by rememberSaveable(photos) { mutableStateOf(photos.map { it.uri }) }
    val order = remember(orderUris, photos) { orderUris.mapNotNull { u -> photos.firstOrNull { it.uri == u } } }
    val bitmaps = rememberBitmaps(photos, 1024)
    val layout = layouts[layoutIndex.coerceIn(0, layouts.lastIndex)]

    fun swap(a: Int, b: Int) {
        if (a == b) return
        orderUris = CollageLayouts.swapped(orderUris, a, b)
        if (!hintSeen) { hintSeen = true; prefs.edit().putBoolean(HINT_SEEN, true).apply() }
    }

    BackHandler { if (runner.saving) runner.cancel() else onBack() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .windowInsetsPadding(WindowInsets.safeDrawing).testTag("atlas-create-collage-page")) {
        CreateHeader("Collage") { if (runner.saving) runner.cancel() else onBack() }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Gap),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(Gap))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val fitW = minOf(maxWidth, maxHeight * 3f / 4f)
                CollageEditor(layout, order, bitmaps, enabled = !runner.saving,
                    modifier = Modifier.width(fitW).aspectRatio(3f / 4f)
                        .graphicsLayer { alpha = if (runner.saving) 0.5f else 1f },
                    onSwap = ::swap)
            }
            if (!hintSeen) {
                Spacer(Modifier.height(8.dp))
                Text("Hold a photo to move it", color = inkSecondary, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    modifier = Modifier.testTag("atlas-create-swap-hint"))
            }
            Spacer(Modifier.height(Gap))
            LayoutPicker(layouts, layoutIndex, order, bitmaps, enabled = !runner.saving) { layoutIndex = it }
            Spacer(Modifier.height(Gap))
            SaveBlock(runner.state, "Save", "Saving collage", "atlas-create-save",
                onSave = {
                    val chosen = layout; val sources = order
                    runner.run(sources.size, { progress ->
                        val bytes = withContext(Dispatchers.Default) {
                            CreateRenderer(context.contentResolver).collageJpeg(
                                sources.map { Uri.parse(it.uri) }, chosen) { progress(it) }
                        }
                        CreateSaver(context).save(bytes, CreateKind.COLLAGE, sources)
                    }, onSaved)
                },
                onCancel = { runner.cancel() }, onFreeUpSpace = onFreeUpSpace)
            Spacer(Modifier.height(Gap))
        }
    }
}

/** The 3:4 preview: long-press lifts a photo, drag over another, release swaps the two. */
@Composable
private fun CollageEditor(layout: CollageLayout, order: List<MediaRecord>, bitmaps: Map<String, ImageBitmap>,
                          enabled: Boolean, modifier: Modifier, onSwap: (Int, Int) -> Unit) {
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragAt by remember { mutableStateOf(Offset.Zero) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    fun cellAt(p: Offset): Int? {
        if (size.width == 0) return null
        val x = p.x / size.width; val y = p.y / size.height
        return layout.cells.indexOfFirst { x >= it.left && x < it.left + it.width && y >= it.top && y < it.top + it.height }
            .takeIf { it >= 0 }
    }
    val over = dragFrom?.let { from -> cellAt(dragAt)?.takeIf { it != from } }
    val n = order.size
    Box(modifier) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(PreviewCorner))
        .onSizeChanged { size = it }
        .testTag("atlas-create-collage-preview")
        .pointerInput(layout, order, enabled) {
            if (!enabled) return@pointerInput
            detectDragGesturesAfterLongPress(
                onDragStart = { p -> dragFrom = cellAt(p); dragAt = p; dragStart = p },
                onDrag = { change, amount -> change.consume(); dragAt += amount },
                onDragEnd = {
                    val from = dragFrom; val to = cellAt(dragAt)
                    if (from != null && to != null) onSwap(from, to)
                    dragFrom = null
                },
                onDragCancel = { dragFrom = null })
        }) {
        CollageRender(layout, order, bitmaps, 3.dp, Modifier.fillMaxSize()) { k ->
            Modifier.testTag("atlas-create-cell-$k").semantics {
                contentDescription = "Photo ${k + 1} of $n"
                customActions = (0 until n).filter { it != k }.map { j ->
                    CustomAccessibilityAction("Swap photo ${k + 1} with photo ${j + 1}") { onSwap(k, j); true }
                }
            }.then(if (k == dragFrom) Modifier.graphicsLayer { alpha = 0f } else Modifier)
        }
        // Destination: lapis field at 42 % and a held sphere with the swap glyph.
        if (over != null && size.width > 0) {
            val cell = layout.cells[over]
            with(density) {
                Box(Modifier.offset { IntOffset((cell.left * size.width).roundToInt(), (cell.top * size.height).roundToInt()) }
                    .size((cell.width * size.width).toDp(), (cell.height * size.height).toDp())
                    .background(AtlasHeldSphere.fill.copy(alpha = 0.42f)), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(44.dp).background(Color.White, CircleShape).padding(2.dp)
                        .background(AtlasHeldSphere.fill, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.SwapHoriz, null, tint = Color.White)
                    }
                }
            }
        }
    }
    // The lifted photo follows the finger, 6 % larger, with a shadow. Drawn outside the clip.
    val from = dragFrom
    if (from != null && size.width > 0) {
        val cell = layout.cells[from]
        val photo = order.getOrNull(from)
        with(density) {
            val cw = cell.width * size.width; val ch = cell.height * size.height
            Box(Modifier.offset {
                IntOffset((cell.left * size.width + dragAt.x - dragStart.x).roundToInt(),
                    (cell.top * size.height + dragAt.y - dragStart.y).roundToInt())
            }.size(cw.toDp(), ch.toDp())
                .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f }
                .shadow(12.dp, RoundedCornerShape(PreviewCorner))
                .clip(RoundedCornerShape(PreviewCorner))) {
                PhotoFill(photo?.let { bitmaps[it.uri] }, Modifier.fillMaxSize())
            }
        }
    }
    }
}

@Composable
private fun LayoutPicker(layouts: List<CollageLayout>, selected: Int, order: List<MediaRecord>,
                         bitmaps: Map<String, ImageBitmap>, enabled: Boolean, onSelect: (Int) -> Unit) {
    val ring = ink
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
        .testTag("atlas-create-layouts"),
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        layouts.forEachIndexed { k, layout ->
            val isSelected = k == selected
            Box(Modifier.size(64.dp)
                .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) { onSelect(k) }
                .semantics { contentDescription = layout.name }
                .testTag("atlas-create-layout-${layout.id}"), contentAlignment = Alignment.Center) {
                if (isSelected) Box(Modifier.size(64.dp).border(2.dp, ring, RoundedCornerShape(11.dp)))
                CollageRender(layout, order, bitmaps, 1.5.dp, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
                if (isSelected) Box(Modifier.align(Alignment.TopEnd).size(16.dp)
                    .background(Color.White, CircleShape).padding(2.dp).background(AtlasHeldSphere.fill, CircleShape))
            }
        }
    }
}

// ------------------------------------------------------------------ GIF page

@Composable
fun GifPage(photos: List<MediaRecord>, onBack: () -> Unit, onSaved: (Uri) -> Unit, onFreeUpSpace: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { SaveRunner(scope) }
    val still = remember { AtlasMotion.animationsDisabled(context) }
    var seconds by rememberSaveable { mutableFloatStateOf(CreateLimits.GIF_DEFAULT_SECONDS) }
    var current by rememberSaveable { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(!still) }
    val bitmaps = rememberBitmaps(photos, 480)
    // The GIF's frame size comes from the decoded first photo (EXIF applied), so the preview
    // takes its shape from that bitmap too; catalogue width/height is only the first guess.
    val aspect = photos.firstOrNull()?.let { bitmaps[it.uri] }?.let { it.width.toFloat() / it.height }
        ?: aspects(photos).firstOrNull()?.takeIf { it > 0f } ?: 1f
    val strip = rememberLazyListState()

    LaunchedEffect(playing, seconds, photos.size) {
        while (playing) {
            delay((CreateGeometry.delayCentis(seconds) * 10).toLong())
            current = (current + 1) % photos.size
        }
    }
    LaunchedEffect(current) { strip.animateScrollToItem((current - 3).coerceAtLeast(0)) }

    BackHandler { if (runner.saving) runner.cancel() else onBack() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .windowInsetsPadding(WindowInsets.safeDrawing).testTag("atlas-create-gif-page")) {
        CreateHeader("GIF") { if (runner.saving) runner.cancel() else onBack() }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Gap)) {
            Spacer(Modifier.height(Gap))
            // Preview and strip are one group, centred in the height above Speed.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val stripBlock = 48.dp + 20.dp
                val maxPreviewH = (maxHeight - stripBlock).coerceAtLeast(48.dp)
                val pw = minOf(maxWidth, maxPreviewH * aspect)
                val stripWidth = maxWidth
                Column(Modifier.graphicsLayer { alpha = if (runner.saving) 0.5f else 1f },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.width(pw).aspectRatio(aspect).clip(RoundedCornerShape(PreviewCorner))
                        .testTag("atlas-create-gif-preview")
                        .semantics { contentDescription = "GIF preview, photo ${current + 1} of ${photos.size}" }) {
                        PhotoFill(photos.getOrNull(current)?.let { bitmaps[it.uri] }, Modifier.fillMaxSize())
                        if (still) IconButton(onClick = { playing = !playing },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(48.dp)
                                .background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
                            Icon(Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", tint = Color.White)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    LazyRow(state = strip, modifier = Modifier.width(stripWidth).testTag("atlas-create-gif-strip"),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        itemsIndexed(photos) { k, photo ->
                            Box(Modifier.size(36.dp, 48.dp)) {
                                PhotoFill(bitmaps[photo.uri], Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp))
                                    .graphicsLayer { alpha = if (k == current) 1f else 0.55f }
                                    .clickable(enabled = !runner.saving, onClickLabel = "Show photo ${k + 1}") { current = k })
                            }
                        }
                    }
                }
                // Held sphere above the current frame, drawn over the strip's top edge.
                val info = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
                if (info != null) {
                    val density = LocalDensity.current
                    Box(Modifier.align(Alignment.BottomStart)
                        .offset(x = with(density) { (info.offset + info.size / 2).toDp() } - 4.dp, y = -(48.dp + 8.dp))
                        .size(8.dp).background(AtlasHeldSphere.fill, CircleShape))
                }
            }
            Spacer(Modifier.height(Gap))
            SpeedControl(seconds, enabled = !runner.saving) { seconds = it }
            Spacer(Modifier.height(Gap))
            SaveBlock(runner.state, "Save", "Saving GIF", "atlas-create-save",
                onSave = {
                    val sources = photos; val speed = seconds
                    runner.run(sources.size, { progress ->
                        val bytes = withContext(Dispatchers.Default) {
                            CreateRenderer(context.contentResolver).gif(sources.map { Uri.parse(it.uri) }, speed) { progress(it) }
                        }
                        CreateSaver(context).save(bytes, CreateKind.GIF, sources)
                    }, onSaved)
                },
                onCancel = { runner.cancel() }, onFreeUpSpace = onFreeUpSpace)
            Spacer(Modifier.height(Gap))
        }
    }
}

/** Slower on the left (1 s per photo), faster on the right (0.1 s); the thumb is the held sphere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedControl(seconds: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val label = CreateGeometry.speedLabel(seconds)
    Column(Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.5f }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
            Text(label, color = inkSecondary, style = MaterialTheme.typography.bodyLarge)
        }
        val position = (CreateLimits.GIF_MAX_SECONDS - seconds) / (CreateLimits.GIF_MAX_SECONDS - CreateLimits.GIF_MIN_SECONDS)
        val fill = AtlasHeldSphere.fill
        Slider(value = position.coerceIn(0f, 1f), enabled = enabled, steps = 8,
            onValueChange = { v ->
                val s = CreateLimits.GIF_MAX_SECONDS - v * (CreateLimits.GIF_MAX_SECONDS - CreateLimits.GIF_MIN_SECONDS)
                onChange((s * 10f).roundToInt() / 10f)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("atlas-create-speed")
                .semantics { contentDescription = "Speed"; stateDescription = label.replace(" s ", " seconds ") },
            colors = SliderDefaults.colors(activeTrackColor = fill, inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            thumb = {
                Box(Modifier.size(26.dp).background(Color.White, CircleShape).padding(2.dp).background(fill, CircleShape))
            })
        Row(Modifier.fillMaxWidth()) {
            Text("Slower", Modifier.weight(1f), color = inkSecondary, style = MaterialTheme.typography.bodyMedium)
            Text("Faster", color = inkSecondary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
