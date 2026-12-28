package nl.atlas.gallery

import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.SystemClock
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * SPEED-TEST-4 (#2156) `video_first_frame`: one video opened the way the
 * viewer opens it (an ExoPlayer, its media item, prepare, paused), drawn onto
 * an offscreen surface, timed from the media item to the first rendered frame.
 * Muted and without audio focus, so music the owner plays is not interrupted.
 * Main thread (ExoPlayer's application looper). The player and surface are
 * released however the round ends.
 */
internal object VideoFirstFrame {
    data class Times(val firstFrameMs: Double, val readyMs: Double?)

    suspend fun open(context: Context, uri: String): Times = suspendCancellableCoroutine { cont ->
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        val player = ExoPlayer.Builder(context.applicationContext).build()
        var released = false
        fun release() {
            if (released) return
            released = true
            player.release()
            surface.release()
            texture.release()
        }
        cont.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { release() } }
        val t0 = SystemClock.elapsedRealtimeNanos()
        var readyMs: Double? = null
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && readyMs == null) readyMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            }
            override fun onRenderedFirstFrame() {
                val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
                release()
                if (cont.isActive) cont.resume(Times(ms, readyMs))
            }
            override fun onPlayerError(error: PlaybackException) {
                release()
                if (cont.isActive) cont.resumeWithException(error)
            }
        })
        player.volume = 0f
        player.setVideoSurface(surface)
        player.playWhenReady = false
        player.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
        player.prepare()
    }
}
