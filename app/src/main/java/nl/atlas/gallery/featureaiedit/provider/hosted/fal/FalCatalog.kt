package nl.atlas.gallery.featureaiedit.provider.hosted.fal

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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Model metadata is public; no image, prompt, or queue credential is sent to this host. */
data class FalCatalogEntry(val endpoint: String, val model: FalModel?, val unsupportedReason: String? = null)

/**
 * The public Platform model-search API returns pages of OpenAPI 3 schemas. The parser accepts
 * only fields whose wire format it knows how to send; unsupported models remain visible.
 * diagnostics receives the exact parser/HTTP error, never a fabricated replacement model.
 */
class FalCatalog(
    private val cacheFile: File,
    private val fetchPage: (String) -> String = { Companion.fetchPublicPage(it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val diagnostics: (String) -> Unit = { System.err.println("FalCatalog: $it") }
) {
    private var entries: List<FalCatalogEntry>? = null

    @Synchronized fun list(refresh: Boolean = false): List<FalCatalogEntry> {
        if (!refresh && entries != null) return entries!!
        if (!refresh && cacheFile.isFile && now() - cacheFile.lastModified() in 0 until CACHE_MS) {
            try {
                val cached = parsePages(cacheFile.readText())
                if (cached.isNotEmpty()) return cached.also { entries = it }
            } catch (e: Exception) { diagnostics("cached catalogue: ${e.javaClass.name}: ${e.message}") }
        }
        return try {
            val pages = ArrayList<String>()
            val all = ArrayList<FalCatalogEntry>()
            var cursor: String? = null
            val visited = HashSet<String>()
            do {
                val query = "?category=image-to-image&expand=openapi-3.0&limit=50" +
                    (cursor?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") } ?: "")
                val page = fetchPage(query)
                pages.add(page)
                val root = HostedJson.parse(page).obj() ?: error("Model page is not an object")
                all.addAll(parsePage(root))
                val next = root["next_cursor"].str()
                cursor = if (root["has_more"].bool() == true) {
                    require(!next.isNullOrEmpty() && visited.add(next)) { "Invalid or repeated cursor: $next" }
                    next
                } else null
            } while (cursor != null)
            require(all.isNotEmpty()) { "Model search returned no models" }
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(pages.joinToString(",", "[", "]") { HostedJson.quote(it) })
            cacheFile.setLastModified(now())
            all.distinctBy { it.endpoint }.also { entries = it }
        } catch (e: Exception) {
            diagnostics("live catalogue: ${e.javaClass.name}: ${e.message}")
            val cached = try {
                if (cacheFile.isFile) parsePages(cacheFile.readText()) else emptyList()
            } catch (cacheError: Exception) {
                diagnostics("stale catalogue: ${cacheError.javaClass.name}: ${cacheError.message}")
                emptyList()
            }
            (cached.ifEmpty { builtIns() }).also { entries = it }
        }
    }

    fun resolve(endpoint: String): FalModel? = list().firstOrNull { it.endpoint == endpoint }?.model
        ?: FalModel.CATALOG.firstOrNull { it.endpoint == endpoint && list().none { entry -> entry.endpoint == endpoint } }

    private fun parsePages(raw: String): List<FalCatalogEntry> =
        (HostedJson.parse(raw).arr() ?: error("Cached pages are not an array"))
            .flatMap { page ->
                parsePage(HostedJson.parse(page.str() ?: error("Cached page is not a string")).obj()
                    ?: error("Cached page is not an object"))
            }.distinctBy { it.endpoint }

    private fun parsePage(root: Map<String, Any?>): List<FalCatalogEntry> {
        val models = root["models"].arr() ?: error("Missing models array")
        return models.mapNotNull { item ->
            val model = item.obj() ?: error("Model entry is not an object")
            val endpoint = model["endpoint_id"].str() ?: error("Missing endpoint_id")
            if (!ENDPOINT.matches(endpoint)) {
                diagnostics("Unsupported endpoint_id: $endpoint")
                null
            } else {
                val label = model["metadata"].obj()?.get("display_name").str() ?: endpoint
                val parsed = try { parseModel(endpoint, label, model["openapi"].obj()) }
                    catch (e: Exception) {
                        val reason = "${e.javaClass.name}: ${e.message}"
                        diagnostics("$endpoint: $reason")
                        null
                    }
                FalCatalogEntry(endpoint, parsed, if (parsed == null) "Not supported in Atlas: cannot identify an image input or a supported input schema" else null)
            }
        }
    }

    private fun parseModel(endpoint: String, label: String, api: Map<String, Any?>?): FalModel? {
        if (api == null) return null
        val schemas = api["components"].obj()?.get("schemas").obj() ?: return null
        val pathItem = api["paths"].obj()?.values?.firstOrNull()?.obj()
        val post = pathItem?.get("post").obj()
        val request = post?.get("requestBody").obj()?.get("content").obj()?.get("application/json").obj()?.get("schema").obj()
        val referenced = request?.get("\$ref").str()?.substringAfterLast('/')
        val input = (referenced?.let { schemas[it].obj() } ?: request) ?: schemas.entries
            .firstOrNull { it.key.endsWith("Input") }?.value.obj() ?: return null
        val properties = input["properties"].obj() ?: return null
        fun property(key: String) = resolveSchema(properties[key].obj(), schemas)
        val imageList = property("image_urls")
        val imageSingle = property("image_url")
        val multi = imageList?.get("type").str() == "array" && imageList["items"].obj()?.get("type").str() == "string"
        val single = imageSingle?.get("type").str() == "string"
        if (!multi && !single) return null
        val multiInput = multi
        val maxInputs = if (multi) imageList?.get("maxItems").num()?.toInt()?.coerceAtLeast(1) ?: 4 else 1
        val count = property("num_images")
        val maxImages = count?.get("maximum").num()?.toInt()?.coerceAtLeast(1) ?: 1
        val formatValues = property("output_format")?.get("enum").arr()?.mapNotNull { it.str() }.orEmpty()
        val formats = formatValues.mapNotNull {
            when (it.lowercase()) { "png" -> ImageFormat.PNG; "jpeg", "jpg" -> ImageFormat.JPEG; "webp" -> ImageFormat.WEBP; else -> null }
        }.toSet().ifEmpty { setOf(ImageFormat.PNG) }
        val aspectValues = property("aspect_ratio")?.get("enum").arr()?.mapNotNull { it.str() }.orEmpty()
        val ratios = aspectValues.mapNotNull { ratio ->
            val parts = ratio.split(':')
            val width = parts.getOrNull(0)?.toDoubleOrNull()
            val height = parts.getOrNull(1)?.toDoubleOrNull()
            if (width != null && height != null && width > 0 && height > 0) ratio to width / height else null
        }.takeIf { it.isNotEmpty() }
        val reserved = setOf("prompt", "image_url", "image_urls", "num_images", "output_format", "aspect_ratio", "image_size", "seed")
        val options = LinkedHashMap<CapabilityKey, FalOption>()
        properties.forEach { (field, raw) ->
            if (field !in reserved) {
                val schema = resolveSchema(raw.obj(), schemas)
                val option = optionSchema(schema)
                if (option != null) options[CapabilityKey(field)] = FalOption(option, field)
                else diagnostics("$endpoint: unsupported option $field schema=${raw}")
            }
        }
        // Unknown image_size schema must not trigger unrecognised dimensions at submit time.
        val hasSize = property("image_size") != null
        if (ratios == null && !hasSize) return null
        return FalModel(endpoint, label, false, maxInputs, maxImages,
            2048L * 2048L, formats, ratios, null, options, multiInput,\n            acceptsNumImages = count != null, acceptsOutputFormat = property("output_format") != null,\n            acceptsSeed = property("seed") != null)
    }

    private fun resolveSchema(raw: Map<String, Any?>?, schemas: Map<String, Any?>): Map<String, Any?>? {
        val ref = raw?.get("\$ref").str()?.substringAfterLast('/')
        return if (ref != null) schemas[ref].obj() else raw
    }

    private fun optionSchema(raw: Map<String, Any?>?): OptionSchema? {
        if (raw == null) return null
        val values = raw["enum"].arr()?.mapNotNull { it.str() }
        if (!values.isNullOrEmpty()) return OptionSchema.Choices(values.toSet())
        return when (raw["type"].str()) {
            "boolean" -> OptionSchema.BooleanFlag
            "integer" -> OptionSchema.IntegerRange(raw["minimum"].num()?.toLong() ?: 0L,
                raw["maximum"].num()?.toLong() ?: Long.MAX_VALUE)
            "number" -> OptionSchema.DecimalRange(raw["minimum"].num()?.toDouble() ?: -Double.MAX_VALUE,
                raw["maximum"].num()?.toDouble() ?: Double.MAX_VALUE)
            "string" -> OptionSchema.Text(raw["maxLength"].num()?.toInt() ?: 8192)
            else -> null
        }
    }

    companion object {
        private const val CACHE_MS = 24 * 60 * 60 * 1000L
        private val ENDPOINT = Regex("[a-z0-9][a-z0-9._-]*(/[a-z0-9][a-z0-9._-]*){1,4}")
        private fun builtIns() = FalModel.CATALOG.map { FalCatalogEntry(it.endpoint, it) }

        private fun fetchPublicPage(query: String): String {
            val url = URL("https://api.fal.ai/v1/models$query")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
            connection.readTimeout = TimeUnit.SECONDS.toMillis(30).toInt()
            try {
                val status = connection.responseCode
                if (status !in 200..299) error("fal model search HTTP $status: " + connection.errorStream?.bufferedReader()?.use { it.readText() })
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally { connection.disconnect() }
        }
    }
}
