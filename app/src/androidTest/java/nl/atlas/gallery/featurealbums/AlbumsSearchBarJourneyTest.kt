package nl.atlas.gallery.featurealbums

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1599 (Lukas 12-07): Albums search is a full-width bar at the top. The
 * keyboard's Search key keeps the results on screen, a tap on the page never
 * ends the search, and only Close or Back clears it. Fictional albums only;
 * no permissions or MediaStore reads.
 */
@RunWith(AndroidJUnit4::class)
class AlbumsSearchBarJourneyTest {
    private val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(rule)

    private val albums = listOf(
        AlbumSummary("DCIM/Camera/", "Camera", 40, 38, 2, null, false, 10L),
        AlbumSummary("Pictures/Black and White/", "Black and White", 9, 9, 0, null, false, 20L),
        AlbumSummary("Pictures/Synthetic Trips/", "Synthetic Trips", 12, 12, 0, null, false, 30L),
        AlbumSummary("Pictures/WhatsApp Images/", "WhatsApp Images", 7, 7, 0, null, false, 40L),
        AlbumSummary("Pictures/WhatsApp Video/", "WhatsApp Video", 3, 0, 3, null, false, 50L),
        AlbumSummary("Pictures/Fiction Garden/", "Fiction Garden", 5, 5, 0, null, false, 60L)
    )

    @Test fun searchBarKeepsResultsInLight() = journey(dark = false)
    @Test fun searchBarKeepsResultsInDark() = journey(dark = true)

    private fun journey(dark: Boolean) {
        val theme = if (dark) "dark" else "light"
        rule.setContent {
            AtlasGalleryTheme(dark = dark) {
                // Like the app host: a Surface (content colour) below the status bar.
                Surface(Modifier.fillMaxSize().statusBarsPadding()) {
                AtlasAlbumsScreen(
                    albums = albums, sort = AlbumSort.NAME, onSort = {},
                    mediaFilter = AlbumMediaFilter.ALL, onMediaFilterChange = {},
                    onOpenAlbum = {}, onSearchWholeLibrary = {}
                )
                }
            }
        }
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(albums.size)

        // Open: the bar replaces the title row; no popup over the grid.
        rule.onNodeWithTag("atlas-search-expand").performClick()
        rule.onNodeWithTag("atlas-search-bar").assertExists()
        rule.onNodeWithTag("atlas-header-title").assertDoesNotExist()
        // It opens with the keyboard up, no extra tap.
        rule.awaitKeyboardShown()
        saveUiEvidence("1599-albums-search-open-$theme.png")

        // Typing filters live: "wh" matches Black and White and both WhatsApp albums.
        rule.typeText(hasTestTag("atlas-scoped-search-field"), "wh", KeyboardAfter.Shown)
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(3)
        rule.waitForIdle()
        saveUiEvidence("1599-albums-search-typing-$theme.png")

        // The keyboard's Search key keeps the bar, query and results.
        rule.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        rule.onNodeWithTag("atlas-scoped-search-field").assertTextContains("wh")
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(3)
        rule.waitForIdle()
        saveUiEvidence("1599-albums-search-submitted-$theme.png")

        // A tap on the page (empty grid space under the cards) does not end the search.
        rule.onNodeWithTag("atlas-album-grid").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(centerX, bottom - 40f))
        }
        rule.onNodeWithTag("atlas-search-bar").assertExists()
        rule.onNodeWithTag("atlas-scoped-search-field").assertTextContains("wh")
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(3)

        // No match says so in the bar; Clear empties the field but keeps the bar.
        rule.onNodeWithTag("atlas-search-clear").performClick()
        rule.typeText(hasTestTag("atlas-scoped-search-field"), "zzq")
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(0)
        rule.onNodeWithTag("atlas-search-no-match").assertTextContains("No albums match", substring = true)
        rule.waitForIdle()
        saveUiEvidence("1599-albums-search-no-match-$theme.png")
        rule.onNodeWithTag("atlas-search-clear").performClick()
        rule.onNodeWithTag("atlas-search-bar").assertExists()
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(albums.size)

        // Close ends the search and brings the title row back.
        rule.typeText(hasTestTag("atlas-scoped-search-field"), "cam")
        rule.onNodeWithTag("atlas-search-close").performClick()
        rule.onNodeWithTag("atlas-search-bar").assertDoesNotExist()
        rule.onNodeWithTag("atlas-header-title").assertExists()
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(albums.size)

        // Back also ends it.
        rule.onNodeWithTag("atlas-search-expand").performClick()
        rule.typeText(hasTestTag("atlas-scoped-search-field"), "cam")
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(1)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(5_000L) {
            rule.onAllNodesWithTag("atlas-search-bar").fetchSemanticsNodes().isEmpty()
        }
        rule.onAllNodesWithTag("atlas-album-card").assertCountEquals(albums.size)
        check(rule.onAllNodes(hasTestTag("atlas-header-title")).fetchSemanticsNodes().size == 1)
    }
}
