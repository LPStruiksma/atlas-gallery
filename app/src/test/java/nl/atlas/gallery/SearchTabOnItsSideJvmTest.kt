package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedScenes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SELECT-2 (#1187) on a phone on its side, in the real MainActivity. Before, the field, the suggestions and the
 * chips stayed, grey, above a strip of 13 dp of the photos that were being selected, and with 200% text there
 * was no photo at all, also upright.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchTabOnItsSideJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: every third photo is in Hills, the others in Harbour. */
    private val library = FakeMediaLibrary(List(60) {
        FakePicture("IMG_1187_$it.png", "Pictures/${if (it % 3 == 2) "ATLAS-Hills" else "ATLAS-Harbour"}/",
            1_790_000_000_000L - it * 1_000L, COLORS[it % COLORS.size])
    })
    private val people = FakePeople()
    private val scenes = InventedScenes(listOf(4L, 9L, 2L, 1L, 7L, 12L, 5L))
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(scenes).around(compose)

    private val harbour = (1L..60L).filter { it % 3 != 0L }

    private fun search(words: String, font: Float, key: Boolean = false, window: String = "+w780dp-h360dp-land") {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.waitFor("People follows the library") { people.ready }
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists(FIELD) }
        app.node(FIELD).performTextInput(words)
        if (key) app.node(FIELD).performImeAction()
        app.waitFor("the results") { app.photos().isNotEmpty() }
        app.recreate {
            RuntimeEnvironment.setQualifiers(window)
            RuntimeEnvironment.setFontScale(font)
        }
        app.awaitStill("atlas-local-search")
        app.waitFor("the results, turned") { app.exists("atlas-feature-grid") }
        app.awaitStill("atlas-feature-grid")
    }

    private val density get() = compose.activity.resources.displayMetrics.density

    /** As TalkBack scrolls: the page does the same for a finger ([SearchTabLayoutJvmTest]). */
    private fun scrollDown(dp: Int) {
        app.node(PAGE).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dp * density) }
        compose.waitForIdle()
    }

    private fun bounds(tag: String) = app.node(tag).fetchSemanticsNode().boundsInRoot
    /** What of this photo is on the page, of its whole height. */
    private fun inSight(id: Long): Float = app.photo(id).fetchSemanticsNode().let { it.boundsInRoot.height / it.size.height }

    /** Where a photo stands, also when an edge of the page cuts it off. */
    private fun at(id: Long): Offset = app.photo(id).fetchSemanticsNode().positionInRoot
    private fun placesInSight(): Map<Long, Offset> = app.photos().filter { inSight(it) > 0f }.associateWith(::at)

    private fun selectsAmongWholePhotos(name: String) {
        app.frame("select-1187-search-$name-before")
        val first = harbour.first()
        val before = placesInSight()
        assertTrue("a photo to select: $before", inSight(first) > 0f)
        // The middle of what can be seen of it.
        val finger = app.photo(first).fetchSemanticsNode().let { it.boundsInRoot.center - it.positionInRoot }
        app.photo(first).performTouchInput {
            down(finger)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveBy(Offset(1f, 1f))
        }
        app.waitFor("selected under the finger") { app.selectionTitle() == "1 selected" }
        app.frames(30)
        assertEquals("the photos do not move under the finger", before, before.mapValues { at(it.key) })
        app.photo(first).performTouchInput { up() }
        app.awaitStill("atlas-feature-grid")
        val bar = bounds("atlas-selection-top-bar")
        assertEquals("the bar is at the top", bounds(PAGE).top, bar.top, 1f)
        assertEquals("the photos start right under it", bar.bottom, at(first).y, 1f)
        assertEquals("a whole row in sight", 1f, inSight(first), 0.01f)
        app.tapPhoto(harbour[2])
        app.awaitSelection("2 selected")
        app.frame("select-1187-search-$name-selecting")
        app.back()
        app.awaitSelection(null)
        app.awaitStill("atlas-feature-grid")
        assertEquals("the controls are back where they were", before, placesInSight())
        app.node(FIELD).assertTextContains("Harbour")
    }

    @Test fun selectingShowsThePhotosInsteadOfTheControls() {
        search("Harbour", font = 1f)
        assertEquals("every control is there at first", bounds(PAGE).top, bounds("atlas-search-shared").top, 1f)
        selectsAmongWholePhotos("land")
    }

    @Test fun with200PercentTextTheControlsScrollAwayAndThePhotosCanBeSelected() {
        search("Harbour", font = 2f)
        app.frame("select-1187-search-land-font200-opened")
        scrollDown(160)
        selectsAmongWholePhotos("land-font200")
    }

    /** Upright the card about Visual search took what the field and the chips left: the grid was 0 dp high. */
    @Test fun uprightWith200PercentTextTheControlsScrollAwayToo() {
        search("Harbour", font = 2f, window = "+w360dp-h780dp-port")
        app.frame("select-1187-search-upright-font200-opened")
        scrollDown(200)
        selectsAmongWholePhotos("upright-font200")
    }

    /** The photo is where it was, not under the end of the window, also when the viewer went on to another one. */
    @Test fun aPhotoLeadsBackToItsPlaceAmongScrolledResults() {
        search("Harbour", font = 2f)
        scrollDown(400)
        val before = app.places()
        assertTrue("whole rows in sight", inSight(harbour[1]) == 1f || inSight(harbour[8]) == 1f)
        app.tapPhoto(before.keys.first { inSight(it) == 1f })
        app.waitFor("the photo") { app.exists("atlas-viewer") }
        app.back()
        app.waitFor("the results") { !app.exists("atlas-viewer") && app.photos().isNotEmpty() }
        app.awaitStill("atlas-feature-grid")
        assertEquals(before, app.places())
    }

    /** "Not right?": the line that counts and ends the marking stays above the photos to mark. */
    @Test fun markingShowsThePhotosToo() {
        search("beach at sunset", font = 1f, key = true)
        app.waitFor("the scenes") { app.photos().size == 7 }
        app.tap("atlas-scene-feedback")
        app.waitFor("Atlas asks first") { app.exists("atlas-scene-feedback-consent") }
        // The question is below the line that was tapped, partly under the end of the window.
        scrollDown(120)
        compose.onNode(hasText("Turn on")).performClick()
        app.tap("atlas-scene-mark-wrong")
        app.waitFor("marking") { app.exists("atlas-scene-marking") }
        app.awaitStill("atlas-feature-grid")
        assertEquals(1f, inSight(4), 0.01f)
        assertTrue("under the line", app.places().getValue(4).y >= bounds("atlas-scene-marking").bottom)
        app.tapPhoto(4)
        app.waitFor("the mark") { app.chosen() == setOf(4L) }
        app.frame("find1-180-marking-land-light")
        compose.onNode(hasText("Done")).performClick()
        app.waitFor("noted, with the controls back") {
            app.exists(hasText("Noted 1 photo that didn\u2019t fit")) && app.exists(FIELD) }
    }

    private companion object {
        const val FIELD = "atlas-search-field"
        const val PAGE = "atlas-search-short-window"
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
