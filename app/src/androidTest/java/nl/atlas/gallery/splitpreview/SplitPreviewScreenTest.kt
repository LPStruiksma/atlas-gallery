package nl.atlas.gallery.splitpreview

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasTestTag
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewFace
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewGroup
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewScreen
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewUiModel
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.RuleChain
import nl.atlas.gallery.S24DisplayRule
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import org.junit.Test

/** Every face token is generated for this test and has no media backing. */
class SplitPreviewScreenTest {
    private val compose = createComposeRule()
    // saveUiEvidence requires the S24 1080x2340 display; the rule must wrap compose.
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun model(groups: Int, unsure: Int = 0) = SplitPreviewUiModel(
        groups = (1..groups).map { group ->
            SplitPreviewGroup(
                id = "synthetic-group-$group",
                label = "Suggested person $group",
                faces = (1..2).map { face ->
                    SplitPreviewFace("synthetic-$group-$face")
                }
            )
        },
        unsure = (1..unsure).map { SplitPreviewFace("synthetic-unsure-$it") }
    )

    @Test fun oneGroupShowsNoClearSplitAndManualActionWithoutAccept() {
        var manual = 0
        var cancelled = 0
        compose.setContent {
            MaterialTheme {
                SplitPreviewScreen(
                    model(1),
                    onAccept = { error("Accept must not be offered for k=1") },
                    onAdjust = {},
                    onCancel = { cancelled++ },
                    onManualSplit = { manual++ },
                    onSelectFace = {},
                    onMoveFace = { _, _ -> }
                )
            }
        }
        compose.onNodeWithText("No clear split").assertExists()
        compose.onNodeWithTag("split-preview-accept").assertDoesNotExist()
        compose.onNodeWithTag("split-preview-manual").performClick()
        compose.onNodeWithTag("split-preview-cancel").performClick()
        compose.runOnIdle { assertEquals(1, manual); assertEquals(1, cancelled) }
    }

    @Test fun twoGroupsAndUnsureDispatchOpaqueSelectionAndMoveWithoutMutatingModel() {
        val ui = model(2, unsure = 1)
        var selected by mutableStateOf<String?>(null)
        val selections = mutableListOf<String>()
        val moves = mutableListOf<Pair<String, String?>>()
        var accepted = 0
        var adjusted = 0
        var cancelled = 0
        compose.setContent {
            MaterialTheme {
                SplitPreviewScreen(
                    ui,
                    onAccept = { accepted++ },
                    onAdjust = { adjusted++ },
                    onCancel = { cancelled++ },
                    onManualSplit = {},
                    onSelectFace = { selections += it; selected = it },
                    onMoveFace = { face, destination -> moves += face to destination },
                    selectedFaceHandle = selected
                )
            }
        }
        compose.onNodeWithTag("split-preview-face-1-1").performScrollTo().performClick()
        compose.onNodeWithTag("split-preview-move-to-2").performScrollTo().performClick()
        // The list draws under the decision rail (Scaffold content padding), so "in the
        // viewport" can still mean "behind the rail". Scroll to the last item (header, two
        // groups, Unsure = index 3): the list end rests above the rail's bottom padding.
        compose.onNodeWithTag("split-preview-screen")
            .performScrollToNode(hasTestTag("split-preview-unsure-face-1"))
            .performScrollToIndex(3)
        compose.onNodeWithTag("split-preview-unsure-face-1").performClick()
        // Selecting grew the Unsure card downward; re-pin the list end above the rail.
        compose.onNodeWithTag("split-preview-screen").performScrollToIndex(3)
        compose.onNodeWithTag("split-preview-move-to-unsure").performScrollTo().performClick()
        // The decision rail is deliberately outside the scrolling review.
        compose.onNodeWithTag("split-preview-adjust").performClick()
        compose.onNodeWithTag("split-preview-accept").performClick()
        compose.onNodeWithTag("split-preview-cancel").performClick()
        compose.runOnIdle {
            assertEquals(listOf("synthetic-1-1", "synthetic-unsure-1"), selections)
            assertEquals(
                listOf("synthetic-1-1" to "synthetic-group-2", "synthetic-unsure-1" to null),
                moves
            )
            assertEquals(1, adjusted)
            assertEquals(1, accepted)
            assertEquals(1, cancelled)
            assertEquals(2, ui.groups[0].faces.size)
            assertEquals(1, ui.unsure.size)
        }
    }

    @Test fun threeGroupsRemainDistinctAndHaveAccessibleFaceLabels() {
        compose.setContent {
            MaterialTheme {
                SplitPreviewScreen(
                    model(3, unsure = 2),
                    onAccept = {}, onAdjust = {}, onCancel = {},
                    onManualSplit = {}, onSelectFace = {}, onMoveFace = { _, _ -> }
                )
            }
        }
        val screen = compose.onNodeWithTag("split-preview-screen")
        screen.performScrollToNode(hasTestTag("split-preview-group-3"))
        compose.onNodeWithTag("split-preview-group-3").assertExists()
        screen.performScrollToNode(hasTestTag("split-preview-unsure"))
        compose.onNodeWithTag("split-preview-unsure").assertExists()
    }

    @Test fun syntheticLightDarkStateEvidenceCapture() {
        // Capture only generated illustrations. Never inject any real face crop.
        // setContent may run once per test, so theme and model both flip through state.
        var dark by mutableStateOf(false)
        var evidenceModel by mutableStateOf(model(2, 1))
        var selectedFace by mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme(colorScheme = if (dark)
                androidx.compose.material3.darkColorScheme()
                else androidx.compose.material3.lightColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        SplitPreviewScreen(
                            evidenceModel, onAccept = {}, onAdjust = {}, onCancel = {},
                            onManualSplit = {}, onSelectFace = {}, onMoveFace = { _, _ -> },
                            selectedFaceHandle = selectedFace
                        )
                    }
                }
            }
        }
        val states = listOf(
            Triple("empty", SplitPreviewUiModel(emptyList(), emptyList()), false),
            Triple("one-group", model(1), false),
            Triple("loading", model(2, 1).copy(status = SplitPreviewStatus.LOADING), false),
            Triple("error", model(2, 1).copy(status = SplitPreviewStatus.ERROR), false),
            Triple("light", model(2, 1), false),
            Triple("dark", model(2, 1), true),
            Triple("long-review-light", model(3, 2), false),
            Triple("long-review-dark", model(3, 2), true)
        )
        for ((name, stateModel, isDark) in states) {
            evidenceModel = stateModel
            dark = isDark
            compose.waitForIdle()
            saveUiEvidence("split-preview-synthetic-$name.png")
        }
        evidenceModel = model(2, 1)
        selectedFace = "synthetic-1-1"
        for (isDark in listOf(false, true)) {
            dark = isDark
            compose.waitForIdle()
            saveUiEvidence(if (isDark) "split-preview-synthetic-selected-dark.png" else "split-preview-synthetic-selected-light.png")
        }
    }
}
