package nl.atlas.gallery.featurevisual.nls

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.LongBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import nl.atlas.gallery.featurevisual.nls.query.SceneQueryNormalizer
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaSentencePiece
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import nl.atlas.gallery.featurevisual.onnx.SiglipModelFile
import nl.atlas.gallery.featurevisual.store.VisualMedia

/** Worker-thread contract. Input has already passed SceneQueryNormalizer.
 * The output belongs to the pinned image tower's joint embedding space.
 */
fun interface SceneTextEncoder {
    fun encode(normalized: String, isCancelled: () -> Boolean): FloatArray
}

/** No image-similarity bands or duplicate suppression: text scores are cross-modal. */
data class SceneHit(val media: VisualMedia, val cosine: Float)

sealed interface SceneSearchResult {
    data class Ranked(val hits: List<SceneHit>, val scanned: Int, val skippedInvalid: Int) : SceneSearchResult
    data class Rejected(val reason: SceneQueryNormalizer.RejectionReason) : SceneSearchResult
    data class Stopped(val reason: String) : SceneSearchResult
}

/**
 * The tokenizer cache is read only; missing setup is a visible failure, never an
 * implicit download. The large text model is materialized by the existing streaming
 * joiner. Across instances only one text inference may hold weights/ORT buffers;
 * every query releases the session, options, inputs and outputs even on failure.
 * Native inference is blocking; cancellation during it discards the output before
 * the caller can scan or publish anything. No query text or vector is persisted.
 */
class OfflineSceneTextEncoder(context: Context) : SceneTextEncoder {
    private val app = context.applicationContext

    override fun encode(normalized: String, isCancelled: () -> Boolean): FloatArray =
        serialized(isCancelled) {
            val setup = GemmaTokenizerSetup(app)
            val file = setup.verifiedModel() ?: throw IOException(
                "Verified Gemma tokenizer unavailable; explicit setup required",
                (setup.state.value as? TokenizerSetupState.Failed)?.cause
            )
            checkActive(isCancelled)
            val tokens = GemmaSentencePiece.fromFile(file).encodeForTextTower(normalized)
            checkActive(isCancelled)
            runPinned(tokens, isCancelled)
        }

    /** Test seam for the committed exact-token goldens; no tokenizer bytes bundled. */
    internal fun encodeGoldenTokens(tokens: IntArray, isCancelled: () -> Boolean = { false }): FloatArray =
        serialized(isCancelled) { runPinned(tokens, isCancelled) }

    private fun runPinned(tokens: IntArray, isCancelled: () -> Boolean): FloatArray {
        require(tokens.size == GemmaSentencePiece.DEFAULT_SEQUENCE_LENGTH) { "Unexpected token length ${tokens.size}" }
        val model = SiglipModelFile.materialize(
            File(app.noBackupFilesDir, MODEL_DIR),
            (0..6).map { part -> { app.assets.open("$ASSET_DIR/$FILE_NAME.part$part") } },
            sha256 = SHA256, sizeBytes = SIZE_BYTES, fileName = FILE_NAME
        )
        checkActive(isCancelled)
        val env = OrtEnvironment.getEnvironment()
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            env.createSession(model.absolutePath, options).use { session ->
                check(session.inputNames == setOf("tokens")) { "Unexpected text inputs ${session.inputNames}" }
                check("embedding" in session.outputNames) { "Unexpected text outputs ${session.outputNames}" }
                checkActive(isCancelled)
                val ids = LongArray(tokens.size) { tokens[it].toLong() }
                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { tensor ->
                    session.run(mapOf("tokens" to tensor)).use { result ->
                        checkActive(isCancelled)
                        val output = result.get("embedding").orElseThrow { IllegalStateException("Text embedding missing") }
                        val buffer = (output as OnnxTensor).floatBuffer
                        SiglipImageEmbedder.requireUnit(FloatArray(buffer.remaining()).also { buffer.get(it) })
                    }
                }
            }
        }
    }

    private fun <T> serialized(isCancelled: () -> Boolean, work: () -> T): T {
        checkActive(isCancelled)
        while (!sessionLock.tryLock(100, TimeUnit.MILLISECONDS)) checkActive(isCancelled)
        try {
            checkActive(isCancelled)
            return work().also { checkActive(isCancelled) }
        } finally {
            sessionLock.unlock()
        }
    }

    private fun checkActive(isCancelled: () -> Boolean) {
        if (isCancelled() || Thread.currentThread().isInterrupted) {
            throw CancellationException("Scene text inference cancelled")
        }
    }

    companion object {
        const val IMAGE_MODEL_VERSION = SiglipModel.MODEL_VERSION
        const val TEXT_MODEL_VERSION = "siglip2_b16_224.text.int8:6fd97706a619"
        const val MODEL_DIR = "models/siglip2_text"
        private const val ASSET_DIR = "models/siglip2_text"
        private const val FILE_NAME = "siglip2_b16_224_text_int8.onnx"
        private const val SHA256 = "6fd97706a61981eb1a8d2444777209f0768162d3172c74a73134fbc1f78c0da6"
        private const val SIZE_BYTES = 290_153_185L
        private val sessionLock = ReentrantLock()
    }
}
