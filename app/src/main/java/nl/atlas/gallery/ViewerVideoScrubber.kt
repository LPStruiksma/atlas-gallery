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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AddPhotoAlternate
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuremedia.video.VideoScrubMath

/**
 * VIDEO-V2 (#961): the link between the one bound viewer video player (inside
 * [VideoPage]) and the filmstrip, which lives in the viewer's bottom chrome.
 * All reads and writes happen on main. Only the page that owns the player
 * attaches; a detach from an older page never clears a newer one.
 */
@Stable
internal class ViewerVideoScrubBridge {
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

    fun attach(uri: String, controller: Controller): Long {
        this.uri = uri
        this.controller = controller
        scrubbing = false
        return ++token
    }

    fun detach(token: Long) {
        if (token != this.token) return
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
            c.beginScrub()
        }
    }

    fun scrubTo(ms: Long) {
        val c = controller ?: return
        positionMs = ms
        c.scrubTo(ms)
    }

    fun end(ms: Long) {
        val c = controller ?: return
        positionMs = ms
        scrubbing = false
        c.endScrub(ms)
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
private val VIDEO_STRIP_GAP = 4.dp
private val VIDEO_PLAYHEAD_WIDTH = 2.dp
private const val FRAME_TILE_PX_W = 112
private const val FRAME_TILE_PX_H = 134
private const val NEIGHBOURS_EACH_SIDE = 8
private const val FRAME_STRIP_START_DELAY_MS = 700L
/** One retriever at a time across all viewer videos (open, decode, close never overlap). */
private val frameStripWorker = Dispatchers.IO.limitedParallelism(1)

/**
 * VIDEO-V2 (#961): the current video's filmstrip slot, expanded into one
 * rounded run of frame tiles that slides under a fixed playhead at the strip
 * centre. Neighbour items ride along on both sides; tapping one selects it.
 * Drag (and fling) seeks the video; the main view shows the real decoded frame.
 */
@Composable
internal fun ViewerVideoFrameStrip(
    items: List<MediaRecord>,
    currentIndex: Int,
    bridge: ViewerVideoScrubBridge,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    thumbnailPixels: Int = 144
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

    // Follow playback while not touched: poll the player on main at display-ish
    // cadence only while playing; paused video does no work.
    LaunchedEffect(media.uri, runWidthPx, duration) {
        if (duration <= 0L || runWidthPx <= 0f) return@LaunchedEffect
        offset.snapTo(VideoScrubMath.offsetForTime(latestBridge.livePositionMs(), runWidthPx, duration))
        while (true) {
            if (!dragging && !latestBridge.scrubbing) {
                val pos = latestBridge.livePositionMs()
                latestBridge.positionMs = pos
                offset.snapTo(VideoScrubMath.offsetForTime(pos, runWidthPx, duration))
            }
            delay(if (latestBridge.playing) 32L else 180L)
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
        .pointerInput(media.uri, runWidthPx, duration) {
            if (runWidthPx <= 0f || duration <= 0L) return@pointerInput
            val tracker = VelocityTracker()
            fun seekAt(px: Float) {
                val ms = VideoScrubMath.timeForOffset(px, runWidthPx, duration)
                latestBridge.scrubTo(ms)
                val tile = VideoScrubMath.tileUnderPlayhead(px, runWidthPx, count)
                if (lastTile >= 0 && tile != lastTile) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                lastTile = tile
            }
            detectHorizontalDragGestures(
                onDragStart = {
                    tracker.resetTracking()
                    dragging = true
                    lastTile = VideoScrubMath.tileUnderPlayhead(offset.value, runWidthPx, count)
                    scope.launch { offset.stop() }
                    latestBridge.begin()
                },
                onDragEnd = {
                    val velocity = -tracker.calculateVelocity().x
                    scope.launch {
                        offset.updateBounds(0f, runWidthPx)
                        if (kotlin.math.abs(velocity) > 300f) {
                            offset.animateDecay(velocity, exponentialDecay(frictionMultiplier = 1.2f)) {
                                seekAt(value)
                            }
                        }
                        val ms = VideoScrubMath.timeForOffset(offset.value, runWidthPx, duration)
                        dragging = false
                        latestBridge.end(ms)
                    }
                },
                onDragCancel = {
                    val ms = VideoScrubMath.timeForOffset(offset.value, runWidthPx, duration)
                    dragging = false
                    latestBridge.end(ms)
                }
            ) { change, dx ->
                tracker.addPosition(change.uptimeMillis, change.position)
                change.consume()
                val next = VideoScrubMath.clampOffset(offset.value - dx, runWidthPx)
                scope.launch { offset.snapTo(next) }
                seekAt(next)
            }
        }
    ) {
        val centrePx = constraints.maxWidth / 2f
        val itemPx = with(density) { VIDEO_STRIP_ITEM_WIDTH.toPx() }
        val gapPx = with(density) { VIDEO_STRIP_GAP.toPx() }
        // The expanded run: frame tiles side by side, one rounded object.
        Row(Modifier
            .offset { IntOffset((centrePx - offset.value).roundToInt(), 0) }
            .align(Alignment.BottomStart)
            .padding(bottom = 4.dp)
            .width(VIDEO_STRIP_TILE_WIDTH * count)
            .height(VIDEO_STRIP_TILE_HEIGHT)
            .clip(RoundedCornerShape(VIDEO_STRIP_RADIUS))
            .background(AtlasTokens.Colors.Viewer.FilmstripTrack)
            .border(AtlasTokens.Sphere.Halo, AtlasTokens.Colors.Viewer.FilmstripRing,
                RoundedCornerShape(VIDEO_STRIP_RADIUS))
            .testTag("atlas-video-frame-run")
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
        // Neighbours ride along with the run, at the normal strip spacing.
        for (k in 1..NEIGHBOURS_EACH_SIDE) {
            for (side in intArrayOf(-1, 1)) {
                val index = currentIndex + side * k
                if (index !in items.indices) continue
                val neighbour = items[index]
                Box(Modifier
                    .offset {
                        val runLeft = centrePx - offset.value
                        val x = if (side < 0) runLeft - gapPx - k * itemPx + (itemPx - tileWidthPx) / 2f
                            else runLeft + runWidthPx + gapPx + (k - 1) * itemPx + (itemPx - tileWidthPx) / 2f
                        IntOffset(x.roundToInt(), 0)
                    }
                    .align(Alignment.BottomStart)
                    .padding(bottom = 4.dp)
                    .size(VIDEO_STRIP_TILE_WIDTH, VIDEO_STRIP_TILE_HEIGHT)
                    .clip(RoundedCornerShape(VIDEO_STRIP_RADIUS))
                    .background(AtlasTokens.Colors.Viewer.FilmstripTrack)
                    // TalkBack keeps using the (invisible) filmstrip tiles
                    // under this layer, so these touch twins stay silent.
                    .testTag("atlas-video-strip-neighbour-$index")
                    .clearAndSetSemantics {}
                    .clickable(role = Role.Button) { onSelect(index) }
                ) {
                    StripCachedPreview(neighbour, Modifier.fillMaxSize(), thumbnailPixels,
                        decodeIfMissing = true)
                    if (neighbour.isVideo) androidx.compose.material3.Icon(
                        androidx.compose.material.icons.Icons.Filled.PlayArrow, null,
                        Modifier.align(Alignment.Center).size(14.dp), tint = Color.White)
                }
            }
        }
        // Fixed playhead: white line through the run with the lapis sphere above.
        Box(Modifier.align(Alignment.TopCenter)
            .padding(top = 2.dp)
            .size(AtlasTokens.Sphere.Filmstrip)
            .clip(CircleShape)
            .background(AtlasTokens.Colors.Viewer.FilmstripSphere)
            .testTag("atlas-video-playhead-sphere"))
        Box(Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 0.dp)
            .width(VIDEO_PLAYHEAD_WIDTH)
            .height(VIDEO_STRIP_TILE_HEIGHT + 8.dp)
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
 * VIDEO-V2/V3 (#961): the video row when the filmstrip is the scrubber. Save
 * frame sits on the left (Samsung's place, left above the play control); the
 * compact play pill "▶ 0:08 / 0:22" sits in the centre. White on the viewer
 * scrim; no bars, labels or markers beyond these.
 */
@Composable
internal fun ViewerVideoCompactRow(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onTogglePlay: () -> Unit,
    onSaveFrame: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    // In a narrow landscape band, play/pause stays a full 48 dp target. The
    // save-frame control and the timecode yield space before they can overlap.
    BoxWithConstraints(modifier.height(VIDEO_ROW_TARGET).testTag("atlas-video-controls")) {
        val showSaveFrame = onSaveFrame != null && maxWidth >= 96.dp
        val showTimecode = maxWidth >= 156.dp && onSaveFrame == null
        if (showSaveFrame) androidx.compose.material3.IconButton(
            onClick = onSaveFrame!!,
            enabled = enabled,
            modifier = Modifier.align(Alignment.CenterStart)
                .size(VIDEO_ROW_TARGET)
                .clip(CircleShape)
                .background(AtlasTokens.Colors.Viewer.Scrim)
                .testTag("atlas-video-save-frame")
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Outlined.AddPhotoAlternate,
                "Save frame as photo", tint = Color.White)
        }
        Row(Modifier.align(if (showSaveFrame) Alignment.CenterEnd else Alignment.CenterStart)
            .height(VIDEO_ROW_TARGET)
            .clip(RoundedCornerShape(VIDEO_PILL_RADIUS))
            .background(AtlasTokens.Colors.Viewer.Scrim)
            .then(if (showTimecode) Modifier.padding(end = 16.dp) else Modifier)
            .testTag("atlas-video-play-pill"),
            verticalAlignment = Alignment.CenterVertically) {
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
            if (showTimecode) androidx.compose.material3.Text(
                "${viewerVideoTimecode(positionMs)} / ${viewerVideoTimecode(durationMs)}",
                color = Color.White,
                fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.testTag("atlas-video-time"))
        }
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
