package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #182 (FIND-3) in the real MainActivity: a tap on a month in the Search tab shows that month's photos at once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class SearchTabMonthInTheAppJvmTest : PersonYearsDriver(PICTURES) {
    /** The photos whose middle is above the navigation pill, so a finger reaches them without scrolling. */
    private fun inSight(): Set<Int> {
        val pill = node("atlas-nav-pill").boundsInRoot.top
        return nodes(SemanticsMatcher("a photo") { TILE.matches(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) })
            .filter { it.layoutInfo.isPlaced && it.size.height > 0 && it.positionInRoot.y + it.size.height / 2 < pill }
            .mapTo(HashSet()) { TILE.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }
    }

    @Test fun aTappedMonthShowsItsPhotosWithoutScrolling() {
        waitFor("the slab") { exists("atlas-nav-search") }
        click("atlas-nav-albums")
        waitFor("Collections") { exists("atlas-collections-landing") }
        click("atlas-nav-search")
        waitFor("the Search tab") { exists(FIELD) }
        // An earlier search, which has its place under the empty field.
        type(FIELD, "harbour")
        compose.onNodeWithTag(FIELD).performImeAction()
        settle()
        compose.onNodeWithTag(FIELD).performTextClearance()
        waitFor("the earlier search") { exists("atlas-search-recents") }

        type(FIELD, "jun")
        click(hasContentDescription("Date June 2021, add as filter"))
        waitFor("June's photos in sight", { "in sight ${inSight()}; ${words()}" }) { inSight() == setOf(1, 2, 3) }
    }

    private fun words() = nodes(SemanticsMatcher("words") { it.config.getOrNull(SemanticsProperties.Text) != null })
        .map { "${it.config[SemanticsProperties.Text].first().text} @${it.boundsInRoot.top.toInt()}" }

    private companion object {
        const val FIELD = "atlas-search-field"
        val TILE = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        val PICTURES = (1L..3L).map { ChangingPicture(it, "garden_$it.png", "Pictures/ATLAS-Month/", taken(2021, 6, it.toInt())) } +
            (4L..30L).map { ChangingPicture(it, "harbour_$it.png", "Pictures/ATLAS-Month/", taken(2022, 1, it.toInt())) }
    }
}
