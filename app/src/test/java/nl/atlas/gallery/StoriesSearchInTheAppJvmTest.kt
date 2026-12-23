package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-6 (#804) in the real MainActivity: a search in Stories looks through the stories only, and
 * "Whole library" is a step to the blank Search tab that leaves nothing of it behind. Three
 * stories: On this day, last month's recap and Favorite moments. Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class StoriesSearchInTheAppJvmTest : SortedPagesDriver(PICTURES) {
    @Test fun aSearchInStoriesLooksThroughTheStoriesOnly() {
        openStories()
        openBar()
        compose.onNodeWithTag("atlas-search-scope-screen").assertIsSelected()
        typeHere("moments")
        // In one title and in the line under another one.
        awaitStories("the word is in two of them", ON_THIS_DAY, FAVORITES)
        typeHere("RECAP")
        awaitStories("capitals do not matter", LAST_MONTH)
        // A word of every photo in the library, but of no story.
        typeHere("harbour")
        waitFor("no story") { exists(hasTestTag("atlas-stories-empty")) }
        assertTrue(exists(hasText("No stories match “harbour”")))
        assertTrue("still in Stories", exists(hasTestTag(BACK)))
        assertTrue("and no photo came in", ids().isEmpty())
        typeHere("")
        // The open bar leaves room for one row of them.
        waitFor("all of them again", { "shown ${stories()}" }) {
            TAGS.values.all { runCatching { compose.onNodeWithTag("atlas-stories-grid").performScrollToNode(hasTestTag(it)) }.isSuccess }
        }
    }

    @Test fun wholeLibraryIsTheBlankSearchTabAndBackIsStoriesWithoutASearch() {
        // Words that were in the Search tab before are not what Stories hands over.
        openSearch()
        type("beach")
        waitFor("an older search") { exists(hasTestTag(FIELD) and hasText("beach")) }
        for (way in listOf("the bar", "the icon at the top", "nothing found")) {
            openStories()
            if (way == "the icon at the top") compose.onNodeWithTag("atlas-search-expand").performClick() else openBar()
            waitFor("the field, from $way") { exists(hasTestTag(PAGE_FIELD)) }
            typeHere(if (way == "nothing found") "harbour" else "recap")
            if (way == "nothing found") {
                waitFor("the step under the sentence") { exists(hasTestTag("atlas-bottom-search-whole-library")) }
                compose.onNodeWithTag("atlas-bottom-search-whole-library").performClick()
            } else {
                awaitStories("filtered, from $way", LAST_MONTH)
                compose.onNodeWithTag("atlas-search-scope-library").performClick()
            }
            waitFor("the Search tab, from $way") { exists(hasTestTag(FIELD)) }
            frames(20)
            compose.onNodeWithTag("atlas-nav-search").assertIsSelected()
            assertEquals("no words came along, from $way", "", words(FIELD))
            assertFalse("Stories is closed", exists(hasTestTag(BACK)))
            assertFalse("and so is its search", exists(hasTestTag(PAGE_FIELD)))

            back()
            awaitStories("Back, from $way", ON_THIS_DAY, LAST_MONTH, FAVORITES)
            frames(20)
            assertFalse("without the old search", exists(hasTestTag(PAGE_FIELD)))
            back()
            waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) && !exists(hasTestTag(BACK)) }
        }
    }

    @Test fun backEndsTheSearchFirstAndThenStories() {
        openStories()
        openBar()
        typeHere("recap")
        awaitStories("filtered", LAST_MONTH)
        back()
        awaitStories("the search is gone", ON_THIS_DAY, LAST_MONTH, FAVORITES)
        waitFor("the bar closed") { !exists(hasTestTag(PAGE_FIELD)) }
        back()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) && !exists(hasTestTag(BACK)) }
    }

    /** The favourites are in an album that is hidden: there is no such story to find. */
    @Test fun aHiddenAlbumIsNotFoundInStories() {
        waitFor("Pictures") { ids().isNotEmpty() }
        HiddenAlbums.write(HiddenAlbums.preferences(RuntimeEnvironment.getApplication()),
            setOf(AlbumBucketKey("external_primary", "Pictures/$HILLS/")))
        rotate()
        openStories(ON_THIS_DAY, LAST_MONTH)
        openBar()
        typeHere("moments")
        awaitStories("only the other one", ON_THIS_DAY)
        typeHere("favorite")
        waitFor("not there") { exists(hasText("No stories match “favorite”")) }
    }

    /** Large text and a phone on its side: both choices whole, and every story can come above the bar. */
    @Test fun theChoicesAreWholeAndTheLastStoryComesAboveTheBar() {
        for ((name, font, landscape) in listOf(Triple("100", 1f, false), Triple("200", 2f, false), Triple("landscape", 1f, true))) {
            RuntimeEnvironment.setQualifiers(JVM_SCREENSHOT_QUALIFIERS)
            look(font = font, landscape = landscape)
            openCollection("stories", hasTestTag("atlas-stories-grid"))
            openBar()
            typeHere("moments")
            awaitStories("filtered, $name", ON_THIS_DAY, FAVORITES)
            val screen = compose.onAllNodes(isRoot()).fetchSemanticsNodes().maxOf { it.boundsInRoot.right }
            val dp = compose.density.density
            for (tag in listOf("atlas-search-scope-screen", "atlas-search-scope-library")) {
                val chip = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                assertTrue("$tag is inside the screen, $name: ${chip.boundsInRoot}",
                    chip.boundsInRoot.left >= 0f && chip.boundsInRoot.right <= screen)
                assertTrue("$tag can be hit, $name: ${chip.size}", chip.size.height >= 48 * dp - 1 && chip.size.width >= 48 * dp - 1)
                val text = layoutOf(chip)
                assertEquals("$tag on one line, $name", 1, text.lineCount)
                assertTrue("$tag is not cut off, $name: ${text.size} for ${text.multiParagraph.maxIntrinsicWidth}",
                    text.size.width >= text.multiParagraph.maxIntrinsicWidth - 1)
            }
            shot("typing-$name")
            // The Search key also offers a search by scene (#180): its card scrolls, over the stories the words found.
            compose.onNodeWithTag(PAGE_FIELD).performImeAction()
            frames(20)
            waitFor("the story its words found, $name") { exists(hasTestTag("atlas-story-on_this_day")) }
            shot("found-$name")
            // To the very end: at 200% one story is taller than the room above the bar.
            compose.onNodeWithTag("atlas-stories-grid").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
            frames(5)
            val bar = compose.onNodeWithTag("atlas-bottom-search").fetchSemanticsNode().boundsInRoot
            // Unclipped: the grid may go on under the bar.
            val end = compose.onNodeWithTag("atlas-story-favorites").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
            assertTrue("$name: the last story ends at $end, above the bar at ${bar.top}", end <= bar.top - 8 * dp)
            typeHere("harbour")
            waitFor("nothing found, $name") { exists(hasTestTag("atlas-stories-empty")) }
            shot("nothing-$name")
            compose.onNodeWithTag("atlas-search-scope-library").performClick()
            waitFor("the Search tab") { exists(hasTestTag(FIELD)) }
            shot("library-$name")
        }
    }

    private fun openStories(vararg expected: String = arrayOf(ON_THIS_DAY, LAST_MONTH, FAVORITES)) {
        openCollection("stories", hasTestTag("atlas-stories-grid"))
        awaitStories("Stories", *expected)
    }

    private fun openBar() {
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists(hasTestTag("atlas-bottom-search")) && exists(hasTestTag(PAGE_FIELD)) }
    }

    private fun typeHere(words: String) {
        compose.onNodeWithTag(PAGE_FIELD).performTextClearance()
        if (words.isNotEmpty()) compose.onNodeWithTag(PAGE_FIELD).performTextInput(words)
    }

    private fun awaitStories(what: String, vararg expected: String) =
        waitFor(what, { "shown ${stories()}" }) { stories() == expected.toSet() }

    private fun stories(): Set<String> = TAGS.filterValues { exists(hasTestTag(it)) }.keys

    private fun words(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.EditableText)?.text

    private fun layoutOf(chip: SemanticsNode): TextLayoutResult {
        fun texts(node: SemanticsNode): List<SemanticsNode> =
            node.children.flatMap(::texts) + listOfNotNull(node.takeIf { SemanticsActions.GetTextLayoutResult in it.config })
        val results = mutableListOf<TextLayoutResult>()
        compose.runOnUiThread { texts(chip).first().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results) }
        return results.single()
    }

    private fun shot(name: String) {
        frames(20)
        val file = File(JVM_SCREENSHOT_DIR, "stories-804-$name.png")
        compose.onAllNodes(isRoot())[0].captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.length() > 0)
    }

    private companion object {
        const val BACK = "atlas-stories-back"
        const val ON_THIS_DAY = "On this day"
        const val LAST_MONTH = "recap"
        const val FAVORITES = "Favorite moments"
        val TAGS = mapOf(ON_THIS_DAY to "atlas-story-on_this_day", LAST_MONTH to "atlas-story-last_month",
            FAVORITES to "atlas-story-favorites")

        /** Stories looks at the clock of this machine. */
        val TODAY: LocalDate = LocalDate.now()
        fun at(day: LocalDate) = day.atTime(9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        /** Every name has the word "harbour"; no story has. */
        val PICTURES = (1..4).map { FakePicture("harbour_year_$it.png", "Pictures/$HARBOUR/", at(TODAY.minusYears(it * 4L)), 0xFF4C8D9B.toInt()) } +
            (1..4).map { FakePicture("harbour_month_$it.png", "Pictures/$HARBOUR/",
                at(YearMonth.from(TODAY).minusMonths(1).atDay(it * 5)), 0xFFA06A8C.toInt()) } +
            (1..4).map { FakePicture("harbour_heart_$it.png", "Pictures/$HILLS/",
                at(YearMonth.from(TODAY).minusMonths(2).atDay(it * 5)), 0xFF8C7A3A.toInt(), favourite = true) }
    }
}
