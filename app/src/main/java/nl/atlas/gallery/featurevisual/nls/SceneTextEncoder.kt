package nl.atlas.gallery.featurevisual.nls

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import java.io.File
import java.io.IOException
import java.nio.LongBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

    /** #2322: loads what [encode] needs, for a search that is likely to follow soon. It reads no words. */
    fun prepare(isCancelled: () -> Boolean) = Unit
}

/** No image-similarity bands or duplicate suppression: text scores are cross-modal. */
data class SceneHit(val media: VisualMedia, val cosine: Float)

sealed interface SceneSearchResult {
    data class Ranked(val hits: List<SceneHit>, val scanned: Int, val skippedInvalid: Int) : SceneSearchResult
    data class Rejected(val reason: SceneQueryNormalizer.RejectionReason) : SceneSearchResult
    data class Stopped(val reason: String) : SceneSearchResult
}

/**
 * PERF-SEARCH-1 (#2155): where scene search spends its time, as named phases in
 * milliseconds. The app installs [sink] (aggregate store only); no query text,
 * vector or media identity ever reaches it.
 */
object ScenePhaseTimings {
    const val TOKENIZER = "scene_tokenizer_ms"
    const val MODEL_VERIFY = "scene_model_verify_ms"
    const val SESSION = "scene_session_ms"
    const val ENCODE = "scene_encode_ms"
    const val ALLOWED = "scene_allowed_ms"
    const val SCAN = "scene_scan_ms"
    /** #2322 slice 2: getting the resident copy (building it when needed); part of [SCAN]. */
    const val RESIDENT = "scene_resident_ms"
    const val TOTAL = "scene_total_ms"
    val KEYS = listOf(TOTAL, ALLOWED, TOKENIZER, MODEL_VERIFY, SESSION, ENCODE, SCAN, RESIDENT)

    @Volatile var sink: ((String, Double) -> Unit)? = null

    fun record(key: String, startedNs: Long) {
        val ms = (System.nanoTime() - startedNs) / 1e6
        if (ms >= 0.0) runCatching { sink?.invoke(key, ms) }
    }

    inline fun <T> timed(key: String, work: () -> T): T {
        val t0 = System.nanoTime()
        return work().also { record(key, t0) }
    }
}

/**
 * The tokenizer cache is read only; missing setup is a visible failure, never an
 * implicit download. The large text model is materialized by the existing streaming
 * joiner. Across instances only one text inference runs at a time.
 *
 * PERF-SEARCH-1 (#2155): a search session asks several queries in a row (typing,
 * refining, a negated clause), so the parsed tokenizer and one ONNX session stay
 * warm for [IDLE_RELEASE_MS] after the last query and are then released, as they
 * are at once when Android trims memory or Atlas goes to the background. Before
 * this, every query re-hashed the 290 MB model, re-read and re-hashed the 4 MB
 * tokenizer and built a new session. [prepare] loads the same things while the
 * words are still being typed: the first query of a session spent 2.0 s on them
 * on the owner's phone (0.49.15). Native inference is blocking; cancellation
 * during it discards the output before the caller can scan or publish anything.
 * No query text or vector is persisted.
 */
class OfflineSceneTextEncoder(context: Context) : SceneTextEncoder {
    private val app = context.applicationContext

    init { registerTrimCallback(app) }

    override fun encode(normalized: String, isCancelled: () -> Boolean): FloatArray =
        serialized(isCancelled) {
            val tokens = ScenePhaseTimings.timed(ScenePhaseTimings.TOKENIZER) {
                val setup = GemmaTokenizerSetup(app)
                val file = setup.verifiedModel() ?: throw IOException(
                    "Verified Gemma tokenizer unavailable; explicit setup required",
                    (setup.state.value as? TokenizerSetupState.Failed)?.cause
                )
                checkActive(isCancelled)
                tokenizerFor(file).encodeForTextTower(normalized)
            }
            checkActive(isCancelled)
            runPinned(tokens, isCancelled)
        }.also { scheduleIdleRelease() }

    /** A search that starts meanwhile waits for the rest of this, not for all of it again. */
    override fun prepare(isCancelled: () -> Boolean) {
        serialized(isCancelled) {
            ScenePhaseTimings.timed(ScenePhaseTimings.TOKENIZER) {
                GemmaTokenizerSetup(app).verifiedModel()?.let(::tokenizerFor)
            }
            checkActive(isCancelled)
            openSession(isCancelled)
        }
        scheduleIdleRelease()
    }

    /** Test seam for the committed exact-token goldens; no tokenizer bytes bundled. */
    internal fun encodeGoldenTokens(tokens: IntArray, isCancelled: () -> Boolean = { false }): FloatArray =
        serialized(isCancelled) { runPinned(tokens, isCancelled) }.also { scheduleIdleRelease() }

    /** Caller holds [sessionLock]. */
    private fun tokenizerFor(file: File): GemmaSentencePiece {
        val identity = FileIdentity(file.absolutePath, file.length(), file.lastModified())
        warmTokenizer?.let { (key, tokenizer) -> if (key == identity) return tokenizer }
        return GemmaSentencePiece.fromFile(file).also { warmTokenizer = identity to it }
    }

    /** Caller holds [sessionLock]. */
    private fun openSession(isCancelled: () -> Boolean): OrtSession {
        val model = ScenePhaseTimings.timed(ScenePhaseTimings.MODEL_VERIFY) {
            SiglipModelFile.materialize(
                File(app.noBackupFilesDir, MODEL_DIR),
                (0..6).map { part -> { app.assets.open("$ASSET_DIR/$FILE_NAME.part$part") } },
                sha256 = SHA256, sizeBytes = SIZE_BYTES, fileName = FILE_NAME,
                reuseVerifiedInProcess = true
            )
        }
        checkActive(isCancelled)
        return ScenePhaseTimings.timed(ScenePhaseTimings.SESSION) { sessionFor(OrtEnvironment.getEnvironment(), model) }
    }

    /** Caller holds [sessionLock]. */
    private fun runPinned(tokens: IntArray, isCancelled: () -> Boolean): FloatArray {
        require(tokens.size == GemmaSentencePiece.DEFAULT_SEQUENCE_LENGTH) { "Unexpected token length ${tokens.size}" }
        val session = openSession(isCancelled)
        checkActive(isCancelled)
        val env = OrtEnvironment.getEnvironment()
        return ScenePhaseTimings.timed(ScenePhaseTimings.ENCODE) {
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

    /** Caller holds [sessionLock]. A session whose file changed is closed and rebuilt. */
    private fun sessionFor(env: OrtEnvironment, model: File): OrtSession {
        val identity = FileIdentity(model.absolutePath, model.length(), model.lastModified())
        warmSession?.let { held ->
            if (held.file == identity) return held.session
            closeWarmSessionLocked()
        }
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(2)
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            val session = env.createSession(model.absolutePath, options)
            try {
                check(session.inputNames == setOf("tokens")) { "Unexpected text inputs ${session.inputNames}" }
                check("embedding" in session.outputNames) { "Unexpected text outputs ${session.outputNames}" }
            } catch (bad: Throwable) {
                session.close()
                throw bad
            }
            sessionsCreated++
            warmSession = WarmSession(identity, session, options)
            return session
        } catch (failure: Throwable) {
            if (warmSession?.options !== options) options.close()
            throw failure
        }
    }

    private fun <T> serialized(isCancelled: () -> Boolean, work: () -> T): T {
        checkActive(isCancelled)
        while (!sessionLock.tryLock(100, TimeUnit.MILLISECONDS)) checkActive(isCancelled)
        try {
            checkActive(isCancelled)
            return work().also { checkActive(isCancelled) }
        } catch (failure: Throwable) {
            // A failed or cancelled query keeps nothing native: the next one starts clean.
            if (failure !is CancellationException) closeWarmSessionLocked()
            throw failure
        } finally {
            sessionLock.unlock()
        }
    }

    private fun checkActive(isCancelled: () -> Boolean) {
        if (isCancelled() || Thread.currentThread().isInterrupted) {
            throw CancellationException("Scene text inference cancelled")
        }
    }

    private data class FileIdentity(val path: String, val length: Long, val modified: Long)
    private class WarmSession(val file: FileIdentity, val session: OrtSession, val options: OrtSession.SessionOptions)

    companion object {
        const val IMAGE_MODEL_VERSION = SiglipModel.MODEL_VERSION
        const val TEXT_MODEL_VERSION = "siglip2_b16_224.text.int8:6fd97706a619"
        const val MODEL_DIR = "models/siglip2_text"
        private const val ASSET_DIR = "models/siglip2_text"
        private const val FILE_NAME = "siglip2_b16_224_text_int8.onnx"
        private const val SHA256 = "6fd97706a61981eb1a8d2444777209f0768162d3172c74a73134fbc1f78c0da6"
        private const val SIZE_BYTES = 290_153_185L
        /** How long the tokenizer and session stay loaded after the last query. */
        const val IDLE_RELEASE_MS = 60_000L
        private val sessionLock = ReentrantLock()
        // All three guarded by sessionLock.
        private var warmTokenizer: Pair<FileIdentity, GemmaSentencePiece>? = null
        private var warmSession: WarmSession? = null
        @Volatile private var releaseAt = 0L
        /** Sessions built in this process (tests and diagnostics). */
        @Volatile var sessionsCreated = 0
            private set
        private val releaser = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "atlas-scene-text-release").apply { isDaemon = true }
        }
        private val trimRegistered = AtomicBoolean(false)

        private fun scheduleIdleRelease() {
            releaseAt = System.nanoTime() + IDLE_RELEASE_MS * 1_000_000L
            releaser.schedule({ releaseIfIdle() }, IDLE_RELEASE_MS, TimeUnit.MILLISECONDS)
        }

        private fun releaseIfIdle() {
            if (System.nanoTime() - releaseAt < 0L) return
            if (!sessionLock.tryLock()) {
                releaser.schedule({ releaseIfIdle() }, 1_000L, TimeUnit.MILLISECONDS)
                return
            }
            try { closeWarmSessionLocked() } finally { sessionLock.unlock() }
        }

        /** Releases the tokenizer and session now, waiting for a running query. */
        fun releaseWarm() {
            sessionLock.lock()
            try { closeWarmSessionLocked() } finally { sessionLock.unlock() }
        }

        private fun closeWarmSessionLocked() {
            warmTokenizer = null
            val held = warmSession ?: return
            warmSession = null
            runCatching { held.session.close() }
            runCatching { held.options.close() }
        }

        private fun registerTrimCallback(app: Context) {
            if (!trimRegistered.compareAndSet(false, true)) return
            app.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                        releaser.execute { if (sessionLock.tryLock()) {
                            try { closeWarmSessionLocked() } finally { sessionLock.unlock() }
                        } }
                    }
                }
                override fun onConfigurationChanged(newConfig: Configuration) = Unit
                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            })
        }
    }
}
