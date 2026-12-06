package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BENCH-PHONE-0: the "Run speed test" row in Settings → Advanced: idle, running
 * (step text, progress, Cancel) and done (report, Copy result), light and dark,
 * at Galaxy S24+ size. The runner is a fake that the test releases by hand; the
 * report text is synthetic. Renders are declared in scripts/ui-evidence.d/1533-speed-test.txt.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTestSettingsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun idleRunningDoneAndCopy() {
        var dark by mutableStateOf(false)
        var release = CompletableDeferred<Unit>()
        var copied: String? = null
        val report = SpeedTestReport.format(
            listOf("App" to "0.14.0", "Device" to "synthetic", "Library" to "1200 photos, 40 videos", "Rounds" to "5"),
            SpeedTestSteps.labels.entries.mapIndexed { i, (id, label) ->
                SpeedTestReport.Result(id, label, listOf(100.0 + i, 120.0 + i, 90.0 + i), items = 10 * i)
            }, cancelled = false, totalMs = 64_000.0)
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
                    Box(Modifier.padding(padding)) {
                        AtlasSettingsScreen(
                            scanPhase = null, onPauseScan = null, onResumeScan = null,
                            visualIndexOn = null, showPhotoDetails = false, versionName = "test",
                            onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {},
                            onImportV4 = {}, onLinkV4 = {}, onDiagnostics = {},
                            onRunSpeedTest = { progress, _ ->
                                progress(5, 10, SpeedTestSteps.labels.getValue(SpeedTestSteps.PEOPLE_STATUS))
                                release.await()
                                report
                            },
                            onCopySpeedTest = { copied = it }
                        )
                    }
                }
            }
        }
        listOf(false, true).forEach { isDark ->
            val theme = if (isDark) "dark" else "light"
            compose.runOnIdle { dark = isDark; release = CompletableDeferred() }
            shown("atlas-settings-speed-test")
            compose.onNodeWithTag("atlas-settings-speed-test").performScrollTo()
            compose.waitForIdle()
            saveUiEvidence("speed-test-idle-$theme.png")
            compose.onNodeWithTag("atlas-settings-speed-test").performClick()
            shown("atlas-settings-speed-test-cancel")
            compose.waitForIdle()
            saveUiEvidence("speed-test-running-$theme.png")
            compose.runOnIdle { release.complete(Unit) }
            shown("atlas-settings-speed-test-copy")
            compose.onNodeWithTag("atlas-settings-speed-test-copy").performScrollTo()
            compose.waitForIdle()
            saveUiEvidence("speed-test-done-$theme.png")
            compose.onNodeWithTag("atlas-settings-speed-test-copy").performClick()
            compose.runOnIdle { assertEquals(report, copied) }
        }
    }

    private fun shown(tag: String) =
        compose.awaitThat("$tag shown") { compose.exists(hasTestTag(tag), useUnmergedTree = true) }
}
