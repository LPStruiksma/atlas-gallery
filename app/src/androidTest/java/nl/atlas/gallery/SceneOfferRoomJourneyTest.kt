package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #2643 on the S24 screen in the real app: face search is on, the language file is not there, and a search
 * on Pictures finds six photos by name. The offer of the file is short over them, so their first row stands
 * whole above the open search bar; a tap on the offer opens the whole of it, and "Not now" still refuses it.
 */
@RunWith(AndroidJUnit4::class)
class SceneOfferRoomLightJourneyTest : SceneOfferRoomJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SceneOfferRoomDarkJourneyTest : SceneOfferRoomJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SceneOfferRoomFont200JourneyTest : SceneOfferRoomJourney(dark = false, fontScale = 2f)

abstract class SceneOfferRoomJourney(dark: Boolean, private val fontScale: Float) :
    SyntheticPersonDetailsJourney(dark, fontScale) {
    /** Outside the base chain: the keyboard is chosen before the Activity starts. */
    @get:Rule(order = -2) val keyboard = KeyboardRule(TestKeyboard.Fixed)

    private val look = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else ""

    @Test fun theFirstRowFoundStandsAboveTheSearchBar() {
        // Scenes belong to the People library of this photo access, so that one has to be there.
        scanAndNameOnePerson()
        compose.tap(hasTestTag("atlas-nav-photos")) { compose.exists(hasTestTag("atlas-timeline-grid")) }
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(FIELD) }
        compose.typeText(FIELD, "details1802", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.waitForNode(SHORT, 30_000L, useUnmergedTree = true)
        compose.awaitThat("exactly the six photos", condition = ::foundSix)
        frame("found")

        // With large text one row does not fit beside the offer; #180's own test holds what does.
        if (fontScale == 1f) {
            val bar = compose.onNodeWithTag("atlas-bottom-search-frame", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val offer = compose.onNode(SHORT, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val photos = photos().map { it.boundsInRoot }
            val row = photos.filter { it.top == photos.minOf { photo -> photo.top } }
            assertTrue("the first row $row lies under the offer $offer and above the bar $bar",
                row.all { it.top >= offer.bottom && it.bottom <= bar.top && it.height > 0f })
        }

        compose.tap(hasContentDescription("More about search by what\u2019s in your photos")) {
            compose.exists(WHOLE, useUnmergedTree = true)
        }
        compose.waitForNode(hasText("It downloads from Google and stays on this phone", substring = true),
            useUnmergedTree = true)
        frame("offer-opened")
        compose.tap(hasText("Not now")) { !compose.exists(WHOLE, useUnmergedTree = true) }
        assertTrue("refused is refused", !compose.exists(SHORT, useUnmergedTree = true))
        compose.awaitThat("the six photos alone", condition = ::foundSix)
    }

    /** With large text the photos can be below the screen, where the grid does not make them: the header counts them. */
    private fun foundSix() = compose.exists(headlineCount and hasText("${ids.size} photos & videos")) &&
        (fontScale > 1f || photos().size == ids.size)

    private fun photos() = compose.onAllNodes(PHOTO, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.layoutInfo.isPlaced }

    private fun frame(state: String) {
        compose.awaitScreenStill("find1-2643-$state-$look")
        saveUiEvidence("find1-2643-$state-$look.png")
    }

    private companion object {
        val FIELD: SemanticsMatcher = hasTestTag("atlas-scoped-search-field")
        val SHORT: SemanticsMatcher = hasTestTag("atlas-scene-language-offer")
        val WHOLE: SemanticsMatcher = hasTestTag("atlas-scene-language-file")
        val PHOTO = SemanticsMatcher("a photo of Pictures") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
