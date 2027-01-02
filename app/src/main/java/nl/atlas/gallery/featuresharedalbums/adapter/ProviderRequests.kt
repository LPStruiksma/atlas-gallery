package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*

internal data class MediaRange(val first: Long?, val last: Long? = null) {
    init {
        require(if (first == null) last != null && last >= 0 else first >= 0 && (last == null || last >= first))
    }
    val header get() = "bytes=" + (first ?: "") + "-" + (last ?: "")
    fun resolve(size: Long): LongRange? {
        val start = first ?: maxOf(0L, size - requireNotNull(last))
        if (start >= size) return null
        return start..(if (first == null || last == null) size - 1 else minOf(last, size - 1))
    }
}

internal data class Chunk(val upload: String, val item: Int, val offset: Long, val length: Int, val digest: String)

// Only the injected transport sees the credential and payload; no origin is
// accepted from the caller, and no production transport is supplied here.
internal class ProviderRequest internal constructor(
    val method: String, val path: String, val token: SessionToken, val body: ByteArray?,
    internal val sensitive: Set<String> = emptySet(),
    val range: MediaRange? = null, val chunk: Chunk? = null
) {
    override fun toString() = "ProviderRequest($method)"
}
internal fun interface ProviderTransport {
    fun execute(request: ProviderRequest): ProviderResponse
}

internal object ProviderRequests {
    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 32 || c.isSurrogate()) {
                    append("\\u"); append(c.code.toString(16).padStart(4, '0'))
                } else append(c)
            }
        }
        append('"')
    }
    private fun nullable(value: String?): String = value?.let(::quote) ?: "null"
    private fun objectOf(vararg fields: Pair<String, String>): String =
        fields.joinToString(",", "{", "}") { quote(it.first) + ":" + it.second }
    private fun arrayOfStrings(values: List<String>): String = values.joinToString(",", "[", "]", transform = ::quote)
    private val pathReference = Regex("[0-9a-f]{32}")
    private fun scopePath(album: AlbumId): String {
        require(album.provider == "atlas-local" && pathReference.matches(album.id) &&
            pathReference.matches(album.incarnation)) { "Invalid scoped provider reference" }
        return "/v1/albums/" + album.id + "/" + album.incarnation
    }
    private fun scopeJson(album: AlbumId?): String = album?.let {
        scopePath(it)
        objectOf("provider" to quote(it.provider), "id" to quote(it.id), "incarnation" to quote(it.incarnation))
    } ?: "null"

    private fun post(token: SessionToken, path: String, body: String, sensitive: Set<String> = emptySet()) =
        ProviderRequest("POST", path, token, body.toByteArray(Charsets.UTF_8), sensitive)
    fun list(token: SessionToken) = ProviderRequest("GET", "/v1/albums", token, null)
    fun snapshot(token: SessionToken, album: AlbumId, limit: Int?): ProviderRequest {
        require(limit == null || limit in 1..999999) { "Invalid provider prefix limit" }
        return ProviderRequest("GET", scopePath(album) + (limit?.let { "?limit=$it" } ?: ""), token, null)
    }
    fun media(token: SessionToken, item: ItemId, range: MediaRange? = null): ProviderRequest {
        require(pathReference.matches(item.id)) { "Invalid scoped media reference" }
        return ProviderRequest("GET", scopePath(item.album) + "/media/" + item.id, token, null, range = range)
    }

    fun manifest(binding: SelectedContent.Binding) = binding.entries.joinToString(",", "[", "]") {
        objectOf("ref" to quote(it.reference), "mime" to quote(it.mime), "length" to it.length.toString(),
            "sha256" to quote(it.digest))
    }

    fun reserve(token: SessionToken, command: Command, binding: SelectedContent.Binding): ProviderRequest {
        require(command.kind == Kind.CONTRIBUTE && command.album != null && !command.expectedRevision.isNullOrBlank() &&
            command.payload == Payload(binding.entries.map { it.reference })) { "Contribution binding mismatch" }
        return post(token, "/v1/uploads", objectOf("album" to scopeJson(command.album),
            "operation" to quote(command.operation), "expectedRevision" to quote(command.expectedRevision),
            "manifest" to manifest(binding)))
    }

    private fun uploadPath(id: String): String {
        require(pathReference.matches(id)) { "Invalid upload identity" }
        return "/v1/uploads/$id"
    }
    fun chunk(token: SessionToken, id: String, item: Int, offset: Long, bytes: ByteArray): ProviderRequest {
        val chunk = Chunk(id, item, offset, bytes.size, bytes.sha256())
        val query = "?item=$item&offset=$offset&length=${bytes.size}&sha256=${chunk.digest}"
        return ProviderRequest("POST", uploadPath(id) + "/chunk" + query, token, bytes, chunk = chunk)
    }
    fun finalizeUpload(token: SessionToken, id: String) = post(token, uploadPath(id) + "/finalize", "{}")
    fun cancel(token: SessionToken, id: String) = post(token, uploadPath(id) + "/cancel", "{}")

    private fun commandJson(command: Command, binding: SelectedContent.Binding?): String {
        require(command.principal.provider == "atlas-local") { "Wrong provider" }
        val payload = command.payload
        val fields = mutableListOf(
            "kind" to quote(command.kind.name), "album" to scopeJson(command.album),
            "operation" to quote(command.operation), "expectedRevision" to nullable(command.expectedRevision),
            "payload" to objectOf("selected" to arrayOfStrings(payload.selected),
                "target" to nullable(payload.target), "inviteRole" to nullable(payload.inviteRole?.name),
                "title" to nullable(payload.title))
        )
        if (command.kind == Kind.CONTRIBUTE) {
            require(binding != null && binding.entries.map { it.reference } == payload.selected)
            fields += "upload" to objectOf("manifest" to manifest(binding))
        } else require(binding == null)
        return objectOf(*fields.toTypedArray())
    }
    fun command(token: SessionToken, command: Command) =
        post(token, "/v1/command", commandJson(command, null))
    fun receipt(token: SessionToken, command: Command, revision: String, binding: SelectedContent.Binding?) =
        post(token, "/v1/receipt", objectOf("command" to commandJson(command, binding), "revision" to quote(revision)))
    fun redeem(token: SessionToken, bearer: InviteBearer) =
        post(token, "/v1/redeem", objectOf("bearer" to quote(bearer.value)), setOf(bearer.value))
    fun signout(token: SessionToken) = post(token, "/v1/signout", "{}")
}
