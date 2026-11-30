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
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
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
import org.junit.runner.RunWith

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
    }

    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val enabled = RUN_BY_DEFAULT ||
        InstrumentationRegistry.getArguments().getString(ARG) == "true"

    /** One setup: ORT intra-op threads of YuNet and SFace. */
    private data class Setup(val threads: Int, val quality: Boolean = true)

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

    private class Timers {
        val decodeNs = AtomicLong()
        val yunetNs = AtomicLong()
        val sfaceNs = AtomicLong()
        val loadNs = AtomicLong()
        val loads = AtomicLong()
        val faces = AtomicLong()
        val photos = AtomicLong()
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
            intraOpThreads = setup.threads)
        val embedder = OnnxFaceEmbedder.fromAssets(target.assets, intraOpThreads = setup.threads)
        t.loadNs.addAndGet(System.nanoTime() - l0)
        t.loads.incrementAndGet()
        return FaceEmbeddingPipeline(detector.detectorVersion, embedder.embedderVersion) { frame ->
            val bitmap = (frame as AndroidBitmapFaceFrame).bitmap
            val d0 = System.nanoTime()
            val faces = detector.detectFaces(bitmap)
            val d1 = System.nanoTime()
            t.yunetNs.addAndGet(d1 - d0)
            t.faces.addAndGet(faces.size.toLong())
            faces.map { face ->
                val e0 = System.nanoTime()
                val (embedding, quality) = if (setup.quality) {
                    embedder.embedWithQuality(bitmap, face,
                        (frame as AndroidBitmapFaceFrame).sourceScale)
                } else {
                    embedder.embedWithoutQuality(bitmap, face) to null
                }
                t.sfaceNs.addAndGet(System.nanoTime() - e0)
                FaceEmbeddedDetection(FacePixelBounds(
                    floor(face.left.toDouble()).toInt(), floor(face.top.toDouble()).toInt(),
                    ceil(face.right.toDouble()).toInt(), ceil(face.bottom.toDouble()).toInt()
                ), embedding.vector, quality)
            }
        }
    }

    private fun host(
        dir: File, t: Timers, setup: Setup, scheduler: PeopleScanScheduling
    ): Pair<PeopleDiscoveryHost, FaceIndexStore> {
        val store = FaceIndexStore(storeContext(dir))
        val host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = { timedPipeline(t, setup) },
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
    }

    private fun inProcess(rows: List<FaceVisibleMedia>, setup: Setup, name: String): Run {
        val dir = File(target.cacheDir, "bench-552-a-" + UUID.randomUUID())
        val t = Timers()
        val (host, store) = host(dir, t, setup, object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
        try {
            host.start("bench-grant-a", rows)
            val epoch = checkNotNull(host.displayEpoch("bench-grant-a"))
            val thermalBefore = powerState()
            val stops = LinkedHashMap<String, Int>()
            var ended = "guard"
            val start = SystemClock.elapsedRealtimeNanos()
            var guard = 0
            while (guard++ < 200) {
                val batch = runBlocking { runPeopleScanBatch(target, thermalAllowed = { true }) { false } }
                if (batch == null) { ended = "null_batch"; break }
                stops.merge(batch.stop.name, 1, Int::plus)
                if (batch.stop == FaceBatchStop.NO_PENDING) { ended = "NO_PENDING"; break }
            }
            val wallMs = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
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
                .put("setup", setup.toString()).put("failed", progress.failed)
                .put("queued", progress.pending).put("running", progress.running)
                .put("observations", progress.observations).put("embeddings", stored - missing)
                .put("batch_stops", JSONObject(stops as Map<*, *>)).put("ended", ended)
                .put("power_before", thermalBefore).put("power_after", powerState())
                .put("valid", problems.isEmpty())
            return Run(json, faces, problems)
        } finally {
            host.revoke()
            PeopleScanWorkRuntime.clear()
            store.close()
            dir.deleteRecursively()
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
}
