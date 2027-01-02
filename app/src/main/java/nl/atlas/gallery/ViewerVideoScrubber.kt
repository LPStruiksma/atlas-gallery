package nl.atlas.gallery

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuremedia.video.VideoScrubMath

/**
 * VIDEO-V2 (#961): the link between the one bound viewer video player (inside
 * [VideoPage]) and the filmstrip, which lives in the viewer's bottom chrome.
 * All reads and writes happen on main. Only the page that owns the player
 * attaches; a detach from an older page never clears a newer one.
 */
@Stable
internal class ViewerVideoScrubBridge(
    /** Runs a block on the next display frame (Choreographer); tests pass their own. */
    private val onNextFrame: (() -> Unit) -> Unit = { block ->
        android.view.Choreographer.getInstance().postFrameCallback { block() }
    }
) {
    interface Controller {
        fun currentPositionMs(): Long
        fun beginScrub()
        fun scrubTo(positionMs: Long)
        fun endScrub(positionMs: Long)
        fun togglePlay()
    }

    var uri by mutableStateOf<String?>(null)
        private set
    var durationMs by mutableLongStateOf(0L)
    var positionMs by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var scrubbing by mutableStateOf(false)
        private set
    private var controller: Controller? = null
    private var token = 0L
    /** TIPS-1 (#1650): set by the viewer; called once when a scrub that really moved ends. */
    var onScrubMoved: (() -> Unit)? = null
    private var scrubMoved = false

    /**
     * #961 rev 4: the video the user folded the seeker back into its strip
     * slot (tap outside, Back). Samsung `restoreFrameView`/`onFocusOut`. A
     * newly landed video opens again, as does a press on its centred slot.
     */
    private var foldedUri by mutableStateOf<String?>(null)
    val seekerOpen: Boolean get() = uri != null && foldedUri != uri
    /** True while the seeker layer is on screen and can be folded by a tap outside. */
    var seekerOnScreen by mutableStateOf(false)
        internal set

    /** VIDEO-1 (#580): landscape, the video whose held seek bar made room for the frames. */
    private var framesUri by mutableStateOf<String?>(null)
    val framesOpen: Boolean get() = uri != null && framesUri == uri
    fun openFrames() { if (durationMs > 0L) framesUri = uri }
    fun closeFrames() { framesUri = null }

    fun foldSeeker(): Boolean {
        val u = uri ?: return false
        if (framesOpen) { closeFrames(); return true }
        if (!seekerOnScreen || foldedUri == u) return false
        foldedUri = u
        return true
    }

    fun openSeeker() { foldedUri = null }

    /**
     * A neighbour the user tapped while the seeker was open: the seeker folds
     * first, then the viewer moves there. Held here (not in the seeker layer)
     * so the layer stays on screen until the move is made.
     */
    var pendingNeighbour by mutableStateOf<Int?>(null)

    fun attach(uri: String, controller: Controller): Long {
        if (uri != this.uri) { foldedUri = null; pendingNeighbour = null; framesUri = null }
        this.uri = uri
        this.controller = controller
        scrubbing = false
        cancelPendingSeek()
        return ++token
    }

    fun detach(token: Long) {
        if (token != this.token) return
        cancelPendingSeek()
        uri = null
        controller = null
        durationMs = 0L
        playing = false
        scrubbing = false
    }

    fun isAttached(token: Long): Boolean = token == this.token && controller != null

    fun livePositionMs(): Long = controller?.currentPositionMs() ?: positionMs

    fun begin() {
        val c = controller ?: return
        if (!scrubbing) {
            scrubbing = true
            scrubMoved = false
            c.beginScrub()
        }
    }

    // #961 rev 4: a finger or fling reports many positions per frame; the
    // player gets only the newest one, once per display frame, so seeks never
    // queue up behind each other (Samsung `visualSeekTo` per move, coalesced).
    private var pendingSeekMs = -1L
    private var seekPosted = false

    private fun cancelPendingSeek() { pendingSeekMs = -1L }

    fun scrubTo(ms: Long) {
        if (controller == null) return
        if (scrubbing && ms != positionMs) scrubMoved = true
        positionMs = ms
        pendingSeekMs = ms
        if (!seekPosted) {
            seekPosted = true
            onNextFrame {
                seekPosted = false
                val pending = pendingSeekMs
                pendingSeekMs = -1L
                if (pending >= 0L && scrubbing) controller?.scrubTo(pending)
            }
        }
    }

    fun end(ms: Long) {
        val c = controller ?: return
        cancelPendingSeek()
        positionMs = ms
        scrubbing = false
        c.endScrub(ms)
        if (scrubMoved) { scrubMoved = false; onScrubMoved?.invoke() }
    }

    fun togglePlay() { controller?.togglePlay() }

    /** Small in-memory frame cache: the last few videos' strip tiles, never on disk. */
    internal val frameCache = object : LinkedHashMap<String, List<ImageBitmap?>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ImageBitmap?>>?) =
            size > FRAME_CACHE_VIDEOS
    }

    private companion object {
        const val FRAME_CACHE_VIDEOS = 3
    }
}

internal val VIDEO_STRIP_ITEM_WIDTH = 48.dp
internal val VIDEO_STRIP_TILE_WIDTH = 40.dp
internal val VIDEO_STRIP_TILE_HEIGHT = 48.dp
internal val VIDEO_STRIP_RADIUS = 8.dp
private val VIDEO_PLAYHEAD_WIDTH = 2.dp

/** DESIGN-8 (#142): a 1 dp black line around the white 2 dp ring, so it also reads on white media. */
internal fun Modifier.viewerRingKeyline(radius: Dp): Modifier = drawBehind {
    val line = 1.dp.toPx()
    drawRoundRect(Color.Black, Offset(-line, -line), Size(size.width + 2 * line, size.height + 2 * line),
        CornerRadius(radius.toPx() + line))
}
/** The expanded seeker sits this much higher than a resting strip tile, so the playhead line clears it. */
private val VIDEO_SEEKER_LIFT = 4.dp
private const val FRAME_TILE_PX_W = 112
private const val FRAME_TILE_PX_H = 134
private const val FRAME_STRIP_START_DELAY_MS = 700L
/** Samsung `VIEW:V16`: the strip leads the playing video by 200 ms. */
internal const val VIDEO_STRIP_PLAY_LEAD_MS = 200L
/** Samsung `onViewTouch`: a press on the centred video slot opens the seeker 180 ms after DOWN. */
internal const val VIDEO_SEEKER_PRESS_MS = 180L
/**
 * Open and fold duration. Samsung's `FilmStripViewHolderAnimation.toSeeker`
 * timing is not in the decompiled set, so this is the strip's own 260 ms
 * ease (SAMSUNG_PARITY_SPEC §1 V14).
 */
internal const val VIDEO_SEEKER_ANIM_MS = AtlasMotion.FILMSTRIP_TAP_MS
internal val VideoSeekerEasing = AtlasMotion.FilmstripTapEase
private const val SEEKER_LOG = "AtlasVideoSeeker"
/** One retriever at a time across all viewer videos (open, decode, close never overlap). */
private val frameStripWorker = Dispatchers.IO.limitedParallelism(1)

/**
 * VIDEO-V2 (#961), rev 4: the current video's filmstrip slot grown in place
 * into Samsung's seeker (`FilmStripVideoViewHolder.expandFrameView`): one
 * rounded run of frame tiles that slides under a fixed playhead at the strip
 * centre, with the neighbouring strip items right beside it, sliding with it,
 * exactly where the strip draws them. [expand] is 0 for the resting slot (this
 * layer then looks like the strip under it, tile for tile) and 1 for the open
 * seeker; opening and folding animate it, so the slot widens and the
 * neighbours move aside rather than the strip being swapped.
 *
 * Drag (and fling) seeks the video; the main view shows the real decoded frame.
 * A tap outside the run (a neighbour, the empty strip, or the photo area via
 * [ViewerVideoScrubBridge.foldSeeker]) folds the seeker; a neighbour tap
 * also moves to that item once the fold has run.
 */
@Composable
internal fun ViewerVideoFrameStrip(
    items: List<MediaRecord>,
    currentIndex: Int,
    bridge: ViewerVideoScrubBridge,
    expand: Animatable<Float, AnimationVector1D>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    thumbnailPixels: Int = 144,
    foldable: Boolean = true,
    /** #580: in the landscape seek bar's place, opened by holding that bar. */
    inBar: Boolean = false
) {
    val media = items[currentIndex]
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val duration = bridge.durationMs
    val count = VideoScrubMath.frameCount(duration)
    val tileWidthPx = with(density) { VIDEO_STRIP_TILE_WIDTH.toPx() }
    val runWidthPx = tileWidthPx * count
    // Offset of the run under the playhead, in px. Read only in the layout
    // phase (offset lambdas), so following playback never recomposes the strip.
    val offset = remember(media.uri) { Animatable(0f) }
    var dragging by remember(media.uri) { mutableStateOf(false) }
    var lastTile by remember(media.uri) { mutableStateOf(-1) }
    val latestBridge by rememberUpdatedState(bridge)
    val latestSelect by rememberUpdatedState(onSelect)
    val open = if (inBar) bridge.framesOpen else !foldable || bridge.seekerOpen
    val latestRunWidth by rememberUpdatedState(runWidthPx)
    val latestDuration by rememberUpdatedState(duration)
    val latestCount by rememberUpdatedState(count)
    val latestOpen by rememberUpdatedState(open)

    DisposableEffect(bridge) {
        bridge.seekerOnScreen = true
        onDispose { bridge.seekerOnScreen = false }
    }
    // Open on landing and on a press of the slot; fold on a tap outside.
    LaunchedEffect(media.uri, open) {
        expand.animateTo(if (open) 1f else 0f,
            AtlasMotion.rigid(VIDEO_SEEKER_ANIM_MS, VideoSeekerEasing))
    }
    // The seeker of the strip opens by itself on every video: folding it first made Back seem dead (#2687).
    // Frames that were asked for by holding the seek bar close first.
    androidx.activity.compose.BackHandler(enabled = inBar && open) { bridge.foldSeeker() }
    fun foldThenSelect(index: Int) {
        if (!foldable) { latestSelect(index); return }
        latestBridge.pendingNeighbour = index
        latestBridge.foldSeeker()
    }
    val pendingNeighbour = bridge.pendingNeighbour
    LaunchedEffect(media.uri, pendingNeighbour) {
        val target = pendingNeighbour ?: return@LaunchedEffect
        // Let the fold run (the neighbours slide back to strip spacing), then
        // move. The pending neighbour keeps this layer composed until then.
        expand.animateTo(0f, AtlasMotion.rigid(
            (VIDEO_SEEKER_ANIM_MS * expand.value).roundToInt().coerceAtLeast(1),
            VideoSeekerEasing))
        latestBridge.pendingNeighbour = null
        latestSelect(target)
    }

    // Follow playback while not touched: poll the player on main at display-ish
    // cadence only while playing; paused video does no work. While playing,
    // the strip leads the picture by 200 ms, as Samsung's does.
    LaunchedEffect(media.uri, runWidthPx, duration) {
        if (duration <= 0L || runWidthPx <= 0f) return@LaunchedEffect
        offset.snapTo(VideoScrubMath.offsetForTime(latestBridge.livePositionMs(), runWidthPx, duration))
        while (true) {
            // A scrub on the landscape seek bar moves the strip too (#142).
            if (!dragging) {
                val pos = if (latestBridge.scrubbing) latestBridge.positionMs else latestBridge.livePositionMs()
                latestBridge.positionMs = pos
                val shown = VideoScrubMath.stripLeadTime(pos, duration,
                    latestBridge.playing && !latestBridge.scrubbing, VIDEO_STRIP_PLAY_LEAD_MS)
                offset.snapTo(VideoScrubMath.offsetForTime(shown, runWidthPx, duration))
            }
            delay(if (latestBridge.playing || latestBridge.scrubbing) 32L else 180L)
        }
    }

    // #580: the finger that opened the strip by holding still moves through it, frame by frame.
    LaunchedEffect(media.uri, runWidthPx, duration) {
        snapshotFlow { if (latestBridge.scrubbing && !dragging) latestBridge.positionMs else -1L }.collect { at ->
            if (at >= 0L && duration > 0L) offset.snapTo(VideoScrubMath.offsetForTime(at, runWidthPx, duration))
        }
    }

    // Frame tiles: one serialized retriever per video, small decodes, kept in
    // memory for the last few videos only. Failures go to the seek-preview
    // diagnostics ring with their full reason.
    val frames: SnapshotStateList<ImageBitmap?> = remember(media.uri, count) {
        val cached = bridge.frameCache[media.uri]?.takeIf { it.size == count }
        mutableStateListOf<ImageBitmap?>().apply { addAll(cached ?: List(count) { null }) }
    }
    LaunchedEffect(media.uri, count, duration) {
        if (count <= 0 || frames.all { it != null }) return@LaunchedEffect
        // Let the player take its decoder first: the emulator's (and some
        // phones') hardware decoders are few, and MediaCodec reclaimed one
        // when strip decodes overlapped rapid video landings (PR #1601 run
        // 47945872160, PerfVideo1TimingTest). One shared worker also makes an
        // old video's retriever close before the next one opens.
        delay(FRAME_STRIP_START_DELAY_MS)
        val worker = frameStripWorker
        val session = createAndroidSeekPreviewSession(
            context = context.applicationContext, uri = media.uri,
            gestureId = -media.id,
            decode = { retriever, timeMs ->
                retriever.getScaledFrameAtTime(
                    timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    FRAME_TILE_PX_W, FRAME_TILE_PX_H)
            })
        try {
            for (i in 0 until count) {
                if (frames[i] != null) continue
                val t = VideoScrubMath.frameTimeMs(duration, count, i)
                val outcome = withContext(worker) { session.fetchFrame(t) }
                frames[i] = outcome.frame?.asImageBitmap()
            }
            bridge.frameCache[media.uri] = frames.toList()
        } finally {
            withContext(NonCancellable + worker) { session.closeSession() }
        }
    }

    val positionLabel = "${viewerVideoTimecode(bridge.positionMs)} of ${viewerVideoTimecode(duration)}"
    BoxWithConstraints(modifier
        .fillMaxWidth()
        .testTag("atlas-video-frame-strip")
        .semantics {
            contentDescription = "Video position"
            stateDescription = positionLabel
            progressBarRangeInfo = ProgressBarRangeInfo(
                bridge.positionMs.toFloat(), 0f..duration.coerceAtLeast(1L).toFloat())
            setProgress { target ->
                // TalkBack adjust gestures land here with an absolute target.
                val ms = target.toLong().coerceIn(0L, duration)
                latestBridge.begin(); latestBridge.end(ms)
                scope.launch { offset.snapTo(VideoScrubMath.offsetForTime(ms, runWidthPx, duration)) }
                true
            }
        }
        // Keyed on the video only. Emulator run 48457464454: with the run
        // width, duration and open state as keys the detector restarted in
        // the middle of a drag (a key changed after begin), which dropped the
        // drag without onDragCancel and left the player in scrubbing mode at
        // the start. Live values are read through state instead, and a
        // detector that stops mid-drag ends the scrub where the run is.
        .pointerInput(media.uri) {
            val tracker = VelocityTracker()
            fun usable() = latestRunWidth > 0f && latestDuration > 0L && latestOpen
            fun seekAt(px: Float) {
                val ms = VideoScrubMath.timeForOffset(px, latestRunWidth, latestDuration)
                latestBridge.scrubTo(ms)
                val tile = VideoScrubMath.tileUnderPlayhead(px, latestRunWidth, latestCount)
                if (lastTile >= 0 && tile != lastTile) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                lastTile = tile
            }
            fun finish(reason: String) {
                val ms = VideoScrubMath.timeForOffset(offset.value, latestRunWidth, latestDuration)
                android.util.Log.i(SEEKER_LOG, "drag $reason at ${offset.value} px = $ms ms")
                dragging = false
                latestBridge.end(ms)
            }
            try {
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (!usable()) {
                            android.util.Log.i(SEEKER_LOG, "drag refused: run $latestRunWidth px, " +
                                "duration $latestDuration ms, open $latestOpen")
                            return@detectHorizontalDragGestures
                        }
                        tracker.resetTracking()
                        dragging = true
                        lastTile = VideoScrubMath.tileUnderPlayhead(offset.value, latestRunWidth, latestCount)
                        android.util.Log.i(SEEKER_LOG, "drag start at ${offset.value} px, run " +
                            "$latestRunWidth px, duration $latestDuration ms")
                        scope.launch { offset.stop(); expand.snapTo(1f) }
                        latestBridge.begin()
                    },
                    onDragEnd = {
                        if (!dragging) return@detectHorizontalDragGestures
                        val velocity = -tracker.calculateVelocity().x
                        scope.launch {
                            offset.updateBounds(0f, latestRunWidth)
                            if (kotlin.math.abs(velocity) > 300f) {
                                offset.animateDecay(velocity, exponentialDecay(frictionMultiplier = 1.2f)) {
                                    seekAt(value)
                                }
                            }
                            finish("end")
                        }
                    },
                    onDragCancel = { if (dragging) finish("cancel") }
                ) { change, dx ->
                    if (!dragging) return@detectHorizontalDragGestures
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    val next = VideoScrubMath.clampOffset(offset.value - dx, latestRunWidth)
                    scope.launch { offset.snapTo(next) }
                    seekAt(next)
                }
            } finally {
                if (dragging && latestBridge.scrubbing) finish("detector stopped")
            }
        }
        // A tap on the strip outside the run (not on a neighbour, whose click
        // consumes it) folds the seeker back into its slot. Nothing here is
        // consumed, so the drag above still sees every event (detectTapGestures
        // would consume the down and starve it).
        .pointerInput(media.uri, runWidthPx, foldable) {
            if (!foldable) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                android.util.Log.i(SEEKER_LOG, "down at ${down.position} consumed=${down.isConsumed}")
                val up = waitForUpOrCancellation()
                if (up == null) {
                    android.util.Log.i(SEEKER_LOG, "gesture left tap range (moved, consumed or out of bounds)")
                    return@awaitEachGesture
                }
                if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop)
                    return@awaitEachGesture
                val centre = size.width / 2f
                val left = VideoScrubMath.seekerRunLeft(centre, tileWidthPx, offset.value, expand.value)
                val width = VideoScrubMath.seekerRunWidth(tileWidthPx, runWidthPx, expand.value)
                if (up.position.x < left || up.position.x > left + width) latestBridge.foldSeeker()
            }
        }
    ) {
        val centrePx = constraints.maxWidth / 2f
        val itemPx = with(density) { VIDEO_STRIP_ITEM_WIDTH.toPx() }
        val gapPx = itemPx - tileWidthPx
        val liftPx = if (inBar) 0f else with(density) { VIDEO_SEEKER_LIFT.toPx() }
        val neighboursEachSide = VideoScrubMath.neighboursToDraw(constraints.maxWidth.toFloat(), itemPx)
        fun runLeft() = VideoScrubMath.seekerRunLeft(centrePx, tileWidthPx, offset.value, expand.value)
        fun runWidth() = VideoScrubMath.seekerRunWidth(tileWidthPx, runWidthPx, expand.value)
        fun lift() = -(liftPx * expand.value).roundToInt()
        // The slot grown into the seeker: one rounded object whose width and
        // place come from the layout phase only (no recomposition per frame).
        Box(Modifier
            .align(Alignment.BottomStart)
            .offset { IntOffset(runLeft().roundToInt(), lift()) }
            .layout { measurable, room ->
                val w = runWidth().roundToInt().coerceAtLeast(1)
                val h = VIDEO_STRIP_TILE_HEIGHT.roundToPx()
                val placeable = measurable.measure(Constraints.fixed(w, h))
                // Never wider than its place (#580): Compose centres what is, and then the
                // frame under the line belonged to another moment on a long video.
                layout(w.coerceAtMost(room.maxWidth), h) { placeable.place(0, 0) }
            }
            .viewerRingKeyline(VIDEO_STRIP_RADIUS)
            .clip(RoundedCornerShape(VIDEO_STRIP_RADIUS))
            .background(AtlasTokens.Colors.Viewer.FilmstripTrack)
            .border(AtlasTokens.Sphere.Halo, AtlasTokens.Colors.Viewer.FilmstripRing,
                RoundedCornerShape(VIDEO_STRIP_RADIUS))
            .testTag("atlas-video-frame-run")
        ) {
            // The frames stay at full size and the growing slot reveals them
            // around the playhead, so the frame under it never moves while
            // the seeker opens or folds.
            Row(Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(
                        Constraints.fixed(runWidthPx.roundToInt().coerceAtLeast(1), constraints.maxHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val shift = (centrePx - offset.value) - runLeft()
                        placeable.place(shift.roundToInt(), 0)
                    }
                }
                .graphicsLayer { alpha = expand.value }
            ) {
                for (i in 0 until count) {
                    val frame = frames.getOrNull(i)
                    Box(Modifier.width(VIDEO_STRIP_TILE_WIDTH).fillMaxHeight()
                        .testTag("atlas-video-frame-tile-$i")) {
                        // Until its own frame lands a tile shows the video's strip
                        // thumbnail, but only from memory: three more decodes of the
                        // same file would compete with the player for a decoder.
                        if (frame != null) Image(frame, contentDescription = null,
                            modifier = Modifier.fillMaxSize().testTag("atlas-video-frame-image-$i"),
                            contentScale = ContentScale.Crop)
                        else StripCachedPreview(media, Modifier.fillMaxSize(), thumbnailPixels,
                            decodeIfMissing = false)
                    }
                }
            }
            // The resting slot's own look (thumbnail and play mark) fades as it widens.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - expand.value }) {
                StripCachedPreview(media, Modifier.fillMaxSize(), thumbnailPixels,
                    decodeIfMissing = false)
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.Filled.PlayArrow, null,
                    Modifier.align(Alignment.Center).size(14.dp), tint = Color.White)
            }
        }
        // Neighbours keep strip spacing on both sides of the slot and slide
        // with it, as they do beside Samsung's widened item.
        for (k in 1..neighboursEachSide) {
            for (side in intArrayOf(-1, 1)) {
                val index = currentIndex + side * k
                if (index !in items.indices) continue
                val neighbour = items[index]
                Box(Modifier
                    .align(Alignment.BottomStart)
                    .offset {
                        val left = runLeft()
                        val x = if (side < 0) left - k * itemPx
                            else left + runWidth() + gapPx + (k - 1) * itemPx
                        IntOffset(x.roundToInt(), lift())
                    }
                    .size(VIDEO_STRIP_TILE_WIDTH, VIDEO_STRIP_TILE_HEIGHT)
                    .clip(RoundedCornerShape(VIDEO_STRIP_RADIUS))
                    .background(AtlasTokens.Colors.Viewer.FilmstripTrack)
                    // TalkBack keeps using the (invisible) filmstrip tiles
                    // under this layer, so these touch twins stay silent.
                    .testTag("atlas-video-strip-neighbour-$index")
                    .clearAndSetSemantics {}
                    .clickable(role = Role.Button) { foldThenSelect(index) }
                ) {
                    StripCachedPreview(neighbour, Modifier.fillMaxSize(), thumbnailPixels,
                        decodeIfMissing = true)
                    if (neighbour.isVideo) androidx.compose.material3.Icon(
                        androidx.compose.material.icons.Icons.Filled.PlayArrow, null,
                        Modifier.align(Alignment.Center).size(14.dp), tint = Color.White)
                }
            }
        }
        // Fixed playhead: a white line that appears as the slot opens (no
        // sphere: Lukas 2026-12-10 keeps the outline as the only mark).
        Box(Modifier.align(Alignment.BottomCenter)
            .graphicsLayer { alpha = expand.value }
            .width(VIDEO_PLAYHEAD_WIDTH)
            .height(VIDEO_STRIP_TILE_HEIGHT + if (inBar) 4.dp else 8.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(Color.White)
            .testTag("atlas-video-playhead"))
    }
}

/** VIDEO-V3 (#961): result of "Save frame", with the full reason on failure. */
internal sealed interface ViewerSavedFrame {
    data class Saved(val uri: Uri, val width: Int, val height: Int, val folder: String,
        val name: String) : ViewerSavedFrame
    data class Failed(val stage: String, val error: Throwable) : ViewerSavedFrame {
        fun reason(): String = "$stage: ${error::class.java.name}: ${error.message}"
    }
}

/** True when a decoded frame still has the coded (unrotated) size and needs turning. */
internal fun viewerFrameNeedsRotation(rotation: Int, bitmapW: Int, bitmapH: Int,
                                      codedW: Int, codedH: Int): Boolean {
    val r = ((rotation % 360) + 360) % 360
    if (r == 0 || codedW <= 0 || codedH <= 0) return false
    if (r == 180) return bitmapW == codedW && bitmapH == codedH
    return codedW != codedH && bitmapW == codedW && bitmapH == codedH
}

/**
 * VIDEO-V3 (#961): decode the frame at [positionMs] at the source's full size
 * (exact frame, not the nearest key frame) and write it as a new JPEG (quality
 * 100) through MediaStore. The video is only read. Never overwrites: MediaStore
 * gives a clashing name a numbered variant. Call off main.
 */
internal fun saveViewerVideoFrame(context: Context, media: MediaRecord, positionMs: Long): ViewerSavedFrame {
    val retriever = MediaMetadataRetriever()
    var stage = "open"
    val frame: Bitmap = try {
        retriever.setDataSource(context, Uri.parse(media.uri))
        stage = "decode"
        val raw = retriever.getFrameAtTime(positionMs.coerceAtLeast(0L) * 1_000L,
            MediaMetadataRetriever.OPTION_CLOSEST)
            ?: return ViewerSavedFrame.Failed(stage,
                IllegalStateException("getFrameAtTime(${positionMs} ms, OPTION_CLOSEST) returned no frame"))
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val codedW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val codedH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        if (viewerFrameNeedsRotation(rotation, raw.width, raw.height, codedW, codedH)) {
            stage = "rotate"
            val turned = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true)
            if (turned !== raw) raw.recycle()
            turned
        } else raw
    } catch (e: Exception) {
        return ViewerSavedFrame.Failed(stage, e)
    } finally {
        try { retriever.release() } catch (_: Exception) { }
    }
    val name = VideoScrubMath.savedFrameName(media.name, positionMs)
    val preferred = VideoScrubMath.saveFolder(media.relativePath)
    val folders = if (preferred == VideoScrubMath.FALLBACK_FOLDER) listOf(preferred)
        else listOf(preferred, VideoScrubMath.FALLBACK_FOLDER)
    val resolver = context.contentResolver
    val collection = if (Build.VERSION.SDK_INT >= 29)
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    var lastError: Throwable? = null
    try {
        for (folder in folders) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
                put(MediaStore.Images.Media.WIDTH, frame.width)
                put(MediaStore.Images.Media.HEIGHT, frame.height)
                VideoScrubMath.savedFrameDateTaken(media.takenAtMillis, positionMs)?.let {
                    put(MediaStore.Images.Media.DATE_TAKEN, it)
                }
            }
            val target = try {
                resolver.insert(collection, values)
                    ?: throw IllegalStateException("MediaStore insert into $folder returned null")
            } catch (e: Exception) {
                lastError = e
                continue
            }
            try {
                val ok = resolver.openOutputStream(target)?.use { out ->
                    frame.compress(Bitmap.CompressFormat.JPEG, 100, out)
                } ?: throw IllegalStateException("openOutputStream($target) returned null")
                if (!ok) throw IllegalStateException("Bitmap.compress(JPEG, 100) returned false")
                resolver.update(target, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                return ViewerSavedFrame.Saved(target, frame.width, frame.height, folder, name)
            } catch (e: Exception) {
                try { resolver.delete(target, null, null) } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
                return ViewerSavedFrame.Failed("write $folder", e)
            }
        }
    } finally {
        frame.recycle()
    }
    return ViewerSavedFrame.Failed("insert",
        lastError ?: IllegalStateException("no MediaStore folder accepted the frame"))
}

private val VIDEO_ROW_TARGET = 48.dp
private val VIDEO_PILL_RADIUS = 22.dp

/**
 * VIDEO-V2 (#961): the video row when the filmstrip is the scrubber: the compact
 * play pill "▶ 0:08 / 0:22" alone, white on the viewer scrim. Save frame is one
 * of the named actions (#142).
 */
@Composable
internal fun ViewerVideoCompactRow(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    // In a narrow band play/pause stays a full 48 dp target and the timecode gives way.
    BoxWithConstraints(modifier.height(VIDEO_ROW_TARGET).testTag("atlas-video-controls")) {
        val showTimecode = maxWidth >= 156.dp
        Row(Modifier.align(Alignment.Center)
            .height(VIDEO_ROW_TARGET)
            .clip(RoundedCornerShape(VIDEO_PILL_RADIUS))
            .background(AtlasTokens.Colors.Viewer.Scrim)
            .then(if (showTimecode) Modifier.padding(end = 16.dp) else Modifier)
            // The position stays readable (TalkBack, tests) where the band is too narrow for the timecode.
            .semantics { stateDescription = "${viewerVideoTimecode(positionMs)} of ${viewerVideoTimecode(durationMs)}" }
            .testTag("atlas-video-play-pill"),
            verticalAlignment = Alignment.CenterVertically) {
            ViewerPlayPause(playing, enabled, onTogglePlay)
            if (showTimecode) androidx.compose.material3.Text(
                "${viewerVideoTimecode(positionMs)} / ${viewerVideoTimecode(durationMs)}",
                color = Color.White,
                fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.testTag("atlas-video-time"))
        }
    }
}

@Composable
internal fun ViewerPlayPause(playing: Boolean, enabled: Boolean, onTogglePlay: () -> Unit) {
    androidx.compose.material3.IconButton(
        onClick = onTogglePlay,
        enabled = enabled,
        modifier = Modifier.size(VIDEO_ROW_TARGET).testTag("atlas-video-play-pause")
    ) {
        androidx.compose.material3.Icon(
            if (playing) androidx.compose.material.icons.Icons.Filled.Pause
            else androidx.compose.material.icons.Icons.Filled.PlayArrow,
            if (playing) "Pause video" else "Play video", tint = Color.White)
    }
}

/**
 * #961: a strip thumbnail that reuses the filmstrip's decoded copy. The
 * filmstrip under this layer requests the same thumbnail at the same time,
 * and Coil does not share a decode that is still running, so a second
 * request here would decode every video twice and, with the player and the
 * frame strip, run the device out of video decoders (the player's decoder
 * was reclaimed on the emulator). A memory hit shows at once; a miss waits
 * [STRIP_DECODE_WAIT_MS] for the filmstrip's copy, then decodes only if
 * [decodeIfMissing].
 */
@Composable
private fun StripCachedPreview(
    media: MediaRecord, modifier: Modifier, pixels: Int, decodeIfMissing: Boolean
) {
    val context = LocalContext.current
    val epoch = LocalGalleryPublicationEpoch.current
    val request = remember(media, pixels, epoch) {
        mediaPreviewRequest(context, media, pixels, epoch)
    }
    fun cached(): Boolean = request.memoryCacheKey?.let { key ->
        SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(key)) != null
    } == true
    var show by remember(request) { mutableStateOf(cached()) }
    if (!show) LaunchedEffect(request) {
        delay(STRIP_DECODE_WAIT_MS)
        show = decodeIfMissing || cached()
        while (!show) {
            delay(STRIP_DECODE_WAIT_MS)
            show = cached()
        }
    }
    if (show) AsyncImage(model = request, contentDescription = null,
        contentScale = ContentScale.Crop, modifier = modifier.clearAndSetSemantics {})
}

private const val STRIP_DECODE_WAIT_MS = 600L
