package nl.atlas.gallery.featuresearch.face

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import nl.atlas.gallery.testkit.tap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #64: render the recoverable out-of-memory state on the real Compose results
 * screen. This verifies the visible UI rather than only the session state.
 */
@RunWith(AndroidJUnit4::class)
class FaceSearchUnavailableScreenTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun outOfMemoryShowsRecoveryMessageAndCloseWorks() {
        var closes = 0
        compose.setContent {
            FaceSearchResultsScreen(
                state = FaceSearchState.Unavailable,
                onOpen = { _, _ -> error("Unavailable must not expose results") },
                onOpenAlbum = { _, _ -> error("Unavailable must not expose an album") },
                onOpenPeople = { error("Unavailable must not offer People navigation") },
                onBack = { closes++ }
            )
        }

        compose.onNodeWithTag("atlas-face-results-unavailable").assertExists()
        compose.onNodeWithText("Search unavailable, try again.").assertExists()
        compose.onNodeWithText(
            "This device ran out of memory preparing face search. No photo was changed."
        ).assertExists()
        compose.onNodeWithTag("atlas-face-results-grid").assertDoesNotExist()
        compose.waitForIdle()
        saveUiEvidence("face-search-unavailable.png")
        compose.onNodeWithText("Close").assertExists().performClick()
        compose.runOnIdle { assertEquals(1, closes) }
    }

    @Test fun copyJ1VersionMismatchExplainsRescanWithoutPromisingItIsRunning() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var peopleOpens = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    Surface(Modifier.fillMaxSize()) {
                        FaceSearchResultsScreen(
                            state = FaceSearchState.VersionMismatch,
                            onOpen = { _, _ -> error("No results in this state") },
                            onOpenAlbum = { _, _ -> error("No album in this state") },
                            onOpenPeople = { peopleOpens++ },
                            onBack = {}
                        )
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { dark = theme; fontScale = scale }
                val suffix = "${if (theme) "dark" else "light"}-${(scale * 100).toInt()}"
                compose.onNodeWithTag("atlas-face-results-version-mismatch").assertIsDisplayed()
                compose.onNodeWithText("Your photos need to be scanned again.").assertIsDisplayed()
                compose.onNodeWithText("Go to People to check face discovery, then search again.").assertIsDisplayed()
                compose.onNodeWithText("Go to People").assertIsDisplayed()
                compose.onNodeWithTag("atlas-face-results-grid").assertDoesNotExist()
                compose.waitForIdle()
                saveUiEvidence("copy-j1-face-rescan-$suffix.png")
            }
        }
        compose.tap(hasText("Go to People")) { peopleOpens == 1 }
        compose.runOnIdle { assertEquals(1, peopleOpens) }
    }

}
