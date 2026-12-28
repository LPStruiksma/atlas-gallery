package nl.atlas.gallery

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BRAND-L7 (#660): the bar next to a photo, another page and a query that is still being read. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class BottomSearchHostJvmTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var back: OnBackPressedDispatcher
    private lateinit var state: AtlasBottomSearchState
    private var query by mutableStateOf("")
    private var page by mutableStateOf("pictures")
    private var photoOpen by mutableStateOf(false)
    private var screenMounted by mutableStateOf(true)
    private var photoBacks by mutableIntStateOf(0)

    /** As MainActivity does: the viewer first, the screen under it only once it is prepared. */
    private fun show() = compose.setContent {
        AtlasGalleryTheme {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            state = rememberBottomSearch(RotationRoutes(), page, GRANTS, photoOpen)
            if (photoOpen) BackHandler { photoBacks++; photoOpen = false }
            if (screenMounted) CompositionLocalProvider(LocalAtlasBottomSearch provides state) {
                Column(Modifier.fillMaxSize()) {
                    AtlasGalleryHeader(title = "Pictures", actions = {
                        AtlasSearch(query = query, onQueryChange = { query = it })
                    })
                    AtlasBottomSearchPanel(state)
                }
            }
        }
    }

    private fun pressBack() {
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openWith(word: String) {
        compose.runOnIdle { assertTrue(state.requestOpen()) }
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(word)
        compose.waitForIdle()
    }

    @Test fun backClosesThePhotoAndNotTheSearchUnderIt() {
        show()
        openWith("beach")
        compose.runOnIdle { photoOpen = true; screenMounted = false }
        compose.waitForIdle()
        // The settled photo prepares its way back: the screen is mounted under it.
        compose.runOnIdle { screenMounted = true }
        compose.waitForIdle()

        pressBack()
        assertEquals("the photo took Back", 1, photoBacks)
        assertTrue("the bar is still open", state.open)
        assertEquals("beach", query)
        compose.onNodeWithTag("atlas-scoped-search-field").assertExists()

        pressBack()
        assertFalse("the next Back closes the bar", state.open)
        assertEquals("", query)
        assertEquals(1, photoBacks)
    }

    @Test fun anotherPageOnTheSameScreenClosesTheBarAndClearsItsWord() {
        show()
        openWith("september")
        compose.runOnIdle { page = "stories:trip" }
        compose.waitForIdle()
        assertFalse(state.open)
        assertEquals("", query)
        compose.onAllNodesWithTag("atlas-bottom-search").assertCountEquals(0)
    }

    @Test fun theNoResultsSentenceStaysWhileTheNextLetterIsRead() {
        var text by mutableStateOf<String?>(null)
        var pending by mutableStateOf(false)
        compose.setContent { Text(steadyNoMatchText(text, pending) ?: "none") }
        compose.onNodeWithText("none").assertExists()
        compose.runOnIdle { text = "No pictures match “qq”" }
        compose.onNodeWithText("No pictures match “qq”").assertExists()
        // The next letter: nothing is known yet, so nothing moves.
        compose.runOnIdle { text = null; pending = true }
        compose.onNodeWithText("No pictures match “qq”").assertExists()
        compose.runOnIdle { text = "No pictures match “qqz”"; pending = false }
        compose.onNodeWithText("No pictures match “qqz”").assertExists()
        // Results again, or an empty field: the sentence goes.
        compose.runOnIdle { text = null }
        compose.onNodeWithText("none").assertExists()
    }

    private companion object {
        val GRANTS = GalleryMediaGrant(true, true, false)
    }
}
