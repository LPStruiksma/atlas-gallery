package nl.atlas.gallery.featureidentity.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featuredesign.AtlasBarIconsWhile
import nl.atlas.gallery.featuredesign.AtlasConfirm
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featureidentity.engine.FaceBox

/*
 * IDS-8 (#477): the Swap person flow host. It switches between S1 person, S6 setup, S2 target and
 * S3/S4 studio, and shows S7/S8 sheets and the plain-language dialogs. Entry wiring into the
 * viewer ⋮ is IDS-11 (#478); nothing here touches GalleryViewer.kt or MainActivity.kt.
 */

/** Canvas is always black; sheets and dialogs follow the system theme. */
internal object SwapColors {
    val Canvas = Color.Black
    val OnCanvas = Color.White
    val OnCanvasMuted = AtlasTokens.Colors.WarmGray
    val Accent = AtlasTokens.Colors.Viewer.SelectionAccent
    /** Words and messages on the canvas stand on a quiet dark ground; lapis is for what is active. */
    val Chrome = AtlasTokens.Colors.Dark.SurfaceHigh
    val Scrim = AtlasTokens.Colors.Viewer.Scrim
    val StrongScrim = AtlasTokens.Colors.Viewer.ChromeScrimBottom
    val Placeholder = AtlasTokens.Colors.Viewer.FilmstripTrack
    val ChipContainer = AtlasTokens.Colors.Dark.SurfaceHigh
    val ChipBorder = AtlasTokens.Colors.Dark.Outline
}

internal object SwapMotion {
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    const val SHEET_MS = 300
    const val CROSSFADE_MS = 200
    const val SELECT_MS = 200
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/** Decodes an [EditImage] for display: synthetic pixels directly, files sampled to ≤ [maxEdge]. */
internal fun decodeSwapImage(image: EditImage, maxEdge: Int = 2048): ImageBitmap? = runCatching {
    if (image.pixels.isNotEmpty()) {
        Bitmap.createBitmap(image.pixels.toIntArray(), image.width, image.height, Bitmap.Config.ARGB_8888)
            .asImageBitmap()
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.handle, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        BitmapFactory.decodeFile(image.handle, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.asImageBitmap()
    }
}.getOrNull()

private val swapImageCache = object : android.util.LruCache<String, ImageBitmap>(24) {}

private fun cacheKey(image: EditImage) = "${image.handle}#${image.width}x${image.height}#${image.pixels.size}"

/** Small files and synthetic pixels decode at once (stable renders); large photos decode off the main thread. */
@Composable
internal fun rememberSwapBitmap(image: EditImage?): ImageBitmap? {
    if (image == null) return null
    val key = cacheKey(image)
    var bitmap by remember(key) {
        mutableStateOf(swapImageCache.get(key) ?: if (image.pixels.isNotEmpty() ||
            File(image.handle).let { it.isFile && it.length() < 1_500_000L })
            decodeSwapImage(image)?.also { swapImageCache.put(key, it) } else null)
    }
    if (bitmap == null) LaunchedEffect(key) {
        bitmap = withContext(Dispatchers.IO) { decodeSwapImage(image) }?.also { swapImageCache.put(key, it) }
    }
    return bitmap
}

/** Where an image of [w]×[h] lands when fitted (centre, no crop) into a [viewW]×[viewH] box. */
internal data class FitRect(val scale: Float, val left: Float, val top: Float) {
    fun toView(x: Float, y: Float) = Offset(left + x * scale, top + y * scale)
    fun toImage(p: Offset) = Offset((p.x - left) / scale, (p.y - top) / scale)
}

internal fun fit(w: Int, h: Int, viewW: Float, viewH: Float): FitRect {
    val scale = min(viewW / w, viewH / h)
    return FitRect(scale, (viewW - w * scale) / 2f, (viewH - h * scale) / 2f)
}

/** Square crop around [box] grown [factor]× (brief rev 2: 1.6×), clamped to the image. */
internal fun faceCrop(box: FaceBox, imageW: Int, imageH: Int, factor: Float = 1.6f): FaceBox {
    val side = (max(box.width, box.height) * factor).roundToInt().coerceAtMost(min(imageW, imageH)).coerceAtLeast(1)
    val cx = (box.left + box.right) / 2
    val cy = (box.top + box.bottom) / 2
    val left = (cx - side / 2).coerceIn(0, imageW - side)
    val top = (cy - side / 2).coerceIn(0, imageH - side)
    return FaceBox(left, top, left + side, top + side)
}

/** Draws [image] cropped to the face square around [box] (whole image when [box] is null). */
@Composable
internal fun FaceCropImage(image: EditImage?, box: FaceBox?, modifier: Modifier = Modifier, zoom: Float = 1f) {
    val bitmap = rememberSwapBitmap(image)
    Canvas(modifier) {
        if (bitmap == null || image == null) {
            drawRect(SwapColors.Placeholder)
            return@Canvas
        }
        val crop = if (box != null) faceCrop(box, image.width, image.height)
        else min(image.width, image.height).let { s ->
            FaceBox((image.width - s) / 2, (image.height - s) / 2, (image.width - s) / 2 + s, (image.height - s) / 2 + s)
        }
        // Linked zoom (Compare all, split): shrink the crop around its centre.
        val z = zoom.coerceIn(1f, 8f)
        val side = crop.width / z
        val cx = (crop.left + crop.right) / 2f
        val cy = (crop.top + crop.bottom) / 2f
        val ratio = bitmap.width.toFloat() / image.width
        val srcLeft = ((cx - side / 2f) * ratio).roundToInt().coerceIn(0, bitmap.width - 1)
        val srcTop = ((cy - side / 2f) * ratio).roundToInt().coerceIn(0, bitmap.height - 1)
        val srcSide = (side * ratio).roundToInt().coerceAtLeast(1)
            .coerceAtMost(min(bitmap.width - srcLeft, bitmap.height - srcTop))
        drawImage(bitmap, IntOffset(srcLeft, srcTop), IntSize(srcSide, srcSide),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
}

/** A photo fitted into its box on the black canvas. */
@Composable
internal fun FittedImage(image: EditImage?, modifier: Modifier = Modifier) {
    val bitmap = rememberSwapBitmap(image)
    if (bitmap != null) androidx.compose.foundation.Image(bitmap, contentDescription = null,
        modifier = modifier, contentScale = ContentScale.Fit)
    else Box(modifier)
}

/** Photos, faces and versions: rounded squares (EDITORIAL.md §6). */
internal val SwapPhotoShape = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)

/** A page of the flow on the phone's own ground, over the canvas: its header, its list and its one thing to do. */
@Composable
internal fun SwapPage(tag: String, content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.fillMaxSize().testTag(tag),
    color = MaterialTheme.colorScheme.background,
    contentColor = MaterialTheme.colorScheme.onBackground
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding(), content = content)
}

/** The one thing to do on a page or sheet of the flow. */
@Composable
internal fun SwapPrimaryButton(label: String, tag: String, onClick: () -> Unit) = Button(
    onClick = onClick,
    shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
    modifier = Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget).testTag(tag)
) { Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }

/** The quiet way out beside a [SwapPrimaryButton]. */
@Composable
internal fun SwapQuietButton(label: String, tag: String, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
    modifier = Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget).testTag(tag)
) { Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }

/** A sheet's headline: 32 / 36 sp in ink. */
@Composable
internal fun SwapSheetTitle(text: String, modifier: Modifier = Modifier) = Text(text,
    modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 12.dp).semantics { heading() },
    style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)

/** How high a [SwapBottomSheet] stands. */
internal enum class SwapSheetHeight { PART, FULL, CONTENT }

/**
 * A modal bottom sheet over the photo: 60% of the height and dragged to full, or as high as what it
 * says. Built in-tree (not a dialog window) so the canvas stays visible and evidence renders are
 * deterministic.
 */
@Composable
internal fun SwapBottomSheet(
    height: SwapSheetHeight,
    onDismiss: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    onHeightChange: (SwapSheetHeight) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val reduced = rememberReducedMotion()
    val full = height == SwapSheetHeight.FULL
    val fraction by animateFloatAsState(if (full) 1f else 0.6f,
        AtlasMotion.orCut(AtlasMotion.rigid(SwapMotion.SHEET_MS, SwapMotion.EmphasizedDecelerate), reduced), label = "sheet")
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(SwapColors.Scrim)
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onDismiss))
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .then(if (height == SwapSheetHeight.CONTENT) Modifier.heightIn(max = maxHeight * 0.9f)
                        else Modifier.height(maxHeight * fraction))
                    .testTag(tag),
                shape = RoundedCornerShape(topStart = AtlasTokens.Radii.Sheet, topEnd = AtlasTokens.Radii.Sheet),
                // Paper on the photo. In the dark theme both are black, so the edge has a line.
                color = MaterialTheme.colorScheme.background,
                border = if (LocalAtlasDark.current) BorderStroke(1.dp, atlasRuleColor()) else null,
                contentColor = MaterialTheme.colorScheme.onBackground
            ) {
                Column((if (height == SwapSheetHeight.CONTENT) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                    .then(if (full) Modifier.statusBarsPadding() else Modifier)
                    .navigationBarsPadding()) {
                    val drag = rememberDraggableState { delta ->
                        if (height == SwapSheetHeight.CONTENT) return@rememberDraggableState
                        if (delta < -6f && !full) onHeightChange(SwapSheetHeight.FULL)
                        if (delta > 6f && full) onHeightChange(SwapSheetHeight.PART)
                    }
                    Box(Modifier.fillMaxWidth().height(24.dp).draggable(drag, Orientation.Vertical)
                        .testTag("$tag-handle"), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(32.dp, 4.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .4f)))
                    }
                    content()
                }
            }
        }
    }
}

/** A short message over the canvas, with up to two actions; with large text each has a line of its own. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CanvasMessage(
    text: String,
    modifier: Modifier = Modifier,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
    tag: String = "swap-message"
) {
    Surface(modifier.padding(horizontal = 24.dp).testTag(tag), shape = RoundedCornerShape(22.dp),
        color = SwapColors.Chrome, contentColor = SwapColors.OnCanvas) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (primary != null || secondary != null) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    secondary?.let { (label, action) ->
                        TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-secondary")) {
                            Text(label, color = SwapColors.OnCanvas, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    primary?.let { (label, action) ->
                        TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-primary")) {
                            Text(label, color = SwapColors.Accent, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

/** A polite TalkBack announcement ("Version 3 ready"); visually empty. */
@Composable
internal fun PoliteAnnouncement(text: String?) {
    if (text == null) return
    Text(text, color = Color.Transparent, fontSize = 1.sp, modifier = Modifier.size(1.dp)
        .semantics { liveRegion = LiveRegionMode.Polite })
}

/**
 * The whole Swap person flow for one photo. [source] is the photo being edited; [onFinished]
 * runs when the flow ends (✕, Discard, Not now with nothing made); [onView] opens a saved copy.
 */
@Composable
fun SwapPersonFlow(
    state: SwapPersonUiState,
    source: EditImage,
    machine: SwapPersonMachine,
    onFinished: () -> Unit,
    onView: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(state.stage) { if (state.stage == SwapStage.FINISHED) onFinished() }
    if (state.stage == SwapStage.FINISHED) return
    BackHandler { machine.close() }
    val page = state.sheet != SwapSheet.NONE
    // The canvas is black in both themes, the pages over it are not.
    AtlasBarIconsWhile(dark = !page || LocalAtlasDark.current)
    Box(modifier.fillMaxSize().background(SwapColors.Canvas).testTag("swap-person-flow")) {
        // Under a page the studio and the sheet keep their place and are not read out.
        Box(if (page) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) {
            when (state.stage) {
                SwapStage.TARGET -> TargetPickerScreen(state, source, machine)
                SwapStage.STUDIO -> CandidateStudioScreen(state, source, machine, onView)
                SwapStage.PERSON, SwapStage.SETUP -> {
                    // S1 and S6 open over the photo (or over the studio when versions exist).
                    if (state.versions.isNotEmpty()) CandidateStudioScreen(state, source, machine, onView)
                    else Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        FittedImage(source, Modifier.fillMaxSize())
                    }
                }
                SwapStage.FINISHED -> Unit
            }
            if (state.stage == SwapStage.PERSON) PersonPickerSheet(state, machine)
            if (state.stage == SwapStage.SETUP) state.setup?.let { SetupSheet(it, machine) }
        }
        when (state.sheet) {
            SwapSheet.CHOOSE_PHOTOS, SwapSheet.WHICH_FACE -> state.pick?.let { ChoosePhotosPage(state, it, machine) }
            SwapSheet.PHOTOS_USED -> PhotosUsedPage(state, machine)
            SwapSheet.NONE -> Unit
        }
        if (state.discardDialog) AtlasConfirm(
            question = "Discard these versions?",
            consequence = "Versions you did not save are lost. Saved copies stay.",
            actionLabel = "Discard",
            onConfirm = machine::discard,
            onDismiss = machine::keepEditing,
            modifier = Modifier.testTag("swap-discard-dialog"),
            confirmTag = "swap-discard",
            cancelTag = "swap-keep-editing",
            cancelLabel = "Keep editing"
        )
        PoliteAnnouncement(state.announcement)
    }
}

/** S6: the one-time setup sheet. No percentages: the bar shows progress. */
@Composable
internal fun SetupSheet(setup: SwapSetupUi, machine: SwapPersonMachine) {
    val mb = when (setup) {
        is SwapSetupUi.Offer -> setup.megabytes
        is SwapSetupUi.Running -> setup.megabytes
        is SwapSetupUi.Failed -> setup.megabytes
    }
    SwapBottomSheet(SwapSheetHeight.CONTENT, onDismiss = machine::notNow, tag = "swap-setup-sheet") {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SwapSheetTitle("Get Swap person ready")
            Column(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 12.dp)) {
                Text("A one-time download of about $mb MB. Your photos never leave this phone.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                if (setup is SwapSetupUi.Running) {
                    LinearProgressIndicator(progress = { setup.progress },
                        modifier = Modifier.fillMaxWidth().testTag("swap-setup-progress"))
                    Spacer(Modifier.height(12.dp))
                    Text("Downloading…", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                } else {
                    if (setup is SwapSetupUi.Failed) {
                        Text("The download stopped. It will pick up where it left off.",
                            style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("swap-setup-failed"))
                        Spacer(Modifier.height(16.dp))
                    }
                    SwapPrimaryButton(if (setup is SwapSetupUi.Failed) "Try again" else "Download", "swap-setup-download",
                        machine::download)
                }
                SwapQuietButton("Not now", "swap-setup-not-now", machine::notNow)
            }
        }
    }
}

internal fun Dp.orMin(): Dp = if (this < 48.dp) 48.dp else this

@Composable
internal fun Dp.toPxF(): Float = with(LocalDensity.current) { this@toPxF.toPx() }
