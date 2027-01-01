package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GROUPS-1C (#2519), end to end in the real MainActivity on the S24+ display: People narrowed to one
 * association from the View sheet, a person opened and Back to the same list, and everybody again.
 * The people and photos are those of [PersonYearsSetup]: drawn heads, invented names.
 */
@RunWith(AndroidJUnit4::class)
class PeopleByAssociationLightEvidenceTest : PeopleByAssociationEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class PeopleByAssociationDarkEvidenceTest : PeopleByAssociationEvidence(dark = true)

abstract class PeopleByAssociationEvidence(dark: Boolean) : PersonYearsSetup(dark, "2519-people-by-association") {
    @Test fun onlyThePeopleOfOneAssociation() {
        seedPeople()
        give("Mila", PersonGroups("Daughter", setOf("Family")))
        compose.tap(hasTestTag("atlas-people-view"))
        shows(hasTestTag(FAMILY))
        evidence("view-sheet")
        compose.tap(hasTestTag(FAMILY))
        onlyMila()
        shows(hasTestTag(CHIP) and hasAnyDescendant(hasText("Family \u00B7 1")))
        evidence("family")

        openPerson("Mila", PERSON)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        onlyMila()

        compose.tap(hasTestTag("atlas-search-group-remove"))
        gone(CHIP)
        compose.awaitThat("everybody again", WAIT_MS) { listed("Mila", PERSON) && listed("Daan", PERSON) }
        evidence("everybody")
    }

    private fun onlyMila() =
        compose.awaitThat("only Mila", WAIT_MS) { listed("Mila", PERSON) && !listed("Daan", PERSON) }

    private fun shows(what: SemanticsMatcher) = compose.awaitThat("${what.description} is there", WAIT_MS) {
        compose.exists(what, useUnmergedTree = true)
    }

    private companion object {
        const val FAMILY = "atlas-people-show-group:label:family"
        const val CHIP = "atlas-search-group-chip"
    }
}
