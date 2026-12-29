package nl.atlas.gallery

import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.BatchCounts
import nl.atlas.gallery.featureorganization.BatchOperationPanel
import nl.atlas.gallery.featureorganization.BatchOutcome
import nl.atlas.gallery.featureorganization.BatchPhase
import nl.atlas.gallery.featureorganization.BatchProgress
import nl.atlas.gallery.featureorganization.BatchRoundAction
import nl.atlas.gallery.featureorganization.BatchShareLimit
import nl.atlas.gallery.featureorganization.BatchStop
import nl.atlas.gallery.featureorganization.SamsungSelectionBottomBar
import nl.atlas.gallery.featureorganization.SelectionMoreAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.batchOutcomeText
import nl.atlas.gallery.featureorganization.batchShareLimitText
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LargeSelectionLightStatesTest : LargeSelectionStates(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class LargeSelectionDark200StatesTest : LargeSelectionStates(dark = true, fontScale = 2f)

/** States the real library cannot be asked for: a round in progress, no answer from MediaStore, a checked retry. */
abstract class LargeSelectionStates(private val dark: Boolean, fontScale: Float) {
    private val look = if (dark) "dark200" else "light"
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    @Test fun progressProviderFailureAndRetry() {
        var progress by mutableStateOf<BatchProgress?>(progress(2_000, BatchPhase.CONSENT))
        var unchecked by mutableStateOf<BatchOutcome?>(null)
        var cancelled = 0
        var checked = 0
        val messages = SelectionResultMessages()
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = {
                        val now = progress
                        if (now == null) SelectionResultSnackbarHost(messages)
                        else BatchOperationPanel(now, unchecked, onCancel = { cancelled++ },
                            onCheck = { checked++ }, onClose = {})
                    },
                    bottomBar = {
                        SamsungSelectionBottomBar(count = 5_400, enabled = progress == null, allFavourite = false,
                            onShare = {}, onTrash = {}, onFavourite = {},
                            moreActions = listOf(SelectionMoreAction("Copy to folder",
                                "atlas-selection-copy-to-album") {}),
                            shareLimit = batchShareLimitText(BatchShareLimit.COUNT))
                    }
                ) { insets -> Box(Modifier.fillMaxSize()) { insets.calculateTopPadding() } }
            }
        }

        // Between two of Android's confirmations.
        compose.waitForNode(hasTestTag("atlas-batch-count") and hasText("2,000 of 5,400 moved to Trash"))
        compose.waitForNode(hasTestTag("atlas-batch-detail") and hasText("Round 2 of 3 pending"))
        compose.onNodeWithTag("atlas-batch-cancel").assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("limit1-progress-$look.png")
        compose.tap(hasTestTag("atlas-batch-cancel")) { cancelled == 1 }

        // MediaStore stopped answering: the real reason, and no way to change anything yet.
        val unreadable = outcome(confirmed = 2_000, unknown = 2_000, rechecked = false, stop = BatchStop(
            "Reading the result back failed: java.lang.IllegalStateException: MediaStore returned " +
                "no cursor for 500 selected items", byUser = false))
        compose.runOnIdle { unchecked = unreadable }
        compose.waitForNode(hasText("2,000 outcome not verified."), useUnmergedTree = true)
        compose.onNodeWithTag("atlas-batch-check").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("atlas-batch-close").assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("limit1-provider-failure-$look.png")
        compose.tap(hasTestTag("atlas-batch-check")) { checked == 1 }

        // Read again: only the verified rest is offered for a retry.
        val retry = batchOutcomeText(outcome(confirmed = 2_000, unknown = 0, rechecked = true, stop = null))
        compose.runOnIdle { progress = null; messages.show(retry) }
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and
            hasText("3,400 verified unchanged.", substring = true))
        compose.onNodeWithTag("atlas-selection-trash").assertIsEnabled()
        compose.waitForIdle()
        saveUiEvidence("limit1-retry-$look.png")
    }

    private fun progress(confirmed: Int, phase: BatchPhase) = BatchProgress(1L, BatchRoundAction.TRASH, null, null,
        BatchCounts(confirmed, 0, 0, 0, 0, TOTAL - confirmed), round = 2, rounds = 3, phase = phase, stop = null)

    private fun outcome(confirmed: Int, unknown: Int, rechecked: Boolean, stop: BatchStop?) = BatchOutcome(
        1L, BatchRoundAction.TRASH, null, null,
        BatchCounts(confirmed, 0, 0, 0, unknown, TOTAL - confirmed - unknown),
        confirmed = List(confirmed) { "done$it" }, remaining = List(TOTAL - confirmed) { "left$it" },
        verified = rechecked, stop = stop, failure = null, reasons = emptyMap(), rechecked = rechecked)

    private companion object {
        const val TOTAL = 5_400
    }
}
