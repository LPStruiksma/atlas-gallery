package nl.atlas.gallery

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.collection.mutableScatterSetOf
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import nl.atlas.gallery.featuredesign.AtlasMotion

/**
 * #23: a measured, one-shot photo entry. The value holds only a window rectangle
 * and the same in-memory MediaRecord already available in the authorized grid;
 * no bitmaps, thumbnail bytes, file paths or saved state. Never use an index:
 * dated grid headers and an intervening scrub make it ambiguous.
 */
internal data class SharedPhotoOrigin(
    val media: MediaRecord, val epoch: Long, val bounds: Rect, val atMillis: Long
)

/** Main-thread-only click handoff; consuming it also clears any stale offer. */
internal object SharedPhotoOrigins {
    private var pending: SharedPhotoOrigin? = null
    const val MAX_AGE_MS = 1_500L

    fun offer(media: MediaRecord, epoch: Long, bounds: Rect?,
        nowMillis: Long = SystemClock.uptimeMillis()
    ) {
        pending = if (!media.isVideo && epoch >= 0 && bounds != null &&
            bounds.width > 0f && bounds.height > 0f &&
            listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all { it.isFinite() }
        ) SharedPhotoOrigin(media, epoch, bounds, nowMillis) else null
    }

    fun take(uri: String, epoch: Long,
        nowMillis: Long = SystemClock.uptimeMillis()
    ): SharedPhotoOrigin? {
        val entry = pending
        pending = null
        return entry?.takeIf {
            it.media.uri == uri && it.epoch == epoch &&
                nowMillis - it.atMillis in 0..MAX_AGE_MS
        }
    }

    fun clear() { pending = null }
}

/** Only the requested tile reports geometry; no catalogue-sized bounds cache. */
internal class MeasuredViewerReturn(val request: PendingViewerReturn) {
    var measured by mutableStateOf<SharedPhotoOrigin?>(null)
        private set

    /** VIEW-R4 (#2310): the republished grid has no tile for this photo; see [ViewerReturnMemory]. */
    var lacksTile by mutableStateOf(false)

    fun offer(media: MediaRecord, epoch: Long, bounds: Rect, nowMillis: Long) {
        if (media.uri != request.uri || epoch != request.accessEpoch) return
        // The app reads this value, so a new one lays the grid out again, which reports the same
        // place again: only another place is news, never the time alone (it never came to rest).
        measured?.let { if (it.media === media && it.bounds == bounds) return }
        measured = if (!media.isVideo && bounds.width > 0f && bounds.height > 0f &&
            listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all { it.isFinite() })
            SharedPhotoOrigin(media, epoch, bounds, nowMillis) else null
    }

    fun clear() { measured = null }
}

/**
 * Bound the committed measurement wait; no entry-origin substitution on timeout. Nothing moves while it
 * lasts, so it ends before a photo seems stuck and Back is tried again (#2687).
 */
internal suspend fun awaitMeasuredViewerReturn(
    candidates: Flow<SharedPhotoOrigin?>, timeoutMillis: Long = 300L
): SharedPhotoOrigin? =
    withTimeoutOrNull(timeoutMillis) { candidates.filterNotNull().first() }

/**
 * #2592: the tiles that stand in a grid under the viewer, and which photo's tile is the way back. A change of
 * [target] goes straight to the tiles it is about. Read through composition it ran every tile on screen again,
 * after every swipe, with the grid out of sight. Main thread only.
 */
internal class ViewerReturnTiles {
    private val tiles = mutableScatterSetOf<ViewerReturnTileNode>()
    var target: MeasuredViewerReturn? = null
        set(value) {
            if (field === value) return
            field = value
            tiles.forEach { it.follow(value) }
        }

    fun add(tile: ViewerReturnTileNode) { tiles += tile; tile.follow(target) }
    fun remove(tile: ViewerReturnTileNode) { tiles -= tile }
}

internal val LocalViewerReturnTiles = staticCompositionLocalOf<ViewerReturnTiles?> { null }

/** The grids in [content] measure the tile of [target], and no other. */
@Composable
internal fun MeasuresViewerReturn(target: () -> MeasuredViewerReturn?, content: @Composable () -> Unit) {
    val tiles = remember { ViewerReturnTiles() }
    FollowsViewerReturn(tiles, target)
    CompositionLocalProvider(LocalViewerReturnTiles provides tiles, content = content)
}

/** Reads [target] by itself: what stands around it does not run for the next photo. */
@Composable
private fun FollowsViewerReturn(tiles: ViewerReturnTiles, target: () -> MeasuredViewerReturn?) {
    val now = target()
    SideEffect { tiles.target = now }
}

internal val LocalSharedPhotoViewerAlpha = compositionLocalOf { 1f }
/**
 * DESIGN-8 (#142): the viewer writes where its photo rests (viewer px) while its
 * sheet is open; null means fitted in the whole viewer.
 */
internal val LocalSharedPhotoRestFrame = compositionLocalOf<MutableState<Rect?>?> { null }

internal fun sharedPhotoViewerImageAlpha(frame: SharedPhotoCropFrame?): Float =
    if (frame == null) 1f else 0f

@Composable
internal fun Modifier.measureViewerReturn(media: MediaRecord, epoch: Long): Modifier {
    val tiles = LocalViewerReturnTiles.current ?: return this
    return this then ViewerReturnTileElement(tiles, media, epoch)
}

private class ViewerReturnTileElement(
    val tiles: ViewerReturnTiles, val media: MediaRecord, val epoch: Long
) : ModifierNodeElement<ViewerReturnTileNode>() {
    override fun create() = ViewerReturnTileNode(tiles, media, epoch)
    override fun update(node: ViewerReturnTileNode) = node.show(tiles, media, epoch)
    override fun InspectorInfo.inspectableProperties() { name = "measureViewerReturn" }
    override fun equals(other: Any?) = other is ViewerReturnTileElement && other.tiles === tiles &&
        other.media === media && other.epoch == epoch
    override fun hashCode() = System.identityHashCode(media) * 31 + epoch.hashCode()
}

/** One tile. It measures and hides nothing, and takes no part in drawing or layout, until it is the way back. */
internal class ViewerReturnTileNode(
    private var tiles: ViewerReturnTiles, private var media: MediaRecord, private var epoch: Long
) : DelegatingNode() {
    private var way: ViewerReturnMeasureNode? = null
    override val shouldAutoInvalidate get() = false

    override fun onAttach() = tiles.add(this)

    override fun onDetach() {
        tiles.remove(this)
        way?.target?.clear()
    }

    fun show(tiles: ViewerReturnTiles, media: MediaRecord, epoch: Long) {
        if (isAttached && tiles !== this.tiles) {
            this.tiles.remove(this)
            tiles.add(this)
        }
        this.tiles = tiles
        this.media = media
        this.epoch = epoch
        if (isAttached) follow(tiles.target)
    }

    fun follow(target: MeasuredViewerReturn?) {
        val mine = target?.takeUnless {
            target.request.uri != media.uri || target.request.accessEpoch != epoch || media.isVideo
        }
        val now = way
        if (now?.target === mine && (now == null || now.media === media)) return
        if (now != null) {
            undelegate(now)
            // The same photo from a newer list keeps its measured place until it is measured again.
            if (now.target !== mine) now.target.clear()
        }
        way = mine?.let { delegate(ViewerReturnMeasureNode(it, media, epoch)) }
    }
}

/**
 * Keeps measuring and decoding the destination, but does not draw a second
 * copy under the finger-tracked viewer or the committed moving photo.
 */
private class ViewerReturnMeasureNode(
    val target: MeasuredViewerReturn, val media: MediaRecord, val epoch: Long
) : Modifier.Node(), GlobalPositionAwareModifierNode, DrawModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) =
        target.offer(media, epoch, coordinates.boundsInWindow(), SystemClock.uptimeMillis())

    override fun ContentDrawScope.draw() = clipRect(0f, 0f, 0f, 0f) { this@draw.drawContent() }
}

internal fun sharedPhotoAnimationDisabled(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f ||
            Settings.Global.getFloat(context.contentResolver,
                Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) <= 0f
    }.getOrDefault(false)

internal fun sharedPhotoRect(from: Rect, to: Rect, progress: Float): Rect {
    val p = progress.coerceIn(0f, 1f)
    fun between(a: Float, b: Float) = a + (b - a) * p
    return Rect(between(from.left, to.left), between(from.top, to.top),
        between(from.right, to.right), between(from.bottom, to.bottom))
}


/** Local fitted-image rectangle at the instant a gesture commits. */
internal fun sharedPhotoGestureFrame(viewportWidth: Int, viewportHeight: Int,
    imageWidth: Int, imageHeight: Int, pose: ViewerPinchExitPose): Rect? {
    if (viewportWidth <= 0 || viewportHeight <= 0 || imageWidth <= 0 || imageHeight <= 0 ||
        !pose.scale.isFinite() || pose.scale <= 0f || pose.scale > 1f ||
        !pose.x.isFinite() || !pose.y.isFinite()) return null
    val fit = minOf(viewportWidth.toFloat() / imageWidth, viewportHeight.toFloat() / imageHeight)
    val halfWidth = imageWidth * fit * pose.scale / 2f
    val halfHeight = imageHeight * fit * pose.scale / 2f
    val cx = viewportWidth / 2f + pose.x
    val cy = viewportHeight / 2f + pose.y
    return Rect(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
}

/** Fitted oriented image in window coordinates; missing dimensions must not invent a crop. */
internal fun sharedPhotoFittedFrame(viewport: Rect, imageWidth: Int, imageHeight: Int): Rect? {
    if (imageWidth <= 0 || imageHeight <= 0 ||
        !listOf(viewport.left, viewport.top, viewport.right, viewport.bottom,
            viewport.width, viewport.height).all { it.isFinite() } ||
        viewport.width <= 0f || viewport.height <= 0f) return null
    val fit = minOf(viewport.width / imageWidth, viewport.height / imageHeight)
    val halfWidth = imageWidth * fit / 2f
    val halfHeight = imageHeight * fit / 2f
    val center = viewport.center
    return Rect(center.x - halfWidth, center.y - halfHeight,
        center.x + halfWidth, center.y + halfHeight)
}

/** The visible normalized crop and its uniformly scaled screen-space clip. */
internal data class SharedPhotoCropFrame(val frame: Rect, val crop: Rect)

/**
 * Return from a full oriented fitted gesture frame to a centered cover tile.
 * Progress is viewer=1, tile=0. Interpolate the normalized visible image
 * window separately from the uniform scale; derive the screen clip from
 * those two quantities, so a square or ratio tile never stretches the photo.
 */
internal fun sharedPhotoReturnCrop(source: Rect, tile: Rect, progress: Float): SharedPhotoCropFrame? {
    if (!progress.isFinite() || listOf(source, tile).any { r ->
            !listOf(r.left, r.top, r.right, r.bottom, r.width, r.height).all { it.isFinite() } ||
                r.width <= 0f || r.height <= 0f
        }) return null
    val p = progress.coerceIn(0f, 1f)
    val cover = maxOf(tile.width / source.width, tile.height / source.height)
    if (!cover.isFinite() || cover <= 0f) return null
    val cropWidth = (tile.width / (source.width * cover)).coerceIn(0f, 1f)
    val cropHeight = (tile.height / (source.height * cover)).coerceIn(0f, 1f)
    val tileCrop = Rect((1f - cropWidth) / 2f, (1f - cropHeight) / 2f,
        (1f + cropWidth) / 2f, (1f + cropHeight) / 2f)
    val crop = sharedPhotoRect(tileCrop, Rect(0f, 0f, 1f, 1f), p)
    if (p == 0f) return SharedPhotoCropFrame(tile, crop)
    if (p == 1f) return SharedPhotoCropFrame(source, crop)
    val fullScale = cover + (1f - cover) * p
    val halfWidth = source.width * fullScale * crop.width / 2f
    val halfHeight = source.height * fullScale * crop.height / 2f
    val center = sharedPhotoRect(tile, source, p).center
    return SharedPhotoCropFrame(Rect(center.x - halfWidth, center.y - halfHeight,
        center.x + halfWidth, center.y + halfHeight), crop)
}

/**
 * The viewer owns Back and settled-URI semantics as before. The image-only
 * overlay travels from the measured thumbnail to the full viewer, while the
 * viewer chrome/backdrop fades in underneath. Exit uses a separately measured current tile,
 * or fades when no authorized target was obtained. Entry state is unchanged.
 */
@Composable
internal fun SharedPhotoMotionLayer(
    origin: SharedPhotoOrigin?,
    exiting: Boolean,
    onExitFinished: () -> Unit,
    modifier: Modifier = Modifier,
    returnOrigin: SharedPhotoOrigin? = origin,
    allowUnderlay: () -> Boolean = { false },
    exitWithoutUnderlay: Boolean = false,
    gestureFrame: Rect? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val disabled = remember(origin) { sharedPhotoAnimationDisabled(context) }
    val exitDisabled = remember(exiting) { exiting && sharedPhotoAnimationDisabled(context) }
    val animated = origin != null && !disabled
    val progress = remember(origin) { Animatable(if (animated) 0f else 1f) }
    val currentOnExit = androidx.compose.runtime.rememberUpdatedState(onExitFinished)
    var windowRect by remember { mutableStateOf(Rect.Zero) }
    val restFrame = remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(origin, exiting, animated) {
        if (exiting) {
            if (!exitDisabled) {
                progress.animateTo(0f,
                    AtlasMotion.rigid(AtlasMotion.SHARED_ELEMENT_MS))
            }
            currentOnExit.value()
        } else if (animated) {
            progress.animateTo(1f, AtlasMotion.rigid(AtlasMotion.SHARED_ELEMENT_MS))
        }
    }

    val movingOrigin = if (exiting) returnOrigin else origin
    val moving = if (exiting) !exitDisabled else animated
    // Resolve geometry before composing either owner, so the same frame
    // switches ownership atomically. Invalid dimensions retain the fade.
    val cropFrame = if (moving && movingOrigin != null && windowRect.width > 0f &&
        windowRect.height > 0f && (progress.value < 1f || exiting)
    ) {
        val oriented = viewerOrientedSize(movingOrigin.media, IntSize.Zero)
        val fitted = (gestureFrame?.takeIf { exiting } ?: restFrame.value)?.translate(windowRect.topLeft)
            ?: sharedPhotoFittedFrame(windowRect, oriented.width, oriented.height)
        fitted?.let {
            sharedPhotoReturnCrop(it, movingOrigin.bounds, progress.value)
        }
    } else null
    Box(modifier.fillMaxSize().clipToBounds().drawBehind {
        if (exiting && exitWithoutUnderlay) drawRect(Color.Black)
        else if (exiting && !allowUnderlay()) drawRect(Color.Black.copy(alpha = progress.value))
        else if (!exiting && (!allowUnderlay() || progress.value < 1f)) drawRect(Color.Black)
    }
        .onGloballyPositioned { coords ->
            val now = coords.boundsInWindow()
            if (now != windowRect) windowRect = now
        }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = if (animated || exiting) progress.value else 1f
        }) {
            CompositionLocalProvider(LocalSharedPhotoViewerAlpha provides sharedPhotoViewerImageAlpha(cropFrame),
                LocalSharedPhotoRestFrame provides restFrame) { content() }
        }

        if (cropFrame != null && movingOrigin != null) {
            val frame = cropFrame.frame
            val density = LocalDensity.current
            Box(Modifier
                .absoluteOffset {
                    IntOffset((frame.left - windowRect.left).roundToInt(),
                        (frame.top - windowRect.top).roundToInt())
                }
                .wrapContentSize(AbsoluteAlignment.TopLeft, unbounded = true)
                .size(with(density) { frame.width.coerceAtLeast(1f).toDp() },
                    with(density) { frame.height.coerceAtLeast(1f).toDp() })
                .clipToBounds()
                .testTag(if (exiting) "atlas-shared-photo-exit"
                    else "atlas-shared-photo-enter")) {
                // Centered Crop on this derived clip renders the interpolated
                // image-coordinate window at uniform scale (modulo pixel rounding).
                MediaPreview(movingOrigin.media, Modifier.fillMaxSize(),
                    ContentScale.Crop, 600)
            }
        }
    }
}
