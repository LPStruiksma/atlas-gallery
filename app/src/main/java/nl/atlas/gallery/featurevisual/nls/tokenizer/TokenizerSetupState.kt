package nl.atlas.gallery.featurevisual.nls.tokenizer

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureaiedit.network.TokenizerFetcher

/** Explicit setup status; encoding must never initiate a download. */
sealed interface TokenizerSetupState {
    data object Absent : TokenizerSetupState
    data class Downloading(val bytes: Long) : TokenizerSetupState
    data object Ready : TokenizerSetupState
    /** Retain the original exception, including its type, message, cause and stack. */
    data class Failed(val cause: Throwable) : TokenizerSetupState
}

/**
 * Explicit-call installer for the pinned Gemma model. Construction and [verifiedModel]
 * inspect local storage only. The caller must invoke [setUp] after the user's setup action.
 * The production constructor always uses an app-private, non-backed-up directory.
 */
class GemmaTokenizerSetup internal constructor(
    private val cacheDirectory: File,
    private val expectedSize: Long,
    private val expectedDigest: String,
    private val fetch: suspend (File, (Long) -> Unit) -> Unit
) {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir, "nls-tokenizer"),
        MODEL_SIZE_BYTES,
        MODEL_SHA256,
        TokenizerFetcher()::fetch
    )

    companion object {
        const val MODEL_SHA256 = "6969e64047744a44bb3abfb5c50f8de0f7ed8b571d5444426ef931f651d1a0ef"
        const val MODEL_SIZE_BYTES = 4_241_111L
        const val MODEL_FILE_NAME = "gemma_tokenizer.model"
        private const val PART_FILE_NAME = "$MODEL_FILE_NAME.part"

        // A single pinned model per app; prevent concurrent setup instances from sharing
        // a partial file and local validation from deleting a newly promoted file.
        private val setupMutex = Mutex()
        private val cacheLock = Any()
    }

    private val modelFile = File(cacheDirectory, MODEL_FILE_NAME)
    private val partFile = File(cacheDirectory, PART_FILE_NAME)
    private val mutableState = MutableStateFlow(initialState())
    val state: StateFlow<TokenizerSetupState> = mutableState.asStateFlow()

    private fun initialState(): TokenizerSetupState = synchronized(cacheLock) {
        try {
            if (checkedModel() == null) TokenizerSetupState.Absent else TokenizerSetupState.Ready
        } catch (e: IOException) {
            TokenizerSetupState.Failed(e)
        } catch (e: SecurityException) {
            TokenizerSetupState.Failed(e)
        }
    }

    /** Re-verify the cached bytes on every load. Never downloads or starts repair. */
    fun verifiedModel(): File? = synchronized(cacheLock) {
        try {
            val file = checkedModel()
            if (mutableState.value !is TokenizerSetupState.Downloading && file != null) {
                mutableState.value = TokenizerSetupState.Ready
            } else if (file == null && mutableState.value == TokenizerSetupState.Ready) {
                mutableState.value = TokenizerSetupState.Absent
            }
            file
        } catch (e: IOException) {
            if (mutableState.value !is TokenizerSetupState.Downloading) {
                mutableState.value = TokenizerSetupState.Failed(e)
            }
            null
        } catch (e: SecurityException) {
            if (mutableState.value !is TokenizerSetupState.Downloading) {
                mutableState.value = TokenizerSetupState.Failed(e)
            }
            null
        }
    }

    /** The sole network entry point; cancellation propagates after cleanup. */
    suspend fun setUp(): TokenizerSetupState = withContext(Dispatchers.IO) {
        setupMutex.withLock {
            var failure: Throwable? = null
            try {
                Files.deleteIfExists(partFile.toPath())
                val cached = synchronized(cacheLock) {
                    // A corrupt cache was discarded by checkedModel; explicitly requested
                    // setup may now replace it. A failure to remove it is not recoverable.
                    try {
                        checkedModel()
                    } catch (e: InvalidModelException) {
                        if (modelFile.exists()) throw e
                        null
                    }
                }
                if (cached == null) {
                    mutableState.value = TokenizerSetupState.Downloading(0)
                    Files.createDirectories(cacheDirectory.toPath())
                    fetch(partFile) { bytes ->
                        mutableState.value = TokenizerSetupState.Downloading(bytes)
                    }
                    currentCoroutineContext().ensureActive()
                    verify(partFile)
                    currentCoroutineContext().ensureActive()
                    synchronized(cacheLock) {
                        // Do not fall back to a non-atomic move if atomic promotion fails.
                        Files.move(
                            partFile.toPath(), modelFile.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                }
            } catch (e: Exception) {
                failure = e
            } finally {
                try {
                    Files.deleteIfExists(partFile.toPath())
                } catch (cleanup: Exception) {
                    val original = failure
                    if (original == null) failure = cleanup else original.addSuppressed(cleanup)
                }
            }
            val error = failure
            if (error == null) {
                TokenizerSetupState.Ready.also { mutableState.value = it }
            } else {
                val failed = TokenizerSetupState.Failed(error)
                mutableState.value = failed
                // A transport-owned deadline is reported as a failure; external cancellation
                // must still cancel the caller. Cleanup above ran before either outcome.
                currentCoroutineContext().ensureActive()
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) {
                    throw error
                }
                failed
            }
        }
    }

    private fun checkedModel(): File? {
        if (!modelFile.exists()) return null
        try {
            verify(modelFile)
            return modelFile
        } catch (e: InvalidModelException) {
            try {
                Files.deleteIfExists(modelFile.toPath())
            } catch (cleanup: Exception) {
                e.addSuppressed(cleanup)
            }
            throw e
        }
    }

    private fun verify(file: File) {
        if (!file.isFile || file.length() != expectedSize) {
            throw InvalidModelException("Tokenizer size: expected $expectedSize bytes, got ${file.length()}")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (actual != expectedDigest) {
            throw InvalidModelException("Tokenizer SHA-256: expected $expectedDigest, got $actual")
        }
    }

    private class InvalidModelException(message: String) : IOException(message)
}
