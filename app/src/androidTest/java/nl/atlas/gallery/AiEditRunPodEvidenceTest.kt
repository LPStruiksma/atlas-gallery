package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureaiedit.engine.AiEditIssue
import nl.atlas.gallery.featureaiedit.settings.AiEditSettingsScreen
import nl.atlas.gallery.featureaiedit.settings.KeyCheck
import nl.atlas.gallery.featureaiedit.settings.KeyCheckOutcome
import nl.atlas.gallery.featureaiedit.settings.KeyCheckRule
import nl.atlas.gallery.featureaiedit.settings.LocalKeyCheck
import nl.atlas.gallery.featureaiedit.settings.LocalProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderCredentialVault
import nl.atlas.gallery.featureaiedit.settings.ProviderKind
import nl.atlas.gallery.featureaiedit.settings.ProviderProfile
import nl.atlas.gallery.featureaiedit.settings.ProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderSettingsStore
import nl.atlas.gallery.featureaiedit.ui.AiEditActions
import nl.atlas.gallery.featureaiedit.ui.AiEditExtras
import nl.atlas.gallery.featureaiedit.ui.AiEditPhase
import nl.atlas.gallery.featureaiedit.ui.AiEditScreenContent
import nl.atlas.gallery.featureaiedit.ui.AiEditServiceChoice
import nl.atlas.gallery.featureaiedit.ui.AiEditUiState
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasSystemBarIcons
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * AIE-MULTI-4 (#1847) synthetic Android UI evidence in light and dark themes:
 * - Settings → Add service → Advanced ("Your own GPU (RunPod)")
 * - Setup form (Endpoint ID + Key), rejected key, and Connected service page with models
 * - AI Edit model picker, GPU cold-start ("Starting your GPU… 12s"), running, and failed with RunPod's raw reason.
 * Uses isolated synthetic preferences/vault and a fake key check; zero network calls or real credentials.
 */
@RunWith(AndroidJUnit4::class)
class AiEditRunPodEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private class FakeKeyCheck : KeyCheck {
        val queued = ArrayDeque<KeyCheckOutcome>()
        override fun check(profile: ProviderProfile, secret: String?, rule: KeyCheckRule?): KeyCheckOutcome =
            synchronized(queued) { queued.removeFirstOrNull() } ?: KeyCheckOutcome.WORKS
    }

    @Test fun settingsStatesLight() = settingsJourney(dark = false)
    @Test fun settingsStatesDark() = settingsJourney(dark = true)
    @Test fun editorStatesLightAndDark() = editorJourney()

    private fun settingsJourney(dark: Boolean) {
        val theme = if (dark) "dark" else "light"
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "aie1847-settings-" + UUID.randomUUID()
        val vaultDir = File(app.cacheDir, "aie1847-vault-" + UUID.randomUUID())
        val synthetic: Context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences(prefsName, mode)
            override fun getNoBackupFilesDir(): File = vaultDir.also { it.mkdirs() }
        }
        val store = ProviderSettingsStore(synthetic)
        val vault = ProviderCredentialVault(synthetic)
        val fake = FakeKeyCheck()
        try {
            compose.setContent {
                CompositionLocalProvider(
                    LocalContext provides synthetic,
                    LocalProviderRegistry provides ProviderRegistry.DEFAULT,
                    LocalKeyCheck provides fake
                ) {
                    AtlasSystemBarIcons(dark)
                    AtlasGalleryTheme(dark = dark) {
                        Surface(
                            Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onBackground
                        ) {
                            AiEditSettingsScreen(onClose = {}, store = store, vault = vault)
                        }
                    }
                }
            }

            // 1. Add service → Advanced shows "Your own GPU (RunPod)".
            compose.tap(hasTestTag("aie-add-service"))
            compose.awaitThat("RunPod preset row under Advanced", 10_000) {
                compose.exists(hasTestTag("aie-preset-RUNPOD"), useUnmergedTree = true)
            }
            compose.onNodeWithTag("aie-preset-RUNPOD").assertIsDisplayed()
            compose.waitForIdle()
            saveUiEvidence("aie-runpod-add-service-$theme.png")

            // 2. Not set up: form asks Endpoint ID and Key.
            compose.tap(hasTestTag("aie-preset-RUNPOD"))
            compose.awaitThat("RunPod setup form", 10_000) {
                compose.exists(hasTestTag("aie-runpod-endpoint-id"), useUnmergedTree = true)
            }
            compose.waitForIdle()
            saveUiEvidence("aie-runpod-form-$theme.png")

            // 3. Key rejected: message under key field, nothing saved.
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.REJECTED) }
            compose.typeText(hasTestTag("aie-runpod-endpoint-id"), "ep_synth_1847")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-bad-runpod-key")
            compose.tap(hasTestTag("aie-save"))
            compose.awaitThat("rejected key message", 10_000) {
                compose.exists(hasText("This key was not accepted"), useUnmergedTree = true)
            }
            assertTrue(store.profiles().isEmpty())
            compose.waitForIdle()
            saveUiEvidence("aie-runpod-key-rejected-$theme.png")

            // 4. Connected: service saved, key in vault, "Connected" and models shown.
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.WORKS) }
            compose.onNodeWithTag("aie-key-field").performTextClearance()
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-good-runpod-key")
            compose.tap(hasTestTag("aie-save"))
            compose.awaitThat("RunPod connected service page", 10_000) {
                compose.exists(hasTestTag("aie-runpod-endpoint-saved"), useUnmergedTree = true)
            }
            compose.onNodeWithText("Connected").assertExists()
            compose.onNodeWithText("Qwen Image Edit 2511").assertExists()
            compose.onNodeWithText("FLUX Kontext dev").assertExists()
            compose.onNodeWithText("Custom workflow").assertExists()
            val saved = store.profiles().single()
            assertEquals(ProviderKind.RUNPOD, saved.kind)
            assertEquals("https://api.runpod.ai/v2/ep_synth_1847/", saved.baseUrl)
            assertEquals("synthetic-good-runpod-key", vault.get(saved.id))
            compose.waitForIdle()
            saveUiEvidence("aie-runpod-connected-$theme.png")
        } finally {
            app.deleteSharedPreferences(prefsName)
            vaultDir.deleteRecursively()
        }
    }

    private fun editorJourney() {
        val image = File(compose.activity.cacheDir, "aie-runpod-synthetic.png")
        Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.eraseColor(Color.rgb(70, 110, 145))
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val runpodChoices = listOf(
            AiEditServiceChoice("rp-1", "Your own GPU (RunPod)", "Qwen Image Edit 2511", "qwen-image-edit-2511"),
            AiEditServiceChoice("rp-1", "Your own GPU (RunPod)", "FLUX Kontext dev", "flux-kontext-dev"),
            AiEditServiceChoice("rp-1", "Your own GPU (RunPod)", "Custom workflow", "custom-workflow")
        )
        val baseState = AiEditUiState(
            phase = AiEditPhase.Composing,
            prompt = "Make the light warmer",
            providerId = "rp-1",
            serviceName = "Your own GPU (RunPod)",
            modelName = "Qwen Image Edit 2511"
        )
        var dark by mutableStateOf(false)
        var state by mutableStateOf(baseState)
        var extras by mutableStateOf(AiEditExtras(services = runpodChoices))
        try {
            compose.setContent {
                AtlasSystemBarIcons(dark)
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize()) {
                        AiEditScreenContent(
                            state = state,
                            extras = extras,
                            originalUri = Uri.fromFile(image),
                            selectedCandidateUri = null,
                            candidateUri = { null },
                            actions = AiEditActions(
                                onChooseServiceModel = { _, modelId ->
                                    val chosen = runpodChoices.firstOrNull { it.modelId == modelId }
                                    if (chosen != null) state = state.copy(modelName = chosen.modelName)
                                }
                            )
                        )
                    }
                }
            }

            for (isDark in listOf(false, true)) {
                val theme = if (isDark) "dark" else "light"

                // 1. Model picker open under RunPod service.
                compose.runOnIdle {
                    dark = isDark
                    state = baseState
                    extras = AiEditExtras(services = runpodChoices)
                }
                compose.tap(hasTestTag("atlas-ai-edit-provider"))
                compose.awaitThat("RunPod model picker menu", 10_000) {
                    compose.exists(hasTestTag("atlas-ai-edit-service-rp-1-flux-kontext-dev"), useUnmergedTree = true)
                }
                compose.waitForIdle()
                saveUiEvidence("aie-runpod-picker-$theme.png")
                compose.tap(hasTestTag("atlas-ai-edit-service-rp-1-flux-kontext-dev"))
                compose.awaitThat("selected model reflected on chip", 10_000) {
                    compose.exists(hasText("FLUX Kontext dev"), useUnmergedTree = true)
                }

                // 2. GPU starting with elapsed seconds and Cancel button.
                compose.runOnIdle {
                    state = baseState.copy(
                        phase = AiEditPhase.Generating,
                        sending = false,
                        submitSent = true,
                        startingGpu = true
                    )
                    extras = AiEditExtras(services = runpodChoices, startingGpuSeconds = 12)
                }
                compose.awaitThat("Starting your GPU working label", 10_000) {
                    compose.exists(hasText("Starting your GPU… 12s"), useUnmergedTree = true)
                }
                compose.onNodeWithTag("atlas-ai-edit-cancel").assertIsDisplayed()
                compose.waitForIdle()
                saveUiEvidence("aie-runpod-gpu-starting-$theme.png")

                // 3. Running edit on GPU.
                compose.runOnIdle {
                    state = baseState.copy(
                        phase = AiEditPhase.Generating,
                        sending = false,
                        submitSent = true,
                        startingGpu = false
                    )
                    extras = AiEditExtras(services = runpodChoices)
                }
                compose.awaitThat("Running on RunPod label", 10_000) {
                    compose.exists(hasText("Editing with Your own GPU (RunPod)"), useUnmergedTree = true)
                }
                compose.onNodeWithTag("atlas-ai-edit-cancel").assertIsDisplayed()
                compose.waitForIdle()
                saveUiEvidence("aie-runpod-running-$theme.png")

                // 4. Failed with RunPod's own raw reason.
                val rawError = "RUNPOD_FAILED: CUDA out of memory loading qwen_image_edit_2511_bf16.safetensors"
                compose.runOnIdle {
                    state = baseState.copy(
                        phase = AiEditPhase.Failed,
                        issue = AiEditIssue.FAILED,
                        issueDetail = rawError
                    )
                }
                compose.awaitThat("Failed card with RunPod raw reason", 10_000) {
                    compose.exists(hasText(rawError), useUnmergedTree = true)
                }
                compose.waitForIdle()
                saveUiEvidence("aie-runpod-failed-$theme.png")
            }
        } finally {
            image.delete()
        }
    }
}
