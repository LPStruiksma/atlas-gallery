package nl.atlas.gallery

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import java.lang.reflect.Proxy

/**
 * An [ExoPlayer] a JVM test can steer: it plays nothing and has no clock of its
 * own, but it keeps the play state, position, speed and listeners the viewer
 * uses, and [log] holds every change in order. It reports a first frame only when
 * [picture] says so, so the poster stays and a render shows a picture where a phone
 * shows the video.
 */
internal class FakeViewerPlayer(var durationMs: Long, private val size: VideoSize = VideoSize.UNKNOWN) {
    private val listeners = LinkedHashSet<Player.Listener>()
    val log = mutableListOf<String>()
    var uri: String? = null; private set
    var position = 0L
    var state = Player.STATE_IDLE; private set
    var suppressed = Player.PLAYBACK_SUPPRESSION_REASON_NONE; private set
    var playWhenReady = false; private set
    var speed: PlaybackParameters = PlaybackParameters.DEFAULT; private set
    var volume = 1f; private set
    /** The player asks for the sound itself, and then keeps it. */
    var takesFocus = true; private set

    private fun tell(what: Player.Listener.() -> Unit) = listeners.toList().forEach { it.what() }

    fun play(on: Boolean) {
        if (playWhenReady == on) return
        playWhenReady = on
        log += if (on) "play" else "pause"
        tell { onPlayWhenReadyChanged(on, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
    }
    /** The picture moves: Media3 says so apart from the wish to play. */
    fun running() = tell { onIsPlayingChanged(true) }
    /** The video reaches its end. */
    fun end() { position = durationMs; enter(Player.STATE_ENDED) }
    /** Another app takes the sound for a moment. */
    fun loseSound(lost: Boolean) {
        suppressed = if (lost) Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
            else Player.PLAYBACK_SUPPRESSION_REASON_NONE
        tell { onPlaybackSuppressionReasonChanged(suppressed) }
    }
    /** The first frame of [width] x [height] is on the surface. */
    fun picture(width: Int, height: Int) {
        tell { onVideoSizeChanged(VideoSize(width, height)) }
        tell { onRenderedFirstFrame() }
    }
    /** What the file holds, and whether the phone can decode it. */
    fun tracks(vararg kinds: Pair<String, Boolean>) = tell { onTracksChanged(Tracks(kinds.map { (mime, can) ->
        Tracks.Group(TrackGroup(Format.Builder().setSampleMimeType(mime).build()), false,
            intArrayOf(if (can) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(can)) })) }
    /** The player gives up. */
    fun fail(code: Int, cause: Throwable) {
        val error = ExoPlaybackException.createForSource(cause as? java.io.IOException ?: java.io.IOException(cause), code)
        enter(Player.STATE_IDLE)
        tell { onPlayerError(error) }
    }
    private fun enter(next: Int) {
        if (state == next) return
        state = next
        tell { onPlaybackStateChanged(next) }
    }
    private fun seek(to: Long) {
        position = to
        log += "seek $to"
        if (state == Player.STATE_ENDED && to < durationMs) enter(Player.STATE_READY)
    }

    val player: ExoPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args[0]
            "toString" -> "FakeViewerPlayer"
            "addListener" -> { if (args[0] is Player.Listener) listeners += args[0] as Player.Listener; null }
            "removeListener" -> { listeners.remove(args[0]); null }
            "getApplicationLooper" -> Looper.getMainLooper()
            "getPlayWhenReady" -> playWhenReady
            "setPlayWhenReady" -> { play(args[0] as Boolean); null }
            "play" -> { play(true); null }
            "pause" -> { play(false); null }
            "getPlaybackState" -> state
            "getPlaybackSuppressionReason" -> suppressed
            "isPlaying" -> playWhenReady && state == Player.STATE_READY && suppressed == 0
            "getCurrentPosition" -> position
            "getDuration" -> if (state == Player.STATE_IDLE) -1L else durationMs
            "seekTo" -> { seek(args.last() as Long); null }
            "setMediaItem" -> {
                uri = (args[0] as MediaItem).localConfiguration?.uri?.toString()
                position = args.getOrNull(1) as? Long ?: 0L
                log += "load $uri at ${speed.speed}x"
                null
            }
            "setMediaSource" -> {
                val item = (args[0] as MediaSource).mediaItem.localConfiguration
                uri = item?.uri?.toString()
                position = 0L
                log += "clip ${item?.tag} of $uri at ${speed.speed}x"
                null
            }
            "setVideoTextureView", "setVideoSurface" -> { log += "surface"; null }
            "clearVideoSurface" -> { log += "no surface"; null }
            "setVolume" -> { volume = args[0] as Float; null }
            "getVolume" -> volume
            "setAudioAttributes" -> { takesFocus = args[1] as Boolean; null }
            "prepare" -> { enter(Player.STATE_READY); null }
            "stop" -> { enter(Player.STATE_IDLE); null }
            "getPlaybackParameters" -> speed
            "setPlaybackParameters" -> { speed = args[0] as PlaybackParameters; log += "speed ${speed.speed} pitch ${speed.pitch}"; null }
            "getVideoSize" -> size
            "getCurrentTracks" -> Tracks.EMPTY
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        }
    } as ExoPlayer
}
