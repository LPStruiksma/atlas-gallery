package nl.atlas.gallery.featureaiedit.provider.hosted.fal

import nl.atlas.gallery.featureaiedit.provider.CapabilityKey
import nl.atlas.gallery.featureaiedit.provider.OptionSchema
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** Public Platform API response shape with synthetic OpenAPI schemas; no key or paid request. */
class FalCatalogTest {
    private val page = """
      {"models":[
        {"endpoint_id":"fal-ai/qwen-image-edit-2511","metadata":{"display_name":"Qwen Image Edit 2511"},
         "openapi":{"openapi":"3.0.4","paths":{"/":{"post":{"requestBody":{"content":{"application/json":{"schema":{"${'$'}ref":"#/components/schemas/QwenInput"}}}}}}},
          "components":{"schemas":{"QwenInput":{"type":"object","properties":{
            "prompt":{"type":"string"},"image_urls":{"type":"array","items":{"type":"string"},"maxItems":4},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":4},
            "output_format":{"type":"string","enum":["png","jpeg","webp"]},
            "enable_safety_checker":{"type":"boolean"}}}}}}},
        {"endpoint_id":"fal-ai/flux-pro/kontext","metadata":{"display_name":"Kontext pro"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"KontextInput":{"type":"object","properties":{
            "image_url":{"type":"string"},"prompt":{"type":"string"},
            "aspect_ratio":{"type":"string","enum":["1:1","16:9"]},
            "num_images":{"type":"integer","maximum":2},
            "safety_tolerance":{"type":"integer","minimum":1,"maximum":6}}}}}}},
        {"endpoint_id":"fal-ai/seedream/v4/edit","metadata":{"display_name":"Seedream edit"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"SeedreamInput":{"type":"object","properties":{
            "image_urls":{"type":"array","items":{"type":"string"},"maxItems":6},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":3},
            "enable_safety_checker":{"type":"boolean"}}}}}}}
      ],"has_more":false,"next_cursor":null}
    """.trimIndent()

    @Test fun parsesThreePublishedEndpointShapesAndSafetyOption() {
        val dir = Files.createTempDirectory("fal-catalog-test").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            val models = catalog.list()
            assertEquals(3, models.size)
            val qwen = models[0].model!!
            assertEquals(4, qwen.maxInputImages)
            assertTrue(qwen.multiImageField)
            assertEquals(4, qwen.maxImages)
            assertEquals(OptionSchema.BooleanFlag, qwen.options[CapabilityKey("enable_safety_checker")]?.schema)
            val kontext = models[1].model!!
            assertFalse(kontext.multiImageField)
            assertEquals(1, kontext.maxInputImages)
            assertEquals(2, kontext.maxImages)
            assertEquals(OptionSchema.IntegerRange(1, 6), kontext.options[CapabilityKey("safety_tolerance")]?.schema)
            assertEquals(6, models[2].model!!.maxInputImages)
            assertNull(models[2].model!!.price)
        } finally { dir.deleteRecursively() }
    }

    @Test fun offlineAndMalformedPageUseBuiltInModelsWithoutPretendingPriceIsZero() {
        val dir = Files.createTempDirectory("fal-catalog-offline").toFile()
        val errors = mutableListOf<String>()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { error("offline: synthetic 503") },
                diagnostics = errors::add)
            assertEquals(3, catalog.list().size)
            assertTrue(errors.any { it.contains("offline: synthetic 503") })
            assertNull(catalog.resolve("nonexistent/model"))
            assertNull(catalog.resolve(FalModel.DEFAULT.endpoint)?.price)
            val malformed = FalCatalog(dir.resolve("absent.jsonl"), fetchPage = { "{bad" },
                diagnostics = errors::add)
            assertEquals(3, malformed.list().size)
            assertTrue(errors.any { it.contains("Malformed JSON") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun cachedMultilinePagesAreReloadableWithoutNetwork() {
        val dir = Files.createTempDirectory("fal-catalog-persist").toFile()
        try {
            val file = dir.resolve("models.jsonl")
            val initial = FalCatalog(file, fetchPage = { page })
            assertEquals(3, initial.list().size)
            val reused = FalCatalog(file, fetchPage = { error("must not fetch") })
            assertEquals(3, reused.list().size)
            assertNotNull(reused.resolve("fal-ai/seedream/v4/edit"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun removedBuiltinStaysUnavailableAfterSuccessfulLiveFetch() {
        val dir = Files.createTempDirectory("fal-catalog-removed").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            assertNull(catalog.resolve("fal-ai/flux-pro/kontext/max"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownImageShapeRemainsListedButUnavailable() {
        val dir = Files.createTempDirectory("fal-catalog-unsupported").toFile()
        try {
            val body = """{"models":[{"endpoint_id":"fal-ai/unknown/edit","openapi":{"components":{"schemas":{"UnknownInput":{"properties":{"image":{"type":"object"}}}}}}}],"has_more":false}"""
            val entry = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { body }).list().single()
            assertNull(entry.model)
            assertTrue(entry.unsupportedReason!!.contains("Not supported"))
        } finally { dir.deleteRecursively() }
    }
}
}ref":"#/components/schemas/QwenInput"}}}}}}},
          "components":{"schemas":{"QwenInput":{"type":"object","properties":{
            "prompt":{"type":"string"},"image_urls":{"type":"array","items":{"type":"string"},"maxItems":4},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":4},
            "output_format":{"type":"string","enum":["png","jpeg","webp"]},
            "enable_safety_checker":{"type":"boolean"}}}}}}},
        {"endpoint_id":"fal-ai/flux-pro/kontext","metadata":{"display_name":"Kontext pro"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"KontextInput":{"type":"object","properties":{
            "image_url":{"type":"string"},"prompt":{"type":"string"},
            "aspect_ratio":{"type":"string","enum":["1:1","16:9"]},
            "num_images":{"type":"integer","maximum":2},
            "safety_tolerance":{"type":"integer","minimum":1,"maximum":6}}}}}}},
        {"endpoint_id":"fal-ai/seedream/v4/edit","metadata":{"display_name":"Seedream edit"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"SeedreamInput":{"type":"object","properties":{
            "image_urls":{"type":"array","items":{"type":"string"},"maxItems":6},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":3},
            "enable_safety_checker":{"type":"boolean"}}}}}}}
      ],"has_more":false,"next_cursor":null}
    """.trimIndent()

    @Test fun parsesThreePublishedEndpointShapesAndSafetyOption() {
        val dir = Files.createTempDirectory("fal-catalog-test").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            val models = catalog.list()
            assertEquals(3, models.size)
            val qwen = models[0].model!!
            assertEquals(4, qwen.maxInputImages)
            assertTrue(qwen.multiImageField)
            assertEquals(4, qwen.maxImages)
            assertEquals(OptionSchema.BooleanFlag, qwen.options[CapabilityKey("enable_safety_checker")]?.schema)
            val kontext = models[1].model!!
            assertFalse(kontext.multiImageField)
            assertEquals(1, kontext.maxInputImages)
            assertEquals(2, kontext.maxImages)
            assertEquals(OptionSchema.IntegerRange(1, 6), kontext.options[CapabilityKey("safety_tolerance")]?.schema)
            assertEquals(6, models[2].model!!.maxInputImages)
            assertNull(models[2].model!!.price)
        } finally { dir.deleteRecursively() }
    }

    @Test fun offlineAndMalformedPageUseBuiltInModelsWithoutPretendingPriceIsZero() {
        val dir = Files.createTempDirectory("fal-catalog-offline").toFile()
        val errors = mutableListOf<String>()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { error("offline: synthetic 503") },
                diagnostics = errors::add)
            assertEquals(3, catalog.list().size)
            assertTrue(errors.any { it.contains("offline: synthetic 503") })
            assertNull(catalog.resolve("nonexistent/model"))
            assertNull(catalog.resolve(FalModel.DEFAULT.endpoint)?.price)
            val malformed = FalCatalog(dir.resolve("absent.jsonl"), fetchPage = { "{bad" },
                diagnostics = errors::add)
            assertEquals(3, malformed.list().size)
            assertTrue(errors.any { it.contains("Malformed JSON") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownImageShapeRemainsListedButUnavailable() {
        val dir = Files.createTempDirectory("fal-catalog-unsupported").toFile()
        try {
            val body = """{"models":[{"endpoint_id":"fal-ai/unknown/edit","openapi":{"components":{"schemas":{"UnknownInput":{"properties":{"image":{"type":"object"}}}}}}}],"has_more":false}"""
            val entry = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { body }).list().single()
            assertNull(entry.model)
            assertTrue(entry.unsupportedReason!!.contains("Not supported"))
        } finally { dir.deleteRecursively() }
    }
}
}ref":"#/components/schemas/QwenInput"}}}}}}},
          "components":{"schemas":{"QwenInput":{"type":"object","properties":{
            "prompt":{"type":"string"},"image_urls":{"type":"array","items":{"type":"string"},"maxItems":4},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":4},
            "output_format":{"type":"string","enum":["png","jpeg","webp"]},
            "enable_safety_checker":{"type":"boolean"}}}}}}},
        {"endpoint_id":"fal-ai/flux-pro/kontext","metadata":{"display_name":"Kontext pro"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"KontextInput":{"type":"object","properties":{
            "image_url":{"type":"string"},"prompt":{"type":"string"},
            "aspect_ratio":{"type":"string","enum":["1:1","16:9"]},
            "num_images":{"type":"integer","maximum":2},
            "safety_tolerance":{"type":"integer","minimum":1,"maximum":6}}}}}}},
        {"endpoint_id":"fal-ai/seedream/v4/edit","metadata":{"display_name":"Seedream edit"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"SeedreamInput":{"type":"object","properties":{
            "image_urls":{"type":"array","items":{"type":"string"},"maxItems":6},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":3},
            "enable_safety_checker":{"type":"boolean"}}}}}}}
      ],"has_more":false,"next_cursor":null}
    """.trimIndent()

    @Test fun parsesThreePublishedEndpointShapesAndSafetyOption() {
        val dir = Files.createTempDirectory("fal-catalog-test").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            val models = catalog.list()
            assertEquals(3, models.size)
            val qwen = models[0].model!!
            assertEquals(4, qwen.maxInputImages)
            assertTrue(qwen.multiImageField)
            assertEquals(4, qwen.maxImages)
            assertEquals(OptionSchema.BooleanFlag, qwen.options[CapabilityKey("enable_safety_checker")]?.schema)
            val kontext = models[1].model!!
            assertFalse(kontext.multiImageField)
            assertEquals(1, kontext.maxInputImages)
            assertEquals(2, kontext.maxImages)
            assertEquals(OptionSchema.IntegerRange(1, 6), kontext.options[CapabilityKey("safety_tolerance")]?.schema)
            assertEquals(6, models[2].model!!.maxInputImages)
            assertNull(models[2].model!!.price)
        } finally { dir.deleteRecursively() }
    }

    @Test fun offlineAndMalformedPageUseBuiltInModelsWithoutPretendingPriceIsZero() {
        val dir = Files.createTempDirectory("fal-catalog-offline").toFile()
        val errors = mutableListOf<String>()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { error("offline: synthetic 503") },
                diagnostics = errors::add)
            assertEquals(3, catalog.list().size)
            assertTrue(errors.any { it.contains("offline: synthetic 503") })
            assertNull(catalog.resolve("nonexistent/model"))
            assertNull(catalog.resolve(FalModel.DEFAULT.endpoint)?.price)
            val malformed = FalCatalog(dir.resolve("absent.jsonl"), fetchPage = { "{bad" },
                diagnostics = errors::add)
            assertEquals(3, malformed.list().size)
            assertTrue(errors.any { it.contains("Malformed JSON") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun cachedMultilinePagesAreReloadableWithoutNetwork() {
        val dir = Files.createTempDirectory("fal-catalog-persist").toFile()
        try {
            val file = dir.resolve("models.jsonl")
            val initial = FalCatalog(file, fetchPage = { page })
            assertEquals(3, initial.list().size)
            val reused = FalCatalog(file, fetchPage = { error("must not fetch") })
            assertEquals(3, reused.list().size)
            assertNotNull(reused.resolve("fal-ai/seedream/v4/edit"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun removedBuiltinStaysUnavailableAfterSuccessfulLiveFetch() {
        val dir = Files.createTempDirectory("fal-catalog-removed").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            assertNull(catalog.resolve("fal-ai/flux-pro/kontext/max"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownImageShapeRemainsListedButUnavailable() {
        val dir = Files.createTempDirectory("fal-catalog-unsupported").toFile()
        try {
            val body = """{"models":[{"endpoint_id":"fal-ai/unknown/edit","openapi":{"components":{"schemas":{"UnknownInput":{"properties":{"image":{"type":"object"}}}}}}}],"has_more":false}"""
            val entry = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { body }).list().single()
            assertNull(entry.model)
            assertTrue(entry.unsupportedReason!!.contains("Not supported"))
        } finally { dir.deleteRecursively() }
    }
}
}ref":"#/components/schemas/QwenInput"}}}}}}},
          "components":{"schemas":{"QwenInput":{"type":"object","properties":{
            "prompt":{"type":"string"},"image_urls":{"type":"array","items":{"type":"string"},"maxItems":4},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":4},
            "output_format":{"type":"string","enum":["png","jpeg","webp"]},
            "enable_safety_checker":{"type":"boolean"}}}}}}},
        {"endpoint_id":"fal-ai/flux-pro/kontext","metadata":{"display_name":"Kontext pro"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"KontextInput":{"type":"object","properties":{
            "image_url":{"type":"string"},"prompt":{"type":"string"},
            "aspect_ratio":{"type":"string","enum":["1:1","16:9"]},
            "num_images":{"type":"integer","maximum":2},
            "safety_tolerance":{"type":"integer","minimum":1,"maximum":6}}}}}}},
        {"endpoint_id":"fal-ai/seedream/v4/edit","metadata":{"display_name":"Seedream edit"},
         "openapi":{"openapi":"3.0.4","components":{"schemas":{"SeedreamInput":{"type":"object","properties":{
            "image_urls":{"type":"array","items":{"type":"string"},"maxItems":6},
            "image_size":{"type":"object"},"num_images":{"type":"integer","maximum":3},
            "enable_safety_checker":{"type":"boolean"}}}}}}}
      ],"has_more":false,"next_cursor":null}
    """.trimIndent()

    @Test fun parsesThreePublishedEndpointShapesAndSafetyOption() {
        val dir = Files.createTempDirectory("fal-catalog-test").toFile()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { page })
            val models = catalog.list()
            assertEquals(3, models.size)
            val qwen = models[0].model!!
            assertEquals(4, qwen.maxInputImages)
            assertTrue(qwen.multiImageField)
            assertEquals(4, qwen.maxImages)
            assertEquals(OptionSchema.BooleanFlag, qwen.options[CapabilityKey("enable_safety_checker")]?.schema)
            val kontext = models[1].model!!
            assertFalse(kontext.multiImageField)
            assertEquals(1, kontext.maxInputImages)
            assertEquals(2, kontext.maxImages)
            assertEquals(OptionSchema.IntegerRange(1, 6), kontext.options[CapabilityKey("safety_tolerance")]?.schema)
            assertEquals(6, models[2].model!!.maxInputImages)
            assertNull(models[2].model!!.price)
        } finally { dir.deleteRecursively() }
    }

    @Test fun offlineAndMalformedPageUseBuiltInModelsWithoutPretendingPriceIsZero() {
        val dir = Files.createTempDirectory("fal-catalog-offline").toFile()
        val errors = mutableListOf<String>()
        try {
            val catalog = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { error("offline: synthetic 503") },
                diagnostics = errors::add)
            assertEquals(3, catalog.list().size)
            assertTrue(errors.any { it.contains("offline: synthetic 503") })
            assertNull(catalog.resolve("nonexistent/model"))
            assertNull(catalog.resolve(FalModel.DEFAULT.endpoint)?.price)
            val malformed = FalCatalog(dir.resolve("absent.jsonl"), fetchPage = { "{bad" },
                diagnostics = errors::add)
            assertEquals(3, malformed.list().size)
            assertTrue(errors.any { it.contains("Malformed JSON") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun unknownImageShapeRemainsListedButUnavailable() {
        val dir = Files.createTempDirectory("fal-catalog-unsupported").toFile()
        try {
            val body = """{"models":[{"endpoint_id":"fal-ai/unknown/edit","openapi":{"components":{"schemas":{"UnknownInput":{"properties":{"image":{"type":"object"}}}}}}}],"has_more":false}"""
            val entry = FalCatalog(dir.resolve("models.jsonl"), fetchPage = { body }).list().single()
            assertNull(entry.model)
            assertTrue(entry.unsupportedReason!!.contains("Not supported"))
        } finally { dir.deleteRecursively() }
    }
}
