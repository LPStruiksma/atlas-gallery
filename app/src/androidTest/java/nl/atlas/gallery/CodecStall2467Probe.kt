package nl.atlas.gallery

import android.graphics.ImageFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/** #2467, throwaway: make test clips until the encoder stops, then write down what its process is doing. */
@RunWith(AndroidJUnit4::class)
class CodecStall2467Probe {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = instrumentation.targetContext.cacheDir

    private fun say(text: String) = text.lineSequence().forEach { Log.i("ATLAS_CODEC2467", it.take(900)) }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun codecPid() = shell("pidof media.swcodec").trim().ifEmpty {
        shell("ps -A").lineSequence().firstOrNull { "swcodec" in it }?.trim()?.split(Regex("\\s+"))?.getOrNull(1).orEmpty()
    }

    /** True when the encoder took [frames] frames; false when it gave no input buffer for [limitMs]. */
    private fun encodes(frames: Int, limitMs: Long): Boolean {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 128, 96)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 12)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val info = MediaCodec.BufferInfo()
        fun drain() {
            while (true) {
                val out = encoder.dequeueOutputBuffer(info, 0L)
                if (out >= 0) encoder.releaseOutputBuffer(out, false)
                else if (out == MediaCodec.INFO_TRY_AGAIN_LATER) return
            }
        }
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        var stalled = false
        for (frame in 0 until frames) {
            val since = SystemClock.elapsedRealtime()
            var slot = encoder.dequeueInputBuffer(20_000L)
            while (slot < 0 && SystemClock.elapsedRealtime() - since < limitMs) { drain(); slot = encoder.dequeueInputBuffer(20_000L) }
            if (slot < 0) { say("STALL at frame $frame after ${SystemClock.elapsedRealtime() - since} ms"); stalled = true; break }
            encoder.queueInputBuffer(slot, 0, 128 * 96 * 3 / 2, frame * 1_000_000L / 12, 0)
            drain()
        }
        if (stalled) record()
        val closing = Thread { runCatching { encoder.stop() }; runCatching { encoder.release() } }
        closing.start(); closing.join(5_000L)
        return !stalled
    }

    /** The codec service, this process and the media server, each with every thread's native stack. */
    private fun record() {
        val log = shell("logcat -d -v threadtime -t 600")
        val pid = codecPid()
        val own = android.os.Process.myPid().toString()
        val server = shell("pidof mediaserver").trim()
        say("RECORD codec=$pid own=$own mediaserver=$server uptime=${shell("cat /proc/uptime").trim()}")
        for ((name, of) in listOf("codec" to pid, "own" to own, "mediaserver" to server))
            say("$name files=${shell("su 0 ls /proc/$of/fd").lines().size} threads=${shell("su 0 ls /proc/$of/task").lines().size}")
        say("TOP\n" + shell("top -H -b -n 1 -m 15"))
        say("LOG\n$log")
        repeat(2) { round ->
            for ((name, of) in listOf("codec" to pid, "own" to own, "mediaserver" to server))
                say("STACKS ${round + 1} $name\n" + shell("su 0 debuggerd -b $of"))
            SystemClock.sleep(3_000L)
        }
        say("another process's encoder: " + shell("screenrecord --time-limit 2 --size 320x240 /data/local/tmp/c2467.mp4") +
            shell("ls -la /data/local/tmp/c2467.mp4"))
        say("END RECORD")
    }

    private fun run(minutes: Int, name: String, between: (Int) -> Unit) {
        val until = SystemClock.elapsedRealtime() + minutes * 60_000L
        var clips = 0
        var stalls = 0
        say("START $name pid=${codecPid()} id=${shell("su 0 id").trim()}")
        while (SystemClock.elapsedRealtime() < until && stalls < 3) {
            clips++
            if (!encodes(48, 12_000L)) {
                stalls++
                say("$name stall $stalls after $clips clips; a fresh encoder works: ${encodes(48, 6_000L)}")
                say("kill: " + shell("su 0 kill -9 ${codecPid()}"))
                SystemClock.sleep(4_000L)
                say("new pid=${codecPid()}; an encoder works after the restart: ${runCatching { encodes(48, 6_000L) }}")
            }
            between(clips)
        }
        say("DONE $name clips=$clips stalls=$stalls")
    }

    @Test fun clipsOnly() = run(6, "clipsOnly") {}

    /** As in the suite: the clip is also read for its thumbnail and played. */
    @Test fun clipsReadAndPlayed() {
        val clip = File(dir, "codec2467.mp4")
        ViewerVideoChromeJourneyTest().encodeSolidColourVideo(clip)
        run(6, "clipsReadAndPlayed") { n ->
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(clip.path)
                repeat(3) { reader.getFrameAtTime(it * 1_000_000L) }
            }
            if (n % 4 == 0) ImageReader.newInstance(128, 96, ImageFormat.PRIVATE, 3).use { screen ->
                val player = MediaPlayer()
                try {
                    player.setDataSource(clip.path)
                    player.setSurface(screen.surface)
                    player.prepare()
                    player.start()
                    SystemClock.sleep(250L)
                    player.seekTo(1_500)
                    SystemClock.sleep(100L)
                } finally { player.release() }
            }
        }
    }
}
