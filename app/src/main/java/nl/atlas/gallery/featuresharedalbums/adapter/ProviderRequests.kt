package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*
import java.util.Base64

// Only the injected transport sees the credential and payload; no origin is
// accepted from the caller, and no production transport is supplied here.
internal class ProviderRequest internal constructor(
    val method: String, val path: String, val token: SessionToken, val body: ByteArray?,
    internal val sensitive: Set<String> = emptySet()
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
    fun media(token: SessionToken, item: ItemId): ProviderRequest {
        require(pathReference.matches(item.id)) { "Invalid scoped media reference" }
        return ProviderRequest("GET", scopePath(item.album) + "/media/" + item.id, token, null)
    }
    private fun commandJson(command: Command, uploads: List<SelectedBytes>): Pair<String, Set<String>> {
        require(command.principal.provider == "atlas-local") { "Wrong provider" }
        val payload = command.payload
        val fields = mutableListOf(
            "kind" to quote(command.kind.name), "album" to scopeJson(command.album),
            "operation" to quote(command.operation), "expectedRevision" to nullable(command.expectedRevision),
            "payload" to objectOf("selected" to arrayOfStrings(payload.selected),
                "target" to nullable(payload.target), "inviteRole" to nullable(payload.inviteRole?.name),
                "title" to nullable(payload.title))
        )
        val sensitive = mutableSetOf<String>()
        if (command.kind == Kind.CONTRIBUTE) {
            require(uploads.isNotEmpty() && uploads.map { it.reference } == payload.selected &&
                payload.selected.distinct().size == uploads.size) { "Upload set does not match selection" }
            fields += "uploads" to uploads.joinToString(",", "[", "]") {
                val data = Base64.getEncoder().encodeToString(it.bytes)
                sensitive += data
                objectOf("ref" to quote(it.reference), "mime" to quote(it.mime), "data" to quote(data))
            }
        } else require(uploads.isEmpty()) { "Uploads only permitted for contribution" }
        return objectOf(*fields.toTypedArray()) to sensitive
    }
    fun command(token: SessionToken, command: Command, uploads: List<SelectedBytes>): ProviderRequest {
        val (body, sensitive) = commandJson(command, uploads)
        return post(token, "/v1/command", body, sensitive)
    }
    fun receipt(token: SessionToken, command: Command, revision: String, uploads: List<SelectedBytes>): ProviderRequest {
        val (body, sensitive) = commandJson(command, uploads)
        return post(token, "/v1/receipt", objectOf("command" to body, "revision" to quote(revision)), sensitive)
    }
    fun redeem(token: SessionToken, bearer: InviteBearer) =
        post(token, "/v1/redeem", objectOf("bearer" to quote(bearer.value)), setOf(bearer.value))
    fun signout(token: SessionToken) = post(token, "/v1/signout", "{}")
}
