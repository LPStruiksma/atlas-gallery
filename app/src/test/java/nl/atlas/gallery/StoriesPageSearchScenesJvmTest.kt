package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedScenes
import org.junit.Assert.assertEquals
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
 * FIND-1 (#180): Stories finds a described scene among its moments, in the real MainActivity.
 * Before it a search there knew the stories' names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class StoriesPageSearchScenesJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val today = LocalDate.now()
    /** Ids from 1: this day in each of three earlier years, four days of last month, one in no story. */
    private val library = FakeMediaLibrary(
        (1L..3L).map { picture(it, today.minusYears(it * 4)) } +
            (4L..7L).map { picture(it, YearMonth.from(today).minusMonths(1).atDay(it.toInt() + 3)) } +
            picture(8L, today.minusYears(1).minusMonths(2)))
    private val people = FakePeople()
    /** The photo in no story looks most like it, then one of last month, then one of this day. */
    private val scenes = InventedScenes(listOf(8L, 6L, 2L, 4L))
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(scenes).around(compose)

    private fun picture(id: Long, date: LocalDate) = FakePicture("IMG_180_S$id.png", "Pictures/ATLAS-Stories/",
        date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        COLORS[(id % COLORS.size).toInt()])

    private fun top(tag: String): Offset? = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
        .singleOrNull()?.boundsInRoot?.topLeft
    private fun says(text: String) = app.exists(hasText(text, substring = true))
    private fun monthFirst() = top(MONTH).let { month -> top(DAY).let { day ->
        month != null && day != null && (month.y < day.y || month.y == day.y && month.x < day.x) } }

    private fun openStories() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.waitFor("People follows the library") { people.ready }
        app.openCollection("stories", "atlas-stories-grid")
        app.waitFor("both stories, this day first") { app.exists(MONTH) && app.exists(DAY) && !monthFirst() }
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
    }

    @Test fun aDescribedSceneBringsItsStoriesAndOpensThemThere() {
        openStories()
        app.node(FIELD).performTextInput(WORDS)
        app.waitFor("no story has that name") { !app.exists("atlas-stories-grid") }
        assertTrue("typing asks no scene search", scenes.asked.isEmpty())
        app.node(FIELD).performImeAction()
        app.waitFor("last month holds the best moment") { monthFirst() }
        assertTrue(says("2 stories, best match first"))
        assertFalse("the notes are about photos", app.exists("atlas-scene-feedback"))
        app.framesInEveryLook("find1-180-stories") { app.waitFor("the same") { monthFirst() } }
        compose.onNode(hasTestTag(MONTH)).performClick()
        app.waitFor("the player") { app.exists("atlas-story-player") }
        // Newest or oldest first, the third photo of last month is neither its first nor its last one.
        assertTrue("it opens at that moment", app.exists(hasTestTag("atlas-story-previous")))
        app.frame("find1-180-story-moment-light")
        app.back()
        app.waitFor("back on what was found") { monthFirst() && says("2 stories, best match first") }
        app.recreate()
        app.waitFor("after a rotation") { monthFirst() && says("2 stories, best match first") }
        app.node(FIELD).performTextClearance()
        app.waitFor("all stories in their own order") {
            app.exists(MONTH) && app.exists(DAY) && !monthFirst() && !says("best match first") }
    }

    @Test fun storiesOrderIsOneTapAway() {
        openStories()
        app.node(FIELD).performTextInput(WORDS)
        app.node(FIELD).performImeAction()
        app.waitFor("best match first") { monthFirst() }
        app.waitFor("the order line") { app.exists(hasContentDescription("Sort: Best matches")) }
        app.tap("atlas-stories-sort")
        app.tap("atlas-stories-sort-stories")
        app.waitFor("the page's own order") { app.exists(DAY) && !monthFirst() }
        assertTrue(says("2 stories") && !says("best match first"))
        assertEquals(listOf(WORDS), scenes.asked.toList())
    }

    @Test fun theLanguageFileIsAskedForHereToo() {
        scenes.languageFile = false
        openStories()
        app.node(FIELD).performTextInput(WORDS)
        app.node(FIELD).performImeAction()
        app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        assertFalse("nothing is certain yet", app.exists("atlas-stories-empty"))
        app.frame("find1-180-stories-language-file-light")
        compose.onNode(hasText("Not now")).performClick()
        app.waitFor("only the names count now") { says("No results for \u201C$WORDS\u201D") }
    }

    private companion object {
        const val WORDS = "beach at sunset"
        const val FIELD = "atlas-scoped-search-field"
        const val DAY = "atlas-story-on_this_day"
        const val MONTH = "atlas-story-last_month"
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
