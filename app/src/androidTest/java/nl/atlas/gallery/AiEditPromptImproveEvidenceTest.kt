package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featureaiedit.prompt.PromptImproveResult
import nl.atlas.gallery.featureaiedit.ui.AiEditActions
import nl.atlas.gallery.featureaiedit.ui.AiEditExtras
import nl.atlas.gallery.featureaiedit.ui.AiEditPhase
import nl.atlas.gallery.featureaiedit.ui.AiEditScreenContent
import nl.atlas.gallery.featureaiedit.ui.AiEditServiceChoice
import nl.atlas.gallery.featureaiedit.ui.AiEditUiState
import nl.atlas.gallery.featureaiedit.ui.PromptImproveUi
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Synthetic offline UI proof: same stateless editor used in production; no paid API or photo. */
@RunWith(AndroidJUnit4::class)
class AiEditPromptImproveEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun promptImprovementSwitchAndAllStatesInBothThemes() {
        val image = File(compose.activity.cacheDir, "aie-prompt-synthetic.png")
        Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.eraseColor(Color.rgb(85, 120, 155))
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        try {
            val original = "Remove the sign, keep the bridge"
            val rewritten = "Remove the sign while preserving the bridge and matching the original lighting."
            val reason = "GEMINI_PROMPT_BLOCKED: SAFETY"
            var dark by mutableStateOf(false)
            var enabled by mutableStateOf(false)
            var improvement by mutableStateOf<PromptImproveUi>(PromptImproveUi.Idle)
            var prompt by mutableStateOf(original)
            val calls = mutableListOf<String>()
            val actions = AiEditActions(
                onImproveToggle = { enabled = it; calls += "toggle:$it" },
                onUseImproved = { prompt = rewritten; improvement = PromptImproveUi.Idle; calls += "use" },
                onEditImproved = { prompt = rewritten; improvement = PromptImproveUi.Idle; calls += "edit" },
                onUseMine = { prompt = original; improvement = PromptImproveUi.Idle; calls += "mine" },
                onGenerate = { calls += "generate" }
            )
            compose.setContent {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize()) {
                        AiEditScreenContent(
                            state = AiEditUiState(phase = AiEditPhase.Composing, prompt = prompt,
                                serviceName = "fal.ai", modelName = "Qwen Image Edit", providerId = "fal"),
                            extras = AiEditExtras(
                                services = listOf(AiEditServiceChoice("fal", "fal.ai", "Qwen Image Edit")),
                                improveEnabled = enabled, improveState = improvement),
                            originalUri = Uri.fromFile(image), selectedCandidateUri = null,
                            candidateUri = { null }, actions = actions
                        )
                    }
                }
            }
            for (isDark in listOf(false, true)) {
                val theme = if (isDark) "dark" else "light"
                compose.runOnIdle {
                    dark = isDark
                    enabled = false
                    improvement = PromptImproveUi.Idle
                    prompt = original
                }
                compose.onNodeWithTag("atlas-ai-edit-improve-switch").assertExists()
                saveUiEvidence("aie-prompt-$theme-switch-off.png") { compose.waitForIdle() }
                compose.onNodeWithTag("atlas-ai-edit-improve-switch").performClick()
                compose.runOnIdle { assertEquals(true, enabled) }
                saveUiEvidence("aie-prompt-$theme-switch-on.png") { compose.waitForIdle() }
                compose.runOnIdle { improvement = PromptImproveUi.Working }
                compose.onNodeWithTag("atlas-ai-edit-improve-working").assertExists()
                saveUiEvidence("aie-prompt-$theme-working.png") { compose.waitForIdle() }
                compose.runOnIdle { improvement = PromptImproveUi.Preview(original, rewritten) }
                compose.onNodeWithTag("atlas-ai-edit-rewritten").assertExists()
                saveUiEvidence("aie-prompt-$theme-preview.png") { compose.waitForIdle() }
                compose.onNodeWithTag("atlas-ai-edit-edit-improved").performClick()
                compose.runOnIdle { assertEquals(rewritten, prompt) }
                compose.runOnIdle { improvement = PromptImproveUi.Preview(original, rewritten) }
                compose.onNodeWithTag("atlas-ai-edit-use-improved").performClick()
                compose.runOnIdle { assertEquals(rewritten, prompt) }
                compose.runOnIdle { improvement = PromptImproveUi.Error(original, reason) }
                compose.onNodeWithTag("atlas-ai-edit-improve-error").assertExists()
                saveUiEvidence("aie-prompt-$theme-error.png") { compose.waitForIdle() }
                compose.onNodeWithTag("atlas-ai-edit-use-mine").performClick()
                compose.runOnIdle {
                    assertEquals(original, prompt)
                    assertEquals(PromptImproveUi.Idle, improvement)
                }
            }
            compose.runOnIdle {
                assertEquals(2, calls.count { it == "edit" })
                assertEquals(2, calls.count { it == "use" })
                assertEquals(2, calls.count { it == "mine" })
                assertEquals(0, calls.count { it == "generate" })
            }
        } finally {
            image.delete()
        }
    }
}
