package nl.atlas.gallery.featureaiedit.ui

import androidx.lifecycle.SavedStateHandle
import nl.atlas.gallery.featureaiedit.prompt.PromptImproveResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real ViewModel's choice handlers, not a fake implementation of PromptImprover. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PromptImproveDecisionTest {
    private val original = "Remove the red sign; keep the bridge"
    private val rewritten = "Remove the red sign while retaining the bridge and matching the existing light."

    private fun preview() = AiEditViewModel(SavedStateHandle()).apply {
        stagePromptImprovementForTest(original, PromptImproveResult.Rewritten(rewritten))
    }

    @Test fun useCopiesTheApprovedPromptAndDoesNotRunBeforeProviderSetup() {
        val vm = preview()
        assertTrue(vm.improveState is PromptImproveUi.Preview)
        vm.useImprovedPrompt()
        assertEquals(rewritten, vm.ui.prompt)
        assertEquals(PromptImproveUi.Idle, vm.improveState)
        assertFalse(vm.ui.phase == AiEditPhase.Generating)
        // The normal Generate gate is still independent of the text rewrite.
        vm.requestGenerate()
        assertFalse(vm.ui.phase == AiEditPhase.Generating)
    }

    @Test fun editCopiesSuggestionButDoesNotGenerateAndCanBeRevised() {
        val vm = preview()
        vm.editImprovedPrompt()
        assertEquals(rewritten, vm.ui.prompt)
        assertEquals(PromptImproveUi.Idle, vm.improveState)
        vm.promptChanged("$rewritten Keep the original framing.")
        assertEquals("$rewritten Keep the original framing.", vm.ui.prompt)
        assertFalse(vm.ui.phase == AiEditPhase.Generating)
    }

    @Test fun useMineRestoresOriginalWithoutSilentlySubmitting() {
        val vm = preview()
        vm.useOriginalPrompt()
        assertEquals(original, vm.ui.prompt)
        assertEquals(PromptImproveUi.Idle, vm.improveState)
        assertFalse(vm.ui.phase == AiEditPhase.Generating)
    }

    @Test fun refusalKeepsRawReasonAndUseMineRestoresOriginal() {
        val reason = "GEMINI_PROMPT_BLOCKED: SAFETY"
        val vm = AiEditViewModel(SavedStateHandle()).apply {
            stagePromptImprovementForTest(original, PromptImproveResult.Failed(reason))
        }
        assertEquals(reason, (vm.improveState as PromptImproveUi.Error).rawReason)
        vm.useOriginalPrompt()
        assertEquals(original, vm.ui.prompt)
        assertEquals(PromptImproveUi.Idle, vm.improveState)
        assertFalse(vm.ui.phase == AiEditPhase.Generating)
    }
}
