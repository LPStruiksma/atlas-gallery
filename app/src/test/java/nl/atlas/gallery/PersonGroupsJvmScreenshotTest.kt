package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeopleui.PersonGroupsDraft
import nl.atlas.gallery.featurepeopleui.PersonGroupsSheetContent
import nl.atlas.gallery.featurepeopleui.SuggestedAssociation
import nl.atlas.gallery.featurepeopleui.suggestionReason
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #1756: the role and association sheet and the words under a name, light and dark. Invented people. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonGroupsJvmScreenshotTest {
    private val known = PersonGroupState(mapOf("a" to PersonGroups("Friend", setOf("University of Amsterdam", "Rowing")),
        "b" to PersonGroups("Neighbour", setOf("Rowing"))))

    private fun sheet(name: String, person: String, opened: PersonGroups, font: Float = 1f, change: PersonGroupsDraft.() -> Unit = {}) {
        val draft = PersonGroupsDraft(opened, known).apply(change)
        val pair = jvmScreenshot(name) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.3f)), Alignment.BottomCenter) {
                    PersonGroupsSheetContent(person, draft, {}, {}, Modifier.heightIn(max = 730.dp)
                        .background(MaterialTheme.colorScheme.background))
                }
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    private fun page(name: String, person: String, groups: String, font: Float = 1f) {
        val pair = jvmScreenshot(name) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                PersonPageScreen(ui = PersonPageUi(person, emptyList(), hidden = false, mayHide = true, groups = groups),
                    gridState = rememberLazyGridState(), catalogueEpoch = 1L, portrait = {}, onBack = {}, onOpen = {},
                    onDialog = {}, nameDialog = {}, mergePicker = {}, onHide = {}, selectedUris = null, onSelectionChange = {},
                    onRemoveSelected = null, confirmMerge = {}, onChangePortrait = {}, onGroups = {})
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Test fun nothingChosen() = sheet("person-groups-empty", "Mila", PersonGroups())
    @Test fun aMother() = sheet("person-groups-mother", "Nora", PersonGroups()) { tapRole("Mother") }
    @Test fun ownWords() = sheet("person-groups-own-word", "Anne Marie van den Berg-Jansen",
        PersonGroups("Best man", setOf("Rowing"))) { typeAssociation("Chess club") }
    @Test fun offered() = sheet("person-groups-offered", "Cas", PersonGroups("Friend")) { suggested = OFFERS }
    @Test fun offeredInLargeText() = sheet("person-groups-offered-200", "Cas", PersonGroups(), font = 2f) { suggested = OFFERS.take(1) }
    @Test fun offeredUnderTheName() {
        val pair = jvmScreenshot("person-page-groups-hint") {
            PersonPageScreen(ui = PersonPageUi("Cas", emptyList(), hidden = false, mayHide = true, groupsHint = "Perhaps Rowing?"),
                gridState = rememberLazyGridState(), catalogueEpoch = 1L, portrait = {}, onBack = {}, onOpen = {},
                onDialog = {}, nameDialog = {}, mergePicker = {}, onHide = {}, selectedUris = null, onSelectionChange = {},
                onRemoveSelected = null, confirmMerge = {}, onChangePortrait = {}, onGroups = {})
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }
    @Test fun refused() = sheet("person-groups-refused", "Mila", PersonGroups("Friend")) {
        problem = "Your roles and associations could not be read. Nothing was changed." }
    @Test fun largeText() = sheet("person-groups-200", "Mila", PersonGroups("Friend", setOf("University of Amsterdam")), font = 2f)
    @Test fun underTheName() = page("person-page-groups", "Nora", "Mother, Family")
    @Test fun aLongLine() = page("person-page-groups-long", "Anne Marie van den Berg-Jansen",
        "Best man, University of Amsterdam, Rowing, Chess club, Book club, Work")
    @Test fun aLongLineInLargeText() = page("person-page-groups-200", "Mila", "Friend, University of Amsterdam, Rowing, Chess club", 2f)

    private companion object {
        val OFFERS = listOf(SuggestedAssociation("Rowing", suggestionReason(listOf("Ann", "Bo", "Dee", "Eve"), 14, 17)),
            SuggestedAssociation("University of Amsterdam", suggestionReason(listOf("Lotte de Vries", "Bo"), 6, 6)))
    }
}
