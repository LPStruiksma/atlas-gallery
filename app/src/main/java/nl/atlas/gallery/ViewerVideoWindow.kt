package nl.atlas.gallery

import android.content.Context
import android.graphics.PixelFormat
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * FLOW-6 (#1938): the first video player in a window must not blank the screen.
 *
 * The viewer plays video through Media3's PlayerView, whose picture is a
 * SurfaceView. When the first SurfaceView attaches to a window, Android's
 * ViewRootImpl asks for transparent regions and, if the window's pixel format
 * has no alpha, switches it to TRANSLUCENT and relayouts the window. That
 * relayout presented one black frame between the still poster and the
 * player's poster (hosted emulator, +1215 ms and +1219 ms on #1939), with the
 * poster composition itself kept intact. Keeping the same poster painter
 * across the mount (#1939, movableContentOf) did not remove it.
 *
 * Giving the window that format before any player mounts makes the switch a
 * no-op, so mounting the player is an ordinary frame. Visually nothing else
 * changes: Atlas draws an opaque page ground, and the window becomes
 * translucent anyway at the first video. It is never set back: Android also
 * keeps the format after the SurfaceView leaves, and restoring it would put
 * the relayout back at the next video.
 */
internal fun viewerVideoWindowFormat(current: Int): Int =
    if (pixelFormatHasAlpha(current)) current else PixelFormat.TRANSLUCENT

/**
 * The player of the viewer's videos. #2696: it does not ask the screen for the video's own rate. Android gives
 * the app that asks one rate for everything it draws, so while a video of 30 pictures a second played, the swipe
 * to the next photo, the seek bar and the controls had 30 a second too, except under a finger.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun viewerVideoPlayer(appContext: Context): ExoPlayer = ExoPlayer.Builder(appContext)
    .setAudioAttributes(AudioAttributes.DEFAULT, true)
    .setHandleAudioBecomingNoisy(true)
    .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
    .build()

/** Same list as android.graphics.PixelFormat.formatHasAlpha, kept pure for JVM tests. */
internal fun pixelFormatHasAlpha(format: Int): Boolean = when (format) {
    PixelFormat.TRANSLUCENT, PixelFormat.TRANSPARENT, PixelFormat.RGBA_8888,
    @Suppress("DEPRECATION") PixelFormat.RGBA_4444,
    @Suppress("DEPRECATION") PixelFormat.RGBA_5551,
    PixelFormat.RGBA_F16, PixelFormat.RGBA_1010102 -> true
    else -> false
}

/** Prepares [window] for a video surface; true when its format changed. */
internal fun prepareViewerVideoWindow(window: Window): Boolean {
    val current = window.attributes.format
    val wanted = viewerVideoWindowFormat(current)
    if (wanted == current) return false
    window.setFormat(wanted)
    return true
}

/**
 * Viewer-scoped backstop for hosts that did not prepare their window at
 * creation (MainActivity does, in onCreate, so this is a no-op there):
 * applied when the viewer opens, well before a video page settles and mounts
 * its player 180 ms later.
 */
@Composable
internal fun ViewerVideoWindowFormat() {
    val window = LocalView.current.context.viewerHostActivity()?.window ?: return
    DisposableEffect(window) {
        prepareViewerVideoWindow(window)
        onDispose { }
    }
}
