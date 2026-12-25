package nl.atlas.gallery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AtlasDiagnosticsSettingsAndroidTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun explicitExportPreviewsCopiesAndSharesOnlyPreparedText() {
        val modelA = SiglipModel.MODEL_VERSION
        val modelB = "siglip2_so400m_384.int8:abcdef123456"
        val report = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(
            version = "0.40.2", images = 42, videos = 2,
            photoAccess = "FULL",
            peoplePhase = "SCANNING", peopleEligible = 50, peopleProcessed = 12,
            swapTimings = mapOf(
                "swap_people_ms" to PerformanceAggregates.Summary(2, 45.0, 60.0, 60.0, 60.0),
                "swap_refs_ms" to PerformanceAggregates.Summary(2, 850.0, 1100.0, 1100.0, 1100.0)
            ),
            visualOptIn = true, visualDone = 24, visualTotal = 42, visualSkipped = 1,
            visualModelPresent = true, visualModelVerified = true,
            visualThroughput = listOf(
                VisualModelThroughput(modelA, indexedItems = 12L, elapsedMs = 6_000L, measuredBatches = 2),
                VisualModelThroughput(modelB, indexedItems = 0L, elapsedMs = 0L, measuredBatches = 0, interruptedBatches = 1)
            )
        ))
        assertTrue(report.startsWith("ATLAS diagnostics v2 (aggregate-only)\n"))
        assertTrue(report.contains("Visual indexing throughput ($modelA): 120.0 items/min"))
        assertTrue(report.contains("Visual indexing throughput ($modelB): unmeasured (1 interrupted)"))
        assertTrue(report.contains("Swap person swap_people_ms: p50 45 · p90 60 · max 60 · 2 samples"))
        assertTrue(report.contains("Swap person swap_target_ms: no samples (phase not reached)"))
        var copied = ""
        var shared = ""
        compose.setContent {
            AtlasEvidenceHarness {
                AtlasSettingsScreen(
                    scanPhase = null, onPauseScan = null, onResumeScan = null,
                    visualIndexOn = true, showPhotoDetails = false,
                    versionName = "0.40.2", onVisualIndex = {}, onPeopleNumbers = {},
                    onPhotoDetails = {}, onImportV4 = {}, onLinkV4 = {},
                    onDiagnostics = {}, onReadDiagnostics = { report },
                    onCopyDiagnostics = { copied = it }, onShareDiagnostics = { shared = it }
                )
            }
        }
        compose.onNodeWithTag("atlas-settings-advanced").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-settings-export-diagnostics").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-settings-export-diagnostics-text").assertExists()
        // The capture must show the prepared preview and its actions, not just the row.
        compose.onNodeWithTag("atlas-settings-export-diagnostics-share").performScrollTo()
        compose.onNodeWithTag("atlas-settings-export-diagnostics-text")
            .assertIsDisplayed()
            .assertTextEquals(report)
        compose.waitForIdle()
        saveUiEvidence("settings-45-export-diagnostics.png")
        compose.onNodeWithTag("atlas-settings-export-diagnostics-copy").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-settings-export-diagnostics-share").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(report, copied)
            assertEquals(report, shared)
        }
    }
}
