package nl.atlas.gallery.featureaiedit.network

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Raw HTTP failure for the public, fixed tokenizer resource: status, reason phrase, Location and the
 * server's error body (read up to [ERROR_BODY_LIMIT] bytes; [truncated] marks a bounded copy).
 */
internal class TokenizerHttpException(
    val status: Int,
    val reason: String? = null,
    val location: String? = null,
    val errorBody: String = "",
    val truncated: Boolean = false
) : IOException(
    "Tokenizer GET returned HTTP $status${reason?.let { " $it" }.orEmpty()}" +
        "${location?.let { " Location: $it" }.orEmpty()}" +
        (if (errorBody.isNotEmpty()) "\n$errorBody${if (truncated) "\n[truncated at $ERROR_BODY_LIMIT bytes]" else ""}" else "")
) {
    companion object { const val ERROR_BODY_LIMIT = 65_536 }
}

/**
 * The explicit setup transport lives inside the existing #191 network fence.
 * No URL input, redirect, background job, query, media or credentials.
 * The caller owns the partial file and must verify and atomically promote it.
 */
internal class TokenizerFetcher(
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpsURLConnection
    },
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val totalTimeoutMs: Long = 120_000L
) {
    companion object {
        const val MODEL_URL = "https://storage.googleapis.com/big_vision/gemma_tokenizer.model"
        const val MAX_BYTES = 5_000_000L
    }

    init {
        require(connectTimeoutMs in 1..120_000 && readTimeoutMs in 1..120_000)
        require(totalTimeoutMs in 1L..120_000L)
    }

    private fun httpFailure(connection: HttpURLConnection, status: Int): TokenizerHttpException {
        val limit = TokenizerHttpException.ERROR_BODY_LIMIT
        var truncated = false
        val body = runCatching {
            connection.errorStream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() <= limit) {
                    val n = input.read(buf, 0, minOf(buf.size, limit + 1 - out.size()))
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                truncated = out.size() > limit
                String(out.toByteArray(), 0, minOf(out.size(), limit), Charsets.UTF_8)
            }
        }.getOrNull().orEmpty()
        return TokenizerHttpException(
            status,
            runCatching { connection.responseMessage }.getOrNull(),
            runCatching { connection.getHeaderField("Location") }.getOrNull(),
            body,
            truncated
        )
    }

    suspend fun fetch(part: File, onProgress: (Long) -> Unit): Unit = withContext(Dispatchers.IO) {
        withTimeout(totalTimeoutMs) {
            coroutineScope<Unit> {
                val connection = connectionFactory(URL(MODEL_URL))
                val watcher = WorkerStopWatcher(this) { connection.disconnect() }
                try {
                    currentCoroutineContext().ensureActive()
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = connectTimeoutMs
                    connection.readTimeout = readTimeoutMs
                    connection.useCaches = false
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    connection.setRequestProperty("User-Agent", "ATLAS-Gallery")
                    val status = connection.responseCode
                    if (status != 200) throw httpFailure(connection, status)
                    val declared = connection.getHeaderFieldLong("Content-Length", -1)
                    if (declared > MAX_BYTES) {
                        throw IOException("Tokenizer Content-Length $declared exceeds $MAX_BYTES bytes")
                    }
                    connection.inputStream.use { input ->
                        part.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                currentCoroutineContext().ensureActive()
                                if (count < 0) break
                                total += count
                                if (total > MAX_BYTES) {
                                    throw IOException("Tokenizer body exceeds $MAX_BYTES bytes: $total")
                                }
                                output.write(buffer, 0, count)
                                onProgress(total)
                            }
                            if (declared >= 0 && total != declared) {
                                throw IOException("Tokenizer Content-Length $declared differs from $total bytes read")
                            }
                            Unit
                        }
                    }
                } finally {
                    watcher.release()
                    connection.disconnect()
                }
            }
        }
    }
}
