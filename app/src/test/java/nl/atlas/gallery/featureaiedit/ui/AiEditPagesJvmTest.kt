package nl.atlas.gallery.featureaiedit.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import nl.atlas.gallery.AtlasSettingsScreen
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.JvmScreenshotPair
import nl.atlas.gallery.featureaiedit.settings.AiEditSettingsPage
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-14B (#1899): the Prompts page and the AI Edit settings page are pages over what opened them.
 * Synthetic prompts, no photo, provider or network.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AiEditPagesJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun candidate(id: String, parent: String?) = AiEditWorkingCandidate(id = id, fileName = "$id.png",
        parentId = parent, prompt = "Brighten the sky", providerId = "fal", model = "synthetic", modelVersion = "1")

    private val composing = AiEditUiState(phase = AiEditPhase.Composing, prompt = "Make it dusk",
        serviceName = "fal.ai", modelName = "Qwen Image Edit", providerId = "fal")
    private val threeSteps = composing.copy(phase = AiEditPhase.Result, selectedId = "r3", branchParentId = "r3",
        candidates = listOf(candidate("r1", null), candidate("r2", "r1"), candidate("r3", "r2")))
    private val prompts = listOf("Soften the shadows",
        "Remove the parked cars on the left side of the street and keep the trees, the bicycles and the wet " +
            "cobblestones exactly as they are, with the same evening light",
        "Brighten the sky")

    private val suggestions = listOf("Remove object", "Clean background", "Fix lighting", "Change sky", "Restore photo")

    private var state by mutableStateOf(composing)
    private var recent by mutableStateOf(prompts)
    private val calls = mutableListOf<String>()

    @Composable
    private fun Editor(dark: Boolean = true, scale: Float = 1f, covered: Boolean = false) = AtlasGalleryTheme(dark = dark) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            AiEditScreenContent(state = state,
                extras = AiEditExtras(services = listOf(AiEditServiceChoice("fal", "fal.ai", "Qwen Image Edit")),
                    showHoldHint = false, recentPrompts = recent),
                originalUri = Uri.parse("file:///synthetic/none.png"), selectedCandidateUri = null,
                candidateUri = { null }, covered = covered,
                actions = AiEditActions(
                    onBack = { calls += "leave" },
                    onPromptChanged = { state = state.copy(prompt = it); calls += "prompt" },
                    onStartOver = { calls += "original" },
                    onSelectCandidate = { calls += it },
                    onClearHistory = { recent = emptyList(); calls += "clear" }))
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.activityRule.scenario.onActivity { it.setContent(content = content) }
        compose.waitForIdle()
    }

    private fun shows(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun turningThePhoneKeepsThePromptsPageAndBackReturnsToTheSamePrompt() {
        // One lambda for both activities: saved state is found again by its place in the composition.
        val editor: @Composable () -> Unit = { Editor() }
        show(editor)
        tap("atlas-ai-edit-recent")
        assertTrue(shows("atlas-ai-edit-history-sheet"))
        compose.onNodeWithTag("atlas-header-secondary").assertTextContains("3 recent")

        compose.activityRule.scenario.recreate()
        show(editor)
        assertTrue("the page is still open after a rotation", shows("atlas-ai-edit-history-sheet"))

        systemBack()
        assertTrue("Back closes the page", !shows("atlas-ai-edit-history-sheet"))
        compose.onNodeWithTag("atlas-ai-edit-prompt").assertTextContains("Make it dusk")
        assertEquals("Back does not leave the editor", emptyList<String>(), calls)
    }

    @Test fun everyChoiceGoesBackToTheEditor() {
        state = threeSteps
        show { Editor() }
        tap("atlas-ai-edit-history")
        compose.onNodeWithTag("atlas-ai-edit-lineage-sheet").assertIsDisplayed()
        compose.onNodeWithTag("atlas-ai-edit-history-r3").assertTextContains("Shown")
        tap("atlas-ai-edit-history-r2")
        assertEquals("r2", calls.last())
        assertTrue(!shows("atlas-ai-edit-history-sheet"))
        tap("atlas-ai-edit-history")
        tap("atlas-ai-edit-history-original")
        assertEquals("original", calls.last())

        compose.runOnIdle { state = threeSteps.copy(phase = AiEditPhase.Composing) }
        compose.onNodeWithTag("atlas-ai-edit-suggestions")
            .performScrollToNode(hasTestTag("atlas-ai-edit-more-suggestions"))
        tap("atlas-ai-edit-more-suggestions")
        tap("atlas-ai-edit-suggestion-sheet-3")
        compose.runOnIdle { assertEquals("Change sky", state.prompt) }
        tap("atlas-ai-edit-recent")
        compose.onNodeWithTag("atlas-ai-edit-prompts-list").performScrollToNode(hasTestTag("atlas-ai-edit-recent-0"))
        tap("atlas-ai-edit-recent-0")
        compose.runOnIdle { assertEquals("Soften the shadows", state.prompt) }
        assertTrue(!shows("atlas-ai-edit-history-sheet"))
    }

    @Test fun clearHistoryAsksFirstAndStaysOnThePage() {
        show { Editor() }
        tap("atlas-ai-edit-recent")
        tap("atlas-ai-edit-clear-history")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("atlas-ai-edit-recent-0").assertExists()
        assertEquals("Cancel clears nothing", emptyList<String>(), calls)
        tap("atlas-ai-edit-clear-history")
        tap("atlas-ai-edit-clear-confirm")
        assertEquals(listOf("clear"), calls)
        compose.onNodeWithText("No recent prompts").assertExists()
        compose.onNodeWithTag("atlas-ai-edit-clear-history").assertIsNotEnabled()
    }

    /** A page in the editor's own window: the keyboard must not stay up over it. */
    @Test fun aPageOverTheEditorTakesTheFocusFromThePrompt() {
        val settings = mutableStateOf(false)
        show { Editor(covered = settings.value) }
        val prompt = compose.onNodeWithTag("atlas-ai-edit-prompt")
        tap("atlas-ai-edit-prompt")
        prompt.assertIsFocused()
        tap("atlas-ai-edit-recent")
        prompt.assertIsNotFocused()
        systemBack()
        tap("atlas-ai-edit-prompt")
        prompt.assertIsFocused()
        compose.runOnIdle { settings.value = true }
        compose.waitForIdle()
        prompt.assertIsNotFocused()
    }

    /** The editor is black in the light theme too; the light page over it needs dark bar icons. */
    @Test fun barIconsFollowThePageOnTop() {
        fun darkIcons() = compose.runOnIdle {
            WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView)
                .isAppearanceLightStatusBars
        }
        show { Editor(dark = false) }
        assertEquals("editor", false, darkIcons())
        tap("atlas-ai-edit-recent")
        assertEquals("light Prompts page", true, darkIcons())
        systemBack()
        assertEquals("editor again", false, darkIcons())
    }

    @Test fun aiEditSettingsReplaceSettingsAndBackReturnsToTheSamePlace() {
        val open = mutableStateOf(false)
        val bars = PaddingValues(top = 24.dp, bottom = 48.dp)
        show {
            AtlasGalleryTheme(dark = true) {
                Box(Modifier.fillMaxSize().padding(bars)) {
                    AtlasSettingsScreen(scanPhase = null, onPauseScan = null, onResumeScan = null,
                        visualIndexOn = null, showPhotoDetails = false, versionName = "0.0.0-jvm",
                        onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {}, onImportV4 = {},
                        onLinkV4 = {}, onDiagnostics = {}, changelog = null, aiEditOpen = open, hostPadding = bars)
                }
            }
        }
        val row = compose.onNodeWithTag("atlas-settings-ai-edit-open").performScrollTo()
        val before = row.fetchSemanticsNode().boundsInRoot
        row.performClick()
        assertTrue(shows("aie-settings-screen"))
        assertTrue("Settings itself is gone", !shows("atlas-settings-screen"))
        assertTrue("the host knows, and hides its own header", open.value)
        tap("aie-back")
        assertTrue(!shows("aie-settings-screen") && !open.value)
        assertEquals(before, compose.onNodeWithTag("atlas-settings-ai-edit-open").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun rendersThePagesLightAndDarkAtNormalAndLargeText() {
        val shots = mutableListOf<JvmScreenshotPair>()
        fun page(name: String, scale: Float = 1f, trailOf: AiEditUiState = composing, list: List<String> = prompts,
                 height: Int? = null) {
            shots += jvmScreenshot("one14b-prompts-$name") {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Box(Modifier.fillMaxSize()) { Box(if (height == null) Modifier.fillMaxSize()
                        else Modifier.fillMaxWidth().height(height.dp)) {
                        AiEditPromptsPage(
                            trail = AiEditLineage.trail(trailOf.candidates, trailOf.selectedId)
                                .takeIf { trailOf.candidates.isNotEmpty() },
                            suggestions = suggestions, recentPrompts = list,
                            startAtSuggestions = false, onBack = {}, onSelectStep = {}, onSelectPrompt = {}, onClear = {})
                    } }
                }
            }
        }
        page("empty", list = emptyList())
        page("populated", trailOf = threeSteps)
        page("broken", trailOf = threeSteps.copy(candidates = threeSteps.candidates.drop(1)))
        page("large-text", scale = 2f, trailOf = threeSteps)
        page("short", trailOf = threeSteps, height = 360)
        for (scale in listOf(1f, 2f)) shots += jvmScreenshot("one14b-settings-${(scale * 100).toInt()}") {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AiEditSettingsPage(onClose = {})
            }
        }
        shots.forEach { assertTrue("${it.light} ${it.dark}", it.light.exists() && it.dark.exists()) }
    }
}
