package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BRAND-L7 (#660): one search per screen, shown in the header or in the bar, never both. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasBottomSearchHandoverJvmTest {
    @get:Rule val compose = createComposeRule()

    private val state = AtlasBottomSearchState()
    private var query by mutableStateOf("")

    private fun show(header: @Composable () -> Unit) = compose.setContent {
        AtlasGalleryTheme {
            CompositionLocalProvider(LocalAtlasBottomSearch provides state) {
                Column(Modifier.fillMaxSize()) {
                    header()
                    AtlasBottomSearchPanel(state)
                }
            }
        }
    }

    @Composable private fun Header() = AtlasGalleryHeader(title = "Pictures", actions = {
        AtlasSearch(query = query, onQueryChange = { query = it }, historyScope = SearchHistoryScope.PHOTOS,
            onSubmitted = { submitted += query })
    })
    private val submitted = mutableListOf<String>()

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")

    /** An album page rebuilds its grid, header included, for every new result list. */
    @Test fun typingSurvivesAHeaderThatIsRebuiltOnEveryResult() {
        show { key(query) { Header() } }
        compose.runOnIdle { assertTrue(state.requestOpen()) }
        for (letter in "beach") field.performTextInput(letter.toString())
        field.assertTextEquals("beach").assertIsFocused()
        assertEquals("beach", query)
        compose.runOnIdle { state.dismiss() }
        compose.onAllNodesWithTag("atlas-bottom-search").assertCountEquals(0)
        assertEquals("closing clears the filter", "", query)
    }

    @Test fun theBarTakesOverAnOpenHeaderSearchAndTheHeaderIconGoesToTheBar() {
        show { Header() }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        field.performTextInput("be")
        compose.onNodeWithTag("atlas-search-bar").assertExists()

        compose.runOnIdle { assertTrue(state.requestOpen()) }
        compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
        field.assertTextEquals("be").assertIsFocused()

        compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
        assertTrue(state.open)
        compose.onNodeWithTag("atlas-search-close").performClick()
        compose.waitForIdle()
        assertFalse(state.open)
        assertEquals("", query)
    }

    /** #2098: a person's page looks for the described scene when the words are committed, in the bar too. */
    @Test fun theSearchKeyAndARecentSearchInTheBarCommitTheWords() {
        show {
            CompositionLocalProvider(LocalSearchHistory provides recentPictureSearches(listOf("sunset"))) { Header() }
        }
        compose.runOnIdle { state.requestOpen() }
        field.performImeAction()
        field.performTextInput("beach")
        assertEquals("typing alone commits nothing, nor does an empty field", emptyList<String>(), submitted)
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("beach"), submitted) }
        compose.onNodeWithTag("atlas-search-clear").performClick()
        compose.onNodeWithText("sunset").performClick()
        compose.runOnIdle { assertEquals(listOf("beach", "sunset"), submitted) }
    }

    @Test fun anOutsideResetReplacesTheTextInTheBar() {
        show { Header() }
        compose.runOnIdle { state.requestOpen() }
        field.performTextInput("beach")
        compose.runOnIdle { query = "" } // a new library version clears the Pictures query
        // Not assertTextEquals: an empty field also reports its "Search" placeholder.
        assertEquals("", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue("the bar itself stays", state.open)
    }
}
