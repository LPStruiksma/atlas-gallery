package nl.atlas.gallery

import android.graphics.ImageFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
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
    private fun encodes(frames: Int, limitMs: Long, keep: Boolean = true): Boolean {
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
        if (stalled && keep) record()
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
        val vendor = shell("ps -A -o PID,NAME").lineSequence().firstOrNull { "media.c2" in it }?.trim()?.substringBefore(' ').orEmpty()
        say("vendor codec=$vendor " + shell("ps -A -o PID,NAME").lineSequence().filter { "c2" in it || "codec" in it }.joinToString())
        for ((name, of) in listOf("codec" to pid, "own" to own, "mediaserver" to server, "vendor" to vendor))
            say("$name files=${shell("su 0 ls /proc/$of/fd").lines().size} threads=${shell("su 0 ls /proc/$of/task").lines().size}")
        say("TOP\n" + shell("top -H -b -n 1 -m 15"))
        say("LOG\n$log")
        repeat(2) { round ->
            for ((name, of) in listOf("own" to own, "vendor" to vendor, "codec" to pid, "mediaserver" to server))
                say("STACKS ${round + 1} $name\n" + shell("su 0 debuggerd -b $of"))
            SystemClock.sleep(3_000L)
        }
        say("another process's encoder: " + shell("screenrecord --time-limit 2 --size 320x240 /data/local/tmp/c2467.mp4") +
            shell("ls -la /data/local/tmp/c2467.mp4"))
        say("END RECORD")
    }

    /** Gives its frames away as they come, as a view does. */
    private class Screen : AutoCloseable {
        private val thread = HandlerThread("screen2467").apply { start() }
        private val reader = ImageReader.newInstance(128, 96, ImageFormat.PRIVATE, 4).apply {
            setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, Handler(thread.looper))
        }
        val surface: Surface get() = reader.surface
        override fun close() { reader.close(); thread.quitSafely() }
    }

    private val at = AtomicReference("")

    /** One decoder that starts on one surface and gets another after [afterMs]; as a player does when its view comes. */
    private fun switchOnce(clip: File, afterMs: Long) {
        Screen().use { first -> Screen().use { second ->
            val extractor = MediaExtractor().apply { setDataSource(clip.path); selectTrack(0) }
            at.set("create"); val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            at.set("configure"); codec.configure(extractor.getTrackFormat(0), first.surface, null, 0)
            at.set("start"); codec.start()
            val info = MediaCodec.BufferInfo()
            val began = SystemClock.elapsedRealtime()
            var switched = false
            while (SystemClock.elapsedRealtime() - began < afterMs + 25L) {
                if (!switched && SystemClock.elapsedRealtime() - began >= afterMs) {
                    at.set("setOutputSurface of ${codec.name} after $afterMs ms"); codec.setOutputSurface(second.surface); switched = true
                }
                at.set("input"); val slot = codec.dequeueInputBuffer(1_000L)
                if (slot >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(slot)!!, 0)
                    codec.queueInputBuffer(slot, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0L), 0)
                    if (!extractor.advance()) extractor.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                }
                at.set("output"); val out = codec.dequeueOutputBuffer(info, 0L)
                if (out >= 0) codec.releaseOutputBuffer(out, true)
            }
            at.set("stop"); codec.stop()
            at.set("release"); codec.release()
            extractor.release()
            at.set("done")
        } }
    }

    private fun switches(name: String) {
        val clip = File(dir, "codec2467.mp4")
        ViewerVideoChromeJourneyTest().encodeSolidColourVideo(clip)
        val until = SystemClock.elapsedRealtime() + 6 * 60_000L
        val random = java.util.Random()
        var rounds = 0
        var slowest = 0L
        say("START $name own=${android.os.Process.myPid()}")
        while (SystemClock.elapsedRealtime() < until) {
            rounds++
            val failure = AtomicReference<Throwable>()
            val since = SystemClock.elapsedRealtime()
            val work = Thread { runCatching { switchOnce(clip, random.nextInt(40).toLong()) }.onFailure(failure::set) }
            work.start(); work.join(10_000L)
            failure.get()?.let { say("$name round $rounds failed: ${Log.getStackTraceString(it)}") }
            if (work.isAlive) {
                say("STALL $name in round $rounds at: ${at.get()}")
                record()
                say("a fresh encoder in this process works: ${encodes(48, 8_000L, false)}")
                throw AssertionError("stalled in round $rounds at ${at.get()}")
            }
            slowest = maxOf(slowest, SystemClock.elapsedRealtime() - since)
        }
        say("DONE $name rounds=$rounds slowest=$slowest ms threads=" + shell("su 0 ls /proc/${android.os.Process.myPid()}/task").lines().size)
    }

    @Test fun switches() = switches("switches")

    @Test fun switchesWithMoreAnswerThreads() {
        Class.forName("android.os.HwBinder")
            .getMethod("configureRpcThreadpool", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .invoke(null, 8L, false)
        switches("switchesWithMoreAnswerThreads")
    }

    /** The viewer's own player: prepared without a view, which comes a moment later. */
    @Test fun players() {
        val clip = File(dir, "codec2467.mp4")
        ViewerVideoChromeJourneyTest().encodeSolidColourVideo(clip)
        val until = SystemClock.elapsedRealtime() + 6 * 60_000L
        val random = java.util.Random()
        var rounds = 0
        say("START players own=${android.os.Process.myPid()}")
        while (SystemClock.elapsedRealtime() < until) {
            rounds++
            val shown = CountDownLatch(1)
            val screen = Screen()
            lateinit var player: ExoPlayer
            instrumentation.runOnMainSync {
                player = viewerVideoPlayer(instrumentation.targetContext.applicationContext)
                player.addListener(object : Player.Listener { override fun onRenderedFirstFrame() = shown.countDown() })
                player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(clip)))
                player.playWhenReady = true
                player.prepare()
            }
            val wait = random.nextInt(120).toLong()
            SystemClock.sleep(wait)
            instrumentation.runOnMainSync { player.setVideoSurface(screen.surface) }
            if (!shown.await(12, TimeUnit.SECONDS)) {
                say("STALL players in round $rounds, view after $wait ms, state=${player.playbackState}")
                record()
                say("a fresh encoder in this process works: ${encodes(48, 8_000L, false)}")
                throw AssertionError("no picture in round $rounds")
            }
            instrumentation.runOnMainSync { player.release() }
            screen.close()
        }
        say("DONE players rounds=$rounds")
    }

    /** The player and a real view that arrives while the decoder starts, in turns a SurfaceView and a TextureView. */
    private fun views(name: String) {
        val context = instrumentation.targetContext.applicationContext
        val clip = File(dir, "codec2467.mp4")
        ViewerVideoChromeJourneyTest().encodeSolidColourVideo(clip)
        val until = SystemClock.elapsedRealtime() + 390_000L
        val random = java.util.Random()
        var rounds = 0
        val busy = java.util.concurrent.atomic.AtomicBoolean(true)
        val stills = Thread {
            while (busy.get()) runCatching {
                android.media.MediaMetadataRetriever().use { it.setDataSource(clip.path); it.getFrameAtTime(0L) }
                SystemClock.sleep(random.nextInt(150).toLong())
            }
        }.apply { start() }
        say("START $name own=${android.os.Process.myPid()}")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var frame: FrameLayout
            scenario.onActivity { frame = FrameLayout(it); it.setContentView(frame) }
            try {
                while (SystemClock.elapsedRealtime() < until) {
                    rounds++
                    val shown = CountDownLatch(1)
                    lateinit var player: ExoPlayer
                    lateinit var view: View
                    val texture = rounds % 2 == 0
                    val first = random.nextInt(3)
                    val wait = random.nextInt(70).toLong()
                    val prepare = {
                        player = viewerVideoPlayer(context)
                        player.addListener(object : Player.Listener { override fun onRenderedFirstFrame() = shown.countDown() })
                        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(clip)))
                        player.playWhenReady = true
                        player.prepare()
                    }
                    val attach = {
                        if (texture) { view = TextureView(frame.context); player.setVideoTextureView(view as TextureView) }
                        else { view = SurfaceView(frame.context); player.setVideoSurfaceView(view as SurfaceView) }
                        frame.addView(view, FrameLayout.LayoutParams(600, 450))
                    }
                    // The view in the same turn of the main thread as the player, or a moment later.
                    instrumentation.runOnMainSync { prepare(); if (first == 0) attach() }
                    if (first != 0) { SystemClock.sleep(wait); instrumentation.runOnMainSync { attach() } }
                    if (!shown.await(12, TimeUnit.SECONDS)) {
                        say("STALL $name in round $rounds, texture=$texture, order=$first wait=$wait")
                        record()
                        say("a fresh encoder in this process works: ${encodes(48, 8_000L, false)}")
                        throw AssertionError("no picture in round $rounds")
                    }
                    instrumentation.runOnMainSync { frame.removeAllViews(); player.release() }
                }
            } finally { busy.set(false) }
        }
        say("DONE $name rounds=$rounds")
    }

    @Test fun views() = views("views")

    @Test fun viewsWithMoreAnswerThreads() {
        Class.forName("android.os.HwBinder")
            .getMethod("configureRpcThreadpool", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .invoke(null, 8L, false)
        views("viewsWithMoreAnswerThreads")
    }
}
