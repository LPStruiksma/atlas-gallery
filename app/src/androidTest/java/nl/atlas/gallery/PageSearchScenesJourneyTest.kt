package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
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
 * FIND-1 (#180) in the real app: the Search key on an album page and on Pictures asks the phone's own
 * scene search. The emulator has no language file, so both pages show the shared card for it, and
 * nothing is downloaded; after "Not now" the words' own matches decide. The ranking itself is in the
 * JVM tests (PageSearchScenesJvmTest), over an invented index.
 */
@RunWith(AndroidJUnit4::class)
class PageSearchScenesJourneyTest : SyntheticPersonDetailsJourney(dark = false, fontScale = 1f) {
    /** Outside the base chain: the keyboard is chosen before the Activity starts. */
    @get:Rule(order = -2) val keyboard = KeyboardRule(TestKeyboard.Fixed)

    override fun folderOf(i: Int) = "Pictures/$HARBOUR/"

    @Test fun anAlbumPageAndPicturesAskTheScenesOfThePhone() {
        // Scenes belong to the People library of this photo access, so that one has to be there.
        scanAndNameOnePerson()
        compose.openAlbumsSection()
        compose.tap(hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)) {
            compose.exists(hasTestTag("atlas-header-back"))
        }
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        describe("album")
        compose.tap(hasText("Not now"), useUnmergedTree = true) { !compose.exists(CARD, useUnmergedTree = true) }
        compose.awaitThat("the page says what it found") {
            compose.exists(hasText("No results for \u201C$WORDS\u201D"), useUnmergedTree = true)
        }
        frame("album-no-results")
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(FIELD) }

        compose.tap(hasTestTag("atlas-nav-photos")) { !compose.exists(hasTestTag("atlas-header-back")) }
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(hasTestTag("atlas-bottom-search")) }
        describe("pictures")
        assertTrue("the words stay in the bar", compose.exists(FIELD and hasText(WORDS)))
    }

    private fun describe(page: String) {
        compose.typeText(FIELD, WORDS, KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.waitForNode(CARD, 30_000L, useUnmergedTree = true)
        assertTrue("nothing is certain while the card asks",
            !compose.exists(hasText("No results for", substring = true), useUnmergedTree = true))
        frame("$page-language-file")
    }

    private fun frame(state: String) {
        compose.awaitScreenStill("find1-180-journey-$state-light")
        saveUiEvidence("find1-180-journey-$state-light.png")
    }

    private companion object {
        const val HARBOUR = "ATLAS-Scenes-Harbour"
        const val WORDS = "kind op het strand"
        val FIELD: SemanticsMatcher = hasTestTag("atlas-scoped-search-field")
        val CARD: SemanticsMatcher = hasTestTag("atlas-scene-language-file")
    }
}
