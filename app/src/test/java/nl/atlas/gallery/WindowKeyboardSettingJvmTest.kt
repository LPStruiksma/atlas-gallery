package nl.atlas.gallery

import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import nl.atlas.gallery.featureaiedit.ui.AiEditActions
import nl.atlas.gallery.featureaiedit.ui.AiEditExtras
import nl.atlas.gallery.featureaiedit.ui.AiEditPhase
import nl.atlas.gallery.featureaiedit.ui.AiEditScreenContent
import nl.atlas.gallery.featureaiedit.ui.AiEditUiState
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.ui.panels.DecoratePanel
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.keyboardModeInForce
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2303: three screens let the window resize for the keyboard. Once they have gone, a keyboard does to
 * the window what it did before. The window asks for nothing at first, as MainActivity's does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class WindowKeyboardSettingJvmTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakePeople()).around(compose)

    private fun mode() = compose.runOnIdle { compose.activity.keyboardModeInForce() }

    private fun givesTheSettingBack(screen: @Composable () -> Unit) {
        var open by mutableStateOf(false)
        compose.setContent { AtlasGalleryTheme { if (open) screen() } }
        assertEquals("asked for", 0, compose.runOnIdle { compose.activity.window.attributes.softInputMode })
        assertEquals("Android's own choice", WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN, mode())
        // Twice: the second time the setting that comes back is the one from the first.
        repeat(2) {
            compose.runOnIdle { open = true }
            assertEquals("while open", WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, mode())
            compose.runOnIdle { open = false }
            assertEquals("closed again", WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN, mode())
        }
    }

    @Test fun afterAiEdit() = givesTheSettingBack {
        AiEditScreenContent(state = AiEditUiState(phase = AiEditPhase.Composing), extras = AiEditExtras(emptyList()),
            originalUri = Uri.parse("file:///synthetic/none.png"), selectedCandidateUri = null,
            candidateUri = { null }, actions = AiEditActions())
    }

    @Test fun afterDecorate() = givesTheSettingBack {
        DecoratePanel(history = EditHistory.start(EditRecipe(400, 300)), onEdit = {})
    }

    @Test fun afterThePeopleReview() = givesTheSettingBack {
        PeopleReviewRoute(PeopleDiscoveryHost.forApp(RuntimeEnvironment.getApplication()), "gallery-1", onClose = {})
    }
}
