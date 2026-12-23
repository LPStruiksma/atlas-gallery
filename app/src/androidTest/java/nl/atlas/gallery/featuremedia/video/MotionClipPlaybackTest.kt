package nl.atlas.gallery.featuremedia.video

import android.graphics.Bitmap
import android.net.Uri
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.featuremedia.MotionVideoRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionClipPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun playsAppendedMp4ThroughContentUri() {
        val file = newPhoto()
        try {
            val still = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(still.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            still.recycle()
            val offset = file.length()
            val length = instrumentation.context.assets.open("video/synthetic-hevc-1080p-10fps-5s.mp4").use { clip ->
                FileOutputStream(file, true).use { clip.copyTo(it) }
            }
            play(photoUri(file), MotionVideoRange(offset, length))
        } finally {
            file.delete()
        }
    }

    @Test fun missingPhotoRetainsProviderFailureInPlayerError() {
        val file = newPhoto()
        val uri = photoUri(file)
        check(file.delete())
        val error = assertThrows(PlaybackException::class.java) {
            play(uri, MotionVideoRange(32, 128))
        }
        if (generateSequence<Throwable>(error) { it.cause }.none { it is FileNotFoundException }) {
            throw error
        }
    }

    private fun newPhoto(): File {
        val directory = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        return File.createTempFile("motion-", ".jpg", directory)
    }

    private fun photoUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.diagnostics", file)

    private fun play(uri: Uri, range: MotionVideoRange) {
        val done = CountDownLatch(1)
        var failure: PlaybackException? = null
        var firstFrame: VideoSize? = null
        var duration = 0L
        var state = Player.STATE_IDLE
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var player: ExoPlayer
            scenario.onActivity { activity ->
                val surface = SurfaceView(activity)
                activity.setContentView(surface)
                player = ExoPlayer.Builder(activity).build()
                player.setVideoSurfaceView(surface)
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        if (firstFrame == null) firstFrame = player.videoSize
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        state = playbackState
                        if (state == Player.STATE_ENDED) {
                            duration = player.duration
                            done.countDown()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        failure = error
                        done.countDown()
                    }
                })
                val source = ProgressiveMediaSource.Factory(MotionClipDataSource.Factory(context, uri, range))
                player.setMediaSource(source.createMediaSource(MediaItem.fromUri(uri)))
                player.prepare()
                player.play()
            }
            try {
                val completed = done.await(30, TimeUnit.SECONDS)
                failure?.let { throw it }
                assertTrue("Playback timed out in state $state for $uri at $range", completed)
                assertEquals(Player.STATE_ENDED, state)
                assertEquals(5000.0, duration.toDouble(), 100.0)
                assertEquals(1920, firstFrame?.width)
                assertEquals(1080, firstFrame?.height)
            } finally {
                instrumentation.runOnMainSync { player.release() }
            }
        }
    }
}
