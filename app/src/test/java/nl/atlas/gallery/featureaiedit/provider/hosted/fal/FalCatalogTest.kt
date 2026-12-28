package nl.atlas.gallery.featureaiedit.provider.hosted.fal

import nl.atlas.gallery.featureaiedit.network.EditHttpResult
import nl.atlas.gallery.featureaiedit.provider.CapabilityKey
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureaiedit.provider.OptionSchema
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Real fal Platform API replies recorded keyless on 2026-12-11 (`src/test/resources/fal`, metadata
 * trimmed) drive the parser; no key, no image and no paid request is involved.
 */
class FalCatalogTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/fal/$name")) { name }.readText()

    private class FakeFal(private val reply: (FalCall) -> EditHttpResult) : FalExchange {
        val calls = ArrayList<FalCall>()
        val keys = ArrayList<String>()
        val schemaCalls get() = calls.filter { c -> c.query.any { it.first == "endpoint_id" } }
        override fun execute(call: FalCall, key: String, cancellation: nl.atlas.gallery.featureaiedit.network.EditRequestCancellation): EditHttpResult {
            calls += call; keys += key
            return reply(call)
        }
    }

    private fun ok(body: String) = EditHttpResult.Success(200, body.toByteArray())

    private val fixtureEndpoints = listOf("fal-ai/flux-pro/kontext", "fal-ai/qwen-image-edit-2511",
        "fal-ai/nano-banana-pro/edit", "bytedance/seedream/v5.5/edit", "google/nano-banana-3/layer-decomposition")

    /** Plain list query -> the five fixture endpoints; endpoint_id query -> that model's real schema. */
    private fun modelReply(call: FalCall): EditHttpResult {
        val id = call.query.firstOrNull { it.first == "endpoint_id" }?.second
            ?: return ok("""{"models":[""" + fixtureEndpoints.joinToString(",") {
                """{"endpoint_id":"$it","metadata":{"display_name":"$it"}}""" } + """],"has_more":false,"next_cursor":null}""")
        return ok(fixture("model-" + id.replace('/', '_') + ".json"))
    }

    private inline fun withDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("fal-catalog-test").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    private fun resolved(r: FalResolution) = (r as FalResolution.Found).model

    @Test fun pinnedModelsResolveWithNoNetwork() = withDir { dir ->
        val fake = FakeFal(::modelReply)
        assertSame(FalModel.KONTEXT_PRO, resolved(FalCatalog(dir, fake).resolve("fal-ai/flux-pro/kontext")))
        assertEquals(0, fake.calls.size)
    }

    @Test fun qwenAndNanoBananaAndSeedreamParseFromRealSchemas() = withDir { dir ->
        val fake = FakeFal(::modelReply)
        val catalog = FalCatalog(dir, fake)
        val nano = resolved(catalog.resolve("fal-ai/nano-banana-pro/edit"))
        assertTrue(nano.multiImageField)
        assertEquals(1, nano.maxInputImages) // schema states no maxItems: never claim more than one
        assertEquals(4, nano.maxImages)
        assertEquals(setOf(ImageFormat.PNG, ImageFormat.JPEG, ImageFormat.WEBP), nano.outputFormats)
        val ratios = nano.aspectRatios!!.map { it.first }
        assertTrue("auto" !in ratios && "16:9" in ratios && "1:8" in ratios)
        assertFalse(nano.acceptsImageSize)
        assertTrue(nano.acceptsSeed)
        assertEquals(OptionSchema.Choices(setOf("1", "2", "3", "4", "5", "6")),
            nano.options[CapabilityKey("safety_tolerance")]?.schema)
        assertEquals(OptionSchema.DecimalRange(0.0, 2.0), nano.options[CapabilityKey("temperature")]?.schema)
        assertEquals(OptionSchema.BooleanFlag, nano.options[CapabilityKey("enable_web_search")]?.schema)
        assertNull("sync_mode returns data URIs the adapter does not read", nano.options[CapabilityKey("sync_mode")])
        assertNull("array-of-object input is not an option", nano.options[CapabilityKey("history")])
        assertNull(nano.price)

        val seedream = resolved(catalog.resolve("bytedance/seedream/v5.5/edit"))
        assertEquals(6, seedream.maxImages)
        assertNull(seedream.aspectRatios)
        assertTrue(seedream.acceptsImageSize)
        assertEquals(OptionSchema.BooleanFlag, seedream.options[CapabilityKey("enable_safety_checker")]?.schema)
        assertEquals(setOf(ImageFormat.JPEG, ImageFormat.PNG), seedream.outputFormats)
        assertEquals(2, fake.schemaCalls.size)
    }

    @Test fun lookupCallCarriesOnlyDocumentedPublicQueryAndNoImageOrPrompt() = withDir { dir ->
        val fake = FakeFal(::modelReply)
        FalCatalog(dir, fake).resolve("bytedance/seedream/v5.5/edit")
        val call = fake.schemaCalls.single()
        assertEquals(FalMethod.GET, call.method)
        assertEquals(setOf("api.fal.ai"), call.config.allowedHosts)
        assertEquals("https://api.fal.ai/v1/", call.config.baseUrl)
        assertEquals("models", call.path)
        assertEquals(listOf("endpoint_id" to "bytedance/seedream/v5.5/edit", "expand" to "openapi-3.0"), call.query)
        assertNull(call.json)
        assertFalse(call.withKey)
    }

    @Test fun keyIsSentOnlyWhenTheUserHasOne() = withDir { dir ->
        val fake = FakeFal(::modelReply)
        FalCatalog(dir, fake, key = { "k-synthetic" }).resolve("bytedance/seedream/v5.5/edit")
        assertTrue(fake.calls.all { it.withKey })
        assertTrue(fake.schemaCalls.single().withKey)
        assertTrue(fake.keys.all { it == "k-synthetic" })
    }

    @Test fun schemaIsCachedForADayThenRefetched() = withDir { dir ->
        var clock = 1_000_000_000L
        val fake = FakeFal(::modelReply)
        val catalog = { FalCatalog(dir, fake, now = { clock }) }
        catalog().resolve("bytedance/seedream/v5.5/edit")
        clock += 3_600_000L
        catalog().resolve("bytedance/seedream/v5.5/edit")
        assertEquals("second use within a day reads the cache", 1, fake.schemaCalls.size)
        clock += 25L * 3_600_000L
        catalog().resolve("bytedance/seedream/v5.5/edit")
        assertEquals(2, fake.schemaCalls.size)
    }

    @Test fun offlineUsesStaleCacheButNeverInventsAnotherModel() = withDir { dir ->
        var clock = 1_000_000_000L
        val diag = ArrayList<String>()
        FalCatalog(dir, FakeFal(::modelReply), now = { clock }).resolve("bytedance/seedream/v5.5/edit")
        clock += 30L * 3_600_000L
        val offline = FakeFal { EditHttpResult.Failed(nl.atlas.gallery.featureaiedit.network.FailureCode.NETWORK, true) }
        val catalog = FalCatalog(dir, offline, now = { clock }, diagnostics = diag::add)
        assertEquals("bytedance/seedream/v5.5/edit", resolved(catalog.resolve("bytedance/seedream/v5.5/edit")).endpoint)
        val none = catalog.resolve("fal-ai/never-seen")
        assertTrue(none is FalResolution.Unavailable)
        assertTrue(diag.any { "NETWORK" in it })
        assertTrue((none as FalResolution.Unavailable).reason.contains("NETWORK"))
    }

    @Test fun httpFailureKeepsStatusAndBodyInDiagnostics() = withDir { dir ->
        val diag = ArrayList<String>()
        val rate = FakeFal {
            EditHttpResult.Failed(nl.atlas.gallery.featureaiedit.network.FailureCode.QUOTA, true, 429,
                "{\"error\":{\"type\":\"rate_limited\"}}".toByteArray())
        }
        val r = FalCatalog(dir, rate, diagnostics = diag::add).resolve("fal-ai/some-edit")
        assertTrue(r is FalResolution.Unavailable)
        assertTrue(diag.isNotEmpty() && diag.all { it.contains("status=429") && it.contains("rate_limited") })
    }

    @Test fun modelWithoutAnImageInputIsUnsupportedWithItsReason() = withDir { dir ->
        val body = """{"models":[{"endpoint_id":"acme/text-only","metadata":{"display_name":"T"},
          "openapi":{"paths":{"/acme/text-only":{"post":{"requestBody":{"content":{"application/json":{"schema":{"${'$'}ref":"#/components/schemas/In"}}}}}}},
          "components":{"schemas":{"In":{"type":"object","properties":{"prompt":{"type":"string"}},"required":["prompt"]}}}}}]}"""
        val r = FalCatalog(dir, FakeFal { ok(body) }).resolve("acme/text-only")
        assertTrue(r is FalResolution.Unsupported)
        assertTrue((r as FalResolution.Unsupported).reason.contains("no image input"))
    }

    @Test fun requiredInputAtlasCannotSupplyMakesTheModelUnsupported() = withDir { dir ->
        val body = """{"models":[{"endpoint_id":"acme/inpaint","metadata":{"display_name":"I"},
          "openapi":{"paths":{"/acme/inpaint":{"post":{"requestBody":{"content":{"application/json":{"schema":{"${'$'}ref":"#/components/schemas/In"}}}}}}},
          "components":{"schemas":{"In":{"type":"object","required":["prompt","image_url","mask_url"],"properties":{
            "prompt":{"type":"string"},"image_url":{"type":"string"},"mask_url":{"type":"string","format":"uri"}}}}}}}]}"""
        val r = FalCatalog(dir, FakeFal { ok(body) }).resolve("acme/inpaint")
        assertTrue(r is FalResolution.Unsupported)
        assertTrue((r as FalResolution.Unsupported).reason.contains("mask_url"))
    }

    @Test fun endpointFalDoesNotListIsUnavailableNeverSwapped() = withDir { dir ->
        val r = FalCatalog(dir, FakeFal { ok("""{"models":[],"has_more":false,"next_cursor":null}""") })
            .resolve("acme/gone")
        assertEquals(FalResolution.Unavailable("fal does not list acme/gone"), r)
    }

    @Test fun listFollowsCursorsAndFiltersToActiveImageToImage() = withDir { dir ->
        val first = fixture("list-page-1.json")
        val second = """{"models":[{"endpoint_id":"fal-ai/flux-pro/kontext","metadata":{"display_name":"Kontext"}},{"endpoint_id":"acme/second","metadata":{"display_name":"Second"}}],"has_more":false,"next_cursor":null}"""
        val fake = FakeFal { call -> if (call.query.any { it.first == "cursor" }) ok(second) else ok(first) }
        val listing = FalCatalog(dir, fake).list()
        assertEquals(14, listing.size)
        assertEquals("acme/second", listing.last().endpoint)
        assertTrue(listing.first { it.endpoint == "fal-ai/flux-pro/kontext" }.builtIn)
        assertFalse(listing.first().builtIn)
        val firstCall = fake.calls[0].query.toMap()
        assertEquals("image-to-image", firstCall["category"])
        assertEquals("active", firstCall["status"])
        assertEquals("100", firstCall["limit"])
        assertFalse("the plain list must not expand schemas", "expand" in firstCall)
        assertEquals("Mg", fake.calls[1].query.toMap()["cursor"])
    }

    @Test fun listFallsBackToCacheThenPinnedModels() = withDir { dir ->
        var clock = 1_000_000_000L
        val diag = ArrayList<String>()
        val down = FakeFal { EditHttpResult.Failed(nl.atlas.gallery.featureaiedit.network.FailureCode.SERVER, true, 503) }
        val pinned = FalCatalog(dir, down, now = { clock }, diagnostics = diag::add).list()
        assertEquals(FalModel.CATALOG.map { it.endpoint }, pinned.map { it.endpoint })
        assertTrue(diag.single().contains("status=503"))
        FalCatalog(dir, FakeFal { ok(fixture("list-page-1.json").replace("\"has_more\": true", "\"has_more\": false")) }, now = { clock }).list()
        clock += 48L * 3_600_000L
        val stale = FalCatalog(dir, down, now = { clock }).list()
        assertEquals(12, stale.size)
    }

    @Test fun pinnedModelDroppedByALiveListBecomesUnavailable() = withDir { dir ->
        val list = """{"models":[{"endpoint_id":"acme/only","metadata":{"display_name":"Only"}}],"has_more":false,"next_cursor":null}"""
        val catalog = FalCatalog(dir, FakeFal { ok(list) })
        assertTrue(catalog.resolve("fal-ai/flux-pro/kontext") is FalResolution.Found)
        catalog.list(refresh = true)
        assertEquals(FalResolution.Unavailable("fal no longer lists fal-ai/flux-pro/kontext"),
            catalog.resolve("fal-ai/flux-pro/kontext"))
    }

    @Test fun longErrorBodyIsKeptWholeInDiagnosticsAndMarkedWhenShortened() = withDir { dir ->
        val diag = ArrayList<String>()
        val big = "x".repeat(5_000)
        val r = FalCatalog(dir, FakeFal {
            EditHttpResult.Failed(nl.atlas.gallery.featureaiedit.network.FailureCode.SERVER, true, 500, big.toByteArray())
        }, diagnostics = diag::add).resolve("acme/long") as FalResolution.Unavailable
        assertTrue("every failed call keeps the whole body", diag.count { it.contains(big) } >= 1)
        assertTrue(r.reason.contains("truncated at 500 of") && r.reason.contains("diagnostics log"))
    }

    @Test fun absenceIsLoggedWithItsReason() = withDir { dir ->
        val diag = ArrayList<String>()
        FalCatalog(dir, FakeFal { ok("""{"models":[],"has_more":false}""") }, diagnostics = diag::add).resolve("acme/gone")
        assertTrue(diag.contains("fal does not list acme/gone"))
    }

    private fun schemaBody(endpoint: String, required: String, extra: String) =
        """{"models":[{"endpoint_id":"$endpoint","metadata":{"display_name":"X"},
          "openapi":{"paths":{"/$endpoint":{"post":{"requestBody":{"content":{"application/json":{"schema":{"${'$'}ref":"#/components/schemas/In"}}}}}}},
          "components":{"schemas":{"In":{"type":"object","required":[$required],"properties":{
            "prompt":{"type":"string"},"image_url":{"type":"string"}$extra}}}}}}]}"""

    @Test fun requiredFieldsAtlasNeverSendsMakeTheModelUnsupportedUnlessTheSchemaDefaultsThem() = withDir { dir ->
        fun r(required: String, extra: String) =
            FalCatalog(dir, FakeFal { ok(schemaBody("acme/m", required, extra)) }).also { dir.listFiles()?.forEach { f -> f.delete() } }.resolve("acme/m")
        // never sent: sync_mode, seed, image_size without a width/height object, aspect_ratio without an enum
        assertTrue(r("\"prompt\",\"image_url\",\"sync_mode\"", ",\"sync_mode\":{\"type\":\"boolean\"}") is FalResolution.Unsupported)
        assertTrue(r("\"prompt\",\"image_url\",\"seed\"", ",\"seed\":{\"type\":\"integer\"}") is FalResolution.Unsupported)
        assertTrue(r("\"prompt\",\"image_url\",\"image_size\"", ",\"image_size\":{\"type\":\"string\"}") is FalResolution.Unsupported)
        assertTrue(r("\"prompt\",\"image_url\",\"aspect_ratio\"", ",\"aspect_ratio\":{\"type\":\"string\"}") is FalResolution.Unsupported)
        // a schema default makes the omission safe
        assertTrue(r("\"prompt\",\"image_url\",\"sync_mode\"", ",\"sync_mode\":{\"type\":\"boolean\",\"default\":false}") is FalResolution.Found)
        // sent fields are fine
        assertTrue(r("\"prompt\",\"image_url\",\"aspect_ratio\"", ",\"aspect_ratio\":{\"type\":\"string\",\"enum\":[\"1:1\"]}") is FalResolution.Found)
    }

    @Test fun listThatNeverEndsIsNotCachedAsComplete() = withDir { dir ->
        val diag = ArrayList<String>()
        var n = 0
        val endless = FakeFal {
            n++
            ok("""{"models":[{"endpoint_id":"acme/m$n","metadata":{"display_name":"M$n"}}],"has_more":true,"next_cursor":"c$n"}""")
        }
        val listing = FalCatalog(dir, endless, diagnostics = diag::add).list()
        assertEquals("falls back to the pinned models, not a truncated list", FalModel.CATALOG.map { it.endpoint }, listing.map { it.endpoint })
        assertTrue(diag.single().contains("still has more pages") && diag.single().contains("next_cursor=c"))
        assertFalse("no list cache written", java.io.File(dir, "list.json").exists())
        // a saved endpoint on a later page is therefore not declared gone
        assertTrue(FalCatalog(dir, endless).resolve("fal-ai/flux-pro/kontext") is FalResolution.Found)
    }

    @Test fun removedCustomEndpointWithACachedDescriptionIsUnavailable() = withDir { dir ->
        var clock = 1_000_000_000L
        val diag = ArrayList<String>()
        // Day 1: the endpoint is listed and its description is cached.
        FalCatalog(dir, FakeFal(::modelReply), now = { clock }).resolve("bytedance/seedream/v5.5/edit")
        // Day 2: fal's complete list no longer has it, though its schema is still cached and fetchable.
        clock += 30L * 3_600_000L
        val gone = FakeFal { call ->
            if (call.query.any { it.first == "endpoint_id" }) modelReply(call)
            else ok("""{"models":[{"endpoint_id":"acme/other","metadata":{"display_name":"O"}}],"has_more":false}""")
        }
        val r = FalCatalog(dir, gone, now = { clock }, diagnostics = diag::add).resolve("bytedance/seedream/v5.5/edit")
        assertEquals(FalResolution.Unavailable("fal no longer lists bytedance/seedream/v5.5/edit"), r)
        assertTrue("no schema request once the list says it is gone", gone.schemaCalls.isEmpty())
        assertTrue(diag.contains("fal no longer lists bytedance/seedream/v5.5/edit"))
    }

    @Test fun offlineWithNoFreshListStillUsesTheCachedDescription() = withDir { dir ->
        var clock = 1_000_000_000L
        FalCatalog(dir, FakeFal(::modelReply), now = { clock }).resolve("bytedance/seedream/v5.5/edit")
        clock += 30L * 3_600_000L
        val offline = FakeFal { EditHttpResult.Failed(nl.atlas.gallery.featureaiedit.network.FailureCode.NETWORK, true) }
        val r = FalCatalog(dir, offline, now = { clock }).resolve("bytedance/seedream/v5.5/edit")
        assertTrue(r is FalResolution.Found)
    }
}
