package nl.atlas.gallery.featureaiedit.provider.selfhost

import java.net.URI
import java.util.Base64

/**
 * RunPod serverless / worker-comfyui v5 wire boundary.
 * The endpoint is a path component, never an arbitrary URL or authority.
 * This module has no Android dependency, so synthetic tests can exercise its JSON.
 */
object RunPodWire {
    const val HOST = "api.runpod.ai"
    private val ENDPOINT = Regex("[A-Za-z0-9_-]{1,80}")

    fun endpointId(value: String): String? =
        value.takeIf { ENDPOINT.matches(it) }

    fun baseUrl(endpoint: String): String? =
        endpointId(endpoint)?.let { "https://$HOST/v2/$it/" }

    fun endpointFromBase(url: String): String? = try {
        val uri = URI(url)
        val match = Regex("/v2/([A-Za-z0-9_-]{1,80})/").matchEntire(uri.rawPath ?: "")
        val id = match?.groupValues?.get(1)
        if (uri.scheme != "https" || uri.host != HOST ||
            uri.port != -1 || uri.rawUserInfo != null || uri.rawQuery != null ||
            uri.rawFragment != null || uri.normalize() != uri || id == null) null
        else id
    } catch (_: Exception) { null }

    /** Substitute complete JSON values only. No replacement inside a string, and no shell syntax. */
    fun workflow(json: String, imageName: String, prompt: String, maskName: String?,
                 seed: Long): Map<String, Any?>? {
        val parsed = SelfHostedWire.objectReply(json.toByteArray(Charsets.UTF_8)) ?: return null
        if (json.toByteArray(Charsets.UTF_8).size !in 1..1_000_000) return null
        val tokens = mutableSetOf<String>()
        fun inspect(value: Any?) {
            when (value) {
                is String -> if (value.startsWith("{{") && value.endsWith("}}")) tokens.add(value)
                is List<*> -> value.forEach(::inspect)
                is Map<*, *> -> value.values.forEach(::inspect)
            }
        }
        inspect(parsed)
        if (!tokens.containsAll(setOf("{{image}}", "{{prompt}}")) ||
            tokens.any { it !in setOf("{{image}}", "{{prompt}}", "{{mask}}", "{{seed}}") } ||
            ("{{mask}}" in tokens && maskName == null)) return null
        return ComfyUiProvider.bindWorkflow(json, mapOf(
            "{{image}}" to imageName,
            "{{prompt}}" to prompt,
            "{{mask}}" to (maskName ?: ""),
            "{{seed}}" to seed
        ))
    }

    /** The official v5+ output is output.images[].type=base64, never output.message. */
    fun outputImage(reply: Map<String, Any?>, maxBytes: Int = 32_000_000): ByteArray? {
        val images = SelfHostedWire.list(SelfHostedWire.map(reply["output"])?.get("images")) ?: return null
        if (images.size != 1) return null
        val item = SelfHostedWire.map(images[0]) ?: return null
        if (item["type"] != "base64") return null // s3_url must not fetch an arbitrary URL
        val data = item["data"] as? String ?: return null
        val prefix = if (data.startsWith("data:image/png;base64,") ||
            data.startsWith("data:image/jpeg;base64,")) data.substringAfter(',') else data
        if (prefix.isEmpty() || prefix.length.toLong() > ((maxBytes.toLong() + 2) / 3) * 4 + 8 ||
            !prefix.matches(Regex("[A-Za-z0-9+/]*={0,2}"))) return null
        return try {
            Base64.getDecoder().decode(prefix).takeIf { it.size in 1..maxBytes }
        } catch (_: IllegalArgumentException) { null }
    }

    /** Terminal status mapping stays independent of the worker's error payload. */
    fun terminalOutcome(status: String?): String? = when (status) {
        "CANCELLED" -> "cancelled"
        "TIMED_OUT" -> "timeout"
        "FAILED" -> "server"
        else -> null
    }

    fun jobId(response: Map<String, Any?>): String? = SelfHostedWire.safeId(response["id"])
    fun status(response: Map<String, Any?>): String? =
        (response["status"] as? String)?.takeIf {
            it in setOf("IN_QUEUE", "IN_PROGRESS", "COMPLETED", "FAILED", "CANCELLED", "TIMED_OUT")
        }
}
