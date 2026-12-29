package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1174 on the real MainActivity: a folder filtered from the search in its header, letter by
 * letter (the folder rebuilds its header for every new result), a photo opened from the results,
 * and Back. The field is still there with its text and without the keyboard, over the same photos
 * in the same order; Close gives the whole folder back. Synthetic tiles only.
 */
abstract class HeaderSearchAfterPhotoJourney(dark: Boolean, fontScale: Float) {
    private val mode = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else ""
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = dark, fontScale = fontScale))
        .around(SyntheticHeaderFixtures(
            sizes = List(FIXTURES) { 120 to 90 },
            folderOf = { FOLDER },
            takenOf = { step, now -> now - 86_400_000L - step * 1_000L },
            nameOf = { step, _ -> "IMG_1174_${step}_${if (step % 3 == 0) "beach" else "city"}.png" }
        )).around(compose)

    @Test fun theFieldIsStillThereAfterAPhotoAndCloseShowsTheWholeFolder() {
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        compose.awaitThat("the synthetic folder", timeoutMs = 60_000L) { compose.exists(card) }
        // At 200% the card's middle lies under the slab, which would take the tap.
        compose.liftAboveNavPill(card, "atlas-album-grid")
        compose.tap(card) { compose.exists(hasTestTag("atlas-header-back")) }
        compose.awaitThat("the whole folder") { tiles().size == FIXTURES }
        val folder = tiles()

        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        for (letter in "beach") {
            compose.awaitThat("the field before '$letter'") { compose.exists(FIELD) }
            compose.onNodeWithTag(FIELD_TAG).performTextInput(letter.toString())
            compose.waitForIdle()
        }
        compose.awaitThat("the typed word and its photos") { typed() == "beach" && tiles().size == BEACH }
        compose.hideKeyboard(showExpected = true)
        val found = tiles()

        compose.tap(hasTestTag(found.first())) { compose.exists(hasTestTag("atlas-viewer")) }
        // Long enough for the filtered folder to be mounted under the photo: Back is the photo's.
        compose.awaitThat("the filtered folder under the photo") { tiles() == found }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("back on the filtered folder", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer"))
        }
        compose.awaitThat("the field with its text") { typed() == "beach" }
        assertEquals("the same photos in the same order", found, tiles())
        compose.onNodeWithTag(FIELD_TAG).assertIsNotFocused()
        assertEquals("no keyboard", 0, compose.keyboardInsetPx())
        compose.awaitScreenStill("search-1174-after-photo-$mode")
        saveUiEvidence("search-1174-after-photo-$mode.png")

        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(FIELD) }
        compose.awaitThat("the whole folder again") { tiles() == folder }
    }

    private fun typed(): String? = compose.onAllNodes(FIELD).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    /** The shown tiles, top to bottom and left to right. */
    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
        .map { it.config[SemanticsProperties.TestTag] }

    private companion object {
        const val FOLDER = "ATLAS-Search-1174"
        const val FIXTURES = 9
        const val BEACH = 3
        const val FIELD_TAG = "atlas-scoped-search-field"
        val FIELD = hasTestTag(FIELD_TAG)
        val TILE = SemanticsMatcher("media tile") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
        }
    }
}

@RunWith(AndroidJUnit4::class)
class HeaderSearchAfterPhotoLightJourneyTest : HeaderSearchAfterPhotoJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class HeaderSearchAfterPhotoDarkLargeFontJourneyTest : HeaderSearchAfterPhotoJourney(dark = true, fontScale = 2f)
