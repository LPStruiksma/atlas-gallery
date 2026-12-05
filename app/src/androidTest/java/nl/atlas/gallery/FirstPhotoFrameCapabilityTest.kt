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


    /**
     * Calibration 3 (#1471 Strategy https://github.com/LPStruiksma/atlas-gallery/issues/1471#issuecomment-7431337577):
     * render step by step; after each queued buffer read the buffer back (PixelCopy) and record
     * its frame number, so the content record is bound to a buffer, not to app state. The
     * ledger (transactions buffer frame numbers -> FrameTimeline present -> display frame, all
     * app layers) is joined off-device from the lossless trace by ledger.py. Render-only run:
     * readback changes timing, so nothing here is a PERF-A1A timing sample.
     */
    @Test
    fun c_bufferLedger() {
        val config = chooseLedgerConfig()
        val failures = mutableListOf<String>()
        failures += ledgerScenario("ledger-day", config, squareFrames = 0, overlaySquareAt = emptySet())
        failures += ledgerScenario("ledger-squarefirst", config, squareFrames = 2, overlaySquareAt = emptySet())
        failures += ledgerScenario("ledger-secondlayer", config, squareFrames = 0, overlaySquareAt = setOf(5, 6))
        log("ledger end readback-failures=${failures.size} $failures")
        assertTrue("readback identity failures: $failures", failures.isEmpty())
    }

    /** Layers trace on every buffer latch needs TRACE_FLAG_BUFFERS; fall back, with the record, if refused. */
    private fun chooseLedgerConfig(): String {
        val path = "/data/misc/perfetto-traces/f1471-validate.pftrace"
        val full = ledgerConfig(withFlags = true, durationMs = 300)
        val r = runShell("printf '%s\\n' '$full' | perfetto --txt -c - -o $path; rm -f $path")
        emitResult("ledger-config-validate", r)
        val ok = r.stderr.decodeToString().contains("__EXIT=0")
        log("ledger config flags=${if (ok) "TRACE_FLAG_BUFFERS+COMPOSITION" else "none (validate failed, see ledger-config-validate)"}")
        return ledgerConfig(withFlags = ok, durationMs = LEDGER_TRACE_MS)
    }

    private fun ledgerConfig(withFlags: Boolean, durationMs: Int): String {
        val flags = if (withFlags) " trace_flags: TRACE_FLAG_BUFFERS trace_flags: TRACE_FLAG_COMPOSITION" else ""
        return """
            buffers { size_kb: 65536 fill_policy: RING_BUFFER }
            data_sources { config { name: "android.surfaceflinger.frametimeline" } }
            data_sources { config { name: "android.surfaceflinger.transactions" surfaceflinger_transactions_config { mode: MODE_ACTIVE } } }
            data_sources { config { name: "android.surfaceflinger.layers" surfaceflinger_layers_config { mode: MODE_ACTIVE$flags } } }
            duration_ms: $durationMs
        """.trimIndent()
    }

    data class ContentRecord(
        val layer: String,
        val n: Int,
        val kind: String,
        val frameNumber: Long?,
        val frameNumberError: String?,
        val appVsyncId: Long?,
        val tInvalidateNs: Long,
        val tCommitNs: Long,
        val tReadbackNs: Long,
        val pixelCopyResult: Int,
        val decodedN: Int?,
        val decodedKind: String?,
        val readbackSha: String?,
    )

    private fun ledgerScenario(name: String, config: String, squareFrames: Int, overlaySquareAt: Set<Int>): List<String> {
        val trace = "/data/misc/perfetto-traces/f1471-$name.pftrace"
        runShell("rm -f $trace")
        log("scenario $name begin squareFrames=$squareFrames overlaySquareAt=$overlaySquareAt")
        val perfetto = arrayOfNulls<ShellResult>(1)
        val perfettoThread = Thread {
            perfetto[0] = runShell("printf '%s\\n' '$config' | perfetto --txt -c - -o $trace")
        }.apply { start() }
        Thread.sleep(1_500)

        val records = Collections.synchronizedList(mutableListOf<ContentRecord>())
        val failures = mutableListOf<String>()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val stepView = arrayOfNulls<StepView>(1)
        val overlay = arrayOfNulls<android.view.SurfaceView>(1)
        val overlayReady = CountDownLatch(1)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
                val root = android.widget.FrameLayout(activity)
                val v = StepView(activity)
                stepView[0] = v
                root.addView(v, android.widget.FrameLayout.LayoutParams(-1, -1))
                if (overlaySquareAt.isNotEmpty()) {
                    val sv = android.view.SurfaceView(activity)
                    sv.setZOrderOnTop(true)
                    sv.holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                    sv.holder.addCallback(object : android.view.SurfaceHolder.Callback {
                        override fun surfaceCreated(h: android.view.SurfaceHolder) = overlayReady.countDown()
                        override fun surfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {}
                        override fun surfaceDestroyed(h: android.view.SurfaceHolder) {}
                    })
                    overlay[0] = sv
                    root.addView(sv, android.widget.FrameLayout.LayoutParams(-1, 600, android.view.Gravity.TOP))
                } else {
                    overlayReady.countDown()
                }
                activity.setContentView(root)
            }
            assertTrue("overlay surface", overlayReady.await(10, TimeUnit.SECONDS))
            val activityRef = arrayOfNulls<ComponentActivity>(1)
            scenario.onActivity { activityRef[0] = it }
            val activity = activityRef[0]!!
            for (n in 1..LEDGER_FRAMES) {
                val kind = if (n <= squareFrames) Kind.SQUARE else Kind.DAY
                val committed = CountDownLatch(1)
                val vsync = arrayOfNulls<Long>(1)
                var tInvalidate = 0L
                var tCommit = 0L
                main.post {
                    if (Build.VERSION.SDK_INT >= 33) {
                        // Posted with the invalidate, so it runs in the same doFrame that draws n.
                        Choreographer.getInstance().postVsyncCallback { vsync[0] = it.preferredFrameTimeline.vsyncId }
                    }
                    activity.window.decorView.viewTreeObserver.registerFrameCommitCallback {
                        tCommit = android.os.SystemClock.elapsedRealtimeNanos()
                        committed.countDown()
                    }
                    tInvalidate = android.os.SystemClock.elapsedRealtimeNanos()
                    stepView[0]!!.show(n, kind)
                }
                if (!committed.await(5, TimeUnit.SECONDS)) failures += "$name main n=$n no frame commit in 5 s"
                Thread.sleep(COMMIT_SETTLE_MS)
                val (fn, fnErr) = frameNumber { viewRootSurface(activity) }
                val rb = readback { bmp, cb -> android.view.PixelCopy.request(activity.window, bmp, cb, main) }
                records += ContentRecord("main", n, kind.name, fn, fnErr, vsync[0], tInvalidate, tCommit, rb.t, rb.result, rb.decoded?.first, rb.decoded?.second?.name, rb.sha)
                if (rb.decoded?.first != n || rb.decoded?.second != kind) {
                    failures += "$name main n=$n readback decoded=${rb.decoded} pixelCopy=${rb.result}"
                }
                val sv = overlay[0]
                if (sv != null && (n in overlaySquareAt || n == (overlaySquareAt.maxOrNull() ?: -9) + 1)) {
                    val square = n in overlaySquareAt
                    val id = OVERLAY_ID_BASE + n
                    val tInv = android.os.SystemClock.elapsedRealtimeNanos()
                    val canvas = sv.holder.lockHardwareCanvas()
                    if (square) drawFiducialFrame(canvas, canvas.width.toFloat(), canvas.height.toFloat(), id, Kind.SQUARE)
                    else canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
                    sv.holder.unlockCanvasAndPost(canvas)
                    val tPost = android.os.SystemClock.elapsedRealtimeNanos()
                    Thread.sleep(COMMIT_SETTLE_MS)
                    val (ofn, ofnErr) = frameNumber { sv.holder.surface }
                    val orb = readback(width = sv.width, height = sv.height) { bmp, cb -> android.view.PixelCopy.request(sv, bmp, cb, main) }
                    records += ContentRecord(
                        "overlay", id, if (square) "SQUARE" else "CLEAR", ofn, ofnErr, null, tInv, tPost, orb.t,
                        orb.result, orb.decoded?.first, orb.decoded?.second?.name, orb.sha,
                    )
                    if (square && (orb.decoded?.first != id || orb.decoded?.second != Kind.SQUARE)) {
                        failures += "$name overlay id=$id readback decoded=${orb.decoded} pixelCopy=${orb.result}"
                    }
                }
                Thread.sleep(STEP_GAP_MS)
            }
            Thread.sleep(500)
        } finally {
            perfettoThread.join(40_000)
            scenario.close()
        }
        emitResult("$name-perfetto-cmd", perfetto[0])
        emitText(
            "$name-records",
            records.joinToString("\n") { r ->
                listOf(
                    r.layer, r.n, r.kind, r.frameNumber, r.appVsyncId, r.tInvalidateNs, r.tCommitNs, r.tReadbackNs,
                    r.pixelCopyResult, r.decodedN, r.decodedKind, r.readbackSha, r.frameNumberError?.replace("\n", "\\n"),
                ).joinToString("\t")
            },
        )
        emitBlob("$name-trace", readFile(trace, "$name-trace-read"))
        runShell("rm -f $trace")
        log("scenario $name end records=${records.size} failures=${failures.size}")
        return failures
    }

    private class Readback(val result: Int, val decoded: Pair<Int, Kind>?, val sha: String?, val t: Long)

    private fun readback(width: Int = 0, height: Int = 0, request: (Bitmap, android.view.PixelCopy.OnPixelCopyFinishedListener) -> Unit): Readback {
        val dm = instrumentation.targetContext.resources.displayMetrics
        val w = if (width > 0) width else dm.widthPixels
        val h = if (height > 0) height else instrumentation.targetContext.resources.displayMetrics.heightPixels
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = -1
        instrumentation.runOnMainSync {
            request(bmp, android.view.PixelCopy.OnPixelCopyFinishedListener { r -> result = r; done.countDown() })
        }
        done.await(5, TimeUnit.SECONDS)
        val t = android.os.SystemClock.elapsedRealtimeNanos()
        val decoded = if (result == android.view.PixelCopy.SUCCESS) Fiducial.decode(bmp) else null
        val sha = if (result == android.view.PixelCopy.SUCCESS) {
            val buf = java.nio.ByteBuffer.allocate(bmp.byteCount)
            bmp.copyPixelsToBuffer(buf)
            sha256(buf.array())
        } else null
        bmp.recycle()
        return Readback(result, decoded, sha, t)
    }

    /** Hidden Surface#getNextFrameNumber: last queued = next - 1. Any refusal is recorded verbatim. */
    private fun frameNumber(surface: () -> android.view.Surface?): Pair<Long?, String?> = try {
        val s = surface() ?: return null to "surface null"
        val m = android.view.Surface::class.java.getDeclaredMethod("getNextFrameNumber").apply { isAccessible = true }
        ((m.invoke(s) as Long) - 1) to null
    } catch (e: Throwable) {
        null to Log.getStackTraceString(e)
    }

    private fun viewRootSurface(activity: ComponentActivity): android.view.Surface? {
        val root = activity.window.decorView.parent ?: return null
        val f = root.javaClass.getDeclaredField("mSurface").apply { isAccessible = true }
        return f.get(root) as android.view.Surface?
    }

    enum class Kind { DAY, SQUARE }

    private fun drawFiducialFrame(canvas: Canvas, w: Float, h: Float, n: Int, kind: Kind) {
        val paint = Paint()
        canvas.drawColor(if (kind == Kind.SQUARE) Color.rgb(230, 120, 20) else Color.rgb(20, 90, 200))
        paint.color = Color.rgb(128, 128, 128)
        if (kind == Kind.SQUARE) canvas.drawRect(w * 0.25f, h * 0.6f, w * 0.75f, h * 0.6f + w * 0.3f, paint)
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
    }

    private inner class StepView(context: Context) : View(context) {
        private var n = 0
        private var kind = Kind.DAY

        fun show(n: Int, kind: Kind) {
            this.n = n
            this.kind = kind
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (n == 0) {
                canvas.drawColor(Color.BLACK)
                return
            }
            drawFiducialFrame(canvas, width.toFloat(), height.toFloat(), n, kind)
        }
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
        const val LEDGER_FRAMES = 12
        const val LEDGER_TRACE_MS = 15_000
        const val COMMIT_SETTLE_MS = 150L
        const val STEP_GAP_MS = 100L
        const val OVERLAY_ID_BASE = 1000
    }
}
