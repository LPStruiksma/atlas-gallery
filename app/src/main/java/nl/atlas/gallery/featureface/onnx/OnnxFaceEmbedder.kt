package nl.atlas.gallery.featureface.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import android.graphics.Bitmap
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding

/**
 * One on-device SFace embedding: 128 floats, L2-normalised, tagged with the embedder version.
 * The vector is copied on construction and on read. Not an identity on its own.
 */
class SFaceEmbedding(vector: FloatArray, val embedderVersion: String) {
    private val unit: FloatArray = SFaceModel.l2Normalize(vector)

    val vector: FloatArray get() = unit.copyOf()

    /** Cosine similarity in [-1, 1]; both sides are unit vectors from the same model version. */
    fun cosine(other: SFaceEmbedding): Float {
        require(other.embedderVersion == embedderVersion) { "Embedder versions differ" }
        var sum = 0.0
        for (i in unit.indices) sum += unit[i].toDouble() * other.unit[i]
        return sum.toFloat()
    }

    /** Hands the vector to D2-3 clustering for one stored observation. */
    fun toClusterEmbedding(observation: NativeFaceObservationId): FaceEmbedding =
        FaceEmbedding(observation, embedderVersion, unit)
}

/** PERF-4C (#1461) measurement only: the SFace sub-stages [OnnxFaceEmbedder] can time. */
internal enum class SFaceStage { CROP, WARP, TENSOR, RUN, NORMALIZE, QUALITY }

/**
 * PERF-4C (#1461) measurement hook: receives nanoseconds per [SFaceStage], under the
 * embedder lock. Benchmarks only; production never passes one. Durations, never values.
 */
internal fun interface SFaceStageTimer {
    fun record(stage: SFaceStage, nanos: Long)
}

/**
 * On-device SFace face embedder on ONNX Runtime (CPU only, no NNAPI, no network).
 * Takes [OnnxFaceDetector.detectFaces] output (frame coordinates, five landmarks), aligns
 * each face to the 112x112 template ([SFaceAlignment], which documents the padding rules)
 * and returns L2-normalised 128-d vectors tagged with [SFaceModel.EMBEDDER_VERSION].
 *
 * [embed] is blocking and serialised; call it from a worker thread with the same bitmap the
 * detector saw. The caller keeps ownership of the bitmap, which is only read. Pixels and
 * vectors stay in the process; persisting them on the device is the caller's job.
 */
class OnnxFaceEmbedder private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val options: OrtSession.SessionOptions,
    private val reuseInputTensor: Boolean,
    private val stageTimer: SFaceStageTimer?
) : Closeable {
    private val lock = Any()
    private var closed = false
    private val input = FloatArray(3 * SFaceModel.INPUT_SIZE * SFaceModel.INPUT_SIZE)

    /**
     * PERF-4C (#1461) opt-in candidate, off by default: one native-order direct buffer and
     * one ORT tensor over it for the session's lifetime. ORT 1.23.2 wraps a direct buffer
     * without copying, so each face's floats are written into it in place; the default
     * path wraps [input] in a heap buffer, which ORT copies into a new direct buffer and
     * a new tensor per face. Both are only touched under [lock]; [close] closes the tensor
     * before the session.
     */
    private val directInput: FloatBuffer? = if (!reuseInputTensor) null else
        ByteBuffer.allocateDirect(4 * input.size).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var inputTensor: OnnxTensor? = null

    /** True when this instance runs the PERF-4C reusable-input candidate. */
    internal val reusesInputTensor: Boolean get() = reuseInputTensor

    val embedderVersion: String get() = SFaceModel.EMBEDDER_VERSION

    /** Embeds one detected face. Throws [IllegalArgumentException] for degenerate landmarks. */
    fun embed(bitmap: Bitmap, face: YuNetFace): SFaceEmbedding =
        embedWithQuality(bitmap, face).first

    /** One existing aligned crop feeds both SFace and photographic quality. */
    fun embedWithQuality(bitmap: Bitmap, face: YuNetFace, sourceScale: Float = 1f): Pair<SFaceEmbedding, FaceQuality> = synchronized(lock) {
        check(!closed) { "Face embedder closed" }
        check(!bitmap.isRecycled) { "Face frame already released" }
        alignForQuality(bitmap, face)
        // Run SFace before scoring: inference consumes the same mutable tensor.
        val raw = infer(input)
        val n0 = if (stageTimer != null) System.nanoTime() else 0L
        val embedding = SFaceEmbedding(raw, SFaceModel.EMBEDDER_VERSION)
        val q0 = if (stageTimer != null) System.nanoTime().also { stageTimer.record(SFaceStage.NORMALIZE, it - n0) } else 0L
        val quality = FaceQualityScorer.score(face, bitmap.width, bitmap.height, input,
            SFaceModel.INPUT_SIZE, sourceScale)
        stageTimer?.record(SFaceStage.QUALITY, System.nanoTime() - q0)
        embedding to quality
    }

    /**
     * Backfill only: reuse the pinned YuNet landmarks and SFace-aligned crop
     * but never run SFace inference or overwrite a stored embedding.
     */
    fun scoreWithoutEmbedding(bitmap: Bitmap, face: YuNetFace, sourceScale: Float = 1f): FaceQuality =
        synchronized(lock) {
            check(!closed && !bitmap.isRecycled) { "Face embedder or bitmap already released" }
            alignForQuality(bitmap, face)
            FaceQualityScorer.score(face, bitmap.width, bitmap.height, input,
                SFaceModel.INPUT_SIZE, sourceScale)
        }

    /** PERF-4 paired baseline: embed from the same aligned tensor without quality work. */
    fun embedWithoutQuality(bitmap: Bitmap, face: YuNetFace): SFaceEmbedding = synchronized(lock) {
        check(!closed && !bitmap.isRecycled) { "Face embedder or bitmap already released" }
        alignForQuality(bitmap, face)
        SFaceEmbedding(infer(input), SFaceModel.EMBEDDER_VERSION)
    }

    /** Crop and warp into [input]; the same arithmetic on every path. */
    private fun alignForQuality(bitmap: Bitmap, face: YuNetFace) {
        val c0 = if (stageTimer != null) System.nanoTime() else 0L
        val m = SFaceAlignment.similarityTransform(face.landmarks)
        val window = SFaceAlignment.sourceWindow(m, bitmap.width, bitmap.height)
        val pixels = if (window == null) IntArray(0) else IntArray(window.width * window.height).also {
            bitmap.getPixels(it, 0, window.width, window.left, window.top, window.width, window.height)
        }
        val w0 = if (stageTimer != null) System.nanoTime().also { stageTimer.record(SFaceStage.CROP, it - c0) } else 0L
        SFaceAlignment.warpToRgbPlanar(pixels, window, m, input)
        stageTimer?.record(SFaceStage.WARP, System.nanoTime() - w0)
    }

    /** Embeds every face of one frame, in order; a face with degenerate landmarks maps to null. */
    fun embedAll(bitmap: Bitmap, faces: List<YuNetFace>): List<SFaceEmbedding?> =
        faces.map { face ->
            try { embed(bitmap, face) } catch (_: IllegalArgumentException) { null }
        }

    private fun infer(pixels: FloatArray): FloatArray {
        if (reuseInputTensor) return runReused(pixels)
        val size = SFaceModel.INPUT_SIZE.toLong()
        val t0 = if (stageTimer != null) System.nanoTime() else 0L
        OnnxTensor.createTensor(env, FloatBuffer.wrap(pixels), longArrayOf(1, 3, size, size)).use { tensor ->
            val r0 = if (stageTimer != null) System.nanoTime().also { stageTimer.record(SFaceStage.TENSOR, it - t0) } else 0L
            return runSession(tensor).also { stageTimer?.record(SFaceStage.RUN, System.nanoTime() - r0) }
        }
    }

    /** PERF-4C candidate: overwrite the session-local direct buffer, run the one reused tensor. */
    private fun runReused(pixels: FloatArray): FloatArray {
        val t0 = if (stageTimer != null) System.nanoTime() else 0L
        val buffer = checkNotNull(directInput)
        buffer.clear()
        buffer.put(pixels)
        check(buffer.position() == pixels.size) { "SFace input wrote ${buffer.position()} of ${pixels.size} floats" }
        buffer.rewind()
        val tensor = inputTensor ?: reusableTensor(buffer).also { inputTensor = it }
        val r0 = if (stageTimer != null) System.nanoTime().also { stageTimer.record(SFaceStage.TENSOR, it - t0) } else 0L
        return runSession(tensor).also { stageTimer?.record(SFaceStage.RUN, System.nanoTime() - r0) }
    }

    private fun reusableTensor(buffer: FloatBuffer): OnnxTensor {
        val size = SFaceModel.INPUT_SIZE.toLong()
        val created = OnnxTensor.createTensor(env, buffer, longArrayOf(1, 3, size, size))
        // A copying tensor would run on the first face's pixels for every later face.
        if (created.ownsBuffer()) {
            created.close()
            throw IllegalStateException("ORT copied the direct SFace input; reuse would read stale pixels")
        }
        return created
    }

    private fun runSession(tensor: OnnxTensor): FloatArray =
        session.run(mapOf(SFaceModel.INPUT_NAME to tensor)).use { result ->
            val value = result.get(SFaceModel.OUTPUT_NAME)
                .orElseThrow { IllegalStateException("SFace output ${SFaceModel.OUTPUT_NAME} missing") }
            val buffer = (value as OnnxTensor).floatBuffer
            FloatArray(buffer.remaining()).also { buffer.get(it) }
        }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            val tensor = inputTensor
            inputTensor = null
            try { tensor?.close() } finally {
                try { session.close() } finally { options.close() }
            }
        }
    }

    companion object {
        /** Reads, verifies and loads the bundled model. Throws [FaceModelIntegrityFailure] on a pin mismatch. */
        fun fromAssets(
            assets: AssetManager, intraOpThreads: Int = FaceOnnxThreads.intraOp
        ): OnnxFaceEmbedder {
            val bytes = assets.open(SFaceModel.ASSET_PATH).use { it.readBytes() }
            return fromModelBytes(bytes, intraOpThreads)
        }

        /**
         * PERF-4C (#1461) benchmarks only: [reuseInputTensor] selects the reusable-input
         * candidate and [stageTimer] times sub-stages. Production uses [fromAssets].
         */
        internal fun forMeasurement(
            assets: AssetManager, intraOpThreads: Int, reuseInputTensor: Boolean,
            stageTimer: SFaceStageTimer?, disableIntraOpSpinning: Boolean = false
        ): OnnxFaceEmbedder {
            val bytes = assets.open(SFaceModel.ASSET_PATH).use { it.readBytes() }
            return load(bytes, intraOpThreads, reuseInputTensor, stageTimer, disableIntraOpSpinning)
        }

        fun fromModelBytes(
            bytes: ByteArray, intraOpThreads: Int = FaceOnnxThreads.intraOp
        ): OnnxFaceEmbedder = load(bytes, intraOpThreads, reuseInputTensor = false, stageTimer = null)

        private fun load(
            bytes: ByteArray, intraOpThreads: Int, reuseInputTensor: Boolean, stageTimer: SFaceStageTimer?,
            disableIntraOpSpinning: Boolean = false
        ): OnnxFaceEmbedder {
            require(intraOpThreads in 1..8)
            SFaceModel.requirePinned(bytes)
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(intraOpThreads)
                // The 2021dec export lists its weights as graph inputs; ORT warns once per
                // initializer. Errors only, so the log stays readable.
                setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            }
            val session = try {
                if (disableIntraOpSpinning) options.addConfigEntry("session.intra_op.allow_spinning", "0")
                env.createSession(bytes, options)
            } catch (error: Throwable) {
                options.close()
                throw error
            }
            try {
                check(session.inputNames == setOf(SFaceModel.INPUT_NAME)) { "Unexpected SFace inputs ${session.inputNames}" }
                check(SFaceModel.OUTPUT_NAME in session.outputNames) { "Unexpected SFace outputs ${session.outputNames}" }
            } catch (error: Throwable) {
                try { session.close() } finally { options.close() }
                throw error
            }
            return OnnxFaceEmbedder(env, session, options, reuseInputTensor, stageTimer)
        }
    }
}
