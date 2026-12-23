package nl.atlas.gallery

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

/*
 * VIDEO-1 (#580): how fast a video plays. The nine choices, their names in the
 * phone's own number style, which video a choice belongs to, and the one place
 * that tells Media3.
 */

/** In reading order: slower, around normal, faster. */
internal val VIEWER_VIDEO_SPEEDS = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
internal const val VIEWER_VIDEO_NORMAL = 1f
/** Always exactly this, whatever speed was chosen. */
internal const val VIEWER_VIDEO_HOLD_SPEED = 2f

private fun number(speed: Float, locale: Locale) =
    DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).format(speed.toDouble())

/** "0.25×", or "0,25×" on a Dutch phone. */
internal fun viewerSpeedLabel(speed: Float, locale: Locale = Locale.getDefault(Locale.Category.FORMAT)): String =
    "${number(speed, locale)}×"

/** What TalkBack says once: "2 times". */
internal fun viewerSpeedSpoken(speed: Float, locale: Locale = Locale.getDefault(Locale.Category.FORMAT)): String =
    "${number(speed, locale)} times"

/** The same as the state of a button: 1× also says that it is the ordinary speed. */
internal fun viewerSpeedState(speed: Float, locale: Locale = Locale.getDefault(Locale.Category.FORMAT)): String =
    viewerSpeedSpoken(speed, locale) + if (speed == VIEWER_VIDEO_NORMAL) ", normal speed" else ""

/**
 * The chosen speed and the one video it belongs to. [stored] lives outside the
 * viewer's item list, so it survives a rotation; it holds a hash of the address
 * and the speed in percent, never the private address itself.
 */
internal class ViewerSpeedMemory(private val stored: MutableState<Long>) {
    fun of(uri: String): Float = (stored.value and 0xffffffffL).takeIf { it > 0L && stored.value ushr 32 == key(uri) }
        ?.let { it / 100f } ?: VIEWER_VIDEO_NORMAL

    fun choose(uri: String, speed: Float) {
        stored.value = if (speed == VIEWER_VIDEO_NORMAL) NONE else (key(uri) shl 32) or (speed * 100f).roundToInt().toLong()
    }

    /** Another item is on screen: the next look at any video starts at 1×. */
    fun keepOnly(uri: String) { if (stored.value ushr 32 != key(uri)) stored.value = NONE }

    private fun key(uri: String) = uri.hashCode().toLong() and 0xffffffffL

    companion object { const val NONE = 0L }
}

/** The bound player, as far as the speed, the seeks and the hold need it. Main thread only. */
internal interface ViewerVideoPort {
    /** Set to play and not at the end, stopped by an error or waiting for the sound. */
    val playing: Boolean
    val positionMs: Long
    /** 0 while unknown. */
    val durationMs: Long
    /** The picture as it is shown, turned and with square pixels; zero while unknown. */
    val pictureSize: IntSize
    fun setSpeed(speed: Float)
    /** Play or pause stays as it was. */
    fun seekTo(positionMs: Long)
    fun release()
}

/**
 * [ViewerVideoPort] on Media3. [isOwner] is false as soon as the shared player
 * belongs to another page, so a late call never reaches the next video.
 * [onStopped] runs for the end of the video, a pause from anywhere (headphones
 * out, the app leaving), sound taken by another app, and an error.
 */
internal class ViewerExoVideoPort(
    private val player: ExoPlayer,
    private val isOwner: () -> Boolean,
    private val onStopped: () -> Unit
) : ViewerVideoPort {
    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = check()
        override fun onPlaybackStateChanged(playbackState: Int) = check()
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = check()
        override fun onPlayerError(error: PlaybackException) = check()
        private fun check() { if (isOwner() && !playing) onStopped() }
    }

    init { player.addListener(listener) }

    override val playing: Boolean get() = isOwner() && player.playWhenReady &&
        player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE &&
        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
    override val positionMs: Long get() = if (isOwner()) player.currentPosition.coerceAtLeast(0L) else 0L
    override val durationMs: Long get() = if (isOwner()) player.duration.coerceAtLeast(0L) else 0L
    override val pictureSize: IntSize get() {
        val size = player.videoSize
        if (!isOwner() || size.width <= 0 || size.height <= 0) return IntSize.Zero
        return IntSize((size.width * size.pixelWidthHeightRatio).roundToInt().coerceAtLeast(1), size.height)
    }

    override fun setSpeed(speed: Float) {
        // Pitch 1: voices keep their height at every speed.
        if (isOwner()) player.playbackParameters = PlaybackParameters(speed, 1f)
    }

    override fun seekTo(positionMs: Long) {
        if (!isOwner()) return
        // A finished video reads as stopped; going back in it must not start it.
        if (player.playbackState == Player.STATE_ENDED) player.pause()
        val end = player.duration
        // The very last millisecond still shows a frame.
        player.seekTo(if (end > 0L) positionMs.coerceIn(0L, end - 1L) else positionMs.coerceAtLeast(0L))
    }

    override fun release() { player.removeListener(listener) }
}

/** Null: Media3's own player. A JVM test puts one here that it can steer. */
internal val LocalViewerExoPlayerFactory =
    staticCompositionLocalOf<((android.content.Context) -> ExoPlayer)?> { null }
