package nl.atlas.gallery.featureaiedit.prompt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptImproverTest {
    private val source = PromptImproveInput(
        prompt = "Remove the red sign but keep the bridge",
        targetModel = "Gemini image edit",
        targetKind = "instruction edit",
        language = "en"
    )

    @Test fun fakeImproverGetsOnlyTextAndModelInformation() {
        var seen: PromptImproveInput? = null
        val fake = PromptImprover { input ->
            seen = input
            PromptImproveResult.Rewritten("Remove the red sign. Keep the bridge and match the original light.")
        }
        val result = fake.improve(source)
        assertEquals(source, seen)
        assertEquals("Remove the red sign. Keep the bridge and match the original light.",
            (result as PromptImproveResult.Rewritten).text)
        assertEquals(4, PromptImproveInput::class.java.declaredFields.count {
            !it.isSynthetic && !it.name.startsWith("\$")
        })
        assertFalse(PromptImproveInput::class.java.declaredFields.any {
            it.type.name.contains("Bitmap") || it.type.name.contains("Uri") || it.type.name.contains("ByteArray")
        })
    }

    @Test fun fakeRefusalPreservesReasonForUseMine() {
        val fake = PromptImprover { PromptImproveResult.Failed("GEMINI_PROMPT_BLOCKED: SAFETY") }
        val result = fake.improve(source)
        assertTrue(result is PromptImproveResult.Failed)
        assertEquals("GEMINI_PROMPT_BLOCKED: SAFETY", (result as PromptImproveResult.Failed).reason)
        assertEquals("Remove the red sign but keep the bridge", source.prompt)
    }
}
