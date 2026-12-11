package nl.atlas.gallery.featureaiedit.prompt

import nl.atlas.gallery.featureaiedit.provider.hosted.FakeProviderServer
import nl.atlas.gallery.featureaiedit.provider.hosted.FakeResponse
import nl.atlas.gallery.featureaiedit.provider.hosted.HostedJson
import nl.atlas.gallery.featureaiedit.provider.hosted.obj
import nl.atlas.gallery.featureaiedit.provider.hosted.arr
import nl.atlas.gallery.featureaiedit.provider.hosted.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real transport/adapter on loopback; a synthetic instruction, never photo bytes. */
class GeminiPromptImproverHttpTest {
    private val input = PromptImproveInput(
        prompt = "Remove the red sign; keep the bridge",
        targetModel = "Qwen Image Edit",
        targetKind = "instruction edit",
        language = "en"
    )

    @Test fun textOnlyRequestUsesGeminiHostAndExistingKey() {
        FakeProviderServer {
            FakeResponse.json("""{"candidates":[{"content":{"parts":[{"text":"Remove the red sign and preserve the bridge."}]},"finishReason":"STOP"}]}""")
        }.use { server ->
            val result = GeminiPromptImprover({ "synthetic-gemini-key" }, server.transport()).improve(input)
            assertEquals("Remove the red sign and preserve the bridge.",
                (result as PromptImproveResult.Rewritten).text)
            assertEquals(1, server.requests.size)
            val sent = server.requests.single()
            assertEquals("POST", sent.method)
            assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", sent.path)
            assertEquals("generativelanguage.googleapis.com", sent.host)
            assertEquals("synthetic-gemini-key", sent.headers["x-goog-api-key"])
            val request = HostedJson.parse(sent.text).obj()!!
            val userText = request["contents"].arr()!!.first().obj()!!
                .get("parts").arr()!!.first().obj()!!.get("text").str()!!
            assertTrue(userText.contains(input.prompt))
            assertTrue(userText.contains(input.targetModel))
            assertTrue(userText.contains(input.targetKind))
            assertTrue(userText.contains(input.language))
            assertEquals("TEXT", request["generationConfig"].obj()!!
                .get("responseModalities").arr()!!.first().str())
            assertFalse(request.containsKey("inlineData"))
            assertFalse(request.containsKey("fileData"))
            assertFalse(sent.text.contains("image/png"))
            assertFalse(sent.text.contains("data:image"))
        }
    }

    @Test fun refusalReasonIsExactAndNoImageJobIsSent() {
        FakeProviderServer { FakeResponse.json("""{"promptFeedback":{"blockReason":"SAFETY"}}""") }
            .use { server ->
                val result = GeminiPromptImprover({ "synthetic-gemini-key" }, server.transport()).improve(input)
                assertEquals("GEMINI_PROMPT_BLOCKED: SAFETY",
                    (result as PromptImproveResult.Failed).reason)
                assertEquals(1, server.requests.size)
            }
    }

    @Test fun failedHttpRetainsStatusAndRawBody() {
        FakeProviderServer { FakeResponse.json("""{"error":{"message":"quota exhausted"}}""", 429) }
            .use { server ->
                val result = GeminiPromptImprover({ "synthetic-gemini-key" }, server.transport()).improve(input)
                val reason = (result as PromptImproveResult.Failed).reason
                assertTrue(reason, reason.contains("status=429"))
                assertTrue(reason, reason.contains("quota exhausted"))
                assertEquals(1, server.requests.size)
            }
    }

    @Test fun missingKeyDoesNotOpenAnyConnection() {
        FakeProviderServer { error("must not be called") }.use { server ->
            assertEquals("NO_GEMINI_TEXT_KEY",
                (GeminiPromptImprover({ null }, server.transport()).improve(input)
                    as PromptImproveResult.Failed).reason)
            assertTrue(server.requests.isEmpty())
        }
    }
}
