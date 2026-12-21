package nl.atlas.gallery.featurepeople.attire

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.content.res.AssetManager
import android.database.sqlite.SQLiteDatabase
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featurepersistence.FaceEmbeddingVectorCodec
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.pose.BlazePoseMath
import nl.atlas.gallery.featurevisual.pose.PersonDetection
import nl.atlas.gallery.featurevisual.pose.PoseModel

/**
 * Bundled MediaPipe person detector + BlazePose landmark runner for WHOLE-1 crop (b).
 *
 * Reuses the exact pinned Apache-2.0 ONNX assets in `assets/models/blazepose` ([PoseModel])
 * and [BlazePoseMath] pre/post-processing without downloading anything or altering
 * [nl.atlas.gallery.featurevisual.pose.OnnxPoseEstimator].
 *
 * Unlike `OnnxPoseEstimator` (which returns only the single highest-scoring person's world
 * landmarks), this cropper decodes all NMS-kept person boxes per photo so a face in a group
 * photo selects its own containing person box, then reads BlazePose's 2D image-space landmarks
 * (`[1, 195]`) to crop the upper body between shoulders and hips.
 */
class AttirePoseCropper private constructor(
    private val env: OrtEnvironment,
    private val detector: OrtSession,
    private val landmarks: OrtSession,
    private val options: OrtSession.SessionOptions,
    private val detScore: Float,
    private val nmsIou: Float,
    private val poseConf: Float
) : Closeable {
    private val lock = Any()
    private var closed = false
    private val detInput = detector.inputNames.single()
    private val landmarkInput = landmarks.inputNames.single()
    private val detRegName: String
    private val detClsName: String
    private val confName: String
    private val imageLandmarksName: String
    private val detCanvas = FloatArray(3 * BlazePoseMath.DET_SIZE * BlazePoseMath.DET_SIZE)
    private val poseCrop = FloatArray(BlazePoseMath.POSE_SIZE * BlazePoseMath.POSE_SIZE * 3)

    init {
        val det = detector.outputInfo.mapValues { (it.value.info as TensorInfo).shape.last() }
        detRegName = det.entries.single { it.value == 12L }.key
        detClsName = det.entries.single { it.value == 1L }.key
        val pose = landmarks.outputInfo.filterValues { (it.info as TensorInfo).shape.size == 2 }
            .mapValues { (it.value.info as TensorInfo).shape.last() }
        confName = pose.entries.single { it.value == 1L }.key
        imageLandmarksName = pose.entries.single {
            it.value == TorsoCropGeometry.IMAGE_LANDMARK_FLOATS.toLong()
        }.key
    }

    /** Detects all NMS-filtered person boxes in an upright ARGB frame. */
    fun detectPersons(argb: IntArray, width: Int, height: Int): List<DetectedPersonBox> =
        synchronized(lock) {
            check(!closed) { "AttirePoseCropper closed" }
            require(width > 0 && height > 0 && argb.size >= width * height) {
                "Invalid frame ${width}x$height"
            }
            val letterbox = BlazePoseMath.letterboxInto(argb, width, height, detCanvas)
            val d = BlazePoseMath.DET_SIZE.toLong()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(detCanvas), longArrayOf(1, 3, d, d)).use { tensor ->
                detector.run(mapOf(detInput to tensor)).use { result ->
                    TorsoCropGeometry.decodeAllPersons(
                        reg = floats(result, detRegName),
                        cls = floats(result, detClsName),
                        letterbox = letterbox,
                        minScore = detScore,
                        nmsIou = nmsIou
                    )
                }
            }
        }

    /**
     * Computes crop (b) for [face] given [persons] already detected in the same upright frame:
     * picks the containing MediaPipe person box, runs BlazePose for shoulder/hip 2D landmarks,
     * and falls back to the upper-body slice of that containing person box if landmarks are absent.
     * Returns null when no detected person box contains [face].
     */
    fun cropBForFace(
        argb: IntArray,
        width: Int,
        height: Int,
        face: NormalizedBox,
        persons: List<DetectedPersonBox>
    ): TorsoCrop? = synchronized(lock) {
        check(!closed) { "AttirePoseCropper closed" }
        val person = TorsoCropGeometry.selectContainingPerson(face, width, height, persons)
            ?: return null
        val roi = BlazePoseMath.roi(
            PersonDetection(person.score, person.hipX, person.hipY, person.fullX, person.fullY)
        )
        if (roi != null) {
            BlazePoseMath.warpCropInto(argb, width, height, roi.forward, poseCrop)
            val s = BlazePoseMath.POSE_SIZE.toLong()
            val landmarkCrop = OnnxTensor.createTensor(
                env, FloatBuffer.wrap(poseCrop), longArrayOf(1, s, s, 3)
            ).use { tensor ->
                landmarks.run(mapOf(landmarkInput to tensor)).use { result ->
                    val conf = floats(result, confName)[0]
                    if (conf >= poseConf) {
                        TorsoCropGeometry.cropBFromLandmarks(
                            person = person,
                            landmarks195 = floats(result, imageLandmarksName),
                            roiForward = roi.forward,
                            imageWidth = width,
                            imageHeight = height
                        )
                    } else null
                }
            }
            if (landmarkCrop != null) return landmarkCrop
        }
        return TorsoCropGeometry.cropBFromPersonBoxFallback(face, person, width, height)
    }

    private fun floats(result: OrtSession.Result, name: String): FloatArray {
        val value = result.get(name).orElseThrow {
            IllegalStateException("Pose model output $name missing")
        }
        val buffer = (value as OnnxTensor).floatBuffer
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            try { detector.close() } finally {
                try { landmarks.close() } finally { options.close() }
            }
        }
    }

    companion object {
        const val DEFAULT_DET_SCORE = TorsoCropGeometry.DEFAULT_DET_SCORE
        const val DEFAULT_NMS_IOU = TorsoCropGeometry.DEFAULT_NMS_IOU
        const val DEFAULT_POSE_CONF = 0.5f

        fun open(context: Context, threads: Int = 2): AttirePoseCropper =
            fromAssets(context.assets, threads)

        fun fromAssets(
            assets: AssetManager,
            threads: Int = 2,
            detScore: Float = DEFAULT_DET_SCORE,
            nmsIou: Float = DEFAULT_NMS_IOU,
            poseConf: Float = DEFAULT_POSE_CONF
        ): AttirePoseCropper {
            val det = PoseModel.requirePinned(
                assets.open(PoseModel.DETECTOR_ASSET).use { it.readBytes() },
                PoseModel.DETECTOR_SHA256, PoseModel.DETECTOR_SIZE_BYTES, "person detector"
            )
            val pose = PoseModel.requirePinned(
                assets.open(PoseModel.LANDMARK_ASSET).use { it.readBytes() },
                PoseModel.LANDMARK_SHA256, PoseModel.LANDMARK_SIZE_BYTES, "pose landmark model"
            )
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            }
            var detSession: OrtSession? = null
            var poseSession: OrtSession? = null
            try {
                detSession = env.createSession(det, options)
                poseSession = env.createSession(pose, options)
                return AttirePoseCropper(env, detSession, poseSession, options, detScore, nmsIou, poseConf)
            } catch (error: Throwable) {
                try { detSession?.close(); poseSession?.close() } finally { options.close() }
                throw error
            }
        }
    }
}

/** One face to evaluate inside a decoded photo. */
data class AttirePhotoFaceInput(
    val faceUid: String,
    val moment: AttireFaceMoment,
    val box: NormalizedBox
)

/** Per-face extracted features and exact crop timings (in milliseconds). */
data class AttirePhotoFaceResult(
    val faceUid: String,
    val feature: AttireFaceFeature,
    val s1Ms: Double?,
    val s2Ms: Double?,
    val s3Ms: Double?,
    val cropBFound: Boolean
)

/**
 * Evaluates S1 (colour+texture histogram), S2 (SigLIP 2 on crop a), and S3 (SigLIP 2 on crop b)
 * for all faces in one decoded upright ARGB photo. Reuses one person-detector pass per photo.
 */
class AttirePhotoEvaluator(
    private val poseCropper: AttirePoseCropper,
    private val embedder: SiglipImageEmbedder
) {
    fun evaluatePhoto(
        argb: IntArray,
        width: Int,
        height: Int,
        faces: List<AttirePhotoFaceInput>
    ): List<AttirePhotoFaceResult> {
        if (faces.isEmpty()) return emptyList()
        val detStart = System.nanoTime()
        val persons = poseCropper.detectPersons(argb, width, height)
        val detMsTotal = (System.nanoTime() - detStart) / 1_000_000.0
        val amortizedDetMs = detMsTotal / faces.size.toDouble()

        val results = ArrayList<AttirePhotoFaceResult>(faces.size)
        for (face in faces) {
            // Crop (a) + S1 histogram
            val s1Start = System.nanoTime()
            val cropA = TorsoCropGeometry.geometricCropA(face.box, width, height)
            val s1Hist = cropA?.let { AttireHistogramExtractor.extract(argb, width, height, it.box) }
            val s1Ms = if (s1Hist != null) (System.nanoTime() - s1Start) / 1_000_000.0 else null

            // S2: SigLIP 2 on crop (a)
            var s2Vec: FloatArray? = null
            var s2Ms: Double? = null
            if (cropA != null) {
                val s2Start = System.nanoTime()
                val slice = TorsoCropGeometry.extractCropArgb(argb, width, height, cropA.box)
                s2Vec = embedder.embedArgb(slice, cropA.box.width, cropA.box.height)
                s2Ms = (System.nanoTime() - s2Start) / 1_000_000.0
            }

            // Crop (b) + S3: MediaPipe person box + BlazePose shoulders/hips + SigLIP 2
            val s3Start = System.nanoTime()
            val cropB = poseCropper.cropBForFace(argb, width, height, face.box, persons)
            var s3Vec: FloatArray? = null
            var s3Ms: Double? = null
            if (cropB != null) {
                val slice = TorsoCropGeometry.extractCropArgb(argb, width, height, cropB.box)
                s3Vec = embedder.embedArgb(slice, cropB.box.width, cropB.box.height)
                s3Ms = amortizedDetMs + (System.nanoTime() - s3Start) / 1_000_000.0
            }

            val feature = AttireFaceFeature(
                moment = face.moment,
                cropAMethod = cropA?.method,
                cropBMethod = cropB?.method,
                s1Histogram = s1Hist,
                s2Embedding = s2Vec,
                s3Embedding = s3Vec
            )
            results += AttirePhotoFaceResult(
                faceUid = face.faceUid,
                feature = feature,
                s1Ms = s1Ms,
                s2Ms = s2Ms,
                s3Ms = s3Ms,
                cropBFound = cropB != null
            )
        }
        return results
    }
}

/**
 * Aggregate-only on-device WHOLE-1 measurement runner for Export diagnostics
 * (`AtlasDiagnosticsCapture.kt`).
 *
 * Reads ONLY human-confirmed faces (`people_confirmed`) strictly read-only from
 * `atlas_face_discovery.db`, never auto-added (`people_matched`) rows, never mutates any DB,
 * enforces one shared deadline and cooperative cancellation across DB read, sampling, and
 * evaluation, persists full raw failure records to [Whole1DiagnosticStore] + `ATLAS_WHOLE1`
 * logcat, and emits only aggregate counts, AUCs, rescue rates, crop-b rate, timings, and
 * exact stop reason.
 */
object Whole1DiagnosticsRunner {
    const val DEFAULT_MAX_PAIRS = Whole1PairSampler.DEFAULT_MAX_PAIRS
    const val DEFAULT_TIME_BUDGET_MS = 5L * 60L * 1000L
    const val LOG_TAG = "ATLAS_WHOLE1"
    private const val FACE_DB_NAME = "atlas_face_discovery.db"
    private const val DB_POLL_INTERVAL = 256

    internal fun diagnosticFile(context: Context): File =
        File(context.filesDir, Whole1DiagnosticStore.RELATIVE_PATH)

    private fun logWarning(message: String, error: Throwable?) {
        runCatching {
            if (error != null) Log.w(LOG_TAG, message, error) else Log.w(LOG_TAG, message)
        }
    }

    internal fun recordUnexpectedFailure(
        context: Context,
        error: Throwable,
        state: Map<String, Any?>,
        diagnosticFileOverride: File? = null
    ): Whole1Summary {
        val stopReason = "unexpected_failure:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
        val store = Whole1DiagnosticStore(diagnosticFileOverride ?: diagnosticFile(context))
        val entry = Whole1FailureEntry.fromThrowable("unexpected_failure", error)
        logWarning("whole1 unexpected failure; full record=${Whole1DiagnosticStore.DISPLAY_PATH}", error)
        val persisted = store.write(
            timestampUtc = Instant.now().toString(),
            stage = "unexpected_failure",
            stopReason = stopReason,
            state = state,
            failures = listOf(entry)
        )
        return Whole1Metrics.empty(
            stopReason = stopReason,
            fullRecordRef = if (persisted) Whole1DiagnosticStore.DISPLAY_PATH else null
        )
    }

    suspend fun measure(
        context: Context,
        authorized: List<MediaRecord>,
        grantCurrent: Boolean,
        peopleOptedIn: Boolean?,
        grantStillCurrent: () -> Boolean,
        maxPairs: Int = DEFAULT_MAX_PAIRS,
        timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
        zone: ZoneId = ZoneId.systemDefault(),
        dbFileOverride: File? = null,
        diagnosticFileOverride: File? = null,
        clockMs: () -> Long = { SystemClock.elapsedRealtime() }
    ): Whole1Summary {
        val coroutineContext = currentCoroutineContext()
        val checkCancelled: () -> Unit = { coroutineContext.ensureActive() }
        checkCancelled()

        if (!grantCurrent) return Whole1Metrics.empty("no_photo_access")
        if (peopleOptedIn != true) return Whole1Metrics.empty("people_not_opted_in")
        val dbFile = dbFileOverride ?: context.getDatabasePath(FACE_DB_NAME)
        if (!dbFile.isFile) return Whole1Metrics.empty("no_face_db")

        // One shared deadline covering DB read, pair sampling, model load, and photo evaluation.
        val startMs = clockMs()
        val isDeadlineExceeded: () -> Boolean = { clockMs() - startMs >= timeBudgetMs }
        val diagnosticStore = Whole1DiagnosticStore(diagnosticFileOverride ?: diagnosticFile(context))

        val photoByKey = indexAuthorizedPhotos(authorized)
        checkCancelled()
        if (!grantStillCurrent()) return Whole1Metrics.empty("grant_changed")
        if (isDeadlineExceeded()) {
            return Whole1Metrics.empty("time_budget_${timeBudgetMs / 1000L}s:index_budget_exceeded")
        }
        if (photoByKey.isEmpty()) return Whole1Metrics.empty("no_dated_authorized_photos")

        val readResult = try {
            readConfirmedFacesReadOnly(
                dbFile = dbFile,
                photoByKey = photoByKey,
                checkCancelled = checkCancelled,
                isDeadlineExceeded = isDeadlineExceeded,
                grantStillCurrent = grantStillCurrent
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val stopReason = "db_read_failed:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            logWarning("whole1 confirmed-face DB read failed; full record=${Whole1DiagnosticStore.DISPLAY_PATH}", error)
            val persisted = diagnosticStore.write(
                timestampUtc = Instant.now().toString(),
                stage = "db_read",
                stopReason = stopReason,
                state = mapOf(
                    "authorized_dated_photos" to photoByKey.size,
                    "elapsed_ms" to (clockMs() - startMs),
                    "time_budget_ms" to timeBudgetMs
                ),
                failures = listOf(Whole1FailureEntry.fromThrowable("db_read", error))
            )
            return Whole1Metrics.empty(
                stopReason = stopReason,
                fullRecordRef = if (persisted) Whole1DiagnosticStore.DISPLAY_PATH else null
            )
        }
        if (readResult.grantChanged || !grantStillCurrent()) {
            return Whole1Metrics.empty("grant_changed")
        }
        if (readResult.budgetExceeded || isDeadlineExceeded()) {
            return Whole1Metrics.empty(
                "time_budget_${timeBudgetMs / 1000L}s:db_read_budget_exceeded(faces=${readResult.faces.size})"
            )
        }
        if (readResult.faces.isEmpty()) return Whole1Metrics.empty("no_confirmed_faces")

        val sampleResult = Whole1PairSampler.sampleWithBudget(
            faces = readResult.faces,
            maxPairs = maxPairs,
            zone = zone,
            isDeadlineExceeded = isDeadlineExceeded,
            checkCancelled = checkCancelled
        )
        if (!grantStillCurrent()) return Whole1Metrics.empty("grant_changed")
        if (sampleResult.budgetExceeded || isDeadlineExceeded()) {
            return Whole1Metrics.empty(
                "time_budget_${timeBudgetMs / 1000L}s:sampling_budget_exceeded(" +
                    "sampled=${sampleResult.pairs.size},inspected=${sampleResult.pairsInspected})"
            )
        }
        if (sampleResult.pairs.isEmpty()) return Whole1Metrics.empty("no_qualifying_pairs")

        return evaluateSampledPairs(
            context = context,
            sampled = sampleResult.pairs,
            photoByKey = photoByKey,
            grantStillCurrent = grantStillCurrent,
            timeBudgetMs = timeBudgetMs,
            startMs = startMs,
            diagnosticFileOverride = diagnosticFileOverride,
            clockMs = clockMs
        )
    }

    internal suspend fun evaluateSampledPairs(
        context: Context,
        sampled: List<SampledFacePair>,
        photoByKey: Map<String, AuthorizedPhotoEntry>,
        grantStillCurrent: () -> Boolean,
        timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
        decodePhoto: ((AuthorizedPhotoEntry) -> DecodedFrame?)? = null,
        startMs: Long? = null,
        diagnosticFileOverride: File? = null,
        clockMs: () -> Long = { SystemClock.elapsedRealtime() }
    ): Whole1Summary {
        currentCoroutineContext().ensureActive()
        val effectiveStartMs = startMs ?: clockMs()
        if (!grantStillCurrent()) return Whole1Metrics.empty("grant_changed")
        if (clockMs() - effectiveStartMs >= timeBudgetMs) {
            return Whole1Metrics.empty("time_budget_${timeBudgetMs / 1000L}s")
        }

        val diagnosticStore = Whole1DiagnosticStore(diagnosticFileOverride ?: diagnosticFile(context))
        val poseCropper: AttirePoseCropper
        val embedder: SiglipImageEmbedder
        try {
            poseCropper = AttirePoseCropper.open(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val stopReason =
                "model_load_failed:blazepose:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            logWarning("whole1 blazepose load failed; full record=${Whole1DiagnosticStore.DISPLAY_PATH}", error)
            val persisted = diagnosticStore.write(
                timestampUtc = Instant.now().toString(),
                stage = "model_load:blazepose",
                stopReason = stopReason,
                state = mapOf(
                    "sampled_pairs" to sampled.size,
                    "elapsed_ms" to (clockMs() - effectiveStartMs),
                    "time_budget_ms" to timeBudgetMs
                ),
                failures = listOf(Whole1FailureEntry.fromThrowable("model_load:blazepose", error))
            )
            return Whole1Metrics.empty(
                stopReason = stopReason,
                fullRecordRef = if (persisted) Whole1DiagnosticStore.DISPLAY_PATH else null
            )
        }
        try {
            embedder = SiglipImageEmbedder.open(context)
        } catch (cancelled: CancellationException) {
            runCatching { poseCropper.close() }
            throw cancelled
        } catch (error: Throwable) {
            runCatching { poseCropper.close() }
            val stopReason =
                "model_load_failed:siglip2:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            logWarning("whole1 siglip2 load failed; full record=${Whole1DiagnosticStore.DISPLAY_PATH}", error)
            val persisted = diagnosticStore.write(
                timestampUtc = Instant.now().toString(),
                stage = "model_load:siglip2",
                stopReason = stopReason,
                state = mapOf(
                    "sampled_pairs" to sampled.size,
                    "elapsed_ms" to (clockMs() - effectiveStartMs),
                    "time_budget_ms" to timeBudgetMs
                ),
                failures = listOf(Whole1FailureEntry.fromThrowable("model_load:siglip2", error))
            )
            return Whole1Metrics.empty(
                stopReason = stopReason,
                fullRecordRef = if (persisted) Whole1DiagnosticStore.DISPLAY_PATH else null
            )
        }

        val evaluator = AttirePhotoEvaluator(poseCropper, embedder)
        return try {
            evaluateSampledPairsCore(
                sampled = sampled,
                photoByKey = photoByKey,
                grantStillCurrent = grantStillCurrent,
                timeBudgetMs = timeBudgetMs,
                startMs = effectiveStartMs,
                clockMs = clockMs,
                decodePhoto = { entry ->
                    if (decodePhoto != null) decodePhoto(entry)
                    else decodePhotoFromUri(context, entry.uri)
                },
                evaluatePhoto = { frame, inputs ->
                    evaluator.evaluatePhoto(frame.argb, frame.width, frame.height, inputs)
                },
                diagnosticStore = diagnosticStore,
                logFailure = ::logWarning
            )
        } finally {
            runCatching { embedder.close() }
            runCatching { poseCropper.close() }
        }
    }

    /**
     * Pure Kotlin pair-evaluation loop with per-photo caching, shared budget/cancellation checks,
     * and full raw failure retention (partial and total decode/evaluation failures).
     */
    internal suspend fun evaluateSampledPairsCore(
        sampled: List<SampledFacePair>,
        photoByKey: Map<String, AuthorizedPhotoEntry>,
        grantStillCurrent: () -> Boolean,
        timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
        startMs: Long = 0L,
        clockMs: () -> Long,
        decodePhoto: (AuthorizedPhotoEntry) -> DecodedFrame?,
        evaluatePhoto: (DecodedFrame, List<AttirePhotoFaceInput>) -> List<AttirePhotoFaceResult>,
        diagnosticStore: Whole1DiagnosticStore? = null,
        logFailure: (String, Throwable?) -> Unit = ::logWarning
    ): Whole1Summary {
        val coroutineContext = currentCoroutineContext()
        val featuresByFace = HashMap<String, AttireFaceFeature>()
        val failedMedia = LinkedHashSet<String>()
        val failureRecords = ArrayList<Whole1FailureEntry>()
        val s1Ms = ArrayList<Double>()
        val s2Ms = ArrayList<Double>()
        val s3Ms = ArrayList<Double>()
        var cropBFound = 0
        var cropBTotal = 0
        var stopReason = "ok"
        var skippedPairsFromFailures = 0
        var fatalVmError = false

        // Pre-group needed faces per photo so each photo is decoded and run through the detector once.
        val facesByMedia = HashMap<String, LinkedHashMap<String, ConfirmedFaceCandidate>>()
        for (pair in sampled) {
            facesByMedia.getOrPut(pair.first.mediaKey) { LinkedHashMap() }[pair.first.faceUid] = pair.first
            facesByMedia.getOrPut(pair.second.mediaKey) { LinkedHashMap() }[pair.second.faceUid] = pair.second
        }

        fun ensurePhotoEvaluated(mediaKey: String): Boolean {
            if (mediaKey in failedMedia) return false
            val needed = facesByMedia[mediaKey] ?: return false
            if (needed.keys.all { it in featuresByFace }) return true
            val entry = photoByKey[mediaKey] ?: run {
                val failure = Whole1FailureEntry.fromReason(
                    stage = "missing_authorized_photo",
                    reason = "authorized photo entry missing for sampled face"
                )
                failureRecords += failure
                logFailure("whole1 missing authorized photo entry (#${failureRecords.size})", null)
                failedMedia += mediaKey
                return false
            }
            val frame = try {
                decodePhoto(entry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                failureRecords += Whole1FailureEntry.fromThrowable("decode_photo", error)
                logFailure("whole1 photo decode failed (#${failureRecords.size})", error)
                failedMedia += mediaKey
                if (error is VirtualMachineError) fatalVmError = true
                return false
            } ?: run {
                failureRecords += Whole1FailureEntry.fromReason("decode_photo_null", "decoder returned null frame")
                logFailure("whole1 photo decode returned null frame (#${failureRecords.size})", null)
                failedMedia += mediaKey
                return false
            }
            val inputs = needed.values.map { f ->
                AttirePhotoFaceInput(f.faceUid, f.moment, f.box)
            }
            val results = try {
                evaluatePhoto(frame, inputs)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                failureRecords += Whole1FailureEntry.fromThrowable("evaluate_photo", error)
                logFailure("whole1 photo evaluation failed (#${failureRecords.size})", error)
                failedMedia += mediaKey
                if (error is VirtualMachineError) fatalVmError = true
                return false
            }
            for (r in results) {
                featuresByFace[r.faceUid] = r.feature
                r.s1Ms?.let { s1Ms += it }
                r.s2Ms?.let { s2Ms += it }
                r.s3Ms?.let { s3Ms += it }
                cropBTotal++
                if (r.cropBFound) cropBFound++
            }
            return true
        }

        val observations = ArrayList<Whole1PairObservation>(sampled.size)
        for (pair in sampled) {
            coroutineContext.ensureActive()
            if (!grantStillCurrent()) {
                return Whole1Metrics.empty("grant_changed")
            }
            if (clockMs() - startMs >= timeBudgetMs) {
                stopReason = "time_budget_${timeBudgetMs / 1000L}s"
                break
            }
            ensurePhotoEvaluated(pair.first.mediaKey)
            if (fatalVmError) {
                stopReason = "fatal_vm_error"
                break
            }
            if (clockMs() - startMs >= timeBudgetMs) {
                stopReason = "time_budget_${timeBudgetMs / 1000L}s"
                break
            }
            ensurePhotoEvaluated(pair.second.mediaKey)
            if (fatalVmError) {
                stopReason = "fatal_vm_error"
                break
            }

            val fa = featuresByFace[pair.first.faceUid]
            val fb = featuresByFace[pair.second.faceUid]
            if (fa == null || fb == null) {
                if (pair.first.mediaKey in failedMedia || pair.second.mediaKey in failedMedia) {
                    skippedPairsFromFailures++
                }
                continue
            }
            val s1Score = if (fa.s1Histogram != null && fb.s1Histogram != null) {
                AttireHistogramExtractor.similarity(fa.s1Histogram, fb.s1Histogram)
            } else null
            val s2Score = if (fa.s2Raw() != null && fb.s2Raw() != null) {
                AttireCosine.cosine(fa.s2Raw()!!, fb.s2Raw()!!)
            } else null
            val s3Score = if (fa.s3Raw() != null && fb.s3Raw() != null) {
                AttireCosine.cosine(fa.s3Raw()!!, fb.s3Raw()!!)
            } else null
            observations += Whole1PairObservation(
                positive = pair.positive,
                hardPositive = pair.hardPositive,
                s1 = s1Score,
                s2 = s2Score,
                s3 = s3Score
            )
        }

        var fullRecordRef: String? = null
        if (failureRecords.isNotEmpty()) {
            val distinctReasons = failureRecords
                .map { entry ->
                    val shortClass = entry.exceptionClass.substringAfterLast('.')
                    if (shortClass == "none") "${entry.stage}:${entry.message}"
                    else "${entry.stage}:$shortClass:${entry.message}"
                }
                .distinct()
                .joinToString(" | ")
            val detail = "photos=${failedMedia.size},errors=${failureRecords.size}," +
                "skipped_pairs=$skippedPairsFromFailures:$distinctReasons"
            stopReason = when {
                stopReason == "ok" && observations.isEmpty() -> "decode_failed($detail)"
                stopReason == "ok" -> "partial_decode_failures($detail)"
                else -> "$stopReason;partial_decode_failures($detail)"
            }
            if (diagnosticStore != null) {
                val persisted = diagnosticStore.write(
                    timestampUtc = Instant.now().toString(),
                    stage = if (observations.isEmpty()) "decode_failed" else "partial_decode_failures",
                    stopReason = stopReason,
                    state = mapOf(
                        "sampled_pairs" to sampled.size,
                        "observations" to observations.size,
                        "failed_photos" to failedMedia.size,
                        "failure_count" to failureRecords.size,
                        "skipped_pairs" to skippedPairsFromFailures,
                        "crop_b_found" to cropBFound,
                        "crop_b_total" to cropBTotal,
                        "elapsed_ms" to (clockMs() - startMs),
                        "time_budget_ms" to timeBudgetMs
                    ),
                    failures = failureRecords
                )
                if (persisted) fullRecordRef = Whole1DiagnosticStore.DISPLAY_PATH
            }
        }

        return Whole1Metrics.summarize(
            observations = observations,
            s1Ms = s1Ms,
            s2Ms = s2Ms,
            s3Ms = s3Ms,
            cropBFound = cropBFound,
            cropBTotal = cropBTotal,
            stopReason = stopReason,
            fullRecordRef = fullRecordRef
        )
    }

    internal data class AuthorizedPhotoEntry(
        val mediaKey: String,
        val revision: String,
        val uri: String,
        val takenAtMillis: Long
    )

    internal class DecodedFrame(val argb: IntArray, val width: Int, val height: Int)

    private class ReadConfirmedResult(
        val faces: List<ConfirmedFaceCandidate>,
        val grantChanged: Boolean = false,
        val budgetExceeded: Boolean = false
    )

    private fun indexAuthorizedPhotos(authorized: List<MediaRecord>): Map<String, AuthorizedPhotoEntry> {
        val map = HashMap<String, AuthorizedPhotoEntry>()
        for (record in authorized) {
            if (record.isVideo) continue
            if (record.takenAtMillis <= 0L) continue
            // Retain capture provenance: never silently fall back to file modified/added time.
            if (record.dateSource != MediaDateSource.TAKEN &&
                record.dateSource != MediaDateSource.FILENAME_TIMESTAMP) continue
            val key = record.toFaceVisibleMedia(editorRevision = 0L).durableFaceKeyOrNull() ?: continue
            map[key.canonicalMediaKey] = AuthorizedPhotoEntry(
                mediaKey = key.canonicalMediaKey,
                revision = key.sourceRevision,
                uri = record.uri,
                takenAtMillis = record.takenAtMillis
            )
        }
        return map
    }

    /**
     * Reads confirmed faces strictly read-only from `atlas_face_discovery.db`.
     * Queries `people_confirmed` ONLY (never auto-added `people_matched`), matching active
     * embedder version and current authorized photo revisions, while checking cooperative
     * cancellation, grant validity, and the shared time budget.
     */
    private fun readConfirmedFacesReadOnly(
        dbFile: File,
        photoByKey: Map<String, AuthorizedPhotoEntry>,
        checkCancelled: () -> Unit,
        isDeadlineExceeded: () -> Boolean,
        grantStillCurrent: () -> Boolean
    ): ReadConfirmedResult {
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        db.use {
            checkCancelled()
            if (!grantStillCurrent()) return ReadConfirmedResult(emptyList(), grantChanged = true)
            if (isDeadlineExceeded()) return ReadConfirmedResult(emptyList(), budgetExceeded = true)

            val activeModel = db.rawQuery(
                "SELECT embedder_version FROM control WHERE singleton=1", null
            ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

            val sql = buildString {
                append(
                    """SELECT p.face_uid, p.person_key, f.media_key, f.l, f.t, f.r, f.b, e.vector, c.revision
                       FROM people_confirmed p
                       INNER JOIN embeddings e ON e.face_uid = p.face_uid
                       INNER JOIN faces f ON f.face_uid = e.face_uid
                       INNER JOIN catalog c ON c.media_key = f.media_key
                           AND c.state = 'processed'
                           AND c.revision = e.source_revision
                       WHERE f.frame_ms IS NULL"""
                )
                if (activeModel != null) append(" AND e.model_version = ?")
            }
            val args = if (activeModel != null) arrayOf(activeModel) else null
            val out = ArrayList<ConfirmedFaceCandidate>()
            var rowsRead = 0
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    if (rowsRead++ % DB_POLL_INTERVAL == 0) {
                        checkCancelled()
                        if (!grantStillCurrent()) return ReadConfirmedResult(emptyList(), grantChanged = true)
                        if (isDeadlineExceeded()) return ReadConfirmedResult(out, budgetExceeded = true)
                    }
                    val mediaKey = c.getString(2)
                    val revision = c.getString(8)
                    val photo = photoByKey[mediaKey] ?: continue
                    if (photo.revision != revision) continue
                    val l = c.getFloat(3)
                    val t = c.getFloat(4)
                    val r = c.getFloat(5)
                    val b = c.getFloat(6)
                    val box = runCatching { NormalizedBox(l, t, r, b) }.getOrNull() ?: continue
                    val blob = c.getBlob(7) ?: continue
                    val vector = runCatching { FaceEmbeddingVectorCodec.decode(blob) }.getOrNull() ?: continue
                    out += ConfirmedFaceCandidate(
                        faceUid = c.getString(0),
                        personKey = c.getString(1),
                        mediaKey = mediaKey,
                        frameMs = null,
                        capturedAtMs = photo.takenAtMillis,
                        box = box,
                        faceVector = vector
                    )
                }
            }
            return ReadConfirmedResult(out)
        }
    }

    private fun decodePhotoFromUri(context: Context, uriString: String): DecodedFrame {
        val source = ImageDecoder.createSource(context.contentResolver, Uri.parse(uriString))
        val bitmap = SiglipImageEmbedder.decodeOriented(source)
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            return DecodedFrame(pixels, w, h)
        } finally {
            bitmap.recycle()
        }
    }
}
