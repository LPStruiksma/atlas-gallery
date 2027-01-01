package nl.atlas.gallery.featureaiedit.ui

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featureaiedit.engine.AiEditGate
import nl.atlas.gallery.featureaiedit.engine.AiEditIssue
import nl.atlas.gallery.featureaiedit.prompt.PromptImproveResult
import nl.atlas.gallery.featureaiedit.settings.AiEditSettingsScreen
import nl.atlas.gallery.featureaiedit.settings.KeyStatus
import nl.atlas.gallery.featureaiedit.settings.ProviderAuthType
import nl.atlas.gallery.featureaiedit.settings.ProviderCredentialVault
import nl.atlas.gallery.featureaiedit.settings.ProviderKind
import nl.atlas.gallery.featureaiedit.settings.ProviderProfile
import nl.atlas.gallery.featureaiedit.settings.ProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderSettingsStore
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #795: pictures of AI Edit and its services in the Editorial look. A stock photo; no service, no network. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AiEditLookJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    private var dark by mutableStateOf(false)
    private var font by mutableStateOf(1f)

    private fun shot(name: String) {
        compose.waitForIdle()
        val file = File("build/outputs/roborazzi/aie795-$name.png")
        file.delete()
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.exists())
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun scrollTap(tag: String) { compose.onNodeWithTag(tag).performScrollTo(); tap(tag) }

    @Composable private fun Frame(content: @Composable () -> Unit) = AtlasGalleryTheme(dark = dark) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground, content = content)
        }
    }

    private fun services(): Pair<ProviderSettingsStore, ProviderCredentialVault> {
        val app = RuntimeEnvironment.getApplication()
        val dir = folder.newFolder()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = dir
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("aie795-" + dir.name + name, mode)
        }
        return ProviderSettingsStore(context) to ProviderCredentialVault(context)
    }

    @Test fun theServicesPages() {
        val (empty, noKeys) = services()
        val (store, vault) = services()
        store.save(ProviderProfile("gemini-1", "Google Gemini", ProviderRegistry.GEMINI_PRESET.baseUrl!!,
            ProviderAuthType.CUSTOM_HEADER, "x-goog-api-key", ProviderKind.GEMINI, "gemini-3-pro-image", KeyStatus.WORKS))
        store.save(ProviderProfile("fal-1", "fal.ai", ProviderRegistry.FAL_PRESET.baseUrl!!,
            ProviderAuthType.KEY_SCHEME, "Authorization", ProviderKind.FAL, null, KeyStatus.NO_CHECK))
        store.save(ProviderProfile("runpod-1", "Your own GPU (RunPod)", "https://api.runpod.ai/v2/abc123def/",
            ProviderAuthType.BEARER, "Authorization", ProviderKind.RUNPOD,
            ProviderRegistry.RUNPOD_PRESET.models.last().id, KeyStatus.WORKS))
        store.setDefault("gemini-1")
        var filled by mutableStateOf(false)
        compose.setContent {
            Frame {
                if (filled) AiEditSettingsScreen({}, store, vault) else AiEditSettingsScreen({}, empty, noKeys)
            }
        }
        fun both(name: String) {
            dark = false; shot("$name-light")
            dark = true; shot("$name-dark")
            dark = false
        }
        both("services-empty")
        compose.runOnIdle { filled = true }
        both("services")
        font = 2f; shot("services-large"); font = 1f
        scrollTap("aie-what-is-sent"); shot("what-is-sent")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        if (exists("aie-consent-acknowledge")) tap("aie-consent-acknowledge")
        scrollTap("aie-add-service"); both("add")
        scrollTap("aie-preset-GEMINI"); both("key")
        font = 2f; shot("key-large"); font = 1f
        tap("aie-save"); shot("key-refused")
        tap("aie-back")
        scrollTap("aie-preset-ATLAS_PROTOCOL"); shot("custom")
        font = 2f; shot("custom-large"); font = 1f
        tap("aie-back"); tap("aie-back")
        scrollTap("aie-service-row-gemini-1"); both("service")
        font = 2f; shot("service-large"); font = 1f
        scrollTap("aie-change-key"); shot("change-key")
        tap("aie-back")
        scrollTap("aie-remove"); both("remove")
        compose.onNodeWithTag("aie-remove-confirm").performClick()
        compose.waitForIdle()
        scrollTap("aie-service-row-runpod-1"); shot("runpod")
        compose.onNodeWithTag("aie-runpod-save-workflow").performScrollTo(); shot("runpod-workflow")
    }

    /** The photo of a stock library, and the same photo warmer and brighter as what a service sent back. */
    private fun photos(): Pair<Uri, Uri> {
        val original = javaClass.getResourceAsStream("/trip-route/p1039.jpg")!!.use { BitmapFactory.decodeStream(it) }
        val edited = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
        Canvas(edited).drawBitmap(original, 0f, 0f, Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                1.25f, 0f, 0f, 0f, 24f, 0f, 1.05f, 0f, 0f, 8f, 0f, 0f, .8f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
        })
        fun write(bitmap: Bitmap, name: String) = folder.newFile(name).also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.let(Uri::fromFile)
        return write(original, "original.png") to write(edited, "edited.png")
    }

    @Test fun theEditorStaysBlackAndThePhotoLeads() {
        val (original, edited) = photos()
        fun result(id: String, parent: String?) = AiEditWorkingCandidate(id = id, fileName = "$id.png",
            parentId = parent, prompt = "Make the light warmer", providerId = "fal", model = "synthetic", modelVersion = "1")
        val composing = AiEditUiState(phase = AiEditPhase.Composing, prompt = "Make the light warmer",
            serviceName = "fal.ai", modelName = "Qwen Image Edit", providerId = "fal")
        val results = composing.copy(phase = AiEditPhase.Result, selectedId = "r2",
            candidates = listOf(result("r1", null), result("r2", "r1"), result("r3", null)))
        val base = AiEditExtras(services = listOf(AiEditServiceChoice("GEMINI", "Google Gemini", "Nano Banana 2"),
            AiEditServiceChoice("fal", "fal.ai", "Qwen Image Edit")), showHoldHint = false,
            costLine = "About $0.03 per edit with Qwen Image Edit. fal.ai pricing, checked 15 Nov 2026.",
            recentPrompts = listOf("Soften the shadows", "Remove the parked cars on the left side of the street and " +
                "keep the trees, the bicycles and the wet cobblestones exactly as they are", "Brighten the sky"))
        var state by mutableStateOf(composing)
        var extras by mutableStateOf(base)
        val viewer = AiEditViewerState()
        compose.setContent {
            Frame {
                AiEditScreenContent(state = state, extras = extras, originalUri = original,
                    selectedCandidateUri = if (state.candidates.isEmpty()) null else edited,
                    candidateUri = { if (it.id == "r1") original else edited }, actions = AiEditActions(), viewer = viewer)
            }
        }
        fun show(name: String, next: AiEditUiState, more: AiEditExtras = base) {
            compose.runOnIdle { state = next; extras = more }
            compose.waitUntil(10_000) { compose.waitForIdle(); viewer.settled }
            shot(name)
        }
        show("editor", composing.copy(prompt = ""))
        show("editor-no-service", AiEditUiState(phase = AiEditPhase.Composing), AiEditExtras())
        show("editor-working", composing.copy(phase = AiEditPhase.Generating, submitSent = true))
        show("editor-result", results)
        show("editor-declined", composing.copy(phase = AiEditPhase.Refused, issue = AiEditIssue.DECLINED_MAY_HAVE_CHARGED))
        show("editor-rate-limited", composing.copy(phase = AiEditPhase.Failed, issue = AiEditIssue.RATE_LIMITED))
        show("editor-cancelled", composing, base.copy(toast = "Cancelled. fal.ai may still charge for work already started."))
        show("editor-improved", composing, base.copy(improveEnabled = true, improveState = PromptImproveUi.Preview(
            "Make the light warmer", "Make the light warmer, as just before sunset, and keep every face and building as it is.")))
        show("editor-improve-failed", composing, base.copy(improveEnabled = true, improveState = PromptImproveUi.Error(
            "Make the light warmer", "HTTP 503: the model is overloaded")))
        show("editor-first-use", composing, base.copy(gate = AiEditGate.FIRST_USE))
        show("editor-charge-again", composing, base.copy(gate = AiEditGate.CHARGE_AGAIN))
        show("editor-saved", results.copy(phase = AiEditPhase.Saved), base.copy(canUndo = true))
        font = 2f
        show("editor-large", composing)
        show("editor-result-large", results)
        font = 1f
        show("editor-service", composing)
        tap("atlas-ai-edit-provider"); shot("editor-service-choice")
        compose.onNodeWithTag("atlas-ai-edit-service-fal").performClick()
        compose.waitForIdle()
        tap("atlas-ai-edit-recent"); shot("prompts-light")
        dark = true; shot("prompts-dark"); dark = false
        font = 2f; shot("prompts-large"); font = 1f
    }

    /** Off is the way back to one's own words; unlike "Use mine" it sends no edit. */
    @Test fun afterAFailedRewriteTheSwitchGoesOffAndNothingIsSent() {
        val vm = AiEditViewModel(SavedStateHandle())
        val words = "Make the light warmer"
        vm.stagePromptImprovementForTest(words, PromptImproveResult.Failed("HTTP 503"))
        var sent = 0
        var busy by mutableStateOf<PromptImproveUi?>(PromptImproveUi.Working)
        val photo = photos().first
        compose.setContent {
            Frame {
                AiEditScreenContent(state = vm.ui, originalUri = photo, selectedCandidateUri = null,
                    candidateUri = { null },
                    extras = AiEditExtras(services = listOf(AiEditServiceChoice("GEMINI", "Google Gemini", "Nano Banana 2")),
                        showHoldHint = false, improveEnabled = vm.improveEnabled, improveState = busy ?: vm.improveState),
                    actions = AiEditActions(onImproveToggle = vm::togglePromptImprovement, onUseMine = { sent++ },
                        onGenerate = { sent++ }, onPromptChanged = vm::promptChanged), viewer = remember { AiEditViewerState() })
            }
        }
        compose.onNodeWithTag("atlas-ai-edit-improve-switch").assertIsOn()
        compose.runOnIdle { busy = null }
        compose.onNodeWithTag("atlas-ai-edit-improve-error").assertExists()
        compose.onNodeWithTag("atlas-ai-edit-improve-switch").assertIsOn()
        tap("atlas-ai-edit-improve-switch")
        compose.onNodeWithTag("atlas-ai-edit-improve-switch").assertIsOff()
        assertTrue(!exists("atlas-ai-edit-improve-error") && !exists("atlas-ai-edit-use-mine"))
        compose.onNodeWithTag("atlas-ai-edit-prompt").assertTextContains(words)
        assertEquals(0, sent)
    }
}
