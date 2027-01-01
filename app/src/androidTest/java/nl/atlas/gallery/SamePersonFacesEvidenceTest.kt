package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** #170: a side of "Same person?" open to all its faces, by touch. The faces are numbered colours, no photos. */
@RunWith(AndroidJUnit4::class)
class SamePersonFacesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun face(i: Int) = NativeFaceObservationId("%032x".format(i))
    private val item = SamePersonQueueItem(PersonPageTarget.Named(PersonKey("native-synthetic-subject")),
        "Fictional person", 214, List(4) { face(it) }, FaceClusterId(face(500)), 38, List(4) { face(500 + it) })

    @Test fun lightSideOpens() = open(dark = false)
    @Test fun darkSideOpens() = open(dark = true)

    private fun open(dark: Boolean) {
        val mode = if (dark) "dark" else "light"
        val sides = SamePersonSides()
        val removed = mutableStateOf<Pair<Boolean, Int>?>(null)
        compose.setContent {
            AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                val all = if (sides.opened(item) == false) List(38) { face(500 + it) } else List(214) { face(it) }
                SamePersonQueueScreen(item = item, open = 12, loaded = true, skippedSome = false, onShowSkipped = {},
                    markSubject = false, markOther = false, actionBusy = false, canUndoMixed = false,
                    onToggleSubject = {}, onToggleOther = {}, onMarkMixed = {}, onUndoMixed = {},
                    face = { Numbered(it) }, onAnswer = {}, onSkip = {}, onClose = {},
                    onNameSubject = {}, onNameOther = {},
                    opening = SamePersonOpening(sides, all) { subject, faces -> removed.value = subject to faces.size })
            }
        }
        compose.onNodeWithTag("atlas-same-queue-subject-more").assertIsDisplayed()
        saveUiEvidence("170-same-person-question-$mode.png")

        compose.onNodeWithTag("atlas-same-queue-subject-more").performClick()
        compose.onNodeWithText("214 faces").assertIsDisplayed()
        compose.onNodeWithTag("atlas-same-queue-faces").performScrollToIndex(213)
        compose.onNodeWithTag("atlas-same-queue-face-213").performClick()
        compose.onNodeWithTag("atlas-same-queue-face-213").assertIsSelected()
        saveUiEvidence("170-same-person-all-faces-$mode.png")

        compose.onNodeWithTag("atlas-same-queue-tab-other").performClick()
        compose.onNodeWithText("38 faces").assertIsDisplayed()
        compose.onNodeWithTag("atlas-same-queue-face-1").performTouchInput { longClick() }
        compose.onNodeWithTag("atlas-same-queue-face-5").performClick()
        compose.onNodeWithText("2 chosen").assertIsDisplayed()
        saveUiEvidence("170-same-person-choosing-$mode.png")
        compose.onNodeWithTag("atlas-same-queue-faces-remove").performClick()
        compose.runOnIdle { assertEquals(false to 2, removed.value) }

        compose.onNodeWithTag("atlas-same-queue-faces-cancel").performClick()
        compose.onNodeWithTag("atlas-same-queue-faces-select").performClick()
        compose.onNodeWithTag("atlas-same-queue-faces-remove").assertIsNotEnabled()
    }

    @androidx.compose.runtime.Composable
    private fun Numbered(face: NativeFaceObservationId) {
        val number = face.localHex.toBigInteger(16).toInt()
        Box(Modifier.fillMaxSize().background(Color.hsv(number * 47 % 360f, 0.35f, 0.75f)), Alignment.Center) {
            Text("$number", color = Color.Black)
        }
    }
}
