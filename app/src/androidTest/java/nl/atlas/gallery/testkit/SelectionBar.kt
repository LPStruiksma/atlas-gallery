package nl.atlas.gallery.testkit

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule

/**
 * Favourite for the chosen photos, wherever the bar has it: beside Share and Delete, or in More when
 * large text leaves no room for its name (ONE-9 #1226).
 */
fun ComposeTestRule.tapFavouriteOfSelection() {
    val direct = hasTestTag("atlas-selection-favourite")
    awaitThat("the selection bar") { exists(hasTestTag("atlas-selection-trash")) }
    if (exists(direct)) return tap(direct)
    tap(hasTestTag("atlas-selection-more"))
    val inMore = hasTestTag("atlas-selection-more-favourite")
    awaitThat("Favourite in More") { exists(inMore) }
    tap(inMore)
}
