package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureidentity.install.InstallFailure
import nl.atlas.gallery.featureidentity.install.InstallState
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * ONE-4 (#1213): Settings and its Swap person page on the phone's own screen, in both themes at
 * 100% and 200% text. Nothing is cut, and every button can be reached. Synthetic states only.
 */
@RunWith(AndroidJUnit4::class)
class SettingsStatesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val state = AtlasSettingsState()
    private val calls = mutableListOf<String>()
    private var dark by mutableStateOf(false)
    private var font by mutableStateOf(1f)
    private var swap by mutableStateOf<InstallState>(InstallState.NotInstalled)

    private fun show() = compose.setContent {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, font)) {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        AtlasSettingsScreen(
                            scan = FaceDiscoveryUiState(FaceDiscoveryPhase.FAILED,
                                errorMessage = "The on-device face model could not be loaded. No photo was changed."),
                            onPauseScan = { calls += "pause" }, onResumeScan = { calls += "resume" },
                            onStartScan = { calls += "start" }, visualIndexOn = true,
                            visualStatus = VisualIndexStatus(true, true, 11_020, 12_305),
                            versionName = "synthetic", onVisualIndex = {}, onDiagnostics = {},
                            scanHasSavedOptIn = true, state = state,
                            photoAccess = "All photos and videos", onLibraryInsights = {}, onHidden = {},
                            swapPerson = SwapPersonSetup(swap, 590_000_000L,
                                { calls += "download" }, { calls += "cancel" }),
                            searchHistoryOn = true, onScanNow = {})
                    }
                }
            }
        }
    }

    private fun inEveryLook(body: (String) -> Unit) {
        for (isDark in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { dark = isDark; font = scale }
            compose.waitForIdle()
            body((if (isDark) "dark" else "light") + "-font" + (scale * 100).toInt())
        }
    }

    private fun shot(name: String, look: String) {
        compose.waitForIdle()
        val cut = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.singleOrNull()?.takeIf { layout ->
                    layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized)
                }?.layoutInput?.text?.text
            }
        assertEquals("cut on $name, $look", emptyList<String>(), cut)
        saveUiEvidence("settings-1213-$name-$look.png")
    }

    @Test fun settingsFromTopToEnd() {
        show()
        inEveryLook { look ->
            compose.runOnIdle { state.reset() }
            shot("top", look)
            calls.clear()
            compose.onNodeWithTag("atlas-settings-face-scanning").performScrollTo().performClick()
            compose.runOnIdle { assertEquals("a failed scan can be tried again", listOf("start"), calls) }
            compose.onNodeWithTag("atlas-settings-help").performScrollTo().assertIsDisplayed()
            shot("end", look)
        }
    }

    @Test fun everyStateOfSwapPerson() {
        show()
        compose.runOnIdle { state.open(SettingsPlace.SWAP_PERSON) }
        inEveryLook { look ->
            for ((name, at, button) in listOf(
                Triple("swap-none", InstallState.NotInstalled, "download"),
                Triple("swap-downloading", InstallState.Downloading(120_000_000L, 590_000_000L), "cancel"),
                Triple("swap-checking", InstallState.Verifying, "cancel"),
                Triple("swap-failed", InstallState.Failed(InstallFailure.NO_NETWORK), "download"),
                Triple("swap-ready", InstallState.Installed, null))) {
                compose.runOnIdle { swap = at; calls.clear() }
                shot(name, look)
                if (button == null) compose.onNodeWithTag("atlas-settings-swap-state").assertIsDisplayed()
                else {
                    compose.onNodeWithTag("atlas-settings-swap-$button").performScrollTo().performClick()
                    compose.runOnIdle { assertEquals("$name, $look", listOf(button), calls) }
                }
            }
        }
    }
}
