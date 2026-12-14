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
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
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
 * and emits only aggregate counts, AUCs, rescue rates, crop-b rate, timings, and exact stop reason.
 */
object Whole1DiagnosticsRunner {
    const val DEFAULT_MAX_PAIRS = Whole1PairSampler.DEFAULT_MAX_PAIRS
    const val DEFAULT_TIME_BUDGET_MS = 5L * 60L * 1000L
    private const val FACE_DB_NAME = "atlas_face_discovery.db"

    suspend fun measure(
        context: Context,
        authorized: List<MediaRecord>,
        grantCurrent: Boolean,
        peopleOptedIn: Boolean?,
        grantStillCurrent: () -> Boolean,
        maxPairs: Int = DEFAULT_MAX_PAIRS,
        timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
        zone: ZoneId = ZoneId.systemDefault(),
        dbFileOverride: File? = null
    ): Whole1Summary {
        if (!grantCurrent) return Whole1Metrics.empty("no_photo_access")
        if (peopleOptedIn != true) return Whole1Metrics.empty("people_not_opted_in")
        val dbFile = dbFileOverride ?: context.getDatabasePath(FACE_DB_NAME)
        if (!dbFile.isFile) return Whole1Metrics.empty("no_face_db")

        val photoByKey = indexAuthorizedPhotos(authorized)
        if (photoByKey.isEmpty()) return Whole1Metrics.empty("no_dated_authorized_photos")

        val confirmed = try {
            readConfirmedFacesReadOnly(dbFile, photoByKey)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return Whole1Metrics.empty(
                "db_read_failed:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            )
        }
        if (confirmed.isEmpty()) return Whole1Metrics.empty("no_confirmed_faces")

        val sampled = Whole1PairSampler.sample(confirmed, maxPairs = maxPairs, zone = zone)
        if (sampled.isEmpty()) return Whole1Metrics.empty("no_qualifying_pairs")

        return evaluateSampledPairs(
            context = context,
            sampled = sampled,
            photoByKey = photoByKey,
            grantStillCurrent = grantStillCurrent,
            timeBudgetMs = timeBudgetMs
        )
    }

    internal suspend fun evaluateSampledPairs(
        context: Context,
        sampled: List<SampledFacePair>,
        photoByKey: Map<String, AuthorizedPhotoEntry>,
        grantStillCurrent: () -> Boolean,
        timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
        decodePhoto: ((AuthorizedPhotoEntry) -> DecodedFrame?)? = null
    ): Whole1Summary {
        val startMs = SystemClock.elapsedRealtime()
        val poseCropper: AttirePoseCropper
        val embedder: SiglipImageEmbedder
        try {
            poseCropper = AttirePoseCropper.open(context)
        } catch (error: Throwable) {
            return Whole1Metrics.empty(
                "model_load_failed:blazepose:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            )
        }
        try {
            embedder = SiglipImageEmbedder.open(context)
        } catch (error: Throwable) {
            runCatching { poseCropper.close() }
            return Whole1Metrics.empty(
                "model_load_failed:siglip2:${error.javaClass.simpleName}:${error.message ?: "no_message"}"
            )
        }

        val evaluator = AttirePhotoEvaluator(poseCropper, embedder)
        val featuresByFace = HashMap<String, AttireFaceFeature>()
        val failedMedia = HashSet<String>()
        val s1Ms = ArrayList<Double>()
        val s2Ms = ArrayList<Double>()
        val s3Ms = ArrayList<Double>()
        var cropBFound = 0
        var cropBTotal = 0
        var stopReason = "ok"
        var decodeErrors = 0
        var lastDecodeError: String? = null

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
                failedMedia += mediaKey
                return false
            }
            val frame = try {
                if (decodePhoto != null) decodePhoto(entry)
                else decodePhotoFromUri(context, entry.uri)
            } catch (error: Throwable) {
                decodeErrors++
                lastDecodeError = "${error.javaClass.simpleName}:${error.message ?: "no_message"}"
                failedMedia += mediaKey
                return false
            } ?: run {
                failedMedia += mediaKey
                return false
            }
            val inputs = needed.values.map { f ->
                AttirePhotoFaceInput(f.faceUid, f.moment, f.box)
            }
            val results = evaluator.evaluatePhoto(frame.argb, frame.width, frame.height, inputs)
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
        try {
            for (pair in sampled) {
                currentCoroutineContext().ensureActive()
                if (!grantStillCurrent()) {
                    return Whole1Metrics.empty("grant_changed")
                }
                if (SystemClock.elapsedRealtime() - startMs >= timeBudgetMs) {
                    stopReason = "time_budget_${timeBudgetMs / 1000L}s"
                    break
                }
                ensurePhotoEvaluated(pair.first.mediaKey)
                if (SystemClock.elapsedRealtime() - startMs >= timeBudgetMs) {
                    stopReason = "time_budget_${timeBudgetMs / 1000L}s"
                    break
                }
                ensurePhotoEvaluated(pair.second.mediaKey)

                val fa = featuresByFace[pair.first.faceUid] ?: continue
                val fb = featuresByFace[pair.second.faceUid] ?: continue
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            runCatching { embedder.close() }
            runCatching { poseCropper.close() }
        }

        if (observations.isEmpty() && stopReason == "ok" && decodeErrors > 0) {
            stopReason = "decode_failed_${decodeErrors}:${lastDecodeError ?: "no_frames"}"
        }
        return Whole1Metrics.summarize(
            observations = observations,
            s1Ms = s1Ms,
            s2Ms = s2Ms,
            s3Ms = s3Ms,
            cropBFound = cropBFound,
            cropBTotal = cropBTotal,
            stopReason = stopReason
        )
    }

    internal data class AuthorizedPhotoEntry(
        val mediaKey: String,
        val revision: String,
        val uri: String,
        val takenAtMillis: Long
    )

    internal class DecodedFrame(val argb: IntArray, val width: Int, val height: Int)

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
     * embedder version and current authorized photo revisions.
     */
    private fun readConfirmedFacesReadOnly(
        dbFile: File,
        photoByKey: Map<String, AuthorizedPhotoEntry>
    ): List<ConfirmedFaceCandidate> {
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        db.use {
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
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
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
            return out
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
