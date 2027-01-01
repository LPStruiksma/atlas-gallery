package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * BRAND-V08 (#792) in the real MainActivity, with the app's own People store and host: the stories about
 * people come after the library's own, and the page still stands where it was. Invented people.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class StoriesPageInTheAppJvmTest : PersonYearsDriver(pictures(), { id -> facesOn(id) }) {

    @Test fun thePageAndItsRowsStayBehindAStoryAfterATurnAndWhenTheLibraryIsReadAgain() {
        openStories()
        val before = moved()
        openAndClose(before.last())
        waitFor("the same place after the story", { "$before, now ${seen()}" }) { seen() == before }
        turnThePhone()
        waitFor("the same place after the turn", { "$before, now ${seen()}" }) { seen() == before }
        libraryIs(library.pictures + at(900, LocalDate.now().minusDays(1)))
        settle()
        waitFor("the same place in the changed library", { "$before, now ${seen()}" }) { seen() == before }
    }

    @Test fun thePageGoesOnUnderTheBarAndItsEndStandsClearOfIt() {
        openStories()
        val bar = node("atlas-nav-pill").boundsInRoot.top
        val page = node(GRID)
        assertTrue("the page ends at ${page.boundsInRoot.bottom}, the bar begins at $bar", page.boundsInRoot.bottom > bar)
        compose.onNodeWithTag(GRID).performScrollToIndex(rows())
        settle()
        val end = rowsOnScreen().maxOf { it.positionInRoot.y + it.size.height }
        assertTrue("the last row ends at $end, the bar begins at $bar", end <= bar - 15 * compose.density.density)
    }

    private fun openStories() {
        openPeople(mapOf(26 to "Mila", 18 to "Daan", 8 to "Sam"))
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
        waitFor("the stories about people too", { "${seen()}" }) { exists(GRID) && hasPeople() }
    }

    /** To the last row, and in it past the first tile where it has more than two. */
    private fun moved(): List<String> {
        compose.onNodeWithTag(GRID).performScrollToIndex(rows())
        settle()
        rowsOnScreen().forEach { row ->
            val list = row.children.first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
            compose.runOnUiThread { list.config[SemanticsActions.ScrollToIndex].action!!(1) }
        }
        settle()
        return seen().also { assertTrue("$it", it.isNotEmpty()) }
    }

    private fun openAndClose(title: String) {
        val story = SemanticsMatcher("a story") { it.isStory() } and hasText(title)
        compose.onNode(story).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the story") { !exists(GRID) }
        settle()
        systemBack()
        waitFor("the page") { exists(GRID) }
        settle()
    }

    /** The place of the last row: the rows further down are not built yet. */
    private fun rows(): Int = (1..5).last { at ->
        runCatching { compose.onNodeWithTag(GRID).performScrollToIndex(at) }.isSuccess.also { settle() } || at == 1
    }
    private fun hasPeople(): Boolean = (0..rows()).any { at ->
        compose.onNodeWithTag(GRID).performScrollToIndex(at)
        settle()
        exists("atlas-story-pair") || exists("atlas-story-person_years")
    }.also { compose.onNodeWithTag(GRID).performScrollToIndex(0) }
    private fun rowsOnScreen() = nodes(SemanticsMatcher("a row") { tag(it).startsWith("atlas-stories-row-") })
    private fun tag(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
    private fun SemanticsNode.isStory() = tag(this).startsWith("atlas-story-")
    private fun titleOf(node: SemanticsNode): String? = node.children.firstNotNullOfOrNull {
        it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
    }

    /** The titles on screen with where they stand, from the top and the left. */
    private fun seen(): List<String> = nodes(SemanticsMatcher("a story") { it.isStory() })
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .filter { it.boundsInRoot.width > 0 }.mapNotNull(::titleOf)

    private companion object {
        const val GRID = "atlas-stories-grid"

        fun at(id: Long, date: LocalDate) = ChangingPicture(id, "IMG_792_$id.png", "Pictures/ATLAS-People/",
            date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + id * 1_000)

        /** 1 to 26: Mila, with Daan in 18 of them and Sam in 8, over seven years. 100 to 339: forty days in six years, nobody. */
        fun pictures(): List<ChangingPicture> {
            val today = LocalDate.now()
            return (1L..26L).map { at(it, today.minusYears(it % 7 + 1).minusDays(40 + it)) } +
                (0L..239L).map { n -> at(100 + n, today.minusYears(n / 40).minusDays(3 + n % 40 * 8)) }
        }

        fun facesOn(id: Long): List<FakeFace> = when (id) {
            in 1L..8L -> listOf(0, 1, 2)
            in 9L..18L -> listOf(0, 1)
            in 19L..26L -> listOf(0)
            else -> emptyList()
        }.mapIndexed { at, who -> FakeFace(who, IndexedFaceBox(0.24f * at + 0.01f, 0.2f, 0.24f * at + 0.22f, 0.5f)) }
    }
}
