package nl.atlas.gallery.featureaiedit.provider.selfhost

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class RunPodWireTest {
    @Test fun endpointIsAPathComponentNotAnArbitraryUrl() {
        assertEquals("https://api.runpod.ai/v2/gpu_12/", RunPodWire.baseUrl("gpu_12"))
        assertEquals("gpu_12", RunPodWire.endpointFromBase("https://api.runpod.ai/v2/gpu_12/"))
        listOf("", "https://evil.example/", "../evil", "a/b", "one?key=abc", " a ").forEach {
            assertNull(RunPodWire.baseUrl(it))
        }
        listOf("http://api.runpod.ai/v2/gpu_12/", "https://evil.example/v2/gpu_12/",
            "https://api.runpod.ai/v2/gpu_12/?x=1",
            "https://api.runpod.ai:444/v2/gpu_12/",
            "https://api.runpod.ai/v2/gpu_12/../other/").forEach {
            assertNull(RunPodWire.endpointFromBase(it))
        }
    }

    @Test fun workflowBindsCompleteJsonValuesOnly() {
        val template = """{"node":{"inputs":{"image":"{{image}}","text":"{{prompt}}","seed":"{{seed}}","literal":"before {{prompt}} after"}}}"""
        val result = RunPodWire.workflow(template, "source.png", "a \"quoted\" prompt",
            null, 123L)!!
        val inputs = SelfHostedWire.map(SelfHostedWire.map(result["node"])?.get("inputs"))!!
        assertEquals("source.png", inputs["image"])
        assertEquals("a \"quoted\" prompt", inputs["text"])
        assertEquals(123L, inputs["seed"])
        assertEquals("before {{prompt}} after", inputs["literal"])
        assertNull(RunPodWire.workflow("""{"x":"{{prompt}}"}""", "source.png", "text", null, 0))
        assertNull(RunPodWire.workflow("""{"x":"{{image}}","y":"{{prompt}}","z":"{{mask}}"}""",
            "source.png", "text", null, 0))
    }

    @Test fun v5Base64ResultRejectsLegacyAndRemoteUrls() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val encoded = Base64.getEncoder().encodeToString(bytes)
        fun response(type: String, data: String): Map<String, Any?> = mapOf(
            "output" to mapOf("images" to listOf(mapOf(
                "filename" to "result.png", "type" to type, "data" to data
            )))
        )
        assertArrayEquals(bytes, RunPodWire.outputImage(response("base64", encoded)))
        assertNull(RunPodWire.outputImage(response("s3_url", "https://example.test/x.png")))
        assertNull(RunPodWire.outputImage(mapOf("output" to mapOf("message" to encoded))))
        assertNull(RunPodWire.outputImage(response("base64", "%%%")))
        assertNull(RunPodWire.outputImage(response("base64", encoded), maxBytes = 2))
    }

    @Test fun terminalStatusesStayDistinct() {
        assertEquals("cancelled", RunPodWire.terminalOutcome("CANCELLED"))
        assertEquals("timeout", RunPodWire.terminalOutcome("TIMED_OUT"))
        assertEquals("server", RunPodWire.terminalOutcome("FAILED"))
        assertNull(RunPodWire.terminalOutcome("IN_PROGRESS"))
        assertNull(RunPodWire.terminalOutcome(null))
    }

    @Test fun statusAndIdsAreStrict() {
        assertEquals("request-42", RunPodWire.jobId(mapOf("id" to "request-42")))
        assertNull(RunPodWire.jobId(mapOf("id" to "../request")))
        assertEquals("IN_QUEUE", RunPodWire.status(mapOf("status" to "IN_QUEUE")))
        assertEquals("IN_PROGRESS", RunPodWire.status(mapOf("status" to "IN_PROGRESS")))
        assertEquals("COMPLETED", RunPodWire.status(mapOf("status" to "COMPLETED")))
        assertEquals("FAILED", RunPodWire.status(mapOf("status" to "FAILED")))
        assertNull(RunPodWire.status(mapOf("status" to "surprise")))
    }

    @Test fun workflowValidatorExplainsMissingOrUnknownPlaceholders() {
        assertNotNull(RunPodWire.validateWorkflowTemplate(""))
        assertNotNull(RunPodWire.validateWorkflowTemplate("[]"))
        assertTrue(RunPodWire.validateWorkflowTemplate("""{"1":{"prompt":"{{prompt}}"}}""")!!.contains("{{image}}"))
        assertTrue(RunPodWire.validateWorkflowTemplate("""{"1":{"image":"{{image}}"}}""")!!.contains("{{prompt}}"))
        assertTrue(RunPodWire.validateWorkflowTemplate("""{"1":{"image":"{{image}}","text":"{{prompt}}","bad":"{{unknown}}"}}""")!!.contains("{{unknown}}"))
        assertNull(RunPodWire.validateWorkflowTemplate(
            """{"1":{"image":"{{image}}","text":"{{prompt}}","steps":"{{steps}}"}}""",
            allowedExtraPlaceholders = setOf("{{steps}}")
        ))
    }
}
