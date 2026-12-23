package nl.atlas.gallery

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import java.io.EOFException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuremedia.MotionPhotoDetectionResult
import nl.atlas.gallery.featuremedia.MotionPhotoLookup
import nl.atlas.gallery.featuremedia.MotionVideoRange
import nl.atlas.gallery.featuremedia.video.MotionClipDataSource

/*
 * MOTION-1 (#583): the clip inside a motion photo. A hold on the still plays it while
 * the finger is down; the round button at its lower right plays it once. Both end on
 * the same still. The clip is read from the photo's own file (MotionClipDataSource)
 * and shown by the viewer's one player, over the still, exactly where the still is.
 */

private const val LOG = "AtlasMotionPhoto"
/** The still has stood this long before its file is read: a quick swipe reads nothing (#580 settles alike). */
private const val LOOK_AFTER_MS = 180L
private const val ERROR_MS = 6_000L
/** Shapes this close are the same picture: a clip is rounded to whole blocks of 16 pixels. */
private const val SAME_SHAPE = .03f
/** Something fully transparent is not drawn, and a TextureView only gets its surface by being drawn. */
private const val UNSEEN = .01f
private val BUTTON = 48.dp
private val BUTTON_SHOWN = 40.dp
private val BUTTON_ICON = 22.dp
private val BUTTON_EDGE = 12.dp
private val WORDS_WIDTH = 420.dp

/** Null: the app's own, one for all viewers. A test puts one here that reads made-up files. */
internal val LocalViewerMotionLookup = staticCompositionLocalOf<MotionPhotoLookup?> { null }

private object SharedMotionLookup {
    @Volatile private var kept: MotionPhotoLookup? = null
    fun of(context: Context): MotionPhotoLookup = kept ?: synchronized(this) {
        kept ?: MotionPhotoLookup(context.applicationContext.contentResolver).also { kept = it }
    }
}

/** One viewer's motion photos: the one on screen, and the clip its player loads next. */
@Stable
internal class ViewerMotionSource {
    var onScreen by mutableStateOf<ViewerMotionPhoto?>(null)
        internal set
    /** Instead of the whole file; empty for a video. */
    private var next: Pair<String, MotionVideoRange>? = null

    fun set(uri: String, range: MotionVideoRange) { next = uri to range }

    /** Used once: the same uri asked for again without [set] is an ordinary video. */
    fun take(context: Context, uri: String): MediaSource? {
        val (of, range) = next ?: return null
        next = null
        if (of != uri) return null
        // A file on the phone does not get better by asking again: Media3's own retries kept a cut clip silent for 3 s.
        return ProgressiveMediaSource.Factory(MotionClipDataSource.Factory(context, Uri.parse(uri), range))
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
            .createMediaSource(MediaItem.Builder().setUri(uri).setTag(range).build())
    }
}

/** How far the clip covers the still, for tests: 1 from its first frames on. */
internal val ViewerMotionShownKey = SemanticsPropertyKey<Float>("AtlasViewerMotionShown")

/** What went wrong with a clip: plain words, and the player's own name for it. */
internal data class ViewerMotionFailure(val reason: String, val code: String)

/** Plain words for [error]; an unknown one speaks for itself, without the address or name of the photo at [uri]. */
internal fun viewerMotionFailure(error: Throwable, uri: String?): ViewerMotionFailure {
    val code = (error as? PlaybackException)?.errorCodeName ?: error.javaClass.simpleName
    val causes = generateSequence(error) { it.cause }.take(12).toList()
    val reason = when ((error as? PlaybackException)?.errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "The photo is no longer there."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Atlas is not allowed to read this photo."
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> "The clip in this photo is cut short."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "The clip in this photo is damaged."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
            "The clip in this photo is damaged or of an unknown kind."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "This phone can't show this kind of clip."
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "The picture in this clip is damaged."
        else -> if (causes.any { it is EOFException }) "The clip in this photo is cut short."
            else stripPrivateMediaUri(causes.last().message, uri) ?: code
    }
    return ViewerMotionFailure(reason, code)
}

/** A clip without a picture this phone can show. Media3 would go on with the sound alone and report nothing. */
private class NoPictureException(message: String) : Exception(message)

/**
 * The sound of a clip. Holding a photo is a glance and never ends what the user listens
 * to: while other audio plays, the clip is silent and asks for nothing. Else it has the
 * sound for as long as it plays. The player's own audio focus would keep it for good.
 */
internal class ViewerClipSound(context: Context, private val onLost: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
    }
    private var held: AudioFocusRequest? = null

    /** Whether the clip may be heard. Refused, as during a call, it plays silently too. */
    fun take(): Boolean {
        giveBack()
        if (audio.isMusicActive) return false
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper())).build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        held = request
        return true
    }

    fun giveBack() {
        held?.let(audio::abandonAudioFocusRequest)
        held = null
    }
}

/** The motion photo on screen. Main thread only. */
@Stable
internal class ViewerMotionPhoto(
    val uri: String,
    private val host: ViewerVideoPlayerHost<ExoPlayer>,
    private val source: ViewerMotionSource,
    context: Context
) {
    private val sound = ViewerClipSound(context) { stop() }
    /** Where the clip lies in the file; null for an ordinary photo, and until its file was read. */
    var range by mutableStateOf<MotionVideoRange?>(null)
        internal set
    /** This photo is on screen, at rest and not covered. */
    var ready by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    /** The first frame has come, so the clip can cover the still. */
    var pictured by mutableStateOf(false)
        private set
    var size by mutableStateOf(IntSize.Zero)
        private set
    /** Set from the first moment of a clip until its last frame has left the screen. */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var failure by mutableStateOf<ViewerMotionFailure?>(null)
        private set
    /** Counts the plays; each has a picture layer of its own. */
    var turn = 0
        private set
    private var token = 0L
    private var listener: Player.Listener? = null
    private var view: TextureView? = null
    /**
     * Where the clip's frames go, made before the clip is loaded: the decoder then starts on it.
     * Left to the view, the surface came after the decoder on a busy phone, and a decoder moved
     * to it a few frames late showed nothing at all, the whole clip long (emulator, API 35).
     */
    private var surface: Surface? = null
    /** The same place, until the view has it; from then on the view lets go of it. */
    private var frames: SurfaceTexture? = null

    val playable: Boolean get() = ready && range != null

    fun ready(now: Boolean) {
        ready = now
        if (!now) { stop(); failure = null }
    }

    fun toggle() { if (playing) stop() else play() }

    /** From the start, at its own speed, once. */
    fun play(): Boolean {
        val clip = range
        if (clip == null || !ready || playing) return false
        finish()
        failure = null
        source.set(uri, clip)
        val got = host.acquireAndLoad(uri, 0L, beforePrepare = { next, own ->
            turn++
            token = own
            pictured = false
            size = IntSize.Zero
            player = next
            SurfaceTexture(false).let { frames = it; surface = Surface(it).also(next::setVideoSurface) }
            playing = true
            listener = Heard(next, own).also(next::addListener)
        }, onForceDetach = ::gone) ?: return false
        // An error may have ended it already.
        if (playing && host.isOwner(got.token)) {
            got.player.volume = if (sound.take()) 1f else 0f
            got.player.play()
        }
        return playing
    }

    /** The still is back; the last frame may still fade, see [finish]. */
    fun stop() {
        if (!playing) return
        playing = false
        player?.pause()
        sound.giveBack()
        if (!pictured) finish()
    }

    /** The clip has left the screen: the player is free again. */
    fun finish() {
        playing = false
        if (token != 0L) host.detach(token, ::gone)
        player?.let(::gone)
    }

    /** Its page went away. */
    fun leave() {
        ready = false
        failure = null
        finish()
    }

    fun forgetFailure() { failure = null }

    /** The surface the clip is drawn on, as long as it is on screen. */
    fun show(on: TextureView) {
        if (view === on) return
        view = on
        val waiting = frames
        frames = null
        // A second view within one play brings its own.
        if (waiting != null) on.setSurfaceTexture(waiting) else player?.setVideoTextureView(on)
    }

    fun hide(off: TextureView) {
        if (view !== off) return
        player?.let(::letGo)
        view = null
    }

    /** The decoder leaves the surface first, then the surface goes. */
    private fun letGo(from: ExoPlayer) {
        view?.let(from::clearVideoTextureView)
        surface?.let { from.clearVideoSurface(it); it.release() }
        surface = null
        frames?.release()
        frames = null
    }

    /** The player belongs to another page, or the app left. */
    private fun gone(from: ExoPlayer) {
        listener?.let(from::removeListener)
        listener = null
        letGo(from)
        view = null
        sound.giveBack()
        token = 0L
        playing = false
        pictured = false
        player = null
    }

    private fun fail(error: Throwable) {
        val clip = range
        failure = viewerMotionFailure(error, uri).also {
            Log.w(LOG, "clip at ${clip?.offset}+${clip?.length} not played: ${it.reason} ${it.code}\n" +
                stripPrivateMediaUri(error.stackTraceToString(), uri))
        }
        finish()
    }

    private inner class Heard(private val from: ExoPlayer, private val own: Long) : Player.Listener {
        private val mine get() = token == own && host.isOwner(own) && playing

        override fun onRenderedFirstFrame() { if (mine) pictured = true }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (mine && videoSize.width > 0 && videoSize.height > 0) size = IntSize(
                (videoSize.width * videoSize.pixelWidthHeightRatio).roundToInt().coerceAtLeast(1), videoSize.height)
        }
        override fun onTracksChanged(tracks: Tracks) {
            if (mine && !tracks.isEmpty && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true))
                fail(NoPictureException(if (tracks.containsType(C.TRACK_TYPE_VIDEO))
                    "This phone can't show this kind of clip: ${kinds(tracks)}." else "The clip has no picture: ${kinds(tracks)}."))
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!mine || playbackState != Player.STATE_ENDED) return
            if (pictured) stop() else fail(NoPictureException("The clip ended before a picture came."))
        }
        /** Headphones out, or the app leaving. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (mine && !playWhenReady) stop() }
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (mine && playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) stop()
        }
        override fun onPlayerError(error: PlaybackException) { if (mine) fail(error) }

        private fun kinds(tracks: Tracks) = tracks.groups.flatMap { group ->
            (0 until group.length).map { group.getTrackFormat(it).sampleMimeType ?: "unnamed" } }.joinToString()
    }
}

/**
 * The motion photo of one page. Its file is read once the page [ready]s, off the main
 * thread; the answer is kept per photo and change, so coming back reads nothing.
 */
@Composable
internal fun rememberViewerMotionPhoto(
    media: MediaRecord, revision: Long, focused: Boolean, ready: Boolean,
    host: ViewerVideoPlayerHost<ExoPlayer>, source: ViewerMotionSource
): ViewerMotionPhoto {
    val context = LocalContext.current
    val lookup = LocalViewerMotionLookup.current ?: remember(context) { SharedMotionLookup.of(context) }
    // Another app may change the file while it is on screen.
    val motion = remember(media.uri, revision, media.generationModified, media.modifiedAtSeconds, focused, host) {
        ViewerMotionPhoto(media.uri, host, source, context.applicationContext) }
    DisposableEffect(motion) { onDispose { motion.leave() } }
    if (focused) SideEffect { source.onScreen = motion }
    LaunchedEffect(motion, ready, lookup) {
        motion.ready(ready && focused)
        if (!motion.ready || motion.range != null) return@LaunchedEffect
        delay(LOOK_AFTER_MS)
        // A photo from another app comes without a date of change: its answer may be another file's tomorrow.
        val dated = media.generationModified > 0L || media.modifiedAtSeconds > 0L
        val found = lookup.lookup(media.uri, "${media.uri}#$revision#${media.generationModified}".takeIf { dated },
            media.modifiedAtSeconds * 1_000L)
        when (found) {
            is MotionPhotoDetectionResult.Found -> motion.range = found.range
            MotionPhotoDetectionResult.NotFound -> Unit
            // No button for a clip nobody can point at; the reason is in the log.
            is MotionPhotoDetectionResult.Failure -> Log.w(LOG, "no clip read\n" +
                stripPrivateMediaUri(found.cause.stackTraceToString(), media.uri))
        }
    }
    // The first Back ends the clip, the next one closes the viewer.
    if (motion.playing) BackHandler { motion.stop() }
    return motion
}

/** TalkBack's way to the clip, also while the controls are hidden; the page leaves it out while zoomed. */
internal fun ViewerMotionPhoto.action(): CustomAccessibilityAction? =
    if (!playable) null else CustomAccessibilityAction(label) { toggle(); true }

private val ViewerMotionPhoto.label get() = if (playing) "Stop motion photo" else "Play motion photo"

/**
 * The viewer's press handler on a photo: tap, double-tap, and a hold that plays the
 * clip. A photo without a clip answers exactly as it did before there was a hold.
 */
internal suspend fun PointerInputScope.viewerPhotoPresses(
    /** Asked again at every touch: a library that changes brings another one, and this goes on. */
    photo: () -> ViewerMotionPhoto,
    /** Whole, at rest and no quick zoom in the making. */
    mayHold: () -> Boolean,
    /** The viewer's own drag and the pager stand down for the rest of this touch. */
    onClaimed: () -> Unit,
    onTap: () -> Unit,
    onDoubleTap: (Offset) -> Unit
) {
    val gestures = ViewerVideoGestures(viewConfiguration.doubleTapTimeoutMillis,
        viewConfiguration.doubleTapMinTimeMillis, viewConfiguration.longPressTimeoutMillis,
        viewConfiguration.touchSlop, Float.POSITIVE_INFINITY,
        { ViewerVideoZones(0f, 0f, size.width.toFloat(), size.height.toFloat(), sides = 0f) }, slowTaps = true) {
        ViewerVideoMoment(item = photo().uri, settled = true, enabled = true,
            holdable = photo().playable && mayHold(), seekable = false, marked = false)
    }
    // Pinch and zoomed pan have a loop of their own. Here a drag only ends a clip that
    // the button started: sideways the pager goes on with it, up or down that was all.
    val pan = object : ViewerPressPan {
        private var from = Offset.Zero
        private var taken = false
        override val takesDrag get() = photo().playing
        override fun down(place: Offset) { from = place; taken = false }
        override fun pinched() = photo().stop()
        override fun move(event: PointerEvent, pinched: Boolean) {
            if (pinched) return
            if (photo().playing) {
                photo().stop()
                val by = event.changes.first().position - from
                taken = abs(by.y) > abs(by.x)
                if (taken) onClaimed()
            }
            if (taken) event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
        override fun lifted(pinched: Boolean) = Unit
    }
    try {
        viewerPresses(gestures, pan) { touch, place ->
            when (touch) {
                ViewerVideoTouch.TAP -> onTap()
                ViewerVideoTouch.ZOOM -> { photo().stop(); onDoubleTap(place) }
                ViewerVideoTouch.HOLD -> { photo().play(); onClaimed() }
                ViewerVideoTouch.RELEASE -> photo().stop()
                ViewerVideoTouch.NONE, ViewerVideoTouch.BACK, ViewerVideoTouch.FORWARD -> Unit
            }
        }
    } finally {
        if (gestures.interrupt() == ViewerVideoTouch.RELEASE) photo().stop()
    }
}

/**
 * Where a clip of size [clip] plays in a page of [width] x [height] px: exactly on the
 * still, which is fitted whole in the page. A clip of another shape is fitted in the
 * still's place, so nothing around it moves when it starts or ends.
 */
internal fun viewerClipFrame(width: Float, height: Float, still: IntSize, clip: IntSize): Rect {
    if (!(width > 0f) || !(height > 0f)) return Rect.Zero
    fun fitted(size: IntSize, room: Rect): Rect {
        if (size.width <= 0 || size.height <= 0) return room
        val scale = minOf(room.width / size.width, room.height / size.height)
        return Rect(room.center - Offset(size.width * scale / 2f, size.height * scale / 2f),
            Size(size.width * scale, size.height * scale))
    }
    val place = fitted(still, Rect(0f, 0f, width, height))
    if (clip.width <= 0 || clip.height <= 0) return place
    val shape = (clip.width.toFloat() / clip.height) / (place.width / place.height)
    return if (abs(shape - 1f) <= SAME_SHAPE) place else fitted(clip, place)
}

/** The clip over the still, inside the photo's own layer: it goes wherever the photo goes. */
@Composable
internal fun ViewerMotionClip(motion: ViewerMotionPhoto, still: IntSize) {
    if (motion.player == null) return
    val context = LocalContext.current
    val disabled = LocalViewerAnimationsDisabled.current
    key(motion.turn) {
        val shown = remember { Animatable(UNSEEN) }
        LaunchedEffect(motion.playing, motion.pictured) {
            val cut = disabled(context)
            if (motion.playing && motion.pictured) shown.animateTo(1f, AtlasMotion.orCut(AtlasMotion.quickIn(), cut))
            else if (!motion.playing) {
                shown.animateTo(UNSEEN, AtlasMotion.orCut(AtlasMotion.quickOut(), cut))
                motion.finish()
            }
        }
        AndroidView(
            factory = { TextureView(it).apply {
                isOpaque = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            } },
            update = motion::show,
            onRelease = motion::hide,
            modifier = Modifier.fillMaxSize().layout { measurable, room ->
                val at = viewerClipFrame(room.maxWidth.toFloat(), room.maxHeight.toFloat(), still, motion.size)
                val left = at.left.roundToInt(); val top = at.top.roundToInt()
                val placeable = measurable.measure(Constraints.fixed(
                    (at.right.roundToInt() - left).coerceAtLeast(1), (at.bottom.roundToInt() - top).coerceAtLeast(1)))
                layout(room.maxWidth, room.maxHeight) { placeable.place(left, top) }
            }.graphicsLayer { alpha = shown.value }.testTag("atlas-motion-clip")
                .clearAndSetSemantics { this[ViewerMotionShownKey] = shown.value })
    }
}

/**
 * The button at the lower right, 12 dp above the strip. With the sheet open it stands in
 * the photo's own corner; on the way there it follows the sheet.
 */
@Composable
internal fun ViewerMotionButton(
    motion: ViewerMotionPhoto,
    /** With the controls, and never on a zoomed photo: there the button would do nothing. */
    visible: Boolean,
    still: IntSize,
    /** Height of strip and slab above the safe edge. */
    bottomControls: Dp,
    /** 0 without the sheet, 1 with the sheet open. */
    sheet: () -> Float,
    pose: (Size) -> ViewerPinchExitPose
) {
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val cut = LocalViewerAnimationsDisabled.current(LocalContext.current)
    AnimatedVisibility(visible && motion.playable, Modifier.fillMaxSize().layout { measurable, room ->
        val button = measurable.measure(Constraints())
        val width = room.maxWidth.toFloat(); val height = room.maxHeight.toFloat()
        val at = pose(Size(width, height))
        val photo = viewerClipFrame(width, height, still, IntSize.Zero)
        val x = width / 2f + (photo.right - width / 2f) * at.scale + at.x
        val y = height / 2f + (photo.bottom - height / 2f) * at.scale + at.y
        val open = sheet().coerceIn(0f, 1f)
        fun mix(a: Float, b: Float) = a + (b - a) * open - BUTTON_EDGE.toPx()
        layout(room.maxWidth, room.maxHeight) {
            button.place((mix(width - safe.getRight(this@layout, direction), x) - button.width).roundToInt(),
                (mix(height - safe.getBottom(this@layout) - bottomControls.toPx(), y) - button.height).roundToInt())
        }
    }, enter = fadeIn(AtlasMotion.orCut(AtlasMotion.quickIn(), cut)),
        exit = fadeOut(AtlasMotion.orCut(AtlasMotion.quickOut(), cut))) { MotionButton(motion) }
}

/** Where a gesture tip stands when the button is on screen. */
@Composable
internal fun Modifier.aboveMotionButton(bottomControls: Dp): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        .padding(bottom = bottomControls + BUTTON_EDGE + BUTTON + 8.dp)

/**
 * The words when a clip could not be played, over everything else in the viewer. They
 * stand above the button; where they do not fit there under the top row (large text on
 * a phone on its side) beside it. Over the sheet they stand at the bottom of the window.
 */
@Composable
internal fun ViewerMotionWords(motion: ViewerMotionPhoto?, bottomControls: Dp, overSheet: Boolean) {
    val failure = motion?.failure ?: return
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val patience = LocalAccessibilityManager.current
    LaunchedEffect(failure) {
        delay(patience?.calculateRecommendedTimeoutMillis(ERROR_MS, containsText = true) ?: ERROR_MS)
        motion.forgetFailure()
    }
    MotionFailure(failure, Modifier.fillMaxSize().layout { words, room ->
        val edge = BUTTON_EDGE.toPx()
        val beside = BUTTON.toPx() + 8.dp.toPx()
        val top = safe.getTop(this).toFloat()
        val left = safe.getLeft(this, direction) + edge
        val right = room.maxWidth - safe.getRight(this, direction) - edge
        val bottom = room.maxHeight - safe.getBottom(this) - edge - if (overSheet) 0f else bottomControls.toPx()
        val wide = (right - left).coerceIn(0f, WORDS_WIDTH.toPx()).roundToInt()
        val above = !overSheet &&
            words.minIntrinsicHeight(wide) <= bottom - beside - (top + VIEWER_TOP_ROW.toPx())
        // Beside the button also means beside Back and Details, which stay in reach.
        val aside = if (above || overSheet) 0f else beside
        val low = if (above) bottom - beside else bottom
        val text = words.measure(Constraints(
            maxWidth = if (above) wide else (right - left - 2 * aside).roundToInt().coerceAtLeast(0),
            maxHeight = (low - top).roundToInt().coerceAtLeast(0)))
        layout(room.maxWidth, room.maxHeight) {
            text.place(((left + right - text.width) / 2f).roundToInt(), (low - text.height).roundToInt())
        }
    })
}

@Composable
private fun MotionButton(motion: ViewerMotionPhoto) {
    Box(Modifier.size(BUTTON).testTag("atlas-motion-button").clip(CircleShape)
        .clickable(role = Role.Button, onClick = motion::toggle)
        .semantics { contentDescription = motion.label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(BUTTON_SHOWN).background(AtlasTokens.Colors.Viewer.ActionPill, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(if (motion.playing) Icons.Filled.Stop else Icons.Outlined.SlowMotionVideo, null,
                Modifier.size(BUTTON_ICON), tint = AtlasTokens.Colors.Dark.OnBrand)
        }
    }
}

@Composable
private fun MotionFailure(failure: ViewerMotionFailure, modifier: Modifier) {
    Column(modifier
        .background(AtlasTokens.Colors.Viewer.MediaTrack, RoundedCornerShape(AtlasTokens.Radii.Slab))
        .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
        .testTag("atlas-motion-failure"), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Motion photo can't be played", style = MaterialTheme.typography.titleSmall,
            color = AtlasTokens.Colors.Dark.Ink, textAlign = TextAlign.Center)
        Text(failure.reason, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium,
            color = AtlasTokens.Colors.Dark.Ink, textAlign = TextAlign.Center)
        // The raw code is one long word; it may break after an underscore only.
        Text(failure.code.replace("_", "_\u200B"), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall,
            color = AtlasTokens.Colors.Dark.InkSecondary, textAlign = TextAlign.Center)
    }
}
