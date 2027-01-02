package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace

/** The Stories page of the real app, with invented people ([PersonYearsDriver]). */
internal abstract class StoriesDriver(pictures: List<ChangingPicture>, facesOf: (Long) -> List<FakeFace>) :
    PersonYearsDriver(pictures, facesOf) {

    protected fun openStories() {
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
    }

    /** Further down on the page, and further on in a row, counts too: only what is near the screen is built. */
    protected fun found(title: String) = found(hasText(title))
    protected fun foundTag(tag: String) = found(hasTestTag(tag))
    private fun found(what: SemanticsMatcher): Boolean {
        for (at in 0..6) {
            if (runCatching { compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(at) }.isFailure) break
            settle()
            if (exists(what)) return true
            for (row in nodes(SemanticsMatcher("a row") { it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-stories-row-") })) {
                val list = row.children.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null } ?: continue
                for (tile in 1..8) {
                    if (runCatching { compose.runOnUiThread { check(list.config[SemanticsActions.ScrollToIndex].action!!(tile)) } }.isFailure) break
                    settle()
                    if (exists(what)) return true
                }
            }
        }
        return false
    }
}
