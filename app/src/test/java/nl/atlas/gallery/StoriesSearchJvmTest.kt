package nl.atlas.gallery

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import java.time.LocalDate
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.RestoredStoryPosition
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurestories.storyFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** FIND-6 (#804): what a search in Stories keeps and drops when its stories change under it. Invented stories. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class StoriesSearchJvmTest {
    @get:Rule val compose = createComposeRule()

    private var deck by mutableStateOf<StoryDeck?>(deck("1", "Harbour", "Beach"))
    private var grant by mutableStateOf<String?>("grant")
    private var revision by mutableStateOf<String?>("1")
    private var open by mutableStateOf(true)
    private val playback = StoryPlaybackState()
    private val left = mutableListOf<String>()
    private lateinit var back: OnBackPressedDispatcher

    private fun deck(revision: String, vararg titles: String) = StoryDeck("grant", revision, titles.map(::story))
    private fun story(title: String) = StoryCard(title, title, "Taken in $title", StoryKind.LAST_MONTH, (1..4).map {
        StoryMedia("content://media/external_primary/images/media/$title$it",
            LocalDate.of(2026, 9, it).toEpochDay() * 86_400_000L) })

    private fun show() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            AtlasGalleryTheme {
                if (open) AtlasStoriesScreen(deck, grant, revision, onBack = { left += "back"; open = false },
                    onOpenMedia = {}, playback = playback, onSearchWholeLibrary = { left += "library"; open = false })
            }
        }
        compose.waitForIdle()
    }

    private fun search(words: String) {
        if (!exists(FIELD)) compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.onNodeWithTag("atlas-search-scope-screen").assertIsSelected()
        compose.onNodeWithTag(FIELD).performTextInput(words)
        compose.waitForIdle()
    }

    private fun shown(title: String) = compose.onAllNodes(hasText(title) and hasTestTag("atlas-story-last_month"))
        .fetchSemanticsNodes().isNotEmpty()
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Another catalogue or another photo choice: the old stories are never shown, and the search ends with them. */
    @Test fun aSearchNeverShowsAStoryOfTheLibraryBefore() {
        show()
        search("harb")
        assertEquals(listOf(true, false), listOf(shown("Harbour"), shown("Beach")))

        compose.runOnIdle { revision = "2" } // The old deck is still there; the new one is being planned.
        compose.waitForIdle()
        assertEquals("the photos may be gone or hidden", listOf(false, false), listOf(shown("Harbour"), shown("Beach")))
        compose.runOnIdle { deck = deck("2", "Beach", "Hills") }
        compose.waitForIdle()
        assertEquals("every story, no words", listOf(true, true), listOf(shown("Beach"), shown("Hills")))

        search("hil")
        assertEquals(listOf(false, true), listOf(shown("Beach"), shown("Hills")))
        compose.runOnIdle { grant = null } // Access was taken away.
        compose.waitForIdle()
        assertEquals(listOf(false, false), listOf(shown("Beach"), shown("Hills")))
        compose.onNodeWithText("Your stories will appear here").assertExists()
    }

    /** #457: a slideshow that waits for its stories after a rotation does not start behind the Search tab. */
    @Test fun wholeLibraryForgetsAStoryThatIsStillComingBack() {
        val harbour = story("Harbour")
        playback.restore(RestoredStoryPosition(harbour.key, storyFingerprint(harbour), 2, playing = true))
        deck = null
        show()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        compose.waitForIdle()
        assertEquals("one step, once", listOf("library"), left)
        assertNull("nothing left to bring back", playback.restored)

        compose.runOnIdle { deck = deck("1", "Harbour", "Beach"); open = true }
        compose.waitForIdle()
        assertEquals("the stories, not the slideshow", listOf(true, true), listOf(shown("Harbour"), shown("Beach")))
        assertEquals(false, exists("atlas-story-player"))
    }

    /** "This screen" is where it already is: choosing it again changes nothing. */
    @Test fun thisScreenStaysInStoriesAndBackEndsTheSearchFirst() {
        show()
        search("harb")
        compose.onNodeWithTag("atlas-search-scope-screen").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), left)
        assertEquals(listOf(true, false), listOf(shown("Harbour"), shown("Beach")))
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals("still in Stories", emptyList<String>(), left)
        assertEquals("all stories again", listOf(true, true), listOf(shown("Harbour"), shown("Beach")))
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf("back"), left)
    }

    private companion object { const val FIELD = "atlas-scoped-search-field" }
}
