package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.provider.CapabilityKey
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureaiedit.provider.OptionSchema
import nl.atlas.gallery.featureaiedit.provider.OptionValue
import nl.atlas.gallery.featureaiedit.provider.ResizePlan
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Validates the real bundled ComfyUI workflow assets and sidecar schemas shipped in
 * `app/src/main/assets/ai_edit/workflows/` without mocks or network calls.
 */
class RunPodWorkflowCatalogTest {
    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets/ai_edit/workflows"),
            File("app/src/main/assets/ai_edit/workflows")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate ai_edit/workflows assets from ${File(".").absolutePath}")
    }

    private val reader: (String) -> String? = { name ->
        val f = File(assetsDir(), name)
        if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    @Test fun bundledQwen2511AndFluxKontextDevWorkflowsAndSidecarsResolveCleanly() {
        for (spec in listOf(RunPodWorkflowCatalog.QWEN_IMAGE_EDIT_2511, RunPodWorkflowCatalog.FLUX_KONTEXT_DEV)) {
            val resolved = RunPodWorkflowCatalog.resolve(spec.id, reader)
            assertTrue("expected Found for ${spec.id}, got $resolved", resolved is RunPodWorkflowResolution.Found)
            val found = resolved as RunPodWorkflowResolution.Found
            assertEquals(spec.id, found.modelId)
            assertEquals(spec.displayName, found.displayName)
            val schema = requireNotNull(found.schema) { "missing sidecar schema for ${spec.id}" }
            assertEquals(spec.id, schema.id)
            assertTrue(schema.requiredModels.isNotEmpty())
            assertTrue(schema.license.isNotBlank())
            assertTrue(schema.source.startsWith("https://"))

            val params = schema.advancedParameters()
            assertTrue("steps parameter required for ${spec.id}", params[CapabilityKey("steps")] is OptionSchema.IntegerRange)
            assertTrue("guidance parameter required for ${spec.id}", params[CapabilityKey("guidance")] is OptionSchema.DecimalRange)
            assertTrue("size parameter required for ${spec.id}", params[CapabilityKey("size")] is OptionSchema.Choices)

            val bound = RunPodWire.workflow(
                found.workflowJson, "source.png", "Warm sunlight", null, 42L,
                schema.bindValues(mapOf(CapabilityKey("steps") to OptionValue.IntegerValue(16)))
            )
            assertNotNull("binding failed for ${spec.id}", bound)
            val serialized = SelfHostedWire.json(bound!!)
            assertFalse("unbound placeholders remain in ${spec.id}: $serialized", serialized.contains("{{"))
            assertTrue(serialized.contains("source.png"))
            assertTrue(serialized.contains("Warm sunlight"))
            assertTrue(serialized.contains("16"))
        }
    }

    @Test fun defaultModelIsQwenImageEdit2511() {
        val resolved = RunPodWorkflowCatalog.resolve(null, reader)
        assertTrue(resolved is RunPodWorkflowResolution.Found)
        assertEquals("qwen-image-edit-2511", (resolved as RunPodWorkflowResolution.Found).modelId)
    }

    @Test fun customWorkflowRequiresValidPastedJsonAndNeverSubstitutesSilently() {
        val missing = RunPodWorkflowCatalog.resolve(RunPodWorkflowCatalog.CUSTOM_WORKFLOW.id, reader, null)
        assertTrue(missing is RunPodWorkflowResolution.Unavailable)
        assertTrue((missing as RunPodWorkflowResolution.Unavailable).reason.contains("RUNPOD_CUSTOM_WORKFLOW_MISSING"))

        val invalid = RunPodWorkflowCatalog.resolve(RunPodWorkflowCatalog.CUSTOM_WORKFLOW.id, reader, """{"1":{"inputs":{"text":"{{prompt}}"}}}""")
        assertTrue(invalid is RunPodWorkflowResolution.Unavailable)
        assertTrue((invalid as RunPodWorkflowResolution.Unavailable).reason.contains("{{image}}"))

        val valid = RunPodWorkflowCatalog.resolve(
            RunPodWorkflowCatalog.CUSTOM_WORKFLOW.id, reader,
            """{"1":{"inputs":{"image":"{{image}}"}},"2":{"inputs":{"text":"{{prompt}}"}}}"""
        )
        assertTrue(valid is RunPodWorkflowResolution.Found)
        assertNull((valid as RunPodWorkflowResolution.Found).schema)
    }

    @Test fun applyInputSizeCapsLongestEdgeAndRejectsUnconsumedPlaceholderlessOptions() {
        val qwen = (RunPodWorkflowCatalog.resolve(RunPodWorkflowCatalog.QWEN_IMAGE_EDIT_2511.id, reader)
            as RunPodWorkflowResolution.Found).schema!!

        val landscape = EditImage("synthetic://land", 2048, 1024, ImageFormat.PNG)
        assertEquals(
            ResizePlan.Keep,
            qwen.applyInputSize(landscape, ResizePlan.Keep, emptyMap())
        )
        assertEquals(
            ResizePlan.Downscale(1024, 512),
            qwen.applyInputSize(landscape, ResizePlan.Keep, mapOf(CapabilityKey("size") to OptionValue.TextValue("1024")))
        )

        val portrait = EditImage("synthetic://port", 1500, 3000, ImageFormat.PNG)
        assertEquals(
            ResizePlan.Downscale(664, 1328),
            qwen.applyInputSize(portrait, ResizePlan.Keep, mapOf(CapabilityKey("size") to OptionValue.TextValue("1328")))
        )

        val small = EditImage("synthetic://small", 800, 600, ImageFormat.PNG)
        assertEquals(
            ResizePlan.Keep,
            qwen.applyInputSize(small, ResizePlan.Keep, mapOf(CapabilityKey("size") to OptionValue.TextValue("1024")))
        )

        // Chains cleanly onto an existing validator downscale plan.
        val huge = EditImage("synthetic://huge", 6000, 4500, ImageFormat.PNG)
        assertEquals(
            ResizePlan.Downscale(1024, 768),
            qwen.applyInputSize(huge, ResizePlan.Downscale(4000, 3000), mapOf(CapabilityKey("size") to OptionValue.TextValue("1024")))
        )

        // Unknown placeholder-less options and non-numeric size choices must be rejected at parse time.
        val orphanOption = """{
          "schema_version": 1, "id": "bad", "display_name": "Bad", "workflow_asset": "bad.json",
          "license": "Apache-2.0", "source": "https://example.invalid", "verified_on": "2026-12-13",
          "required_models": ["m.safetensors"],
          "options": { "unused": {"type": "integer", "label": "Unused", "min": 1, "max": 5, "default": 2} }
        }"""
        assertNull(RunPodWorkflowCatalog.parseSchema(orphanOption))

        val badSizeChoice = """{
          "schema_version": 1, "id": "bad", "display_name": "Bad", "workflow_asset": "bad.json",
          "license": "Apache-2.0", "source": "https://example.invalid", "verified_on": "2026-12-13",
          "required_models": ["m.safetensors"],
          "options": { "size": {"type": "choices", "label": "Max input size", "values": ["original", "huge"], "default": "original"} }
        }"""
        assertNull(RunPodWorkflowCatalog.parseSchema(badSizeChoice))
    }
}
