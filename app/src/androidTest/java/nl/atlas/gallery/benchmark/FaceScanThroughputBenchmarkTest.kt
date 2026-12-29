package nl.atlas.gallery.benchmark

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryViewModel
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.PicturesTestStopRule
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.AndroidMediaFaceFrameReader
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.FaceSourceFrames
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.FaceOnnxThreads
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SFaceStage
import nl.atlas.gallery.featureface.onnx.SFaceStageTimer
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #552: face scan throughput of the real pipeline on API35, per stage.
 *
 * Opt-in: `-e atlasFaceScanBench true` (not part of the default emulator-ui
 * suite). Inputs are synthetic 12 MP JPEGs this test writes into its own
 * MediaStore folder (cartoon [SyntheticFace] drawings on a noisy background)
 * and deletes again: no real photo, person or other app's media is read.
 *
 * End-to-end runs over the same photos, each on a fresh private store:
 *  - `in_process.<config>`: the worker's batch function in a loop, with
 *    per-stage timers around decode, YuNet and SFace (the rest is claim,
 *    guards and the store write); ONNX session creation is timed apart as
 *    `model_load_ms` (inside the wall time, like the worker);
 *  - PERF-4A (#1058): `warmup_1t` and `warmup_2t` (discarded), then three
 *    matched 1 -> 2 -> 1 intra-op thread groups, quality on. Each group's
 *    gain is the 2-thread rate over the mean of its two bracketing 1-thread
 *    rates; a group whose 1-thread rates drift more than 5% is invalid.
 *  - COVER-0b: quality off/on/off at the production thread budget;
 *  - `workmanager`: the production scheduler and setup, so the run includes
 *    the WorkManager hand-over between bounded batches.
 * Every quality-on run must process all 24 photos (0 failed, queued or
 * running, 48 faces, the batch loop ending on NO_PENDING) and persist exactly
 * the same observations and embeddings as `g1_1t_a`: per source and ordinal,
 * raw float bits of box, quality and vector, frame, quality version, source
 * revision and model. Those are asserted; timings never fail the test.
 * Logcat `ATLAS_SCALE`: one `face_threads_run` line per run and one summary
 * line (aggregates only: no vector, pixel or media value is logged).
 */
@RunWith(AndroidJUnit4::class)
class FaceScanThroughputBenchmarkTest {
    companion object {
        const val ARG = "atlasFaceScanBench"
        private const val PHOTOS = 24
        private const val WIDTH = 4032
        private const val HEIGHT = 3024
        private const val FOLDER = "Pictures/ATLAS-Bench-552/"
        /** Measurement-only switch for a PR head; the merged default is opt-in. */
        private const val RUN_BY_DEFAULT = false
        /** Seeded fixture: photos carry 1, 2, 3 drawn faces in turn. */
        private const val EXPECTED_FACES = 48

        // PERF-4B (#1390) foreground workload: PERF-A2A's Pictures grid fixture.
        private const val GRID_TAG = "atlas-timeline-grid"
        private const val FG_FOLDER = "ATLAS-PERF-4B-1390"
        private const val FG_TILES = 1_000
        /** Throws before anything is measured, so the scrolled range is memory-cached. */
        private const val FG_WARM_THROWS = 12
        /** Length of each fling-only bracket (no scan) before and after the groups. */
        private const val FG_ONLY_MS = 8_000L
        /** Two throws down, two up: the grid stays inside the fixture range. */
        private val FG_DIRECTIONS = listOf(true, true, false, false)
    }

    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val enabled = RUN_BY_DEFAULT ||
        InstrumentationRegistry.getArguments().getString(ARG) == "true"

    /**
     * One setup: ORT intra-op threads of YuNet and SFace (independent for PERF-4D #125;
     * defaults to matching counts for PERF-4A/B/C). PERF-4C (#1461): [reuse] runs SFace
     * on the opt-in reusable input tensor, [profile] times its sub-stages; both off is
     * the production path.
     */
    private data class Setup(
        val yunetThreads: Int, val sfaceThreads: Int = yunetThreads,
        val quality: Boolean = true, val reuse: Boolean = false, val profile: Boolean = false
    )

    private val production = Setup(FaceOnnxThreads.intraOp)
    private val setups = linkedMapOf(
        "warmup_1t" to Setup(1),
        "warmup_2t" to Setup(2),
        "g1_1t_a" to Setup(1), "g1_2t" to Setup(2), "g1_1t_b" to Setup(1),
        "g2_1t_a" to Setup(1), "g2_2t" to Setup(2), "g2_1t_b" to Setup(1),
        "g3_1t_a" to Setup(1), "g3_2t" to Setup(2), "g3_1t_b" to Setup(1),
        // COVER-0b: same ORT threads, same synthetic source, separate fresh
        // stores; off/on/off order exposes thermal or cache drift.
        "quality_off" to Setup(FaceOnnxThreads.intraOp, quality = false),
        "quality_on" to Setup(FaceOnnxThreads.intraOp, quality = true),
        "quality_off_again" to Setup(FaceOnnxThreads.intraOp, quality = false)
    )

    private enum class Spinning(val setting: String) { DEFAULT("default"), DISABLED("0") }

    private class Timers(val spinning: Spinning? = null, val plan: AdaptivePlan? = null) {
        // The injected pipeline does not own its sessions. Release both between PERF-4E passes.
        var detector: OnnxFaceDetector? = null
        var embedder: OnnxFaceEmbedder? = null
        val decodeNs = AtomicLong()
        val yunetNs = AtomicLong()
        val sfaceNs = AtomicLong()
        val loadNs = AtomicLong()
        val loads = AtomicLong()
        val faces = AtomicLong()
        val photos = AtomicLong()
        /** PERF-4C: SFace sub-stage nanoseconds, filled only when the setup profiles. */
        val stageNs = Array(SFaceStage.values().size) { AtomicLong() }
        val stageCalls = Array(SFaceStage.values().size) { AtomicLong() }
    }

    /** One persisted face, compared by source ordinal and face ordinal; raw bits, never rounded. */
    private data class StoredFace(
        val boxBits: List<Int>, val frameMs: Long?, val qualityBits: Int?,
        val qualityVersion: Int?, val belowFloor: Boolean?,
        val revision: String, val model: String, val vectorBits: List<Int>
    )

    /** A run's timing JSON, its persisted faces per source and any validity problems. */
    private class Run(val json: JSONObject, val faces: List<List<StoredFace>>, val problems: MutableList<String>)

    @Test fun measureFaceScanThroughput() {
        assumeTrue("opt-in: -e $ARG true", enabled)
        val rows = insertSyntheticPhotos()
        val report = JSONObject().put("bench", "face_scan_552").put("unit", "perf_4a_1058")
            .put("photos", rows.size).put("source_px", "${WIDTH}x$HEIGHT")
        val problems = ArrayList<String>()
        try {
            report.put("cpus", Runtime.getRuntime().availableProcessors())
                .put("intra_op_threads", FaceOnnxThreads.intraOp)
                .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
                .put("cpu_model", cpuModel()).put("device", "${Build.MANUFACTURER}/${Build.MODEL}")
                .put("power_start", powerState())
            val results = LinkedHashMap<String, Run>()
            for ((name, setup) in setups) {
                val run = inProcess(rows, setup, name)
                results[name] = run
                Log.i("ATLAS_SCALE", "face_threads_run " + run.json)
            }
            val runs = JSONObject()
            for ((name, run) in results) runs.put(name, run.json)
            report.put("in_process", runs)
            val offA = runs.getJSONObject("quality_off").getDouble("photos_per_s_exact")
            val offB = runs.getJSONObject("quality_off_again").getDouble("photos_per_s_exact")
            val on = runs.getJSONObject("quality_on").getDouble("photos_per_s_exact")
            val baseline = (offA + offB) / 2.0
            val regression = if (baseline > 0.0) 100.0 * (1.0 - on / baseline)
                else Double.NaN
            report.put("quality_regression_percent", finite(regression))
                .put("quality_within_5pct", regression.isFinite() && regression <= 5.0)
                .put("quality_off_drift_percent",
                    finite(if (offA > 0.0) 100.0 * (offB / offA - 1.0) else Double.NaN))
            // Validity of every run; exact persisted equality for every quality-on run.
            val reference = checkNotNull(results["g1_1t_a"])
            val equality = JSONObject()
            for ((name, run) in results) {
                if (setups.getValue(name).quality) {
                    val diff = firstDifference(reference.faces, run.faces)
                    equality.put(name, diff ?: "equal")
                    // A changed result makes the run, and so its thread group, invalid.
                    if (diff != null) run.problems += "differs from g1_1t_a: $diff"
                }
                run.json.put("valid", run.problems.isEmpty())
                problems += run.problems.map { "$name: $it" }
            }
            report.put("equality_vs_g1_1t_a", equality)
                .put("equality_all", equality.keys().asSequence().all { equality.get(it) == "equal" })
            report.put("thread_gate", threadGate(results))
            val wm = workManager(rows, production)
            report.put("workmanager", wm)
            if (wm.optBoolean("timed_out")) problems += "workmanager: timed out"
            if (wm.optInt("failed") != 0) problems += "workmanager: ${wm.optInt("failed")} failed"
            report.put("power_end", powerState())
        } finally {
            for (row in rows) target.contentResolver.delete(Uri.parse(row.uri), null, null)
        }
        report.put("problems", JSONArray(problems))
        val text = report.toString()
        // Logcat cuts a line near 4 KB: print the summary in chunks a reader can join.
        text.chunked(3000).forEachIndexed { i, part -> Log.i("ATLAS_SCALE", "face_threads_summary $i $part") }
        Log.i("ATLAS_FACE", "scan_rate ${report.optJSONObject("thread_gate")}")
        println(text)
        assertTrue("PERF-4A validity/equality: $problems", problems.isEmpty())
    }

    /**
     * #1058 timing verdict, reported only. photos/min = processed x 60000 / wall_ms.
     * A group is valid when its three runs are valid and its 1-thread rates
     * drift at most 5%; the candidate threshold is a median paired gain of at
     * least 30% over at least three valid groups.
     */
    private fun threadGate(results: Map<String, Run>): JSONObject {
        val groups = JSONArray()
        val gains = ArrayList<Double>()
        for (g in 1..3) {
            val a = results.getValue("g${g}_1t_a"); val two = results.getValue("g${g}_2t")
            val b = results.getValue("g${g}_1t_b")
            val ra = a.json.getDouble("photos_per_min"); val r2 = two.json.getDouble("photos_per_min")
            val rb = b.json.getDouble("photos_per_min")
            val base = (ra + rb) / 2.0
            val gain = if (base > 0.0) 100.0 * (r2 / base - 1.0) else Double.NaN
            val drift = if (ra > 0.0) 100.0 * (rb / ra - 1.0) else Double.NaN
            val valid = a.problems.isEmpty() && two.problems.isEmpty() && b.problems.isEmpty() &&
                drift.isFinite() && Math.abs(drift) <= 5.0 && gain.isFinite()
            if (valid) gains += gain
            groups.put(JSONObject().put("group", g).put("one_thread_a_per_min", ra)
                .put("two_thread_per_min", r2).put("one_thread_b_per_min", rb)
                .put("baseline_per_min", base).put("gain_percent", finite(gain))
                .put("baseline_drift_percent", finite(drift)).put("valid", valid))
        }
        val median = gains.sorted().let { if (it.isEmpty()) Double.NaN
            else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2.0 }
        val verdict = when {
            gains.size < 3 -> "inconclusive"
            median >= 30.0 -> "meets_30pct"
            else -> "below_30pct"
        }
        return JSONObject().put("groups", groups).put("valid_groups", gains.size)
            .put("median_gain_percent", finite(median)).put("verdict", verdict)
    }

    private fun firstDifference(a: List<List<StoredFace>>, b: List<List<StoredFace>>): String? {
        if (a.size != b.size) return "source count ${a.size} vs ${b.size}"
        for (i in a.indices) {
            if (a[i].size != b[i].size) return "source $i faces ${a[i].size} vs ${b[i].size}"
            for (j in a[i].indices) {
                val x = a[i][j]; val y = b[i][j]
                val field = when {
                    x.boxBits != y.boxBits -> "box"
                    x.frameMs != y.frameMs -> "frame"
                    x.qualityBits != y.qualityBits -> "quality_score"
                    x.qualityVersion != y.qualityVersion -> "quality_version"
                    x.belowFloor != y.belowFloor -> "quality_floor"
                    x.revision != y.revision -> "revision"
                    x.model != y.model -> "model"
                    x.vectorBits.size != y.vectorBits.size -> "vector_dimension"
                    x.vectorBits != y.vectorBits ->
                        "vector (${x.vectorBits.indices.count { x.vectorBits[it] != y.vectorBits[it] }} components)"
                    else -> null
                }
                if (field != null) return "source $i face $j $field"
            }
        }
        return null
    }

    /** Android's JSONObject refuses NaN: keep the reason as text instead. */
    private fun finite(x: Double): Any = if (x.isFinite()) x else "not_finite:$x"

    private fun cpuModel(): String? = try {
        File("/proc/cpuinfo").readLines().firstOrNull {
            it.startsWith("model name") || it.startsWith("Hardware") || it.startsWith("CPU part")
        }?.substringAfter(':')?.trim()
    } catch (e: java.io.IOException) {
        // Full record (class, message, causes, stack) on logcat; the report keeps the reason.
        Log.w("ATLAS_SCALE", "cpu_model unreadable", e)
        "unreadable: ${Log.getStackTraceString(e).ifEmpty { e.toString() }}"
    }

    /** Thermal status, headroom and charging, so a hot or unplugged pass shows in the record. */
    private fun powerState(): JSONObject {
        val pm = target.getSystemService(PowerManager::class.java)
        val bm = target.getSystemService(BatteryManager::class.java)
        return JSONObject().put("thermal_status", pm.currentThermalStatus)
            .put("thermal_headroom_10s", finite(pm.getThermalHeadroom(10).toDouble()))
            .put("charging", bm.isCharging)
            .put("battery_percent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
    }

    /** Synthetic camera-sized JPEGs with 1-3 drawn faces each, in this app's own folder. */
    private fun insertSyntheticPhotos(): List<FaceVisibleMedia> {
        val face = SyntheticFace.bitmap(SyntheticFace.Spec(480, 480))
        val random = Random(552)
        val collection = MediaStore.Images.Media.getContentUri("external_primary")
        val rows = ArrayList<FaceVisibleMedia>(PHOTOS)
        val canvasBitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        val paint = Paint()
        for (i in 0 until PHOTOS) {
            canvas.drawColor(Color.rgb(60 + random.nextInt(40), 80, 110))
            // Texture, so the JPEG costs about what a real photo costs to decode.
            repeat(1500) {
                paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
                val x = random.nextInt(WIDTH); val y = random.nextInt(HEIGHT)
                canvas.drawRect(Rect(x, y, x + 8 + random.nextInt(120), y + 8 + random.nextInt(120)), paint)
            }
            val count = 1 + i % 3
            for (f in 0 until count) {
                val size = 900 + random.nextInt(400)
                val x = 200 + f * (WIDTH - 400) / count
                canvas.drawBitmap(face, null, Rect(x, 600, x + size, 600 + size), null)
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "atlas-bench-552-$i.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = checkNotNull(target.contentResolver.insert(collection, values))
            target.contentResolver.openOutputStream(uri)!!.use {
                canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
            }
            target.contentResolver.update(uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val id = uri.lastPathSegment!!.toLong()
            rows += FaceVisibleMedia(
                uri = "content://media/external_primary/images/media/$id",
                volumeName = "external_primary", isVideo = false, id = id,
                providerVersion = MediaStore.getVersion(target, "external_primary"),
                generationModified = 1, sizeBytes = 1, modifiedAtSeconds = 1_700_000_000L + i,
                editorRevision = 0, widthPixels = WIDTH, heightPixels = HEIGHT,
                orientationDegrees = 0, takenAtMillis = 1_700_000_000_000L + i)
        }
        canvasBitmap.recycle()
        face.recycle()
        return rows
    }

    private fun storeContext(dir: File): Context {
        val file = File(dir.apply { mkdirs() }, "faces.db")
        return object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
    }

    /** The production pipeline, with stage timers; the drawn face scores ~0.91. */
    private fun timedPipeline(t: Timers, setup: Setup): FaceEmbeddingPipeline {
        val l0 = System.nanoTime()
        val detector = OnnxFaceDetector.fromAssets(target.assets, scoreThreshold = 0.6f,
            intraOpThreads = setup.yunetThreads)
        if (t.spinning != null) t.detector = detector
        val plan = t.plan
        if (plan != null && plan.detector == null) plan.detector = detector
        val embedder = if (plan != null) plan.open() else if (!setup.reuse && !setup.profile && t.spinning != Spinning.DISABLED) {
            OnnxFaceEmbedder.fromAssets(target.assets, intraOpThreads = setup.sfaceThreads)
        } else {
            val timer = if (!setup.profile) null else SFaceStageTimer { stage, nanos ->
                t.stageNs[stage.ordinal].addAndGet(nanos)
                t.stageCalls[stage.ordinal].incrementAndGet()
            }
            OnnxFaceEmbedder.forMeasurement(target.assets, setup.sfaceThreads, setup.reuse, timer,
                disableIntraOpSpinning = t.spinning == Spinning.DISABLED)
        }
        if (t.spinning != null) t.embedder = embedder
        t.loadNs.addAndGet(System.nanoTime() - l0)
        t.loads.incrementAndGet()
        return FaceEmbeddingPipeline(detector.detectorVersion, embedder.embedderVersion) { frame ->
            val bitmap = (frame as AndroidBitmapFaceFrame).bitmap
            // PERF-4F: the SFace session is chosen here, between photos, never during inference.
            val sface = plan?.beforePhoto() ?: embedder
            var photoSfaceNs = 0L
            val d0 = System.nanoTime()
            val faces = detector.detectFaces(bitmap)
            val d1 = System.nanoTime()
            t.yunetNs.addAndGet(d1 - d0)
            t.faces.addAndGet(faces.size.toLong())
            faces.map { face ->
                val e0 = System.nanoTime()
                val (embedding, quality) = if (setup.quality) {
                    sface.embedWithQuality(bitmap, face,
                        (frame as AndroidBitmapFaceFrame).sourceScale)
                } else {
                    sface.embedWithoutQuality(bitmap, face) to null
                }
                photoSfaceNs += System.nanoTime() - e0
                t.sfaceNs.addAndGet(System.nanoTime() - e0)
                FaceEmbeddedDetection(FacePixelBounds(
                    floor(face.left.toDouble()).toInt(), floor(face.top.toDouble()).toInt(),
                    ceil(face.right.toDouble()).toInt(), ceil(face.bottom.toDouble()).toInt()
                ), embedding.vector, quality)
            }.also { plan?.afterPhoto(d1 - d0, photoSfaceNs, faces.size) }
        }
    }

    private fun host(
        dir: File, t: Timers, setup: Setup, scheduler: PeopleScanScheduling
    ): Pair<PeopleDiscoveryHost, FaceIndexStore> {
        val store = FaceIndexStore(storeContext(dir))
        val host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = {
                try {
                    timedPipeline(t, setup)
                } catch (error: Throwable) {
                    // Host.start converts RuntimeException into a generic model failure.
                    if (t.spinning == null) throw error
                    val message = "PERF-4E $setup session.intra_op.allow_spinning=${t.spinning.setting}: $error"
                    Log.e("ATLAS_SCALE", message, error)
                    throw AssertionError(message, error)
                }
            },
            readerFor = { directory ->
                val real = AndroidMediaFaceFrameReader(target.contentResolver,
                    { Uri.parse(directory.authorizedUri(it)) })
                object : FaceFrameReader {
                    override fun open(lease: nl.atlas.gallery.featureface.FaceScanLease,
                                      maxLongEdgePixels: Int) = real.open(lease, maxLongEdgePixels)
                    override fun openFrames(lease: nl.atlas.gallery.featureface.FaceScanLease,
                                            maxLongEdgePixels: Int): FaceSourceFrames {
                        val s = System.nanoTime()
                        return real.openFrames(lease, maxLongEdgePixels).also {
                            t.decodeNs.addAndGet(System.nanoTime() - s)
                            t.photos.incrementAndGet()
                        }
                    }
                }
            },
            power = { PeoplePowerState(charging = true, batteryNotLow = true, storageNotLow = true) },
            scheduler = scheduler
        )
        return host to store
    }

    private fun summary(t: Timers, wallMs: Double, processed: Int): JSONObject {
        val photos = t.photos.get().coerceAtLeast(1)
        fun ms(ns: Long) = Math.round(ns / 1e5) / 10.0
        val decode = ms(t.decodeNs.get()); val yunet = ms(t.yunetNs.get()); val sface = ms(t.sfaceNs.get())
        val load = ms(t.loadNs.get())
        return JSONObject()
            .put("processed", processed)
            .put("faces", t.faces.get())
            .put("wall_ms", Math.round(wallMs))
            .put("wall_ms_exact", wallMs)
            .put("photos_per_min", processed * 60_000.0 / wallMs.coerceAtLeast(1.0))
            .put("model_load_ms", load).put("model_loads", t.loads.get())
            .put("photos_per_min_excl_model_load",
                processed * 60_000.0 / (wallMs - load).coerceAtLeast(1.0))
            .put("photos_per_s", Math.round(processed * 10_000.0 / wallMs) / 10.0)
            .put("photos_per_s_exact", processed * 1000.0 / wallMs.coerceAtLeast(1.0))
            .put("decode_ms_per_photo", Math.round(decode * 10 / photos) / 10.0)
            .put("yunet_ms_per_photo", Math.round(yunet * 10 / photos) / 10.0)
            .put("sface_ms_per_face", Math.round(sface * 10 / t.faces.get().coerceAtLeast(1)) / 10.0)
            .put("residual_ms_per_photo",
                Math.round((wallMs - load - decode - yunet - sface) * 10 / photos) / 10.0)
            .also { json ->
                // PERF-4C: sub-stage split, only for profiled runs (the timers stay at zero otherwise).
                if (t.stageCalls.any { it.get() > 0 }) {
                    val faces = t.faces.get().coerceAtLeast(1)
                    val stages = JSONObject()
                    var sum = 0.0
                    for (stage in SFaceStage.values()) {
                        val perFace = t.stageNs[stage.ordinal].get() / 1e6 / faces
                        sum += perFace
                        stages.put(stage.name.lowercase() + "_ms_per_face", Math.round(perFace * 1000) / 1000.0)
                            .put(stage.name.lowercase() + "_calls", t.stageCalls[stage.ordinal].get())
                    }
                    json.put("sface_stages", stages.put("stage_sum_ms_per_face", Math.round(sum * 1000) / 1000.0)
                        .put("outside_stages_ms_per_face",
                            Math.round((sface / faces - sum) * 1000) / 1000.0))
                }
            }
    }

    /** PERF-4C: ART's process-wide GC counters (allocation pressure), as numbers or the raw text. */
    private fun gcStats(): Map<String, String?> = listOf(
        "art.gc.gc-count", "art.gc.gc-time", "art.gc.bytes-allocated", "art.gc.bytes-freed",
        "art.gc.blocking-gc-count", "art.gc.blocking-gc-time"
    ).associateWith { Debug.getRuntimeStat(it) }

    private fun gcDelta(before: Map<String, String?>, after: Map<String, String?>): JSONObject {
        val out = JSONObject()
        for ((key, a) in before) {
            val b = after[key]
            val x = a?.toLongOrNull(); val y = b?.toLongOrNull()
            out.put(key.removePrefix("art.gc."), if (x != null && y != null) y - x else "unreadable: before=$a after=$b")
        }
        val rt = Runtime.getRuntime()
        return out.put("java_heap_used_after_bytes", rt.totalMemory() - rt.freeMemory())
            .put("native_heap_allocated_after_bytes", Debug.getNativeHeapAllocatedSize())
    }

    private fun inProcess(
        rows: List<FaceVisibleMedia>, setup: Setup, name: String, spinning: Spinning? = null,
        plan: AdaptivePlan? = null
    ): Run {
        val dir = File(target.cacheDir, "bench-552-a-" + UUID.randomUUID())
        val t = Timers(spinning, plan)
        val (host, store) = host(dir, t, setup, object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
        try {
            plan?.mark("before_start", full = true)
            host.start("bench-grant-a", rows)
            val epoch = checkNotNull(host.displayEpoch("bench-grant-a"))
            val thermalBefore = powerState()
            val gcBefore = gcStats()
            val stops = LinkedHashMap<String, Int>()
            var ended = "guard"
            val start = SystemClock.elapsedRealtimeNanos()
            // PERF-4B (#1390): the same window on System.nanoTime, the Choreographer clock.
            val startNano = System.nanoTime()
            var guard = 0
            while (guard++ < 200) {
                val batch = runBlocking { runPeopleScanBatch(target, thermalAllowed = { true }) { false } }
                if (batch == null) { ended = "null_batch"; break }
                stops.merge(batch.stop.name, 1, Int::plus)
                if (batch.stop == FaceBatchStop.NO_PENDING) { ended = "NO_PENDING"; break }
            }
            val wallMs = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            val endNano = System.nanoTime()
            plan?.let { it.scanStartNs = startNano; it.scanEndNs = endNano; it.mark("end_before_close", full = true) }
            // PERF-4F: sessions are closed inside the timed end-to-end figure; the finally below only
            // repeats the (idempotent) close when this run fails earlier.
            val cleanupMs = plan?.close()
            plan?.mark("after_close", full = true)
            val gc = gcDelta(gcBefore, gcStats())
            val progress = checkNotNull(store.progress(epoch))
            val faces = rows.map { row ->
                val key = row.toDurableFaceKey().canonicalMediaKey
                val vectors = store.embeddingRecords(epoch, key).associateBy { it.nativeFaceUid }
                store.observationRecords(epoch, key).map { o ->
                    val e = vectors[o.nativeFaceUid]
                    val v = e?.vector ?: FloatArray(0)
                    StoredFace(
                        listOf(o.box.left, o.box.top, o.box.right, o.box.bottom).map { it.toRawBits() },
                        o.frameMs, o.quality?.score?.toRawBits(), o.quality?.qualityVersion,
                        o.quality?.belowSizeFloor, e?.mediaRevision ?: "missing",
                        e?.modelVersion ?: "missing", v.map { it.toRawBits() })
                }
            }
            val problems = ArrayList<String>()
            if (ended != "NO_PENDING") problems += "batch loop ended on $ended (stops $stops)"
            if (progress.processed != rows.size) problems += "processed ${progress.processed} of ${rows.size}"
            if (progress.failed != 0) problems += "failed ${progress.failed}"
            if (progress.pending != 0) problems += "queued ${progress.pending}"
            if (progress.running != 0) problems += "running ${progress.running}"
            if (progress.observations != EXPECTED_FACES) problems += "observations ${progress.observations}"
            val stored = faces.sumOf { it.size }
            if (stored != EXPECTED_FACES) problems += "readable faces $stored"
            val missing = faces.sumOf { s -> s.count { it.model == "missing" } }
            if (setup.quality && missing != 0) problems += "faces without embedding $missing"
            val badVectors = faces.sumOf { s -> s.count { f -> f.model != "missing" &&
                (f.vectorBits.size != SFaceModel.DIMENSION ||
                    f.vectorBits.any { !Float.fromBits(it).isFinite() }) } }
            if (badVectors != 0) problems += "vectors with wrong dimension or non-finite values $badVectors"
            val json = summary(t, wallMs, progress.processed).put("name", name)
                .put("setup", setup.toString())
                .put("yunet_intra_op_threads", setup.yunetThreads)
                .put("sface_intra_op_threads", setup.sfaceThreads)
                .put("failed", progress.failed)
                .put("queued", progress.pending).put("running", progress.running)
                .put("observations", progress.observations).put("embeddings", stored - missing)
                .put("batch_stops", JSONObject(stops as Map<*, *>)).put("ended", ended)
                .put("power_before", thermalBefore).put("power_after", powerState())
                .put("scan_start_ns", startNano).put("scan_end_ns", endNano)
                .put("gc_process_delta", gc)
                .put("valid", problems.isEmpty())
            if (plan != null) {
                if (plan.photoStartNs.size != rows.size) problems += "pipeline calls ${plan.photoStartNs.size} for ${rows.size} photos"
                val loadMs = t.loadNs.get() / 1e6
                json.put("cleanup_ms", cleanupMs ?: 0.0)
                    .put("photos_per_min_end_to_end",
                        progress.processed * 60_000.0 / (wallMs + (cleanupMs ?: 0.0)).coerceAtLeast(1.0))
                    .put("photos_per_min_steady",
                        progress.processed * 60_000.0 / (wallMs - loadMs - plan.switchNs / 1e6).coerceAtLeast(1.0))
                    .put("adaptive", plan.report(loadMs, cleanupMs ?: 0.0))
            }
            return Run(json, faces, problems)
        } finally {
            try {
                host.revoke()
                PeopleScanWorkRuntime.clear()
                store.close()
                dir.deleteRecursively()
            } finally {
                try { t.embedder?.close() } finally {
                    try { t.detector?.close() } finally { plan?.close() }
                }
            }
        }
    }

    private fun workManager(rows: List<FaceVisibleMedia>, setup: Setup): JSONObject {
        val dir = File(target.cacheDir, "bench-552-b-" + UUID.randomUUID())
        val t = Timers()
        val (host, store) = host(dir, t, setup, object : PeopleScanScheduling {
            override fun start() = PeopleScanWorkScheduler.enqueueAfterVerifiedOptIn(target)
            override fun next() = PeopleScanWorkScheduler.enqueueNextBatch(target)
            override fun later() = PeopleScanWorkScheduler.enqueueNextBatch(target, delayed = true)
            override fun cancel() = PeopleScanWorkScheduler.cancel(target)
        })
        try {
            val start = SystemClock.elapsedRealtimeNanos()
            host.start("bench-grant-b", rows)
            val epoch = checkNotNull(host.displayEpoch("bench-grant-b"))
            val deadline = SystemClock.elapsedRealtime() + 240_000
            var processed = 0
            var failed = 0
            while (SystemClock.elapsedRealtime() < deadline) {
                val p = store.progress(epoch)
                processed = p?.processed ?: 0
                failed = p?.failed ?: 0
                if (processed + failed >= rows.size) break
                Thread.sleep(50)
            }
            val wallMs = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            // #1058: only successful rows count as throughput; failures are reported apart.
            return summary(t, wallMs, processed).put("failed", failed)
                .put("timed_out", processed + failed < rows.size)
        } finally {
            PeopleScanWorkScheduler.cancel(target)
            host.revoke()
            PeopleScanWorkRuntime.clear()
            store.close()
            dir.deleteRecursively()
        }
    }
    // ---------------------------------------------------------------------
    // PERF-4B (#1390): the PERF-4A groups under a foreground gallery workload.
    // ---------------------------------------------------------------------

    /** PERF-4B run order: warmups, an idle parity reference, then three 1 -> 2 -> 1 groups. */
    private val foregroundSetups = linkedMapOf(
        "warmup_1t" to Setup(1),
        "warmup_2t" to Setup(2),
        "idle_ref_1t" to Setup(1),
        "g1_1t_a" to Setup(1), "g1_2t" to Setup(2), "g1_1t_b" to Setup(1),
        "g2_1t_a" to Setup(1), "g2_2t" to Setup(2), "g2_1t_b" to Setup(1),
        "g3_1t_a" to Setup(1), "g3_2t" to Setup(2), "g3_1t_b" to Setup(1)
    )

    /**
     * PERF-4B (#1390): face scan throughput and gallery frame cadence while
     * both run at once. Opt-in (`-e atlasFaceScanBench true`) and API 35
     * emulator only, because it writes synthetic MediaStore rows.
     *
     * The real MainActivity shows PERF-A2A's 1000 synthetic 96x72 PNGs in the
     * Pictures grid. After [FG_WARM_THROWS] unmeasured throws (so the scrolled
     * range is memory-cached), every scan run of the PERF-4A 1 -> 2 -> 1 groups
     * runs on its own thread while the instrumentation thread keeps throwing
     * the grid (PERF-A2A's real-uptime touchscreen fling and re-arming
     * Choreographer probe), from one throw before the scan starts to one throw
     * after it ends. Only frame intervals that end inside the scan window
     * count for that run, so each run's frames are the frames the scanner
     * competed with. `fg_only_a`/`fg_only_b` are the same flings with no scan.
     *
     * Asserted (as in PERF-4A): every run processes all 24 photos with the
     * expected faces, and every run persists raw-bit the same observations and
     * embeddings as `idle_ref_1t` (1 thread, activity open, no input), so
     * foreground load cannot change a result unseen; a run without a
     * foreground frame inside its scan window, or whose flings never moved
     * the grid, is invalid rather than counted as foreground. Timings and
     * frame numbers are reported, never asserted. Logcat `ATLAS_SCALE`: one
     * `face_fg_run` line per run, the summary as `face_fg_summary <i>` chunks.
     */
    @Test fun measureFaceScanUnderForegroundFling() {
        assumeTrue("opt-in: -e $ARG true", enabled)
        assumeTrue("PERF-4B writes synthetic media on API 35 emulators only", api35Emulator())
        var rows: List<FaceVisibleMedia> = emptyList()
        // Bench JPEGs exist before the activity starts, so their publication is not inside a run.
        val benchPhotos = TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    rows = insertSyntheticPhotos()
                    try {
                        base.evaluate()
                    } finally {
                        for (row in rows) target.contentResolver.delete(Uri.parse(row.uri), null, null)
                    }
                }
            }
        }
        val fixtures = SyntheticHeaderFixtures(sizes = List(FG_TILES) { 96 to 72 }, folderOf = { FG_FOLDER })
        val compose = createAndroidComposeRule<MainActivity>()
        val body = object : Statement() {
            override fun evaluate() = foregroundBody(compose, rows)
        }
        RuleChain.outerRule(S24DisplayRule()).around(PicturesTestStopRule("SMALL")).around(fixtures).around(benchPhotos).around(compose)
            .apply(body, Description.createTestDescription(javaClass, "measureFaceScanUnderForegroundFling"))
            .evaluate()
    }

    private fun api35Emulator(): Boolean = Build.VERSION.SDK_INT == 35 &&
        (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
        (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true))

    private fun foregroundBody(compose: AndroidComposeTestRule<*, MainActivity>, rows: List<FaceVisibleMedia>) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.waitUntil(120_000L) {
            val pub = vm.publishedInventory.value
            !vm.busy.value && pub.observedGrant?.images == true && pub.items.count {
                it.name.startsWith("IMG_HEADER_FIXTURE_") && it.relativePath == "Pictures/$FG_FOLDER/"
            } >= FG_TILES
        }
        compose.waitUntil(60_000L) {
            (compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 50f
        }
        compose.waitForIdle()
        assertTrue("PERF-4B must use the explicit SMALL seven-column square workload",
            compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription) == "7 columns")
        val flinger = GridFlinger(compose)
        val display = target.resources.displayMetrics
        val report = JSONObject().put("bench", "face_scan_fg_1390").put("unit", "perf_4b_1390")
            .put("photos", rows.size).put("source_px", "${WIDTH}x$HEIGHT")
            .put("cpus", Runtime.getRuntime().availableProcessors())
            .put("intra_op_threads", FaceOnnxThreads.intraOp)
            .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
            .put("cpu_model", cpuModel()).put("device", "${Build.MANUFACTURER}/${Build.MODEL}")
            .put("screen", "${display.widthPixels}x${display.heightPixels}@${display.densityDpi}")
            .put("refresh_hz", flinger.hz.toDouble())
            .put("frame_budget_ms", flinger.budgetNs / 1e6)
            .put("over_budget_rule", "interval > 1.5 x refresh period (at least one vsync skipped), as PERF-A2A")
            .put("foreground_zoom_stop", "SMALL").put("foreground_columns", 7)
            .put("foreground", "MainActivity Pictures SMALL seven-column grid, $FG_TILES synthetic 96x72 PNGs, " +
                "$FG_WARM_THROWS warm throws, then continuous real-uptime flings (2 down, 2 up) across each scan")
            .put("scanner_thread", "one instrumentation-process thread at default priority, as the worker's coroutine")
            .put("power_start", powerState())
        val problems = ArrayList<String>()
        repeat(FG_WARM_THROWS) { flinger.fling() }
        report.put("fg_only_a", foregroundOnly(flinger))
        val results = LinkedHashMap<String, Run>()
        for ((name, setup) in foregroundSetups) {
            val run = if (name == "idle_ref_1t") {
                inProcess(rows, setup, name).also { it.json.put("foreground", "none: activity open, no input") }
            } else {
                withForeground(flinger, rows, setup, name)
            }
            results[name] = run
            Log.i("ATLAS_SCALE", "face_fg_run " + run.json)
        }
        report.put("fg_only_b", foregroundOnly(flinger))
        val reference = results.getValue("idle_ref_1t")
        val equality = JSONObject()
        for ((name, run) in results) {
            val diff = firstDifference(reference.faces, run.faces)
            equality.put(name, diff ?: "equal")
            if (diff != null) run.problems += "differs from idle_ref_1t: $diff"
            run.json.put("valid", run.problems.isEmpty())
            problems += run.problems.map { "$name: $it" }
        }
        val runs = JSONObject()
        for ((name, run) in results) runs.put(name, run.json)
        report.put("in_process", runs)
            .put("equality_vs_idle_ref_1t", equality)
            .put("equality_all", equality.keys().asSequence().all { equality.get(it) == "equal" })
            .put("thread_gate", threadGate(results))
            .put("frame_pairs", framePairs(results))
            .put("power_end", powerState())
            .put("problems", JSONArray(problems))
        val text = report.toString()
        text.chunked(3000).forEachIndexed { i, part -> Log.i("ATLAS_SCALE", "face_fg_summary $i $part") }
        Log.i("ATLAS_FACE", "scan_rate_fg ${report.optJSONObject("thread_gate")}")
        println(text)
        assertTrue("PERF-4B validity/equality: $problems", problems.isEmpty())
    }

    // ---------------------------------------------------------------------
    // PERF-4C (#1461): SFace sub-stages and the opt-in reusable input tensor.
    // ---------------------------------------------------------------------

    /** Production thread budget of PERF-4B's matched groups: one intra-op thread throughout. */
    private val base1 = Setup(1)
    private val reuse1 = Setup(1, reuse = true)

    /**
     * PERF-4C run order. Warmups of both paths; `ref_base` is the parity reference (production
     * path, activity open, no input); `prof_base`/`prof_reuse` time the SFace sub-stages, and
     * `ref_base` against `prof_base` shows what the timers themselves cost. Then three matched
     * base -> reuse -> base groups idle, then three under the PERF-4B grid fling.
     */
    private val reuseSetups: List<Pair<String, Setup>> = buildList {
        add("warmup_base" to base1); add("warmup_reuse" to reuse1)
        add("ref_base" to base1)
        add("prof_base" to base1.copy(profile = true)); add("prof_reuse" to reuse1.copy(profile = true))
        for (mode in listOf("idle", "fg")) for (g in 1..3) {
            add("${mode}_g${g}_base_a" to base1); add("${mode}_g${g}_reuse" to reuse1); add("${mode}_g${g}_base_b" to base1)
        }
    }

    /**
     * PERF-4C (#1461): does reusing one direct ORT input tensor speed up SFace, with the
     * same persisted results and no gallery cadence loss? Opt-in (`-e atlasFaceScanBench
     * true`), API 35 emulators only; the same synthetic photos, fresh stores, fling,
     * Choreographer probe and parity checks as PERF-4B, all at one intra-op thread (the
     * production policy; the 2-thread question is #1390's, not this test's).
     *
     * Asserted: every run processes 24/24 photos with 48 faces, no failure, queue or
     * running row, ending on NO_PENDING, and persists raw-bit the same observations,
     * quality and embeddings as `ref_base`; a foreground run must overlap real grid
     * frames. Timings, sub-stages, GC counters and frames are reported, never asserted.
     * Logcat `ATLAS_SCALE`: `face_reuse_run` per run, `face_reuse_summary <i>` chunks.
     */
    @Test fun measureSFaceInputReuse() {
        assumeTrue("opt-in: -e $ARG true", enabled)
        assumeTrue("PERF-4C writes synthetic media on API 35 emulators only", api35Emulator())
        var rows: List<FaceVisibleMedia> = emptyList()
        val benchPhotos = TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    rows = insertSyntheticPhotos()
                    try {
                        base.evaluate()
                    } finally {
                        for (row in rows) target.contentResolver.delete(Uri.parse(row.uri), null, null)
                    }
                }
            }
        }
        val fixtures = SyntheticHeaderFixtures(sizes = List(FG_TILES) { 96 to 72 }, folderOf = { FG_FOLDER })
        val compose = createAndroidComposeRule<MainActivity>()
        val body = object : Statement() {
            override fun evaluate() = reuseBody(compose, rows)
        }
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(benchPhotos).around(compose)
            .apply(body, Description.createTestDescription(javaClass, "measureSFaceInputReuse"))
            .evaluate()
    }

    private fun reuseBody(compose: AndroidComposeTestRule<*, MainActivity>, rows: List<FaceVisibleMedia>) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.waitUntil(120_000L) {
            val pub = vm.publishedInventory.value
            !vm.busy.value && pub.observedGrant?.images == true && pub.items.count {
                it.name.startsWith("IMG_HEADER_FIXTURE_") && it.relativePath == "Pictures/$FG_FOLDER/"
            } >= FG_TILES
        }
        compose.waitUntil(60_000L) {
            (compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 50f
        }
        compose.waitForIdle()
        val flinger = GridFlinger(compose)
        val display = target.resources.displayMetrics
        val report = JSONObject().put("bench", "face_scan_reuse_1461").put("unit", "perf_4c_1461")
            .put("photos", rows.size).put("source_px", "${WIDTH}x$HEIGHT")
            .put("cpus", Runtime.getRuntime().availableProcessors())
            .put("intra_op_threads_production", FaceOnnxThreads.intraOp).put("intra_op_threads_measured", 1)
            .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
            .put("cpu_model", cpuModel()).put("device", "${Build.MANUFACTURER}/${Build.MODEL}")
            .put("screen", "${display.widthPixels}x${display.heightPixels}@${display.densityDpi}")
            .put("refresh_hz", flinger.hz.toDouble())
            .put("frame_budget_ms", flinger.budgetNs / 1e6)
            .put("over_budget_rule", "interval > 1.5 x refresh period (at least one vsync skipped), as PERF-A2A")
            .put("candidate", "SFace input: one session-local native-order direct FloatBuffer and one ORT " +
                "tensor over it, overwritten per face; base: FloatBuffer.wrap(FloatArray) per face (ORT copies " +
                "it into a new direct buffer and tensor)")
            .put("sface_timer_scope", "sface_ms_per_face spans embedWithQuality: crop, warp, input tensor, " +
                "session.run with output copy, L2 normalisation and quality")
            .put("foreground", "MainActivity Pictures grid, $FG_TILES synthetic 96x72 PNGs, " +
                "$FG_WARM_THROWS warm throws, then continuous real-uptime flings (2 down, 2 up) across each fg_ scan")
            .put("power_start", powerState())
        val problems = ArrayList<String>()
        repeat(FG_WARM_THROWS) { flinger.fling() }
        report.put("fg_only_a", foregroundOnly(flinger))
        val results = LinkedHashMap<String, Run>()
        for ((name, setup) in reuseSetups) {
            val run = if (name.startsWith("fg_")) withForeground(flinger, rows, setup, name)
                else inProcess(rows, setup, name).also { it.json.put("foreground", "none: activity open, no input") }
            run.json.put("path", if (setup.reuse) "reuse" else "base").put("profiled", setup.profile)
            results[name] = run
            Log.i("ATLAS_SCALE", "face_reuse_run " + run.json)
        }
        report.put("fg_only_b", foregroundOnly(flinger))
        val reference = results.getValue("ref_base")
        val equality = JSONObject()
        for ((name, run) in results) {
            val diff = firstDifference(reference.faces, run.faces)
            equality.put(name, diff ?: "equal")
            if (diff != null) run.problems += "differs from ref_base: $diff"
            run.json.put("valid", run.problems.isEmpty())
            problems += run.problems.map { "$name: $it" }
        }
        val runs = JSONObject()
        for ((name, run) in results) runs.put(name, run.json)
        fun rate(name: String) = results.getValue(name).json.getDouble("photos_per_min")
        fun sface(name: String) = results.getValue(name).json.getDouble("sface_ms_per_face")
        report.put("in_process", runs)
            .put("equality_vs_ref_base", equality)
            .put("equality_all", equality.keys().asSequence().all { equality.get(it) == "equal" })
            .put("profile_overhead", JSONObject()
                .put("ref_base_per_min", rate("ref_base")).put("prof_base_per_min", rate("prof_base"))
                .put("rate_change_percent", finite(100.0 * (rate("prof_base") / rate("ref_base") - 1.0)))
                .put("ref_base_sface_ms_per_face", sface("ref_base"))
                .put("prof_base_sface_ms_per_face", sface("prof_base")))
            .put("idle_gate", reuseGate(results, "idle"))
            .put("fg_gate", reuseGate(results, "fg"))
            .put("fg_frame_pairs", reuseFramePairs(results))
            .put("power_end", powerState())
            .put("problems", JSONArray(problems))
        val text = report.toString()
        text.chunked(3000).forEachIndexed { i, part -> Log.i("ATLAS_SCALE", "face_reuse_summary $i $part") }
        Log.i("ATLAS_FACE", "reuse_gate idle=${report.optJSONObject("idle_gate")} fg=${report.optJSONObject("fg_gate")}")
        println(text)
        assertTrue("PERF-4C validity/equality: $problems", problems.isEmpty())
    }

    /**
     * PERF-4C timing verdict, reported only: per group the reuse rate over the mean of its two
     * bracketing base rates; valid when all three runs are valid and the base rates drift at
     * most 5%; `meets_30pct` needs a median gain of at least 30% over three valid groups.
     */
    private fun reuseGate(results: Map<String, Run>, mode: String): JSONObject {
        val groups = JSONArray()
        val gains = ArrayList<Double>()
        val sfaceGains = ArrayList<Double>()
        for (g in 1..3) {
            val a = results.getValue("${mode}_g${g}_base_a"); val c = results.getValue("${mode}_g${g}_reuse")
            val b = results.getValue("${mode}_g${g}_base_b")
            val ra = a.json.getDouble("photos_per_min"); val rc = c.json.getDouble("photos_per_min")
            val rb = b.json.getDouble("photos_per_min")
            val base = (ra + rb) / 2.0
            val gain = if (base > 0.0) 100.0 * (rc / base - 1.0) else Double.NaN
            val drift = if (ra > 0.0) 100.0 * (rb / ra - 1.0) else Double.NaN
            val sa = a.json.getDouble("sface_ms_per_face"); val sc = c.json.getDouble("sface_ms_per_face")
            val sb = b.json.getDouble("sface_ms_per_face")
            val sfaceChange = 100.0 * (sc / ((sa + sb) / 2.0) - 1.0)
            val valid = a.problems.isEmpty() && c.problems.isEmpty() && b.problems.isEmpty() &&
                drift.isFinite() && Math.abs(drift) <= 5.0 && gain.isFinite()
            if (valid) { gains += gain; if (sfaceChange.isFinite()) sfaceGains += sfaceChange }
            groups.put(JSONObject().put("group", g).put("base_a_per_min", ra).put("reuse_per_min", rc)
                .put("base_b_per_min", rb).put("baseline_per_min", base).put("gain_percent", finite(gain))
                .put("baseline_drift_percent", finite(drift))
                .put("sface_ms_per_face_base_a", sa).put("sface_ms_per_face_reuse", sc)
                .put("sface_ms_per_face_base_b", sb).put("sface_change_percent", finite(sfaceChange))
                .put("valid", valid))
        }
        val m = median(gains)
        val verdict = when {
            gains.size < 3 -> "inconclusive"
            m >= 30.0 -> "meets_30pct"
            else -> "below_30pct"
        }
        return JSONObject().put("groups", groups).put("valid_groups", gains.size)
            .put("median_gain_percent", finite(m))
            .put("median_sface_change_percent", finite(median(sfaceGains))).put("verdict", verdict)
    }

    /** Per foreground group: reuse frame numbers minus the mean of its base brackets (positive = worse). */
    private fun reuseFramePairs(results: Map<String, Run>): JSONObject {
        val groups = JSONArray()
        val overDeltas = ArrayList<Double>()
        val p95Deltas = ArrayList<Double>()
        for (g in 1..3) {
            val names = listOf("fg_g${g}_base_a", "fg_g${g}_reuse", "fg_g${g}_base_b")
            val frames = names.map { results.getValue(it).json.optJSONObject("foreground")?.optJSONObject("frames") }
            val valid = names.all { results.getValue(it).problems.isEmpty() } && frames.all { it != null }
            fun pick(key: String) = frames.map { it?.optDouble(key, Double.NaN) ?: Double.NaN }
            val over = pick("over_budget_pct"); val p95 = pick("interval_p95_ms")
            val dOver = over[1] - (over[0] + over[2]) / 2.0
            val dP95 = p95[1] - (p95[0] + p95[2]) / 2.0
            if (valid && dOver.isFinite() && dP95.isFinite()) { overDeltas += dOver; p95Deltas += dP95 }
            groups.put(JSONObject().put("group", g).put("valid", valid)
                .put("over_budget_pct_base_a", finite(over[0])).put("over_budget_pct_reuse", finite(over[1]))
                .put("over_budget_pct_base_b", finite(over[2])).put("over_budget_pct_delta", finite(dOver))
                .put("p95_ms_base_a", finite(p95[0])).put("p95_ms_reuse", finite(p95[1]))
                .put("p95_ms_base_b", finite(p95[2])).put("p95_ms_delta", finite(dP95)))
        }
        return JSONObject().put("groups", groups).put("valid_groups", overDeltas.size)
            .put("median_over_budget_pct_delta", finite(median(overDeltas)))
            .put("median_p95_ms_delta", finite(median(p95Deltas)))
            .put("verdict", "reported_only")
    }

    // ---------------------------------------------------------------------
    // PERF-4D (#125): isolate SFace intra-op threads (1/2 vs 1/1, with 2/2 control).
    // ---------------------------------------------------------------------

    /** Production 1/1, candidate 1/2 (YuNet=1, SFace=2) and contemporaneous 2/2 control. */
    private val threads11 = Setup(yunetThreads = 1, sfaceThreads = 1)
    private val threads12 = Setup(yunetThreads = 1, sfaceThreads = 2)
    private val threads22 = Setup(yunetThreads = 2, sfaceThreads = 2)

    private data class Pass(val key: String, val setup: Setup, val spinning: Spinning? = null)

    /**
     * PERF-4D run order: idle warmups of all three thread setups, idle production parity
     * reference (`idle_ref_1_1`), three matched idle groups, then foreground grid warmups
     * plus foreground warmups of all three setups before `fg_only_a` and three matched
     * foreground groups. Each group chains `1/1_a -> 1/2 -> 1/1_b -> 2/2 -> 1/1_c` so both
     * candidate 1/2 (`1/1_a`, `1/1_b`) and contemporaneous control 2/2 (`1/1_b`, `1/1_c`)
     * have immediate matched baseline-candidate-baseline brackets.
     */
    private fun sfaceThreadSetups(base: Pass, candidate: Pass, control: Pass) = buildList {
        for (mode in listOf("idle", "fg")) {
            val warmup = if (mode == "idle") "warmup" else "fg_warmup"
            for (pass in listOf(base, candidate, control)) add("${warmup}_${pass.key}" to pass)
            if (mode == "idle") add("idle_ref_1_1" to base)
            for (g in 1..3) {
                val prefix = "${mode}_g${g}_"
                add(prefix + "1_1_a" to base)
                add(prefix + candidate.key to candidate)
                add(prefix + "1_1_b" to base)
                add(prefix + control.key to control)
                add(prefix + "1_1_c" to base)
            }
        }
    }

    /**
     * PERF-4D (#125): measure whether retaining YuNet at 1 intra-op thread while giving
     * dominant SFace 2 intra-op threads (1/2) improves throughput under foreground contention
     * compared with production 1/1, with 2/2 measured contemporaneously as a control.
     * Opt-in (`-e atlasFaceScanBench true`) and API 35 emulators only.
     *
     * Quality stays enabled, ordinary input allocation, CPU execution provider, pinned models,
     * decode bounds, scanner budgets, eligibility, corpus and source order stay identical.
     * Asserted: every run processes 24/24 photos with 48 expected faces, no failures or
     * outstanding work, NO_PENDING termination, and raw-bit identical persisted observations,
     * quality, model/revision and finite embeddings against `idle_ref_1_1`; foreground runs
     * must overlap real grid frames. Timings and frame deltas are reported, never asserted.
     * Logcat `ATLAS_SCALE`: `face_sface_threads_run` per pass and `face_sface_threads_summary <i>`.
     */
    @Test fun measureSFaceThreadBudget() = runSFaceBenchmark(spinTest = false)

    /** PERF-4E (#125): isolate SFace spinning at 1/2 against default 1/2 and production 1/1. */
    @Test fun measureSFaceWorkerSpinning() = runSFaceBenchmark(spinTest = true)

    private fun runSFaceBenchmark(spinTest: Boolean) {
        val unit = if (spinTest) "PERF-4E" else "PERF-4D"
        val method = if (spinTest) "measureSFaceWorkerSpinning" else "measureSFaceThreadBudget"
        assumeTrue("opt-in: -e $ARG true", enabled)
        assumeTrue("$unit writes synthetic media on API 35 emulators only", api35Emulator())
        if (spinTest) assumeTrue("PERF-4E requires 2 vCPUs", Runtime.getRuntime().availableProcessors() == 2)
        var rows: List<FaceVisibleMedia> = emptyList()
        val benchPhotos = TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    rows = insertSyntheticPhotos()
                    try {
                        base.evaluate()
                    } finally {
                        for (row in rows) target.contentResolver.delete(Uri.parse(row.uri), null, null)
                    }
                }
            }
        }
        val fixtures = SyntheticHeaderFixtures(sizes = List(FG_TILES) { 96 to 72 }, folderOf = { FG_FOLDER })
        val compose = createAndroidComposeRule<MainActivity>()
        val body = object : Statement() {
            override fun evaluate() = sfaceThreadsBody(compose, rows, spinTest, unit)
        }
        RuleChain.outerRule(S24DisplayRule()).around(PicturesTestStopRule("SMALL")).around(fixtures).around(benchPhotos).around(compose)
            .apply(body, Description.createTestDescription(javaClass, method))
            .evaluate()
    }

    private fun sfaceThreadsBody(
        compose: AndroidComposeTestRule<*, MainActivity>, rows: List<FaceVisibleMedia>, spinTest: Boolean, unit: String
    ) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.waitUntil(120_000L) {
            val pub = vm.publishedInventory.value
            !vm.busy.value && pub.observedGrant?.images == true && pub.items.count {
                it.name.startsWith("IMG_HEADER_FIXTURE_") && it.relativePath == "Pictures/$FG_FOLDER/"
            } >= FG_TILES
        }
        compose.waitUntil(60_000L) {
            (compose.onAllNodesWithTag(GRID_TAG).fetchSemanticsNodes().firstOrNull()?.config
                ?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 50f
        }
        compose.waitForIdle()
        assertTrue("$unit must use the explicit SMALL seven-column square workload",
            compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription) == "7 columns")
        val flinger = GridFlinger(compose)
        val display = target.resources.displayMetrics
        val tag = if (spinTest) "sface_spinning" else "sface_threads"
        val (base, candidate, control) = if (spinTest) {
            // Profile all arms equally, including the reference and warmups.
            val two = threads12.copy(profile = true)
            Triple(Pass("1_1", threads11.copy(profile = true), Spinning.DEFAULT),
                Pass("1_2_disabled", two, Spinning.DISABLED), Pass("1_2_default", two, Spinning.DEFAULT))
        } else {
            Triple(Pass("1_1", threads11), Pass("1_2", threads12), Pass("2_2", threads22))
        }
        fun configuration(pass: Pass, role: String) = JSONObject()
            .put("yunet", pass.setup.yunetThreads).put("sface", pass.setup.sfaceThreads).put("role", role)
            .also { json -> pass.spinning?.let { json.put("session.intra_op.allow_spinning", it.setting) } }
        val report = JSONObject().put("bench", "face_scan_${tag}_125")
            .put("unit", if (spinTest) "perf_4e_125" else "perf_4d_125")
            .put("photos", rows.size).put("source_px", "${WIDTH}x$HEIGHT")
            .put("cpus", Runtime.getRuntime().availableProcessors())
            .put("intra_op_threads_production", FaceOnnxThreads.intraOp)
            .put("configurations", JSONObject()
                .put("1/1", configuration(base, "production_baseline"))
                .put(candidate.key.replace('_', '/'), configuration(candidate, "candidate"))
                .put(control.key.replace('_', '/'), configuration(control, "control")))
            .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
            .put("cpu_model", cpuModel()).put("device", "${Build.MANUFACTURER}/${Build.MODEL}")
            .put("screen", "${display.widthPixels}x${display.heightPixels}@${display.densityDpi}")
            .put("refresh_hz", flinger.hz.toDouble())
            .put("frame_budget_ms", flinger.budgetNs / 1e6)
            .put("over_budget_rule", "interval > 1.5 x refresh period (at least one vsync skipped), as PERF-A2A")
            .put("foreground_zoom_stop", "SMALL").put("foreground_columns", 7)
            .put("foreground", "MainActivity Pictures SMALL seven-column grid, $FG_TILES synthetic 96x72 PNGs, " +
                "$FG_WARM_THROWS warm throws and 3 foreground warmup scans, then continuous real-uptime flings " +
                "(2 down, 2 up) across each fg_ scan")
            .put("scanner_thread", "one instrumentation-process thread at default priority, as the worker's coroutine")
            .put("power_start", powerState())
        val problems = ArrayList<String>()
        val results = LinkedHashMap<String, Run>()
        var fgStarted = false
        if (spinTest) report.put("ort_version", ai.onnxruntime.OrtEnvironment.getEnvironment().version)
            .put("provider", "CPU").put("quality", true).put("reuse_input_tensor", false)
        for ((name, pass) in sfaceThreadSetups(base, candidate, control)) {
            val setup = pass.setup
            val isFg = name.startsWith("fg_")
            if (isFg && !fgStarted) {
                fgStarted = true
                repeat(FG_WARM_THROWS) { flinger.fling() }
            }
            if (name == "fg_g1_1_1_a") {
                report.put("fg_only_a", foregroundOnly(flinger))
            }
            val run = if (isFg) withForeground(flinger, rows, setup, name, pass.spinning)
                else inProcess(rows, setup, name, pass.spinning).also { it.json.put("foreground", "none: activity open, no input") }
            val mode = when {
                name.startsWith("fg_warmup_") -> "foreground_warmup"
                isFg -> "foreground"
                name.startsWith("idle_g") -> "idle"
                name == "idle_ref_1_1" -> "idle_reference"
                else -> "warmup"
            }
            run.json.put("config", "${setup.yunetThreads}/${setup.sfaceThreads}").put("mode", mode)
            if (spinTest) {
                run.json.put("sface_intra_op_allow_spinning", checkNotNull(pass.spinning).setting)
                if (run.json.getInt("processed") != PHOTOS || run.json.getInt("faces") != EXPECTED_FACES)
                    run.problems += "expected $PHOTOS successful photos and $EXPECTED_FACES detections"
                if (run.faces.flatten().any { it.qualityBits == null || it.model != SFaceModel.EMBEDDER_VERSION })
                    run.problems += "missing quality or unexpected SFace model"
                run.json.put("valid", run.problems.isEmpty())
            }
            results[name] = run
            Log.i("ATLAS_SCALE", "face_${tag}_run " + run.json)
        }
        report.put("fg_only_b", foregroundOnly(flinger))
        val reference = results.getValue("idle_ref_1_1")
        val equality = JSONObject()
        for ((name, run) in results) {
            val diff = firstDifference(reference.faces, run.faces)
            equality.put(name, diff ?: "equal")
            if (diff != null) run.problems += "differs from idle_ref_1_1: $diff"
            run.json.put("valid", run.problems.isEmpty())
            problems += run.problems.map { "$name: $it" }
        }
        val runs = JSONObject()
        for ((name, run) in results) runs.put(name, run.json)
        report.put("in_process", runs)
            .put("equality_vs_idle_ref_1_1", equality)
            .put("equality_all", equality.keys().asSequence().all { equality.get(it) == "equal" })
        fun gates(mode: String): Pair<JSONObject, JSONObject> {
            val test = sfaceThreadGate(results, mode, candidate.key, "1_1_a", "1_1_b")
            val comparison = sfaceThreadGate(results, mode, control.key, "1_1_b", "1_1_c")
            report.put("${mode}_gate_${candidate.key}", test).put("${mode}_gate_${control.key}", comparison)
            if (spinTest) report.put("${mode}_disabled_vs_default", spinningDifference(test, comparison))
            return test to comparison
        }
        val (idleTest, idleControl) = gates("idle")
        val (fgTest, fgControl) = gates("fg")
        report.put("fg_frame_pairs_${candidate.key}", sfaceThreadFramePairs(results, candidate.key, "1_1_a", "1_1_b"))
            .put("fg_frame_pairs_${control.key}", sfaceThreadFramePairs(results, control.key, "1_1_b", "1_1_c"))
            .put("power_end", powerState())
            .put("problems", JSONArray(problems))
        val text = report.toString()
        text.chunked(3000).forEachIndexed { i, part -> Log.i("ATLAS_SCALE", "face_${tag}_summary $i $part") }
        Log.i("ATLAS_FACE", "${tag}_gate idle_${candidate.key}=$idleTest fg_${candidate.key}=$fgTest " +
            "idle_${control.key}=$idleControl fg_${control.key}=$fgControl")
        println(text)
        assertTrue("$unit validity/equality: $problems", problems.isEmpty())
    }

    /** Compare only matched groups where both independent production brackets passed. */
    private fun spinningDifference(disabled: JSONObject, default: JSONObject): JSONObject {
        val groups = JSONArray()
        val differences = ArrayList<Double>()
        for (i in 0 until 3) {
            val a = disabled.getJSONArray("groups").getJSONObject(i)
            val b = default.getJSONArray("groups").getJSONObject(i)
            val valid = a.getBoolean("valid") && b.getBoolean("valid")
            val delta = a.optDouble("gain_percent", Double.NaN) - b.optDouble("gain_percent", Double.NaN)
            if (valid) differences += delta
            groups.put(JSONObject().put("group", i + 1).put("valid", valid)
                .put("paired_gain_delta_pp", finite(delta))
                .put("photos_per_min_delta", a.getDouble("candidate_per_min") - b.getDouble("candidate_per_min")))
        }
        return JSONObject().put("groups", groups).put("valid_groups", differences.size)
            .put("median_paired_gain_delta_pp", finite(median(differences)))
            .put("conclusive", differences.size == 3)
    }

    /**
     * PERF-4D paired throughput verdict (reported only): candidate rate over the mean of its
     * two bracketing 1/1 baseline runs; valid when all three runs are valid and absolute
     * baseline drift is at most 5%; `meets_30pct` needs median gain >= 30% over 3 valid groups.
     */
    private fun sfaceThreadGate(
        results: Map<String, Run>, mode: String, candidate: String, leftBase: String, rightBase: String,
        rateKey: String = "photos_per_min"
    ): JSONObject {
        val groups = JSONArray()
        val gains = ArrayList<Double>()
        val yunetChanges = ArrayList<Double>()
        val sfaceChanges = ArrayList<Double>()
        for (g in 1..3) {
            val a = results.getValue("${mode}_g${g}_$leftBase")
            val c = results.getValue("${mode}_g${g}_$candidate")
            val b = results.getValue("${mode}_g${g}_$rightBase")
            val ra = a.json.getDouble(rateKey)
            val rc = c.json.getDouble(rateKey)
            val rb = b.json.getDouble(rateKey)
            val base = (ra + rb) / 2.0
            val gain = if (base > 0.0) 100.0 * (rc / base - 1.0) else Double.NaN
            val drift = if (ra > 0.0) 100.0 * (rb / ra - 1.0) else Double.NaN
            val ya = a.json.getDouble("yunet_ms_per_photo")
            val yc = c.json.getDouble("yunet_ms_per_photo")
            val yb = b.json.getDouble("yunet_ms_per_photo")
            val yBase = (ya + yb) / 2.0
            val yunetChange = if (yBase > 0.0) 100.0 * (yc / yBase - 1.0) else Double.NaN
            val sa = a.json.getDouble("sface_ms_per_face")
            val sc = c.json.getDouble("sface_ms_per_face")
            val sb = b.json.getDouble("sface_ms_per_face")
            val sBase = (sa + sb) / 2.0
            val sfaceChange = if (sBase > 0.0) 100.0 * (sc / sBase - 1.0) else Double.NaN
            val valid = a.problems.isEmpty() && c.problems.isEmpty() && b.problems.isEmpty() &&
                drift.isFinite() && Math.abs(drift) <= 5.0 && gain.isFinite()
            if (valid) {
                gains += gain
                if (yunetChange.isFinite()) yunetChanges += yunetChange
                if (sfaceChange.isFinite()) sfaceChanges += sfaceChange
            }
            groups.put(JSONObject().put("group", g)
                .put("base_a_per_min", ra).put("candidate_per_min", rc).put("base_b_per_min", rb)
                .put("baseline_per_min", base).put("gain_percent", finite(gain))
                .put("baseline_drift_percent", finite(drift))
                .put("yunet_ms_per_photo_base_a", ya).put("yunet_ms_per_photo_candidate", yc)
                .put("yunet_ms_per_photo_base_b", yb).put("yunet_change_percent", finite(yunetChange))
                .put("sface_ms_per_face_base_a", sa).put("sface_ms_per_face_candidate", sc)
                .put("sface_ms_per_face_base_b", sb).put("sface_change_percent", finite(sfaceChange))
                .put("valid", valid))
        }
        val m = median(gains)
        val verdict = when {
            gains.size < 3 -> "inconclusive"
            m >= 30.0 -> "meets_30pct"
            else -> "below_30pct"
        }
        return JSONObject().put("candidate", candidate.replace('_', '/'))
            .put("groups", groups).put("valid_groups", gains.size)
            .put("median_gain_percent", finite(m))
            .put("median_yunet_change_percent", finite(median(yunetChanges)))
            .put("median_sface_change_percent", finite(median(sfaceChanges)))
            .put("verdict", verdict)
    }

    /** Per foreground group: candidate frame numbers minus the mean of its 1/1 brackets (positive = worse). */
    private fun sfaceThreadFramePairs(
        results: Map<String, Run>, candidate: String, leftBase: String, rightBase: String, mode: String = "fg"
    ): JSONObject {
        val groups = JSONArray()
        val overDeltas = ArrayList<Double>()
        val p95Deltas = ArrayList<Double>()
        for (g in 1..3) {
            val names = listOf("${mode}_g${g}_$leftBase", "${mode}_g${g}_$candidate", "${mode}_g${g}_$rightBase")
            val frames = names.map { results.getValue(it).json.optJSONObject("foreground")?.optJSONObject("frames") }
            val valid = names.all { results.getValue(it).problems.isEmpty() } && frames.all { it != null }
            fun pick(key: String) = frames.map { it?.optDouble(key, Double.NaN) ?: Double.NaN }
            val over = pick("over_budget_pct"); val p95 = pick("interval_p95_ms")
            val dOver = over[1] - (over[0] + over[2]) / 2.0
            val dP95 = p95[1] - (p95[0] + p95[2]) / 2.0
            if (valid && dOver.isFinite() && dP95.isFinite()) { overDeltas += dOver; p95Deltas += dP95 }
            groups.put(JSONObject().put("group", g).put("valid", valid)
                .put("over_budget_pct_base_a", finite(over[0])).put("over_budget_pct_candidate", finite(over[1]))
                .put("over_budget_pct_base_b", finite(over[2])).put("over_budget_pct_delta", finite(dOver))
                .put("p95_ms_base_a", finite(p95[0])).put("p95_ms_candidate", finite(p95[1]))
                .put("p95_ms_base_b", finite(p95[2])).put("p95_ms_delta", finite(dP95)))
        }
        return JSONObject().put("candidate", candidate.replace('_', '/'))
            .put("groups", groups).put("valid_groups", overDeltas.size)
            .put("median_over_budget_pct_delta", finite(median(overDeltas)))
            .put("median_p95_ms_delta", finite(median(p95Deltas)))
            .put("verdict", "reported_only")
    }

    // ---------------------------------------------------------------------
    // PERF-4F (#125): adaptive SFace intra-op threads across idle/scrolling transitions.
    // ---------------------------------------------------------------------

    /** One arm: which SFace sessions it owns (1 thread, 2 threads or both); YuNet is always 1 thread. */
    private class Arm(val key: String, val low: Boolean, val high: Boolean) {
        val adaptive: Boolean get() = low && high
        val sfaceThreads: Int get() = if (high && !low) 2 else 1
    }

    private val arm11 = Arm("1_1", low = true, high = false)
    private val armAdaptive = Arm("adaptive", low = true, high = true)
    private val arm12 = Arm("1_2", low = false, high = true)

    /** Test-only workload signal, owned by the fling driver: true while the grid is being flung. */
    private class WorkloadSignal {
        @Volatile var scrolling = false
        @Volatile var changedNs = 0L
        fun enter(value: Boolean): Long {
            val now = System.nanoTime()
            changedNs = now
            scrolling = value
            return now
        }
    }

    /** Phases by successful-photo boundary: (first photo index, scrolling). The same in every arm. */
    private class Workload(val key: String, val steps: List<Pair<Int, Boolean>>)

    private val idleWorkload = Workload("idle", listOf(0 to false))
    private val fgWorkload = Workload("fg", listOf(0 to true))
    private val mixedWorkload = Workload("mixed", listOf(0 to false, PHOTOS / 3 to true, 2 * PHOTOS / 3 to false))

    private class Observed(val planned: Int, val photo: Int, val scrolling: Boolean, val ns: Long)

    /**
     * PERF-4F: owns the SFace sessions of one run and picks one per photo. The selection is made
     * only at the start of a photo's pipeline call, never during inference. Every session this
     * plan opened is closed by [close], which is idempotent and releases the rest if one close fails.
     */
    private class AdaptivePlan(
        val arm: Arm, val workload: Workload, val signal: WorkloadSignal,
        private val assets: android.content.res.AssetManager
    ) {
        var detector: OnnxFaceDetector? = null
        private var low: OnnxFaceEmbedder? = null
        private var high: OnnxFaceEmbedder? = null
        @Volatile private var active: OnnxFaceEmbedder? = null
        private var closed = false
        var scanStartNs = 0L
        var scanEndNs = 0L
        val photoStartNs = ArrayList<Long>()
        private val photoEndNs = ArrayList<Long>()
        private val photoYunetNs = ArrayList<Long>()
        private val photoSfaceNs = ArrayList<Long>()
        private val photoFaces = ArrayList<Int>()
        private val selected = ArrayList<Int>()
        private val applied = HashSet<Int>()
        val observed = ArrayList<Observed>()
        private val selectionEvents = JSONArray()
        private val sessionLoadMs = JSONArray()
        private val memory = JSONObject()
        var switches = 0
        var switchNs = 0L

        fun mark(label: String, full: Boolean) {
            val sample = JSONObject().put("native_heap_allocated_bytes", Debug.getNativeHeapAllocatedSize())
            if (full) {
                val info = Debug.MemoryInfo()
                Debug.getMemoryInfo(info)
                sample.put("total_pss_kb", info.totalPss).put("native_pss_kb", info.nativePss)
            }
            memory.put(label, sample)
        }

        /** Applies the phase planned at photo 0 before the scan starts. */
        fun applyInitial() {
            for ((at, scrolling) in workload.steps) if (at == 0 && applied.add(0)) {
                observed += Observed(0, 0, scrolling, signal.enter(scrolling))
            }
        }

        private fun load(threads: Int): OnnxFaceEmbedder {
            val l0 = System.nanoTime()
            val embedder = OnnxFaceEmbedder.fromAssets(assets, intraOpThreads = threads)
            sessionLoadMs.put(Math.round((System.nanoTime() - l0) / 1e4) / 100.0)
            return embedder
        }

        /** Opens this arm's sessions once; a second pipeline build in the same run reuses them. */
        fun open(): OnnxFaceEmbedder {
            active?.let { return it }
            if (arm.low) low = load(1)
            if (arm.high) high = load(2)
            mark("after_load", full = false)
            val first = if (arm.adaptive) { if (signal.scrolling) low else high } else if (arm.low) low else high
            val chosen = checkNotNull(first)
            active = chosen
            return chosen
        }

        fun beforePhoto(): OnnxFaceEmbedder {
            val index = photoStartNs.size
            for ((at, scrolling) in workload.steps) if (at == index && applied.add(at)) {
                observed += Observed(at, index, scrolling, signal.enter(scrolling))
            }
            val want = checkNotNull(
                if (arm.adaptive) { if (signal.scrolling) low else high } else if (arm.low) low else high)
            if (want !== active) {
                val s = System.nanoTime()
                active = want
                val e = System.nanoTime()
                switches++
                switchNs += e - s
                selectionEvents.put(JSONObject().put("photo", index)
                    .put("sface_threads", if (want === low) 1 else 2)
                    .put("switch_us", Math.round((e - s) / 10.0) / 100.0)
                    .put("signal_to_selection_us", Math.round((e - signal.changedNs) / 10.0) / 100.0))
            }
            selected += if (want === low) 1 else 2
            photoStartNs += System.nanoTime()
            return want
        }

        fun afterPhoto(yunetNs: Long, sfaceNs: Long, faces: Int) {
            photoEndNs += System.nanoTime(); photoYunetNs += yunetNs; photoSfaceNs += sfaceNs; photoFaces += faces
        }

        /** Closes every session this plan opened; returns the time it took in milliseconds. */
        fun close(): Double {
            if (closed) return 0.0
            closed = true
            val s = System.nanoTime()
            try { low?.close() } finally {
                try { high?.close() } finally { detector?.close() }
            }
            return (System.nanoTime() - s) / 1e6
        }

        /** Every planned boundary was observed at its photo, and each photo used the arm's own selection. */
        fun validate(): List<String> {
            val problems = ArrayList<String>()
            if (applied.size != workload.steps.size) problems += "phase boundaries observed ${applied.size} of ${workload.steps.size}"
            for (o in observed) if (o.planned != o.photo) problems += "boundary ${o.planned} observed at photo ${o.photo}"
            for (k in selected.indices) {
                val scrolling = workload.steps.last { it.first <= k }.second
                val expected = if (arm.adaptive) (if (scrolling) 1 else 2) else arm.sfaceThreads
                if (selected[k] != expected) { problems += "photo $k used ${selected[k]} SFace threads, expected $expected"; break }
            }
            return problems
        }

        fun report(loadMs: Double, cleanupMs: Double): JSONObject {
            fun r2(x: Double) = Math.round(x * 100) / 100.0
            val steps = workload.steps
            val phases = JSONArray()
            for ((i, step) in steps.withIndex()) {
                val from = step.first
                val to = if (i + 1 < steps.size) steps[i + 1].first else photoEndNs.size
                if (from >= to || to > photoEndNs.size) continue
                val startNs = if (from == 0) scanStartNs else photoEndNs[from - 1]
                val endNs = if (i + 1 < steps.size) photoEndNs[to - 1] else scanEndNs
                val ms = ((endNs - startNs) / 1e6 - (if (from == 0) loadMs else 0.0)).coerceAtLeast(1.0)
                var faces = 0L; var sface = 0L; var yunet = 0L
                for (k in from until to) { faces += photoFaces[k]; sface += photoSfaceNs[k]; yunet += photoYunetNs[k] }
                phases.put(JSONObject().put("phase", i).put("scrolling", step.second)
                    .put("first_photo", from).put("photos", to - from).put("faces", faces)
                    .put("ms_excl_model_load", r2(ms)).put("photos_per_min", (to - from) * 60_000.0 / ms)
                    .put("sface_ms_per_face", r2(sface / 1e6 / faces.coerceAtLeast(1)))
                    .put("yunet_ms_per_photo", r2(yunet / 1e6 / (to - from)))
                    .put("sface_threads_selected", JSONArray(selected.subList(from, to))))
            }
            val boundaries = JSONArray()
            for (o in observed) boundaries.put(JSONObject().put("planned_photo", o.planned)
                .put("observed_photo", o.photo).put("scrolling", o.scrolling)
                .put("ms_since_scan_start", r2((o.ns - scanStartNs) / 1e6)))
            return JSONObject().put("arm", arm.key).put("workload", workload.key)
                .put("sface_sessions_loaded", sessionLoadMs.length()).put("session_load_ms", sessionLoadMs)
                .put("resident_sface_sessions_at_end", (if (low != null) 1 else 0) + (if (high != null) 1 else 0))
                .put("selected_sface_threads", JSONArray(selected))
                .put("switches", switches).put("switch_ms_total", r2(switchNs / 1e6))
                .put("selection_events", selectionEvents).put("boundaries", boundaries)
                .put("planned_boundaries", JSONArray(steps.map { it.first }))
                .put("phases", phases).put("cleanup_ms", r2(cleanupMs))
                .put("photo_sface_ms_per_face", JSONArray(photoSfaceNs.indices.map {
                    r2(photoSfaceNs[it] / 1e6 / photoFaces[it].coerceAtLeast(1)) }))
                .put("memory", memory)
        }
    }

    /**
     * PERF-4F (#125): does selecting two SFace threads while idle and one while the grid is flung
     * keep the idle benefit without hurting scrolling, once session, switching and cleanup costs
     * are paid? Opt-in (`-e atlasFaceScanBench true`), API 35 emulators with 2 vCPUs only, and
     * separate from PERF-4D/E: production 1/1, adaptive (SFace 2 threads idle, 1 while scrolling)
     * and fixed 1/2 control, with YuNet at one thread throughout, over idle, foreground and mixed
     * (8 idle, 8 scrolling, 8 idle photos in one scan) workloads, three matched groups each.
     *
     * Transitions happen at predetermined photo boundaries in every arm; the adaptive arm only
     * selects between photos. Asserted: 24 successful photos, 48 faces, no failed or outstanding
     * work, NO_PENDING, raw-bit identical persisted results against `idle_ref_1_1`, boundaries
     * observed where planned, and flings that really moved the grid with frames inside the
     * scrolling phase. Timings are reported, never asserted.
     * One test per workload: the 55 runs together pass SuiteHangWatch's 600 s limit per test on
     * most emulators. Each has its own warmups and reference, and a summary with its workload.
     * Logcat `ATLAS_SCALE`: `face_adaptive_run <name> <i>` and `face_adaptive_summary_<workload> <i>` chunks.
     */
    @Test fun measureAdaptiveSFaceThreadsIdle() = measureAdaptive("measureAdaptiveSFaceThreadsIdle", idleWorkload)

    @Test fun measureAdaptiveSFaceThreadsForeground() =
        measureAdaptive("measureAdaptiveSFaceThreadsForeground", fgWorkload)

    @Test fun measureAdaptiveSFaceThreadsMixed() = measureAdaptive("measureAdaptiveSFaceThreadsMixed", mixedWorkload)

    private fun measureAdaptive(testName: String, workload: Workload) {
        assumeTrue("opt-in: -e $ARG true", enabled)
        assumeTrue("PERF-4F writes synthetic media on API 35 emulators only", api35Emulator())
        assumeTrue("PERF-4F requires 2 vCPUs", Runtime.getRuntime().availableProcessors() == 2)
        var rows: List<FaceVisibleMedia> = emptyList()
        val benchPhotos = TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    rows = insertSyntheticPhotos()
                    try {
                        base.evaluate()
                    } finally {
                        for (row in rows) target.contentResolver.delete(Uri.parse(row.uri), null, null)
                    }
                }
            }
        }
        val fixtures = SyntheticHeaderFixtures(sizes = List(FG_TILES) { 96 to 72 }, folderOf = { FG_FOLDER })
        val compose = createAndroidComposeRule<MainActivity>()
        val body = object : Statement() {
            override fun evaluate() = adaptiveBody(compose, rows, workload)
        }
        RuleChain.outerRule(S24DisplayRule()).around(PicturesTestStopRule("SMALL")).around(fixtures).around(benchPhotos).around(compose)
            .apply(body, Description.createTestDescription(javaClass, testName))
            .evaluate()
    }

    private fun adaptiveBody(
        compose: AndroidComposeTestRule<*, MainActivity>, rows: List<FaceVisibleMedia>, measured: Workload
    ) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.waitUntil(120_000L) {
            val pub = vm.publishedInventory.value
            !vm.busy.value && pub.observedGrant?.images == true && pub.items.count {
                it.name.startsWith("IMG_HEADER_FIXTURE_") && it.relativePath == "Pictures/$FG_FOLDER/"
            } >= FG_TILES
        }
        compose.waitUntil(60_000L) {
            (compose.onAllNodesWithTag(GRID_TAG).fetchSemanticsNodes().firstOrNull()?.config
                ?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 50f
        }
        compose.waitForIdle()
        assertTrue("PERF-4F must use the explicit SMALL seven-column square workload",
            compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription) == "7 columns")
        val flinger = GridFlinger(compose)
        val display = target.resources.displayMetrics
        val arms = listOf(arm11, armAdaptive, arm12)
        val report = JSONObject().put("bench", "face_scan_adaptive_sface_125").put("unit", "perf_4f_125")
            .put("workload", measured.key)
            .put("photos", rows.size).put("source_px", "${WIDTH}x$HEIGHT")
            .put("cpus", Runtime.getRuntime().availableProcessors())
            .put("intra_op_threads_production", FaceOnnxThreads.intraOp)
            .put("arms", JSONObject()
                .put("1/1", JSONObject().put("yunet", 1).put("sface", 1).put("role", "production_baseline"))
                .put("adaptive", JSONObject().put("yunet", 1).put("sface_idle", 2).put("sface_scrolling", 1)
                    .put("role", "candidate: both SFace sessions resident, selected between photos"))
                .put("1/2", JSONObject().put("yunet", 1).put("sface", 2).put("role", "control")))
            .put("workloads", JSONObject().put("idle", "24 photos, no input")
                .put("fg", "24 photos, continuous flings from before the scan to after it")
                .put("mixed", "photos 0-7 idle, 8-15 continuous flings, 16-23 idle; transitions at those photo boundaries in every arm"))
            .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.firstOrNull())
            .put("cpu_model", cpuModel()).put("device", "${Build.MANUFACTURER}/${Build.MODEL}")
            .put("screen", "${display.widthPixels}x${display.heightPixels}@${display.densityDpi}")
            .put("refresh_hz", flinger.hz.toDouble())
            .put("frame_budget_ms", flinger.budgetNs / 1e6)
            .put("over_budget_rule", "interval > 1.5 x refresh period (at least one vsync skipped), as PERF-A2A")
            .put("foreground_zoom_stop", "SMALL").put("foreground_columns", 7)
            .put("ort_version", ai.onnxruntime.OrtEnvironment.getEnvironment().version)
            .put("provider", "CPU").put("quality", true).put("reuse_input_tensor", false)
            .put("sface_intra_op_allow_spinning", "default")
            .put("rate_keys", "photos_per_min = wall; photos_per_min_end_to_end = wall + session close; " +
                "photos_per_min_steady = wall - model load - switching")
            .put("scanner_thread", "one instrumentation-process thread at default priority, as the worker's coroutine")
            .put("power_start", powerState())
        val order = ArrayList<Triple<String, Arm, Workload>>()
        fun groups(w: Workload) {
            for (g in 1..3) {
                val prefix = "${w.key}_g${g}_"
                order += Triple(prefix + "1_1_a", arm11, w)
                order += Triple(prefix + "adaptive", armAdaptive, w)
                order += Triple(prefix + "1_1_b", arm11, w)
                order += Triple(prefix + "1_2", arm12, w)
                order += Triple(prefix + "1_1_c", arm11, w)
            }
        }
        for (arm in arms) order += Triple("warmup_idle_${arm.key}", arm, idleWorkload)
        order += Triple("idle_ref_1_1", arm11, idleWorkload)
        if (measured !== idleWorkload)
            for (arm in arms) order += Triple("warmup_${measured.key}_${arm.key}", arm, measured)
        groups(measured)
        val problems = ArrayList<String>()
        val results = LinkedHashMap<String, Run>()
        var warmed = false
        for ((name, arm, workload) in order) {
            if (workload !== idleWorkload && !warmed) {
                warmed = true
                repeat(FG_WARM_THROWS) { flinger.fling() }
            }
            if (workload !== idleWorkload && name.endsWith("_g1_1_1_a")) report.put("fg_only_a", foregroundOnly(flinger))
            val run = adaptiveRun(flinger, rows, arm, workload, name)
            val role = when {
                name.startsWith("warmup_") -> "warmup"
                name == "idle_ref_1_1" -> "idle_reference"
                else -> "measured"
            }
            run.json.put("config", arm.key).put("workload", workload.key).put("role", role)
            run.json.put("arm", arm.key)
            if (run.json.getInt("processed") != PHOTOS || run.json.getInt("faces") != EXPECTED_FACES)
                run.problems += "expected $PHOTOS successful photos and $EXPECTED_FACES detections"
            if (run.faces.flatten().any { it.qualityBits == null || it.model != SFaceModel.EMBEDDER_VERSION })
                run.problems += "missing quality or unexpected SFace model"
            run.json.put("valid", run.problems.isEmpty())
            results[name] = run
            run.json.toString().chunked(3000).forEachIndexed { i, part ->
                Log.i("ATLAS_SCALE", "face_adaptive_run $name $i $part")
            }
        }
        if (measured !== idleWorkload) report.put("fg_only_b", foregroundOnly(flinger))
        val reference = results.getValue("idle_ref_1_1")
        val equality = JSONObject()
        for ((name, run) in results) {
            val diff = firstDifference(reference.faces, run.faces)
            equality.put(name, diff ?: "equal")
            if (diff != null) run.problems += "differs from idle_ref_1_1: $diff"
            run.json.put("valid", run.problems.isEmpty())
            problems += run.problems.map { "$name: $it" }
        }
        val runs = JSONObject()
        for ((name, run) in results) runs.put(name, run.json)
        report.put("in_process", runs)
            .put("equality_vs_idle_ref_1_1", equality)
            .put("equality_all", equality.keys().asSequence().all { equality.get(it) == "equal" })
        val gates = JSONObject()
        measured.let { w ->
            for ((label, key) in listOf("end_to_end" to "photos_per_min_end_to_end", "steady" to "photos_per_min_steady",
                "wall" to "photos_per_min")) {
                gates.put("${w.key}_${label}_adaptive", sfaceThreadGate(results, w.key, "adaptive", "1_1_a", "1_1_b", key))
                gates.put("${w.key}_${label}_1_2", sfaceThreadGate(results, w.key, "1_2", "1_1_b", "1_1_c", key))
                gates.put("${w.key}_${label}_adaptive_vs_1_2", adaptiveVsFixed(results, w.key, key))
            }
            if (w !== idleWorkload) {
                gates.put("${w.key}_frames_adaptive", sfaceThreadFramePairs(results, "adaptive", "1_1_a", "1_1_b", w.key))
                gates.put("${w.key}_frames_1_2", sfaceThreadFramePairs(results, "1_2", "1_1_b", "1_1_c", w.key))
            }
            gates.put("${w.key}_phase_medians", phaseMedians(results, w.key, arms))
        }
        report.put("gates", gates).put("power_end", powerState()).put("problems", JSONArray(problems))
        val text = report.toString()
        text.chunked(3000).forEachIndexed { i, part ->
            Log.i("ATLAS_SCALE", "face_adaptive_summary_${measured.key} $i $part")
        }
        println(text)
        assertTrue("PERF-4F validity/equality: $problems", problems.isEmpty())
    }

    /** Adaptive rate over the fixed 1/2 rate of the same group; groups with an invalid run are left out. */
    private fun adaptiveVsFixed(results: Map<String, Run>, mode: String, rateKey: String): JSONObject {
        val groups = JSONArray()
        val gains = ArrayList<Double>()
        for (g in 1..3) {
            val a = results.getValue("${mode}_g${g}_adaptive"); val f = results.getValue("${mode}_g${g}_1_2")
            val gain = 100.0 * (a.json.getDouble(rateKey) / f.json.getDouble(rateKey) - 1.0)
            val valid = a.problems.isEmpty() && f.problems.isEmpty() && gain.isFinite()
            if (valid) gains += gain
            groups.put(JSONObject().put("group", g).put("adaptive_per_min", a.json.getDouble(rateKey))
                .put("fixed_1_2_per_min", f.json.getDouble(rateKey)).put("gain_percent", finite(gain)).put("valid", valid))
        }
        return JSONObject().put("groups", groups).put("valid_groups", gains.size)
            .put("median_gain_percent", finite(median(gains))).put("verdict", "reported_only")
    }

    /** Median per arm and phase over the measured runs of a workload (rates exclude model load). */
    private fun phaseMedians(results: Map<String, Run>, mode: String, arms: List<Arm>): JSONObject {
        val out = JSONObject()
        for (arm in arms) {
            val runs = results.filter { (n, r) -> n.startsWith("${mode}_g") && r.json.optString("arm") == arm.key && r.problems.isEmpty() }
                .values.map { it.json.getJSONObject("adaptive").getJSONArray("phases") }
            val phases = JSONArray()
            val count = runs.minOfOrNull { it.length() } ?: 0
            for (i in 0 until count) {
                phases.put(JSONObject().put("phase", i).put("runs", runs.size)
                    .put("scrolling", runs.first().getJSONObject(i).getBoolean("scrolling"))
                    .put("median_photos_per_min", finite(median(runs.map { it.getJSONObject(i).getDouble("photos_per_min") })))
                    .put("median_sface_ms_per_face", finite(median(runs.map { it.getJSONObject(i).getDouble("sface_ms_per_face") }))))
            }
            out.put(arm.key.replace('_', '/'), phases)
        }
        return out
    }

    /**
     * One PERF-4F scan. The fling driver (this thread) throws the grid while its signal says
     * scrolling; the scan thread flips that signal at the planned photo boundary, so every arm sees the
     * same work. Validity needs the planned boundaries observed, real grid movement and frames
     * inside each scrolling phase.
     */
    private fun adaptiveRun(
        flinger: GridFlinger, rows: List<FaceVisibleMedia>, arm: Arm, workload: Workload, name: String
    ): Run {
        val signal = WorkloadSignal()
        val plan = AdaptivePlan(arm, workload, signal, target.assets)
        plan.applyInitial()
        val setup = Setup(1, arm.sfaceThreads)
        val throws = ArrayList<FgThrow>()
        val result = AtomicReference<Run?>(null)
        val failure = AtomicReference<Throwable?>(null)
        val scanner = Thread({
            try { result.set(inProcess(rows, setup, name, null, plan)) } catch (t: Throwable) { failure.set(t) }
        }, "perf-4f-scan-$name")
        try {
            if (signal.scrolling) throws += flinger.fling()
            scanner.start()
            // Idle: look at the signal every 5 ms, or stop at once when the scan ends.
            while (scanner.isAlive) { if (signal.scrolling) throws += flinger.fling() else scanner.join(5) }
            if (signal.scrolling) throws += flinger.fling()
        } finally {
            if (scanner.state != Thread.State.NEW) scanner.join()
            plan.close()
        }
        failure.get()?.let { throw AssertionError("scan run $name threw", it) }
        val run = checkNotNull(result.get()) { "scan run $name returned nothing" }
        run.problems += plan.validate()
        val from = run.json.getLong("scan_start_ns")
        val to = run.json.getLong("scan_end_ns")
        // Scrolling windows: from each observed scroll entry to the next observed boundary or the scan end.
        val windows = ArrayList<Pair<Long, Long>>()
        for ((i, o) in plan.observed.withIndex()) if (o.scrolling) {
            val end = if (i + 1 < plan.observed.size) plan.observed[i + 1].ns else to
            windows += maxOf(o.ns, from) to minOf(end, to)
        }
        if (windows.isEmpty()) {
            if (throws.isNotEmpty()) run.problems += "grid was flung in a workload without scrolling"
            run.json.put("foreground", "none: activity open, no input")
            return run
        }
        val intervals = ArrayList<Long>()
        var covered = 0L
        var inside = 0
        var scrolled = 0
        for (t in throws) {
            for ((ws, we) in windows) {
                val overlap = minOf(t.endNs, we) - maxOf(t.startNs, ws)
                if (overlap > 0) {
                    covered += overlap
                    inside++
                    if (Math.abs(t.scrollDelta) > 1f) scrolled++
                }
                t.stamps.filter { it > 0 }.zipWithNext().forEach { (a, b) ->
                    if (b > a && b in ws..we) intervals += b - a
                }
            }
        }
        val windowNs = windows.sumOf { it.second - it.first }.coerceAtLeast(1)
        val coverage = 100.0 * covered / windowNs
        if (scrolled == 0) run.problems += "no fling inside the scrolling phase moved the grid"
        if (intervals.isEmpty()) run.problems += "no foreground frame interval inside the scrolling phase"
        // Coverage is reported only: a capture ends 12 frames after the finger lifts and the driver
        // then waits for Compose to go idle, so it is frame-capture cover, not scrolling time.
        val whole = workload.steps.size == 1
        val spans = !whole || (throws.first().startNs <= from && throws.last().endNs >= to)
        if (!spans) run.problems += "foreground did not span the scan window"
        val latencies = JSONArray()
        val tails = JSONArray()
        for (o in plan.observed) if (o.scrolling && o.ns >= from) {
            val first = throws.firstOrNull { it.startNs >= o.ns }
            latencies.put(if (first == null) "no_fling" else Math.round((first.startNs - o.ns) / 1e4) / 100.0)
        }
        for ((i, o) in plan.observed.withIndex()) if (!o.scrolling && i > 0) {
            val last = throws.lastOrNull { it.startNs < o.ns }
            tails.put(if (last == null) "no_fling" else Math.round(maxOf(0L, last.endNs - o.ns) / 1e4) / 100.0)
        }
        run.json.put("foreground", JSONObject()
            .put("throws", throws.size).put("throws_in_scan", inside).put("throws_in_scan_scrolled", scrolled)
            .put("capture_coverage_percent", finite(coverage)).put("spans_scan", spans)
            .put("first_fling_start_after_signal_ms", latencies)
            .put("fling_tail_after_scroll_end_ms", tails)
            .put("frames", frameStats(intervals, flinger.budgetNs)))
            .put("valid", run.problems.isEmpty())
        return run
    }

    /** One scan run on its own thread, with flings from before its start until after its end. */
    private fun withForeground(
        flinger: GridFlinger, rows: List<FaceVisibleMedia>, setup: Setup, name: String, spinning: Spinning? = null
    ): Run {
        val throws = ArrayList<FgThrow>()
        throws += flinger.fling()
        val result = AtomicReference<Run?>(null)
        val failure = AtomicReference<Throwable?>(null)
        val scanner = Thread({
            try { result.set(inProcess(rows, setup, name, spinning)) } catch (t: Throwable) { failure.set(t) }
        }, "perf-4b-scan-$name")
        scanner.start()
        while (scanner.isAlive) throws += flinger.fling()
        throws += flinger.fling()
        scanner.join()
        failure.get()?.let { throw AssertionError("scan run $name threw", it) }
        val run = checkNotNull(result.get()) { "scan run $name returned nothing" }
        val from = run.json.getLong("scan_start_ns")
        val to = run.json.getLong("scan_end_ns")
        val intervals = ArrayList<Long>()
        var covered = 0L
        var inside = 0
        var scrolled = 0
        for (t in throws) {
            val overlap = minOf(t.endNs, to) - maxOf(t.startNs, from)
            if (overlap > 0) {
                covered += overlap
                inside++
                if (Math.abs(t.scrollDelta) > 1f) scrolled++
            }
            t.stamps.filter { it > 0 }.zipWithNext().forEach { (a, b) ->
                if (b > a && b in from..to) intervals += b - a
            }
        }
        val spans = throws.first().startNs <= from && throws.last().endNs >= to
        if (!spans) run.problems += "foreground did not span the scan window"
        if (intervals.isEmpty()) run.problems += "no foreground frame interval inside the scan window"
        if ((inside > 0 || spinning != null) && scrolled == 0) run.problems += "no fling inside the scan window moved the grid"
        run.json.put("foreground", JSONObject()
            .put("throws", throws.size).put("throws_in_scan", inside).put("throws_in_scan_scrolled", scrolled)
            .put("capture_coverage_percent", finite(100.0 * covered / (to - from).coerceAtLeast(1)))
            .put("spans_scan", spans)
            .put("frames", frameStats(intervals, flinger.budgetNs)))
            .put("valid", run.problems.isEmpty())
        return run
    }

    /** Fling-only bracket: the same throws for [FG_ONLY_MS] with no scan running. */
    private fun foregroundOnly(flinger: GridFlinger): JSONObject {
        val throws = ArrayList<FgThrow>()
        val until = System.nanoTime() + FG_ONLY_MS * 1_000_000L
        while (System.nanoTime() < until) throws += flinger.fling()
        val intervals = ArrayList<Long>()
        for (t in throws) t.stamps.filter { it > 0 }.zipWithNext().forEach { (a, b) -> if (b > a) intervals += b - a }
        return JSONObject().put("throws", throws.size)
            .put("throws_scrolled", throws.count { Math.abs(it.scrollDelta) > 1f })
            .put("frames", frameStats(intervals, flinger.budgetNs))
    }

    /**
     * Per group: the 2-thread run's frame numbers minus the mean of its two
     * bracketing 1-thread runs (positive = worse with 2 threads). Reported only.
     */
    private fun framePairs(results: Map<String, Run>): JSONObject {
        val groups = JSONArray()
        val overDeltas = ArrayList<Double>()
        val p95Deltas = ArrayList<Double>()
        for (g in 1..3) {
            val names = listOf("g${g}_1t_a", "g${g}_2t", "g${g}_1t_b")
            val frames = names.map { results.getValue(it).json.optJSONObject("foreground")?.optJSONObject("frames") }
            val valid = names.all { results.getValue(it).problems.isEmpty() } && frames.all { it != null }
            fun pick(key: String) = frames.map { it?.optDouble(key, Double.NaN) ?: Double.NaN }
            val over = pick("over_budget_pct"); val p95 = pick("interval_p95_ms")
            val dOver = over[1] - (over[0] + over[2]) / 2.0
            val dP95 = p95[1] - (p95[0] + p95[2]) / 2.0
            if (valid && dOver.isFinite() && dP95.isFinite()) { overDeltas += dOver; p95Deltas += dP95 }
            groups.put(JSONObject().put("group", g).put("valid", valid)
                .put("over_budget_pct_1t_a", finite(over[0])).put("over_budget_pct_2t", finite(over[1]))
                .put("over_budget_pct_1t_b", finite(over[2])).put("over_budget_pct_delta", finite(dOver))
                .put("p95_ms_1t_a", finite(p95[0])).put("p95_ms_2t", finite(p95[1]))
                .put("p95_ms_1t_b", finite(p95[2])).put("p95_ms_delta", finite(dP95)))
        }
        return JSONObject().put("groups", groups).put("valid_groups", overDeltas.size)
            .put("median_over_budget_pct_delta", finite(median(overDeltas)))
            .put("median_p95_ms_delta", finite(median(p95Deltas)))
            .put("verdict", "reported_only")
    }

    private fun median(xs: List<Double>): Double = xs.sorted().let {
        if (it.isEmpty()) Double.NaN else if (it.size % 2 == 1) it[it.size / 2]
        else (it[it.size / 2 - 1] + it[it.size / 2]) / 2.0
    }

    /** PERF-A2A's interval statistics, plus p90/p99/max. */
    private fun frameStats(intervals: List<Long>, budgetNs: Double): JSONObject {
        val skip1 = budgetNs * 1.5
        val skip2 = budgetNs * 2.5
        val sorted = intervals.sorted()
        fun p(q: Int): Any = if (sorted.isEmpty()) "no_samples"
            else Math.round(sorted[((sorted.size - 1) * q + 50) / 100] / 1e4) / 100.0
        val over = intervals.count { it > skip1 }
        return JSONObject()
            .put("interval_samples", intervals.size)
            .put("interval_p50_ms", p(50)).put("interval_p90_ms", p(90))
            .put("interval_p95_ms", p(95)).put("interval_p99_ms", p(99))
            .put("interval_max_ms", if (sorted.isEmpty()) "no_samples" else Math.round(sorted.last() / 1e4) / 100.0)
            .put("over_budget_threshold_ms", Math.round(skip1 / 1e4) / 100.0)
            .put("over_budget_intervals", over)
            .put("over_budget_pct", if (intervals.isEmpty()) "no_samples"
                else Math.round(10_000.0 * over / intervals.size) / 100.0)
            .put("one_vsync_skipped", intervals.count { it > skip1 && it <= skip2 })
            .put("two_or_more_skipped", intervals.count { it > skip2 })
    }

    private class FgThrow(val startNs: Long, val endNs: Long, val stamps: List<Long>, val scrollDelta: Float)

    /** PERF-A2A's grid throw: real-uptime touchscreen events, Choreographer stamps during the throw. */
    private inner class GridFlinger(private val compose: AndroidComposeTestRule<*, MainActivity>) {
        val hz: Float = compose.activity.display?.refreshRate ?: 0f
        val budgetNs: Double
        private val x: Float
        private val top: Float
        private val bottom: Float
        private var count = 0

        init {
            check(hz > 0f) { "Display refresh rate unknown" }
            budgetNs = 1_000_000_000.0 / hz
            val bounds = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInWindow
            val origin = IntArray(2)
            compose.activity.window.decorView.getLocationOnScreen(origin)
            x = origin[0] + bounds.center.x
            top = origin[1] + bounds.top + bounds.height * .30f
            bottom = origin[1] + bounds.top + bounds.height * .76f
        }

        private fun scroll(): Float = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: Float.NaN

        fun fling(): FgThrow {
            val down = FG_DIRECTIONS[count++ % FG_DIRECTIONS.size]
            val before = scroll()
            val sampler = ChoreographerFrames()
            val start = System.nanoTime()
            val stamps = try {
                sampler.start()
                injectFling(x, if (down) bottom else top, if (down) top else bottom)
                sampler.awaitPostGestureFrames(12, 950L)
                sampler.stop()
            } finally {
                sampler.close()
            }
            val end = System.nanoTime()
            // Compose synchronisation only between captures, as in PERF-A2A.
            compose.waitForIdle()
            return FgThrow(start, end, stamps, scroll() - before)
        }
    }

    /** PERF-A2A's scheduled real-uptime fling (14 events, 16 ms apart). */
    private fun injectFling(x: Float, startY: Float, endY: Float) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val downAt = SystemClock.uptimeMillis()
        val scheduled = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        try {
            for (step in 0..13) {
                scheduled.schedule(Runnable {
                    try {
                        if (failure.get() == null) {
                            val action = when (step) {
                                0 -> MotionEvent.ACTION_DOWN
                                13 -> MotionEvent.ACTION_UP
                                else -> MotionEvent.ACTION_MOVE
                            }
                            val y = when (step) {
                                0 -> startY
                                13 -> endY
                                else -> startY + (endY - startY) * step / 12f
                            }
                            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
                            try {
                                event.source = InputDevice.SOURCE_TOUCHSCREEN
                                check(automation.injectInputEvent(event, true)) {
                                    "Real touchscreen injection failed at step $step"
                                }
                            } finally { event.recycle() }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        if (step == 13) finished.countDown()
                    }
                }, step * 16L, TimeUnit.MILLISECONDS)
            }
            check(finished.await(10, TimeUnit.SECONDS)) { "Scheduled real-time gesture never finished" }
            failure.get()?.let { throw it }
        } finally {
            scheduled.shutdownNow()
        }
    }

    /** PERF-A2A's re-arming Choreographer.FrameCallback; records every frameTimeNanos. */
    private class ChoreographerFrames : AutoCloseable {
        private val instrumentation = InstrumentationRegistry.getInstrumentation()
        private val stamps = Collections.synchronizedList(ArrayList<Long>())
        @Volatile private var running = false
        @Volatile private var postReleaseLatch: CountDownLatch? = null
        private val stopped = CountDownLatch(1)
        private val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                stamps.add(frameTimeNanos)
                postReleaseLatch?.countDown()
                if (running) Choreographer.getInstance().postFrameCallback(this) else stopped.countDown()
            }
        }
        fun start() {
            check(!running)
            running = true
            instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(callback) }
        }
        fun awaitPostGestureFrames(count: Int, timeoutMs: Long): Boolean {
            val latch = CountDownLatch(count)
            postReleaseLatch = latch
            val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            postReleaseLatch = null
            return completed
        }
        fun stop(): List<Long> {
            check(running)
            running = false
            check(stopped.await(5, TimeUnit.SECONDS)) { "Choreographer callback did not stop" }
            return synchronized(stamps) { stamps.toList() }
        }
        override fun close() {
            if (running) {
                running = false
                instrumentation.runOnMainSync { Choreographer.getInstance().removeFrameCallback(callback) }
            }
        }
    }
}
