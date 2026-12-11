package nl.atlas.gallery.featureaiedit.prompt

import nl.atlas.gallery.featureaiedit.network.EditHttpAuth
import nl.atlas.gallery.featureaiedit.network.EditHttpBody
import nl.atlas.gallery.featureaiedit.network.EditHttpConfig
import nl.atlas.gallery.featureaiedit.network.EditHttpMethod
import nl.atlas.gallery.featureaiedit.network.EditHttpRequest
import nl.atlas.gallery.featureaiedit.network.EditHttpResult
import nl.atlas.gallery.featureaiedit.network.EditHttpTransport
import nl.atlas.gallery.featureaiedit.provider.hosted.gemini.GeminiImageEditProvider
import nl.atlas.gallery.featureaiedit.provider.hosted.HostedJson
import nl.atlas.gallery.featureaiedit.provider.hosted.obj
import nl.atlas.gallery.featureaiedit.provider.hosted.arr
import nl.atlas.gallery.featureaiedit.provider.hosted.str
import java.util.Locale

/** Only these text fields cross the rewrite boundary. Never supply an image, URI or media loader. */
data class PromptImproveInput(
    val prompt: String,
    val targetModel: String,
    val targetKind: String,
    val language: String = Locale.getDefault().toLanguageTag()
)

sealed interface PromptImproveResult {
    data class Rewritten(val text: String) : PromptImproveResult
    data class Failed(val reason: String) : PromptImproveResult
}

fun interface PromptImprover {
    /** Blocking network work: always call from an IO dispatcher, only after the user taps Generate. */
    fun improve(input: PromptImproveInput): PromptImproveResult
}

/** Uses the existing Gemini key. An image-edit service's key is never forwarded to this endpoint. */
class GeminiPromptImprover(
    private val key: () -> String?,
    private val transport: EditHttpTransport = EditHttpTransport(),
    private val model: String = "gemini-2.5-flash"
) : PromptImprover {
    override fun improve(input: PromptImproveInput): PromptImproveResult {
        val secret = key()?.takeIf { it.isNotBlank() }
            ?: return PromptImproveResult.Failed("NO_GEMINI_TEXT_KEY")
        // JDK unit tests use Android's org.json stubs; the existing hosted encoder is
        // portable and quotes all user-authored text without changing its meaning.
        val instruction = "Rewrite the user's photo editing instruction for the named target model. " +
            "Preserve every concrete detail and requested action, including exclusions. " +
            "Only clarify what must stay unchanged, lighting, and style matching when helpful. " +
            "Never add or remove any content restriction or moral filter. " +
            "Return only the improved instruction, in the user's language."
        val userText = "Target model: ${input.targetModel}\\nTarget task: ${input.targetKind}\\n" +
            "Language: ${input.language}\\nInstruction: ${input.prompt}"
        val body = ("""{"systemInstruction":{"parts":[{"text":""" + HostedJson.quote(instruction) +
            """}]},"contents":[{"role":"user","parts":[{"text":""" + HostedJson.quote(userText) +
            """}]}],"generationConfig":{"responseModalities":["TEXT"]}}""").toByteArray(Charsets.UTF_8)
        return when (val response = transport.execute(
            EditHttpConfig(GeminiImageEditProvider.API_BASE,
                setOf(GeminiImageEditProvider.API_HOST), maxAttempts = 1),
            EditHttpRequest(EditHttpMethod.POST, "models/$model:generateContent", EditHttpBody.Json(body)),
            EditHttpAuth.CustomHeader(GeminiImageEditProvider.API_KEY_HEADER, secret)
        )) {
            is EditHttpResult.Success -> {
                try {
                    val json = HostedJson.parse(String(response.bytes, Charsets.UTF_8)).obj()
                        ?: throw IllegalArgumentException("Expected Gemini JSON object")
                    val refusal = json["promptFeedback"].obj()?.get("blockReason").str()
                        ?.takeIf { it.isNotBlank() }
                    if (refusal != null) PromptImproveResult.Failed("GEMINI_PROMPT_BLOCKED: $refusal")
                    else {
                        val candidate = json["candidates"].arr()?.firstOrNull().obj()
                        val reason = candidate?.get("finishReason").str().orEmpty()
                        val parts = candidate?.get("content").obj()?.get("parts").arr()
                        val rewritten = buildString {
                            parts?.forEach { part -> part.obj()?.get("text").str()?.let { append(it) } }
                        }.trim()
                        when {
                            reason in setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII") ->
                                PromptImproveResult.Failed("GEMINI_FINISH_REASON: $reason")
                            rewritten.isBlank() ->
                                PromptImproveResult.Failed("GEMINI_EMPTY_TEXT: finishReason=$reason")
                            else -> PromptImproveResult.Rewritten(rewritten)
                        }
                    }
                } catch (failure: Exception) {
                    PromptImproveResult.Failed("GEMINI_TEXT_RESPONSE_PARSE: ${failure.javaClass.name}: ${failure.message}")
                }
            }
            is EditHttpResult.Failed ->
                PromptImproveResult.Failed("GEMINI_TEXT_HTTP: code=${response.code}, status=${response.status}, phase=${response.phase}" +
                    if (response.errorBody.isNotEmpty()) ", body=${String(response.errorBody, Charsets.UTF_8)}" else "")
            EditHttpResult.Cancelled -> PromptImproveResult.Failed("GEMINI_TEXT_CANCELLED")
        }
    }
}
