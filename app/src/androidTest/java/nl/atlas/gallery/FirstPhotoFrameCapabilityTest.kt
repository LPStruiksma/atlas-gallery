package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * atlas-gallery #1471 calibration (throwaway stress branch, never a PR).
 *
 * Probes what the hosted emulator offers to tie a presented buffer to its pixels:
 * perfetto data sources, SurfaceFlinger FrameTimeline/transactions/layers, dumpsys
 * latency, screenrecord. A synthetic View draws one frame id per vsync, encoded as a
 * complementary two-row fiducial, so every captured pixel frame names the app frame
 * it shows. Every command keeps stdout, stderr and exit status; every binary goes to
 * logcat (tag ATLAS_TESTKIT, the only stress-lane output) gzipped, base64, chunked,
 * with byte counts and sha256, so completeness can be checked after the run.
 *
 * Synthetic content only. No product code, no product geometry.
 */
@RunWith(AndroidJUnit4::class)
class FirstPhotoFrameCapabilityTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun a_capabilityProbe() {
        log("probe begin sdk=${Build.VERSION.SDK_INT} fingerprint=${Build.FINGERPRINT}")
        val probes = listOf(
            "id" to "id",
            "getprop" to "getprop ro.build.fingerprint; getprop ro.product.model; getprop ro.kernel.qemu; " +
                "getprop ro.hardware.egl; getprop ro.build.version.sdk; getprop ro.surface_flinger.present_time_offset_from_vsync_ns; " +
                "getprop debug.sf.enable_transaction_tracing; getprop ro.boot.qemu.gltransport",
            "perfetto_version" to "perfetto --version",
            "perfetto_query" to "perfetto --query",
            "sf_help" to "dumpsys SurfaceFlinger -h",
            "sf_list" to "dumpsys SurfaceFlinger --list",
            "sf_frametimeline" to "dumpsys SurfaceFlinger --frametimeline -a",
            "sf_display_id" to "dumpsys SurfaceFlinger --display-id",
            "sf_timestats_help" to "dumpsys SurfaceFlinger --timestats -help",
            "screencap_help" to "screencap -h",
            "screenrecord_help" to "screenrecord --help",
            "wm_size" to "wm size; wm density",
            "display_refresh" to "dumpsys display | grep -E 'mActiveSfDisplayMode|renderFrameRate|refreshRate' | head -20",
            "perfetto_dirs" to "ls -la /data/misc/perfetto-traces /data/misc/perfetto-configs /data/local/tmp",
            "codecs" to "dumpsys media.player | head -5; ls /vendor/etc/media_codecs*.xml /system/etc/media_codecs*.xml",
        )
        for ((name, cmd) in probes) emitShell(name, cmd)
        log("probe end")
    }

    @Test
    fun b_syntheticPresentCaptureAndControls() {
        val day = runScenario("day", squareFrames = 0)
        val square = runScenario("squarefirst", squareFrames = 4)

        // Positive same-frame correlation on the real capture (recorded, not asserted:
        // a gap here is a capability result, not a harness error).
        val positive = check(day.drawn, day.captured, claimedFirstN = 1)
        log("control day_positive pass=${positive.pass} reasons=${positive.reasons}")

        val failures = mutableListOf<String>()
        fun mustReject(name: String, verdict: Verdict, expect: String) {
            val ok = !verdict.pass && verdict.reasons.any { it.startsWith(expect) }
            log("control $name rejected=$ok expect=$expect reasons=${verdict.reasons}")
            if (!ok) failures += "$name: expected rejection '$expect', got ${verdict.reasons}"
        }

        val decodedDay = day.captured.filter { it.n != null }
        if (decodedDay.size >= 3) {
            // Wrong frame: claim the second frame was the first presented.
            mustReject("day_wrong_frame", check(day.drawn, day.captured, claimedFirstN = 2), "wrong-first-frame")
            // Missing frame: drop every capture of one mid-sequence frame id.
            val distinct = decodedDay.map { it.n!! }.distinct()
            val dropN = distinct[distinct.size / 2]
            mustReject(
                "day_missing_frame",
                check(day.drawn, day.captured.filter { it.n != dropN }, claimedFirstN = 1),
                "missing-frame",
            )
            // Intervening frame: a captured frame the app never drew.
            val at = day.captured.indexOfFirst { it.n == dropN }
            val inserted = day.captured.toMutableList().apply {
                add(at, Captured(index = -1, ptsUs = -1, n = 4000, kind = Kind.DAY))
            }
            mustReject("day_intervening_frame", check(day.drawn, inserted, claimedFirstN = 1), "intervening-frame")
            // Unidentified frame after content starts.
            val blank = day.captured.toMutableList().apply {
                add(at, Captured(index = -1, ptsUs = -1, n = null, kind = null))
            }
            mustReject("day_unidentified_frame", check(day.drawn, blank, claimedFirstN = 1), "unidentified-frame")
        } else {
            failures += "day capture decoded only ${decodedDay.size} frames; mutation controls impossible"
            log("control day_mutations impossible decoded=${decodedDay.size}")
        }
        // Square-before-day: the real square-first capture must be rejected.
        mustReject(
            "squarefirst_real",
            check(square.drawn, square.captured, claimedFirstN = 1),
            "square-before-day",
        )

        // Pure synthetic controls (no device capture) prove the checker itself.
        val synthDrawn = (1..10).map { Drawn(it, Kind.DAY, null, null) }
        val synthCap = listOf(Captured(0, 0, null, null)) + (1..10).map { Captured(it, it * 16_667L, it, Kind.DAY) }
        val synthOk = check(synthDrawn, synthCap, 1)
        log("control synth_positive pass=${synthOk.pass} reasons=${synthOk.reasons}")
        if (!synthOk.pass) failures += "synthetic positive rejected: ${synthOk.reasons}"
        mustReject("synth_wrong", check(synthDrawn, synthCap, 3), "wrong-first-frame")
        mustReject("synth_missing", check(synthDrawn, synthCap.filter { it.n != 5 }, 1), "missing-frame")
        mustReject(
            "synth_intervening",
            check(synthDrawn, synthCap.toMutableList().apply { add(6, Captured(-1, -1, 3, Kind.DAY)) }, 1),
            "intervening-frame",
        )
        val sqDrawn = listOf(Drawn(1, Kind.SQUARE, null, null)) + (2..10).map { Drawn(it, Kind.DAY, null, null) }
        val sqCap = sqDrawn.map { Captured(it.n, it.n * 16_667L, it.n, it.kind) }
        mustReject("synth_square_before_day", check(sqDrawn, sqCap, 1), "square-before-day")

        log("controls end failures=${failures.size} $failures")
        assertTrue("control failures: $failures", failures.isEmpty())
    }

    // ---------------------------------------------------------------- scenario

    private class ScenarioResult(val drawn: List<Drawn>, val captured: List<Captured>)

    private fun runScenario(name: String, squareFrames: Int): ScenarioResult {
        val trace = "/data/misc/perfetto-traces/f1471-$name.pftrace"
        val video = "/data/local/tmp/f1471-$name.mp4"
        runShell("rm -f $trace $video")
        log("scenario $name begin squareFrames=$squareFrames")

        val perfettoResult = arrayOfNulls<ShellResult>(1)
        val perfettoThread = Thread {
            perfettoResult[0] = runShell(
                "printf '%s\\n' '${PERFETTO_CONFIG.replace("'", "")}' | perfetto --txt -c - -o $trace",
            )
        }.apply { start() }
        Thread.sleep(1_500)
        val recordResult = arrayOfNulls<ShellResult>(1)
        val recordThread = Thread {
            recordResult[0] = runShell(
                "screenrecord --verbose --time-limit $RECORD_SECONDS --size 540x1170 --bit-rate 3000000 $video",
            )
        }.apply { start() }
        Thread.sleep(1_500)

        val view = arrayOfNulls<FiducialView>(1)
        val metrics = Collections.synchronizedList(mutableListOf<String>())
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
                activity.window.addOnFrameMetricsAvailableListener(
                    { _: Window, m: FrameMetrics, dropped: Int ->
                        metrics += "intended=${m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)} " +
                            "vsync=${m.getMetric(FrameMetrics.VSYNC_TIMESTAMP)} " +
                            "first=${m.getMetric(FrameMetrics.FIRST_DRAW_FRAME)} " +
                            "total=${m.getMetric(FrameMetrics.TOTAL_DURATION)} dropped=$dropped"
                    },
                    android.os.Handler(android.os.Looper.getMainLooper()),
                )
                val v = FiducialView(activity, FRAMES, squareFrames)
                view[0] = v
                activity.setContentView(v)
            }
            assertTrue("fiducial frames finished", view[0]!!.done.await(20, TimeUnit.SECONDS))
            Thread.sleep(500)
            // Per-buffer present times for our layers while they still exist.
            val list = runShell("dumpsys SurfaceFlinger --list").stdoutText()
            emitText("$name-sf-list", list)
            Regex("""[^\s{}()]*ComponentActivity[^\s{}()]*#\d+""").findAll(list).map { it.value }.distinct()
                .forEachIndexed { i, layer ->
                    emitShell("$name-latency-$i", "dumpsys SurfaceFlinger --latency '${layer.replace("'", "")}'")
                }
            emitShell("$name-frametimeline", "dumpsys SurfaceFlinger --frametimeline -a")
        } finally {
            recordThread.join(30_000)
            perfettoThread.join(30_000)
            scenario.close()
        }
        val drawn = view[0]!!.drawn.toList()
        emitResult("$name-perfetto-cmd", perfettoResult[0])
        emitResult("$name-screenrecord-cmd", recordResult[0])
        emitText("$name-drawn", drawn.joinToString("\n") { "${it.n} ${it.kind} vsyncId=${it.vsyncId} frameTimeNs=${it.frameTimeNs}" })
        emitText("$name-framemetrics", metrics.toList().joinToString("\n"))

        val traceBytes = readFile(trace, "$name-trace-read")
        emitBlob("$name-trace", traceBytes)
        val videoBytes = readFile(video, "$name-video-read")
        emitBlob("$name-video", videoBytes)
        val captured = decodeVideo(name, videoBytes)
        runShell("rm -f $trace $video")
        log("scenario $name end drawn=${drawn.size} captured=${captured.size} decoded=${captured.count { it.n != null }}")
        return ScenarioResult(drawn, captured)
    }

    private fun decodeVideo(name: String, bytes: ByteArray?): List<Captured> {
        if (bytes == null || bytes.isEmpty()) {
            log("decode $name no-video bytes=${bytes?.size}")
            return emptyList()
        }
        val file = File(instrumentation.targetContext.cacheDir, "f1471-$name.mp4").apply { writeBytes(bytes) }
        val pts = mutableListOf<Long>()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            log("decode $name tracks=${extractor.trackCount} format0=${extractor.getTrackFormat(0)}")
            extractor.selectTrack(0)
            while (true) {
                val t = extractor.sampleTime
                if (t < 0) break
                pts += t
                extractor.advance()
            }
        } catch (e: Exception) {
            log("decode $name extractor-error ${Log.getStackTraceString(e)}")
        } finally {
            extractor.release()
        }
        val retriever = MediaMetadataRetriever()
        val out = mutableListOf<Captured>()
        val sortedPts = pts.sorted()
        try {
            retriever.setDataSource(file.path)
            val count = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: -1
            log("decode $name frameCount=$count samples=${pts.size}")
            for (i in 0 until count) {
                val bmp = try {
                    retriever.getFrameAtIndex(i)
                } catch (e: Exception) {
                    log("decode $name frame=$i error ${Log.getStackTraceString(e)}")
                    null
                }
                val decoded = bmp?.let { Fiducial.decode(it) }
                bmp?.recycle()
                // Display order equals sample order here only without B-frames; the raw
                // video is emitted so this can be cross-checked off-device.
                out += Captured(i, sortedPts.getOrElse(i) { -1L }, decoded?.first, decoded?.second)
            }
        } catch (e: Exception) {
            log("decode $name retriever-error ${Log.getStackTraceString(e)}")
        } finally {
            retriever.release()
            file.delete()
        }
        emitText("$name-captured", out.joinToString("\n") { "${it.index} pts=${it.ptsUs} n=${it.n} kind=${it.kind}" })
        return out
    }

    // ---------------------------------------------------------------- checker

    enum class Kind { DAY, SQUARE }

    data class Drawn(val n: Int, val kind: Kind, val vsyncId: Long?, val frameTimeNs: Long?)

    data class Captured(val index: Int, val ptsUs: Long, val n: Int?, val kind: Kind?)

    data class Verdict(val pass: Boolean, val reasons: List<String>)

    /**
     * Gap-free same-frame check of a pixel capture against the frames the app drew.
     * Frames before the first identified frame are pre-content (launcher, window).
     * A missing frame may be a SurfaceFlinger drop rather than a capture gap: only
     * FrameTimeline can tell, so the reason says so instead of guessing.
     */
    fun check(drawn: List<Drawn>, captured: List<Captured>, claimedFirstN: Int): Verdict {
        val reasons = mutableListOf<String>()
        val drawnById = drawn.associateBy { it.n }
        val first = captured.indexOfFirst { it.n != null }
        if (first < 0) return Verdict(false, listOf("no-identified-frame captured=${captured.size}"))
        val content = captured.subList(first, captured.size)
        content.forEachIndexed { i, c ->
            if (c.n == null) reasons += "unidentified-frame at capture ${first + i} pts=${c.ptsUs}"
        }
        val ids = content.mapNotNull { it.n }
        if (ids.first() != claimedFirstN) reasons += "wrong-first-frame captured=${ids.first()} claimed=$claimedFirstN"
        ids.zipWithNext().forEach { (a, b) ->
            if (b < a) reasons += "intervening-frame out-of-order $a then $b"
        }
        ids.distinct().filter { it !in drawnById }.forEach { reasons += "intervening-frame $it never drawn" }
        content.mapNotNull { c -> c.n?.let { drawnById[it] }?.let { d -> if (d.kind != c.kind) "kind-mismatch n=${c.n}" else null } }
            .forEach { reasons += it }
        val seen = ids.toSet()
        val last = ids.maxOrNull() ?: 0
        drawn.filter { it.n in claimedFirstN..last && it.n !in seen }.forEach {
            reasons += "missing-frame ${it.n} vsyncId=${it.vsyncId} (capture gap or SF drop: check FrameTimeline)"
        }
        val firstDay = content.indexOfFirst { it.kind == Kind.DAY }
        val firstSquare = content.indexOfFirst { it.kind == Kind.SQUARE }
        if (firstSquare >= 0 && (firstDay < 0 || firstSquare < firstDay)) {
            reasons += "square-before-day square at capture ${first + firstSquare} n=${content[firstSquare].n}"
        }
        return Verdict(reasons.isEmpty(), reasons)
    }

    // ---------------------------------------------------------------- fiducial view

    private object Fiducial {
        const val CELLS = 16
        const val ROW_A_TOP = 0.40f
        const val ROW_B_TOP = 0.45f
        const val ROW_H = 0.05f

        fun bits(n: Int, kind: Kind): BooleanArray {
            val k = if (kind == Kind.SQUARE) 1 else 0
            val sum = (Integer.bitCount(n and 0xFFF) + k) % 8
            return BooleanArray(CELLS) { i ->
                when {
                    i < 12 -> (n shr (11 - i)) and 1 == 1
                    i == 12 -> k == 1
                    else -> (sum shr (15 - i)) and 1 == 1
                }
            }
        }

        fun decode(bmp: Bitmap): Pair<Int, Kind>? {
            val w = bmp.width
            val h = bmp.height
            val cellW = w.toFloat() / CELLS
            val got = BooleanArray(CELLS)
            for (i in 0 until CELLS) {
                val cx = ((i + 0.5f) * cellW).toInt()
                val a = luma(bmp, cx, ((ROW_A_TOP + ROW_H / 2) * h).toInt())
                val b = luma(bmp, cx, ((ROW_B_TOP + ROW_H / 2) * h).toInt())
                if (kotlin.math.abs(a - b) < 100) return null
                got[i] = a > b
            }
            var n = 0
            for (i in 0 until 12) n = (n shl 1) or (if (got[i]) 1 else 0)
            val kind = if (got[12]) Kind.SQUARE else Kind.DAY
            val expect = bits(n, kind)
            return if (expect.contentEquals(got)) n to kind else null
        }

        private fun luma(bmp: Bitmap, cx: Int, cy: Int): Int {
            var sum = 0
            var count = 0
            for (dx in -3..3) for (dy in -3..3) {
                val x = (cx + dx).coerceIn(0, bmp.width - 1)
                val y = (cy + dy).coerceIn(0, bmp.height - 1)
                val p = bmp.getPixel(x, y)
                sum += (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                count++
            }
            return sum / count
        }
    }

    private class FiducialView(context: Context, val frames: Int, val squareFrames: Int) : View(context) {
        val drawn = Collections.synchronizedList(mutableListOf<Drawn>())
        val done = CountDownLatch(1)
        private val paint = Paint()
        private var n = 0
        @Volatile private var vsyncId: Long? = null
        @Volatile private var frameTimeNs: Long? = null

        init {
            postVsync()
        }

        private fun postVsync() {
            if (Build.VERSION.SDK_INT >= 33) {
                Choreographer.getInstance().postVsyncCallback { data ->
                    vsyncId = data.preferredFrameTimeline.vsyncId
                    frameTimeNs = data.frameTimeNanos
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (n >= frames) return
            n++
            val kind = if (n <= squareFrames) Kind.SQUARE else Kind.DAY
            drawn += Drawn(n, kind, vsyncId, frameTimeNs)
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawColor(if (kind == Kind.SQUARE) Color.rgb(230, 120, 20) else Color.rgb(20, 90, 200))
            paint.color = Color.rgb(128, 128, 128)
            if (kind == Kind.SQUARE) canvas.drawRect(w * 0.25f, h * 0.6f, w * 0.75f, h * 0.6f + w * 0.5f, paint)
            else canvas.drawRect(w * 0.05f, h * 0.6f, w * 0.95f, h * 0.8f, paint)
            val bits = Fiducial.bits(n, kind)
            val cellW = w / Fiducial.CELLS
            for (i in 0 until Fiducial.CELLS) {
                val left = i * cellW
                paint.color = if (bits[i]) Color.WHITE else Color.BLACK
                canvas.drawRect(left, h * Fiducial.ROW_A_TOP, left + cellW, h * (Fiducial.ROW_A_TOP + Fiducial.ROW_H), paint)
                paint.color = if (bits[i]) Color.BLACK else Color.WHITE
                canvas.drawRect(left, h * Fiducial.ROW_B_TOP, left + cellW, h * (Fiducial.ROW_B_TOP + Fiducial.ROW_H), paint)
            }
            if (n < frames) {
                postVsync()
                postInvalidateOnAnimation()
            } else {
                done.countDown()
            }
        }
    }

    // ---------------------------------------------------------------- shell + transport

    private class ShellResult(val script: String, val stdout: ByteArray, val stderr: ByteArray, val error: String?) {
        fun stdoutText() = stdout.decodeToString()
    }

    /** Runs [script] in `sh` as the shell user; exit status is appended to stderr. */
    private fun runShell(script: String): ShellResult {
        return try {
            val pfds = instrumentation.uiAutomation.executeShellCommandRwe("sh")
            val out = ByteArrayOutputStream()
            val err = ByteArrayOutputStream()
            val readErr = Thread {
                ParcelFileDescriptor.AutoCloseInputStream(pfds[2]).use { it.copyTo(err) }
            }.apply { start() }
            ParcelFileDescriptor.AutoCloseOutputStream(pfds[1]).use {
                it.write("{\n$script\n}\necho \"__EXIT=\$?\" 1>&2\n".toByteArray())
            }
            ParcelFileDescriptor.AutoCloseInputStream(pfds[0]).use { it.copyTo(out) }
            readErr.join(60_000)
            ShellResult(script, out.toByteArray(), err.toByteArray(), null)
        } catch (e: Exception) {
            ShellResult(script, ByteArray(0), ByteArray(0), Log.getStackTraceString(e))
        }
    }

    private fun emitShell(name: String, script: String) = emitResult(name, runShell(script))

    private fun emitResult(name: String, r: ShellResult?) {
        if (r == null) {
            log("cmd $name result=null (thread did not finish)")
            return
        }
        emitText("$name.script", r.script)
        emitText("$name.stdout", r.stdout.decodeToString())
        emitText("$name.stderr", r.stderr.decodeToString())
        if (r.error != null) emitText("$name.error", r.error)
    }

    private fun readFile(path: String, name: String): ByteArray? {
        emitShell("$name-ls", "ls -l $path")
        val cat = runShell("cat $path")
        emitText("$name-cat.stderr", cat.stderr.decodeToString())
        if (cat.error != null) emitText("$name-cat.error", cat.error)
        return cat.stdout.takeIf { cat.error == null }
    }

    private fun emitText(name: String, text: String) = emitBlob(name, text.toByteArray(), gzip = false)

    /** Lossless transport: gzip (binaries), base64, numbered chunks, raw size and sha256. */
    private fun emitBlob(name: String, bytes: ByteArray?, gzip: Boolean = true) {
        if (bytes == null) {
            log("BLOB $name absent")
            return
        }
        val payload = if (gzip) {
            ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()
        } else bytes
        val b64 = Base64.encodeToString(payload, Base64.NO_WRAP)
        val chunks = b64.chunked(CHUNK)
        log(
            "BLOB $name begin raw=${bytes.size} sha256=${sha256(bytes)} enc=${if (gzip) "gzip+base64" else "base64"} " +
                "payload=${payload.size} b64=${b64.length} chunks=${chunks.size}",
        )
        if (payload.size > MAX_PAYLOAD) {
            log("BLOB $name skipped payload=${payload.size} over transport budget $MAX_PAYLOAD")
            return
        }
        chunks.forEachIndexed { i, c ->
            log("BLOB $name ${i + 1}/${chunks.size} $c")
            Thread.sleep(CHUNK_PACE_MS)
        }
        log("BLOB $name end chunks=${chunks.size}")
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun log(line: String) {
        Log.i(TAG, "F1471 $line")
    }

    private companion object {
        const val TAG = "ATLAS_TESTKIT"
        const val CHUNK = 3_000
        const val CHUNK_PACE_MS = 8L
        const val MAX_PAYLOAD = 4_000_000
        const val FRAMES = 120
        const val RECORD_SECONDS = 7
        val PERFETTO_CONFIG = """
            buffers { size_kb: 65536 fill_policy: RING_BUFFER }
            data_sources { config { name: "android.surfaceflinger.frametimeline" } }
            data_sources { config { name: "android.surfaceflinger.transactions" surfaceflinger_transactions_config { mode: MODE_ACTIVE } } }
            data_sources { config { name: "android.surfaceflinger.layers" surfaceflinger_layers_config { mode: MODE_ACTIVE } } }
            data_sources { config { name: "linux.process_stats" } }
            data_sources { config { name: "android.packages_list" } }
            duration_ms: 12000
        """.trimIndent()
    }
}
