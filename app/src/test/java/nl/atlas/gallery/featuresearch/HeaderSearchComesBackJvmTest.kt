package nl.atlas.gallery.featuresearch

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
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

/** #1174: a filter is never applied while its search field is hidden. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class HeaderSearchComesBackJvmTest {
    @get:Rule val compose = createComposeRule()

    private var slab by mutableStateOf<AtlasBottomSearchState?>(AtlasBottomSearchState())
    private var query by mutableStateOf("")
    private var photoOpen by mutableStateOf(false)
    private var rebuiltPerResult = false
    private var rebuilt by mutableStateOf(0)
    private var mountedUnderPhoto by mutableStateOf(false)
    private lateinit var back: OnBackPressedDispatcher

    /**
     * The page (header, slab) leaves while a photo is open and is mounted again under a photo
     * that has settled, as in MainActivity.
     */
    private fun show() = compose.setContent {
        AtlasGalleryTheme {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            slab?.covered = photoOpen
            if (photoOpen) BackHandler { photoOpen = false }
            if (!photoOpen || mountedUnderPhoto) CompositionLocalProvider(LocalAtlasBottomSearch provides slab) {
                Column(Modifier.fillMaxSize()) {
                    key(if (rebuiltPerResult) query else "", rebuilt) {
                        AtlasGalleryHeader(title = "Folder", actions = {
                            AtlasSearch(query = query, onQueryChange = { query = it })
                        })
                    }
                    slab?.let { AtlasBottomSearchPanel(it) }
                }
            }
        }
    }

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")
    private fun openSearch() = compose.onNodeWithTag("atlas-search-expand").performClick()
    private fun openAndClosePhoto() {
        compose.runOnIdle { photoOpen = true }
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
        compose.runOnIdle { photoOpen = false }
        compose.waitForIdle()
    }

    private fun assertFieldBackWithoutKeyboard() {
        openSearch()
        field.performTextInput("beach")
        openAndClosePhoto()
        field.assertTextEquals("beach").assertIsNotFocused()
        assertEquals("beach", query)
        compose.onNodeWithTag("atlas-search-close").performClick()
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
        assertEquals("Close still clears the filter", "", query)
    }

    @Test fun backFromAPhotoTheFieldIsThereWithItsQueryAndNoKeyboard() {
        show()
        assertFieldBackWithoutKeyboard()
    }

    @Test fun backInAPhotoThatHasSettledClosesThePhotoAndKeepsTheSearch() {
        show()
        openSearch()
        field.performTextInput("beach")
        compose.runOnIdle { photoOpen = true }
        compose.waitForIdle()
        compose.runOnIdle { mountedUnderPhoto = true }
        compose.waitForIdle()
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertFalse("one Back closes the photo", photoOpen)
        assertEquals("beach", query)
        field.assertTextEquals("beach").assertIsNotFocused()
        compose.runOnUiThread { back.onBackPressed() }
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
        assertEquals("the next Back closes the search", "", query)
    }

    @Test fun theSameOnAPageWithoutTheSlab() {
        slab = null
        show()
        assertFieldBackWithoutKeyboard()
    }

    @Test fun aSentSearchComesBackTooAndTypingGoesOnAfterItsText() {
        show()
        openSearch()
        field.performTextInput("beach")
        field.performImeAction()
        openAndClosePhoto()
        field.assertTextEquals("beach").assertIsNotFocused().performClick()
        field.performTextInput("es")
        assertEquals("beaches", query)
    }

    /** An album page rebuilds its header for every new result list. */
    @Test fun typingGoesOnInAHeaderThatIsRebuiltForEveryResult() {
        rebuiltPerResult = true
        show()
        openSearch()
        for (letter in "beach") field.performTextInput(letter.toString())
        field.assertTextEquals("beach").assertIsFocused()
        assertEquals("beach", query)
        compose.onNodeWithTag("atlas-search-clear").performClick()
        // Not assertTextEquals: an empty field also reports its "Search" placeholder.
        assertEquals("", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        field.assertIsFocused()
    }

    /** #2303: opened a moment before the page's photos arrived, and nothing typed yet. */
    @Test fun anEmptyFieldStaysOpenInAHeaderThatIsRebuilt() {
        show()
        openSearch()
        field.assertIsFocused()
        compose.runOnIdle { rebuilt++ }
        field.assertIsFocused()
        compose.onNodeWithTag("atlas-search-close").performClick()
        compose.runOnIdle { rebuilt++ }
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
    }

    /** Two edits before the screen has drawn the first: the letter that was taken away stays away. */
    @Test fun aLetterTypedAndRemovedInOneFrameDoesNotComeBack() {
        show()
        openSearch()
        field.performTextInput("beach")
        // The cursor elsewhere: Compose itself drops an edit that equals the drawn value whole.
        field.performTextInputSelection(TextRange(2))
        val set = field.fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        compose.runOnUiThread {
            set(AnnotatedString("beache"))
            set(AnnotatedString("beach"))
        }
        field.assertTextEquals("beach")
        assertEquals("beach", query)
    }

    @Test fun aQueryTheScreenDropsItselfClosesAFieldThatOnlyCameBack() {
        show()
        openSearch()
        field.performTextInput("beach")
        openAndClosePhoto()
        compose.runOnIdle { query = "" }
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
        compose.onNodeWithTag("atlas-search-expand").assertExists()
    }

    @Test fun theOpenBarKeepsTheQueryAloneAfterAPhoto() {
        show()
        compose.runOnIdle { assertTrue(slab!!.requestOpen()) }
        field.performTextInput("beach")
        openAndClosePhoto()
        compose.onAllNodesWithTag("atlas-search-bar").assertCountEquals(0)
        field.assertTextEquals("beach")
    }

    @Test fun aHeaderWithoutAQueryStaysClosed() {
        show()
        openAndClosePhoto()
        compose.onAllNodesWithTag("atlas-scoped-search-field").assertCountEquals(0)
    }
}
