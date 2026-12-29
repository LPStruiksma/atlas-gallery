package nl.atlas.gallery

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2266, from the review of the search chain, in the real MainActivity: a person page keeps its words
 * and chips behind an opened photo and through a rotation, and a search never says that nothing
 * matches right above the person with that very name.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonSearchReturnJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: odd ones in Harbour, even ones in Hills. */
    private val library = FakeMediaLibrary(List(12) {
        FakePicture("IMG_2266_$it.png", "Pictures/${if (it % 2 == 0) HARBOUR else HILLS}/",
            1_790_000_000_000L - it * 1_000L, COLORS[it % COLORS.size])
    })
    private val people = FakePeople()
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    /** Ada is on photos 1, 2, 4, 5, 7 and 8, so on 1, 5 and 7 in Harbour. */
    private fun nameAda() {
        app.waitFor("Pictures") { app.photos().size == 12 }
        app.waitFor("People follows the library") { people.ready }
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
    }

    private fun openAda() {
        nameAda()
        app.openCollection("people", "atlas-people-home")
        app.tap("atlas-native-person-album")
        app.awaitPhotos("Ada's photos", ADA)
    }

    /** Another photo and back, a rotation, and a photo that comes in: [shown] is what the search finds. */
    private fun keepsItsSearch(shown: List<Long>, holds: () -> Unit) {
        holds()
        app.tapPhoto(shown[1])
        app.waitFor("the photo opens") { app.exists("atlas-viewer") }
        app.back()
        app.awaitPhotos("back on the search", shown)
        holds()
        app.recreate()
        app.awaitPhotos("the search after a rotation", shown)
        holds()
        library.add(FakePicture("IMG_2266_new.png", "Pictures/$HARBOUR/", 1_790_000_001_000L))
        app.waitFor("People follows the new photo") { people.ready }
        repeat(20) { app.frames(1); assertTrue("never empty", app.photos().isNotEmpty()) }
        app.awaitPhotos("the search in the new library", shown)
        holds()
    }

    @Test fun aPersonPageKeepsItsWordsBehindAPhotoAndThroughARotation() {
        openAda()
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
        // Without the Search key: its card for the language file would cover her photos.
        app.node(FIELD).performTextInput(HARBOUR)
        app.awaitPhotos("Ada in Harbour", listOf(1, 5, 7))
        keepsItsSearch(listOf(1, 5, 7)) { app.node(FIELD).assertTextContains(HARBOUR) }
        // Her page opened anew starts empty.
        app.back()
        app.back()
        app.waitFor("People") { app.exists("atlas-native-person-album") && app.photos().isEmpty() }
        app.tap("atlas-native-person-album")
        app.awaitPhotos("all her photos", ADA)
    }

    @Test fun aPersonPageKeepsItsChipsBehindAPhotoAndThroughARotation() {
        openAda()
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
        app.node(FIELD).performTextInput(HILLS)
        val offered = hasContentDescription("Album $HILLS, add as filter")
        app.waitFor("the album offered") { app.exists(offered) }
        compose.onNode(offered).performClick()
        app.awaitPhotos("Ada in Hills", listOf(2, 4, 8))
        keepsItsSearch(listOf(2, 4, 8)) {
            assertTrue("the chip", app.exists(hasContentDescription("Album $HILLS, remove filter")))
        }
    }

    @Test fun anotherPhotoAccessEndsThePersonPagesSearch() {
        openAda()
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
        app.node(FIELD).performTextInput(HARBOUR)
        app.awaitPhotos("Ada in Harbour", listOf(1, 5, 7))
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("the page settles") { people.ready }
        app.frames(40)
        assertFalse("no words of the old access",
            app.exists(hasSetTextAction() and hasText(HARBOUR)))
    }

    /** Pictures, typing the name of a person: the person is offered, and nothing says there is no match. */
    @Test fun aNameThatIsOfferedIsNotCalledNoMatch() {
        nameAda()
        app.tap("atlas-nav-search")
        app.waitFor("the bar") { app.exists(FIELD) }
        val ada = hasContentDescription("Person Ada, add as filter")
        for (letter in "Ada") {
            app.node(FIELD).performTextInput(letter.toString())
            app.waitFor("Ada is offered") { app.exists(ada) }
            repeat(20) { app.frames(1); assertFalse("beside Ada", app.exists(NO_MATCH)) }
        }
        assertTrue("the whole library stays one tap away", app.exists("atlas-search-scope-library"))
        app.framesInEveryLook("keep-2266-name-offered") {
            app.waitFor("Ada is offered") { app.exists(ada) }
            assertFalse("beside Ada", app.exists(NO_MATCH))
        }
        app.node(FIELD).performTextInput(" on the moon")
        app.waitFor("now nothing matches") { app.exists(NO_MATCH) }
        app.frame("keep-2266-no-match-light")
        app.node(FIELD).performTextClearance()
        app.waitFor("no line without words") { !app.exists(NO_MATCH) }
    }

    /** The same in the bar over an album. (At the top of an album the search says nothing of the kind.) */
    @Test fun aNameThatIsOfferedInAnAlbumIsNotCalledNoMatch() {
        nameAda()
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and
            hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.waitFor("its photos") { app.photos().size == 6 }
        app.tap("atlas-nav-search")
        app.waitFor("the bar") { app.exists(FIELD) }
        app.node(FIELD).performTextInput("Ada")
        app.waitFor("Ada is offered") { app.exists(hasContentDescription("Person Ada, add as filter")) }
        repeat(20) { app.frames(1); assertFalse("beside Ada", app.exists(NO_MATCH)) }
        app.node(FIELD).performTextInput(" on the moon")
        app.waitFor("now nothing matches") { app.exists(NO_MATCH) }
    }

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-scoped-search-field"
        const val NO_MATCH = "atlas-bottom-search-no-results"
        val ADA = listOf(1L, 2L, 4L, 5L, 7L, 8L)
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
