package nl.atlas.gallery.featureaiedit.provider.hosted.fal

import nl.atlas.gallery.featureaiedit.network.EditHttpConfig
import nl.atlas.gallery.featureaiedit.network.EditHttpResult
import nl.atlas.gallery.featureaiedit.network.EditRequestCancellation
import nl.atlas.gallery.featureaiedit.provider.CapabilityKey
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureaiedit.provider.OptionSchema
import nl.atlas.gallery.featureaiedit.provider.hosted.HostedJson
import nl.atlas.gallery.featureaiedit.provider.hosted.arr
import nl.atlas.gallery.featureaiedit.provider.hosted.bool
import nl.atlas.gallery.featureaiedit.provider.hosted.num
import nl.atlas.gallery.featureaiedit.provider.hosted.obj
import nl.atlas.gallery.featureaiedit.provider.hosted.str
import java.io.File

/** One endpoint fal lists for image editing. [builtIn] is the hand-checked model, if there is one. */
data class FalListing(val endpoint: String, val displayName: String, val builtIn: Boolean)

/** What ATLAS can do with a saved fal endpoint. The reason is always fal's or the parser's own words. */
sealed interface FalResolution {
    data class Found(val model: FalModel) : FalResolution
    /** fal lists it, but its input schema has a shape ATLAS cannot send safely. */
    data class Unsupported(val reason: String) : FalResolution
    /** Not listed by fal any more, or its description could not be loaded and no cached copy exists. */
    data class Unavailable(val reason: String) : FalResolution
}

/**
 * fal's public Platform model search (`GET https://api.fal.ai/v1/models`, docs
 * https://fal.ai/docs/platform-apis/v1/models, read 2026-12-11).
 *
 * Measured against the live API on 2026-12-11, which is why this is lazy and not one big crawl:
 * `expand=openapi-3.0` allows at most `limit=10` ("Requested limit 50 exceeds maximum of 10"),
 * the plain list allows `limit=100` (375 active image-to-image endpoints in 4 pages, about 290 KB),
 * and about ten keyless expanded requests in a row end in HTTP 429. So the list is fetched without
 * schemas, and one model's schema is fetched with `endpoint_id=<id>&expand=openapi-3.0` only when
 * that model is used, then cached.
 *
 * No image, prompt or edit credential is ever sent here. The user's fal key is sent only as the
 * documented optional `Authorization: Key` header (it raises fal's rate limit). Parsing is strict:
 * a shape the adapter cannot send is listed as unsupported with a reason, never guessed.
 * [diagnostics] receives the exact HTTP status and error body or parser error.
 */
class FalCatalog(
    private val dir: File,
    private val exchange: FalExchange = TransportFalExchange(),
    private val key: () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    private val diagnostics: (String) -> Unit = {}
) {
    private val config = EditHttpConfig(
        baseUrl = BASE, allowedHosts = setOf(HOST), connectTimeoutMs = 15_000,
        readTimeoutMs = 30_000, overallTimeoutMs = 60_000L, maxAttempts = 2
    )

    /** The endpoint list: fresh cache, else live, else the stale cache, else the pinned built-ins. */
    @Synchronized fun list(refresh: Boolean = false): List<FalListing> {
        val file = File(dir, LIST_FILE)
        if (!refresh) cachedList(file, fresh = true)?.let { return it }
        return fetchList() ?: cachedList(file, fresh = false) ?: builtIns()
    }

    /** A complete live list, written to the cache; null (with the raw reason logged) when it cannot be had. */
    private fun fetchList(): List<FalListing>? {
        val file = File(dir, LIST_FILE)
        return try {
            val all = ArrayList<FalListing>()
            var cursor: String? = null
            val seen = HashSet<String>()
            var pages = 0
            do {
                val body = get(listQuery(cursor))
                val root = HostedJson.parse(body).obj() ?: error("Model page is not an object")
                val models = root["models"].arr() ?: error("Model page has no models array")
                for (item in models) {
                    val model = item.obj() ?: error("Model entry is not an object")
                    val endpoint = model["endpoint_id"].str() ?: error("Model entry has no endpoint_id")
                    if (!ENDPOINT.matches(endpoint)) { diagnostics("skipped unsupported endpoint_id: $endpoint"); continue }
                    val name = model["metadata"].obj()?.get("display_name").str() ?: endpoint
                    all.add(FalListing(endpoint, name, FalModel.CATALOG.any { it.endpoint == endpoint }))
                }
                val next = root["next_cursor"].str()
                cursor = if (root["has_more"].bool() == true) {
                    require(!next.isNullOrEmpty() && seen.add(next)) { "Invalid or repeated cursor: $next" }
                    next
                } else null
            } while (cursor != null && ++pages < MAX_PAGES)
            // A cut-off list must never be cached as complete: a saved model on a later page
            // would then look as if fal had dropped it.
            require(cursor == null) { "Model list still has more pages after $MAX_PAGES pages (next_cursor=$cursor)" }
            require(all.isNotEmpty()) { "Model search returned no models" }
            write(file, HostedJson.quote(all.joinToString("\n") { it.endpoint + "\t" + it.displayName.replace('\t', ' ').replace('\n', ' ') }))
            all.distinctBy { it.endpoint }
        } catch (e: Exception) {
            diagnostics("live model list failed: ${e.javaClass.name}: ${e.message}")
            null
        }
    }

    /**
     * The saved endpoint exactly as stored: never another model. A pinned built-in resolves with no
     * network, unless a successfully fetched list no longer contains it.
     */
    @Synchronized fun resolve(endpoint: String): FalResolution {
        FalModel.CATALOG.firstOrNull { it.endpoint == endpoint }?.let { builtIn ->
            val cached = cachedList(File(dir, LIST_FILE), fresh = false)
            return if (cached != null && cached.none { it.endpoint == endpoint })
                FalResolution.Unavailable("fal no longer lists $endpoint").also { diagnostics(it.reason) }
            else FalResolution.Found(builtIn)
        }
        if (!ENDPOINT.matches(endpoint)) return FalResolution.Unavailable("Not a fal endpoint id: $endpoint")
        // An authoritative complete list (today's cache, or a live fetch) outranks any cached
        // description: a model fal dropped is never offered for a billable edit. Offline, with
        // no such list, the cached description still works.
        val authoritative = cachedList(File(dir, LIST_FILE), fresh = true) ?: fetchList()
        if (authoritative != null && authoritative.none { it.endpoint == endpoint })
            return FalResolution.Unavailable("fal no longer lists $endpoint").also { diagnostics(it.reason) }
        val file = File(dir, SCHEMA_PREFIX + endpoint.replace('/', '_') + ".json")
        val fresh = file.isFile && now() - file.lastModified() in 0 until CACHE_MS
        val body = if (fresh) file.readText() else try {
            get(listOf("endpoint_id" to endpoint, "expand" to "openapi-3.0")).also { write(file, it) }
        } catch (e: Exception) {
            diagnostics("model description for $endpoint failed: ${e.javaClass.name}: ${e.message}")
            if (file.isFile) file.readText()
            else return FalResolution.Unavailable("Could not load $endpoint from fal: " + shown(e.message))
        }
        return try { parseFound(endpoint, body) }
        catch (e: Exception) {
            diagnostics("model description for $endpoint is not usable: ${e.javaClass.name}: ${e.message}")
            FalResolution.Unavailable("Could not read fal's description of $endpoint: " + shown(e.message))
        }
    }

    private fun parseFound(endpoint: String, body: String): FalResolution {
        val models = HostedJson.parse(body).obj()?.get("models").arr() ?: error("Missing models array")
        val entry = models.mapNotNull { it.obj() }.firstOrNull { it["endpoint_id"].str() == endpoint }
            ?: return FalResolution.Unavailable("fal does not list $endpoint").also { diagnostics(it.reason) }
        val label = entry["metadata"].obj()?.get("display_name").str() ?: endpoint
        return when (val parsed = parseModel(endpoint, label, entry["openapi"].obj())) {
            is Parsed.Ok -> FalResolution.Found(parsed.model)
            is Parsed.No -> {
                diagnostics("$endpoint not supported: ${parsed.reason}")
                FalResolution.Unsupported("Not supported in Atlas: ${parsed.reason}")
            }
        }
    }

    private fun cachedList(file: File, fresh: Boolean): List<FalListing>? {
        if (!file.isFile) return null
        if (fresh && now() - file.lastModified() !in 0 until CACHE_MS) return null
        return try {
            val lines = (HostedJson.parse(file.readText()) as? String ?: error("Cached list is not a string")).split('\n')
            lines.filter { it.isNotBlank() }.map {
                val tab = it.indexOf('\t')
                val endpoint = if (tab < 0) it else it.substring(0, tab)
                FalListing(endpoint, if (tab < 0) endpoint else it.substring(tab + 1), FalModel.CATALOG.any { m -> m.endpoint == endpoint })
            }.ifEmpty { null }
        } catch (e: Exception) {
            diagnostics("cached model list unreadable: ${e.javaClass.name}: ${e.message}")
            null
        }
    }

    /** Display copy only; [diagnostics] always received the whole text (the transport bounds a body at 64 KB). */
    private fun shown(text: String?): String {
        val t = text ?: return "no message"
        return if (t.length <= SHOWN_MAX) t else t.take(SHOWN_MAX) + " …[truncated at $SHOWN_MAX of ${t.length} characters; full text in the diagnostics log]"
    }

    private fun write(file: File, text: String) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(text)
            file.setLastModified(now())
        } catch (e: Exception) { diagnostics("cache write failed for ${file.name}: ${e.javaClass.name}: ${e.message}") }
    }

    private fun listQuery(cursor: String?): List<Pair<String, String>> =
        listOf("category" to "image-to-image", "status" to "active", "limit" to "100") +
            (cursor?.let { listOf("cursor" to it) } ?: emptyList())

    private fun get(query: List<Pair<String, String>>): String {
        val apiKey = key()?.takeIf { it.isNotBlank() }
        val result = exchange.execute(
            FalCall(FalMethod.GET, config, "models", withKey = apiKey != null, query = query),
            apiKey ?: "", EditRequestCancellation()
        )
        return when (result) {
            is EditHttpResult.Success -> result.bytes.toString(Charsets.UTF_8)
            is EditHttpResult.Failed ->
                error("fal model search failed: ${result.code} status=${result.status} body=" +
                    result.errorBody.toString(Charsets.UTF_8))
            EditHttpResult.Cancelled -> error("cancelled")
        }
    }

    // ---- schema parsing ------------------------------------------------------------------

    private sealed interface Parsed {
        data class Ok(val model: FalModel) : Parsed
        data class No(val reason: String) : Parsed
    }

    private fun parseModel(endpoint: String, label: String, api: Map<String, Any?>?): Parsed {
        if (api == null) return Parsed.No("fal sent no input schema")
        val schemas = api["components"].obj()?.get("schemas").obj() ?: return Parsed.No("fal sent no schema components")
        val post = api["paths"].obj()?.entries?.firstOrNull { it.value.obj()?.containsKey("post") == true }?.value.obj()?.get("post").obj()
        val request = post?.get("requestBody").obj()?.get("content").obj()?.get("application/json").obj()?.get("schema").obj()
        val input = resolve(request, schemas) ?: return Parsed.No("no JSON input schema on the submit path")
        val properties = input["properties"].obj() ?: return Parsed.No("the input schema has no properties")
        fun prop(name: String) = properties[name].obj()
        fun variants(raw: Map<String, Any?>?): List<Map<String, Any?>> {
            val r = resolve(raw, schemas) ?: return emptyList()
            val any = (r["anyOf"].arr() ?: r["oneOf"].arr())?.mapNotNull { resolve(it.obj(), schemas) }
            return (any ?: listOf(r)).filter { it["type"].str() != "null" }
        }
        fun typeOf(raw: Map<String, Any?>?): String? = variants(raw).firstNotNullOfOrNull { it["type"].str() }
        fun enumOf(raw: Map<String, Any?>?): List<String> =
            variants(raw).flatMap { v -> v["enum"].arr()?.mapNotNull { it.str() }.orEmpty() }
        fun limit(raw: Map<String, Any?>?, key: String): Number? = variants(raw).firstNotNullOfOrNull { it[key].num() }

        val list = prop("image_urls")?.let { variants(it).firstOrNull { v -> v["type"].str() == "array" } }
        val multi = list != null && resolve(list["items"].obj(), schemas)?.get("type").str() == "string"
        val single = typeOf(prop("image_url")) == "string"
        if (!multi && !single) return Parsed.No("no image input Atlas can fill (needs a string image_url or a list image_urls)")
        val maxInputs = if (multi) list!!["maxItems"].num()?.toInt()?.coerceAtLeast(1) ?: 1 else 1

        val count = prop("num_images")
        val maxImages = limit(count, "maximum")?.toInt()?.coerceAtLeast(1) ?: 1
        val formats = enumOf(prop("output_format")).mapNotNull {
            when (it.lowercase()) { "png" -> ImageFormat.PNG; "jpeg", "jpg" -> ImageFormat.JPEG; "webp" -> ImageFormat.WEBP; else -> null }
        }.toSet().ifEmpty { setOf(ImageFormat.PNG) }
        val ratios = enumOf(prop("aspect_ratio")).mapNotNull { ratio ->
            val parts = ratio.split(':')
            val w = parts.getOrNull(0)?.toDoubleOrNull()
            val h = parts.getOrNull(1)?.toDoubleOrNull()
            if (w != null && h != null && w > 0 && h > 0) ratio to w / h else null
        }.takeIf { it.isNotEmpty() }
        val sizeObject = variants(prop("image_size")).any { v ->
            v["type"].str() == "object" && v["properties"].obj()?.let { "width" in it && "height" in it } == true
        }
        val seed = typeOf(prop("seed")) == "integer"

        val handled = setOf("prompt", "image_url", "image_urls", "num_images", "output_format", "aspect_ratio", "image_size", "seed")
        // sync_mode would return data URIs, a result shape the adapter does not read.
        val skipped = handled + "sync_mode"
        val options = LinkedHashMap<CapabilityKey, FalOption>()
        properties.forEach { (field, raw) ->
            if (field in skipped) return@forEach
            // A URL-valued field would let the edit prompt screen send media or links elsewhere.
            if (field.endsWith("_url") || field.endsWith("_urls") || raw.obj()?.get("format").str() == "uri") {
                diagnostics("$endpoint: option $field skipped, it takes a URL")
                return@forEach
            }
            val schema = optionSchema(variants(raw.obj()).firstOrNull())
            if (schema != null) options[CapabilityKey(field)] = FalOption(schema, field)
            else diagnostics("$endpoint: option $field skipped, unsupported schema: $raw")
        }
        val required = input["required"].arr()?.mapNotNull { it.str() }.orEmpty()
        // Atlas always sends prompt, the image field, and (when the schema has them) num_images,
        // output_format, and aspect_ratio or image_size. Anything else required and without a
        // schema default (seed, sync_mode, an option the user may leave unset) would be missing.
        val sent = setOf("prompt", if (multi) "image_urls" else "image_url") +
            (if (count != null) setOf("num_images") else emptySet()) +
            (if (prop("output_format") != null) setOf("output_format") else emptySet()) +
            (if (ratios != null) setOf("aspect_ratio") else emptySet()) +
            (if (ratios == null && sizeObject) setOf("image_size") else emptySet())
        val missing = required.filter { it !in sent && prop(it)?.containsKey("default") != true &&
            variants(prop(it)).none { v -> v.containsKey("default") } }
        if (missing.isNotEmpty()) return Parsed.No("it requires input Atlas cannot supply: ${missing.joinToString()}")

        return Parsed.Ok(FalModel(endpoint, label, false, maxInputs, maxImages, 2048L * 2048L, formats,
            ratios, null, options, multi,
            acceptsNumImages = count != null, acceptsOutputFormat = prop("output_format") != null,
            acceptsSeed = seed, acceptsImageSize = ratios == null && sizeObject))
    }

    private fun resolve(raw: Map<String, Any?>?, schemas: Map<String, Any?>): Map<String, Any?>? {
        val ref = raw?.get("\$ref").str()?.substringAfterLast('/')
        return if (ref != null) schemas[ref].obj() else raw
    }

    private fun optionSchema(raw: Map<String, Any?>?): OptionSchema? {
        if (raw == null) return null
        val values = raw["enum"].arr()?.mapNotNull { it.str() }
        if (!values.isNullOrEmpty()) return OptionSchema.Choices(values.toSet())
        raw["const"].str()?.let { return OptionSchema.Choices(setOf(it)) }
        return when (raw["type"].str()) {
            "boolean" -> OptionSchema.BooleanFlag
            "integer" -> OptionSchema.IntegerRange(raw["minimum"].num()?.toLong() ?: 0L,
                raw["maximum"].num()?.toLong() ?: Int.MAX_VALUE.toLong())
            "number" -> OptionSchema.DecimalRange(raw["minimum"].num()?.toDouble() ?: -1.0e9,
                raw["maximum"].num()?.toDouble() ?: 1.0e9)
            "string" -> OptionSchema.Text(raw["maxLength"].num()?.toInt() ?: 2_000)
            else -> null
        }
    }

    companion object {
        const val HOST = "api.fal.ai"
        const val BASE = "https://api.fal.ai/v1/"
        private const val LIST_FILE = "list.json"
        private const val SCHEMA_PREFIX = "model-"
        private const val CACHE_MS = 24 * 60 * 60 * 1000L
        private const val MAX_PAGES = 25
        private const val SHOWN_MAX = 500
        private val ENDPOINT = Regex("[a-z0-9][a-z0-9._-]*(/[a-z0-9][a-z0-9._-]*){1,4}")
        private fun builtIns() = FalModel.CATALOG.map { FalListing(it.endpoint, it.displayName, true) }
    }
}
