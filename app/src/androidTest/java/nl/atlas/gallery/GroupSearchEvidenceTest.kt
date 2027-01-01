package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GROUPS-1C (#2519), end to end in the real MainActivity on the S24+ display: a role beside a person
 * with the same letters, "my family" on the real keyboard, who that is, and the same word in the bar
 * of Pictures. The people and photos are those of [PersonYearsSetup]: drawn heads, invented names.
 */
@RunWith(AndroidJUnit4::class)
class GroupSearchLightEvidenceTest : GroupSearchEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class GroupSearchDarkEvidenceTest : GroupSearchEvidence(dark = true)

abstract class GroupSearchEvidence(dark: Boolean) : PersonYearsSetup(dark, "1756-group-search") {
    @Test fun aFamilyIsSearchedForByItsName() {
        seedPeople()
        give("Mila", PersonGroups("Daughter", setOf("Family")))
        give("Daan", PersonGroups("Son", setOf("Family", "Rowing club")))
        compose.tap(hasTestTag("atlas-nav-search"))
        // The bar opens with the keyboard, which lifts it: only then does it stand still.
        compose.awaitKeyboardShown()
        compose.tap(hasTestTag("atlas-search-scope-library"))
        shows("atlas-search-start-group")
        evidence("start")

        compose.typeText(hasTestTag(FIELD), "da", KeyboardAfter.Shown)
        shows("atlas-search-group-suggestion")
        shows("atlas-search-person-suggestion")
        evidence("group-beside-a-person")

        compose.onNodeWithTag(FIELD).performTextClearance()
        compose.typeText(hasTestTag(FIELD), "my family", KeyboardAfter.Shown)
        compose.onNodeWithTag(FIELD).performImeAction()
        shows(CHIP)
        shows(hasTestTag(CHIP) and hasAnyDescendant(hasText("Family \u00B7 2")))
        evidence("chip")
        compose.tap(hasTestTag(CHIP))
        shows("atlas-search-group-people")
        evidence("who-that-is")
        compose.tap(hasTestTag("atlas-search-group-person") and hasText("Daan"))
        shows("atlas-search-person-chip")
        gone(CHIP)

        // The same word in the bar of Pictures.
        compose.tap(hasTestTag("atlas-nav-photos"))
        compose.tap(hasTestTag("atlas-nav-search"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "family", KeyboardAfter.Shown)
        shows("atlas-scoped-group-suggestion")
        evidence("in-pictures")
    }

    private fun shows(tag: String) = shows(hasTestTag(tag))
    private fun shows(what: SemanticsMatcher) = compose.awaitThat("${what.description} is there", WAIT_MS) {
        compose.exists(what, useUnmergedTree = true)
    }

    private companion object {
        const val FIELD = "atlas-search-field"
        const val CHIP = "atlas-search-group-chip"
    }
}
