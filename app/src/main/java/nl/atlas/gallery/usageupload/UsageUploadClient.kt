package nl.atlas.gallery.usageupload

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/** What one file upload came to. [record] is the whole failure: status, reply body or stack trace. */
internal sealed interface UploadOutcome {
    data object Done : UploadOutcome
    data class Failed(val summary: String, val record: String, val retry: Boolean) : UploadOutcome
}

/**
 * USAGE-2 (#2160): writes one file to the owner's private repository, and nothing else. The only
 * address is [CONTENTS]; `test/additive-regressions/network-scope-191.mjs` fails if this package
 * names another. The upload key travels in the Authorization header only and is taken out of
 * every failure record.
 */
internal class UsageUploadClient(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection }
) {
    @Volatile private var active: HttpURLConnection? = null

    /** Closes the request in flight, if any: turning the upload off stops it at once. */
    fun abort() { active?.disconnect() }

    fun put(day: String, name: String, content: ByteArray, key: String): UploadOutcome {
        require(DAY.matches(day) && NAME.matches(name)) { "Not an upload path: $day/$name" }
        var connection: HttpURLConnection? = null
        return try {
            val c = connect(URL("$CONTENTS$day/$name")).also { connection = it; active = it }
            // GitHub's contents API takes one JSON object with the file in Base64.
            val json = "{\"message\":\"atlas usage $day: $name\",\"content\":\"" +
                Base64.getEncoder().encodeToString(content) + "\"}"
            c.requestMethod = "PUT"
            c.instanceFollowRedirects = false // a redirect must never carry the key elsewhere
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "Atlas")
            // Not streamed: in streaming mode a 401 can lose GitHub's reply, the record we need.
            c.outputStream.use { it.write(json.toByteArray()) }
            val status = c.responseCode
            if (status == 200 || status == 201) return UploadOutcome.Done
            val body = c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val limited = status == 429 || c.getHeaderField("Retry-After") != null ||
                c.getHeaderField("X-RateLimit-Remaining") == "0"
            UploadOutcome.Failed(
                summary = "HTTP $status ${reason(body) ?: c.responseMessage.orEmpty()}".trim().without(key),
                record = "PUT $CONTENTS$day/$name\nHTTP $status ${c.responseMessage.orEmpty()}\n$body".without(key),
                retry = limited || status == 409 || status >= 500)
        } catch (e: IOException) {
            UploadOutcome.Failed(
                summary = "${e.javaClass.simpleName}: ${e.message}".without(key),
                record = "PUT $CONTENTS$day/$name\n${e.stackTraceToString()}".without(key),
                retry = true)
        } finally {
            active = null
            connection?.disconnect()
        }
    }

    companion object {
        const val CONTENTS =
            "https://api.github.com/repos/LPStruiksma/autodev-private/contents/atlas/usage/"
        private val DAY = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val NAME = Regex("[a-z-]+-\\d{6}\\.(json|txt|perfetto-trace\\.gz)")
        private val MESSAGE = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** GitHub's own words, for example "Bad credentials". */
        internal fun reason(body: String): String? = MESSAGE.find(body)?.groupValues?.get(1)
        private fun String.without(key: String) = replace(key, "[upload key]")
    }
}
