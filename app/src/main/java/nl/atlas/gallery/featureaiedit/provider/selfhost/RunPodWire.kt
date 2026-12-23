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
    /** RunPod serverless /run documented request payload ceiling (docs.runpod.io, 2026-12-13). */
    const val MAX_RUN_PAYLOAD_BYTES = 10_000_000
    private val ENDPOINT = Regex("[A-Za-z0-9_-]{1,80}")
    private val CORE_PLACEHOLDERS = setOf("{{image}}", "{{prompt}}", "{{mask}}", "{{seed}}")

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

    /**
     * Validates a ComfyUI API-format workflow JSON template. Returns null when valid, or an exact
     * diagnostic message describing why the template cannot be bound safely.
     */
    fun validateWorkflowTemplate(
        json: String,
        allowedExtraPlaceholders: Set<String> = emptySet()
    ): String? {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return "Workflow JSON is empty."
        if (bytes.size > 1_000_000) return "Workflow JSON exceeds 1 MB (${bytes.size} bytes)."
        val parsed = SelfHostedWire.objectReply(bytes)
            ?: return "Workflow must be a valid ComfyUI API JSON object."
        val tokens = collectPlaceholders(parsed)
        if ("{{image}}" !in tokens) return "Workflow must contain the \"{{image}}\" placeholder."
        if ("{{prompt}}" !in tokens) return "Workflow must contain the \"{{prompt}}\" placeholder."
        val allowed = CORE_PLACEHOLDERS + allowedExtraPlaceholders
        val unknown = tokens.filterNot { it in allowed }.sorted()
        if (unknown.isNotEmpty()) {
            return "Workflow contains unsupported placeholder(s): ${unknown.joinToString(", ")}."
        }
        return null
    }

    /** Substitute complete JSON values only. No replacement inside a string, and no shell syntax. */
    fun workflow(
        json: String,
        imageName: String,
        prompt: String,
        maskName: String?,
        seed: Long,
        extraValues: Map<String, Any?> = emptyMap()
    ): Map<String, Any?>? {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size !in 1..1_000_000) return null
        val parsed = SelfHostedWire.objectReply(bytes) ?: return null
        val tokens = collectPlaceholders(parsed)
        val allowed = CORE_PLACEHOLDERS + extraValues.keys
        if (!tokens.containsAll(setOf("{{image}}", "{{prompt}}")) ||
            tokens.any { it !in allowed } ||
            ("{{mask}}" in tokens && maskName == null)) return null
        val values = LinkedHashMap<String, Any?>(extraValues.size + 4)
        values.putAll(extraValues)
        values["{{image}}"] = imageName
        values["{{prompt}}"] = prompt
        values["{{mask}}"] = maskName ?: ""
        values["{{seed}}"] = seed
        return ComfyUiProvider.bindWorkflow(json, values)
    }

    private fun collectPlaceholders(parsed: Map<String, Any?>): Set<String> {
        val tokens = LinkedHashSet<String>()
        fun inspect(value: Any?) {
            when (value) {
                is String -> if (value.startsWith("{{") && value.endsWith("}}")) tokens.add(value)
                is List<*> -> value.forEach(::inspect)
                is Map<*, *> -> value.values.forEach(::inspect)
            }
        }
        inspect(parsed)
        return tokens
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
