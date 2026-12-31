package nl.atlas.gallery

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PEOPLE-GROUPS (#1756), end to end in the real MainActivity on the S24+ display: a role and
 * associations chosen and typed on the real keyboard, under the name on the page, and Undo.
 * The people and photos are those of [PersonYearsSetup]: drawn heads, invented names.
 */
@RunWith(AndroidJUnit4::class)
class PersonGroupsLightEvidenceTest : PersonGroupsEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class PersonGroupsDarkEvidenceTest : PersonGroupsEvidence(dark = true)

abstract class PersonGroupsEvidence(dark: Boolean) : PersonYearsSetup(dark, "1756-person-groups") {
    @Test fun aRoleAndAssociationsChosenTypedSeenAndUndone() {
        seedPeople()
        openPerson("Mila", PERSON)
        choose("atlas-person-groups-open")
        compose.waitForNode(hasTestTag(SHEET), WAIT_MS, useUnmergedTree = true)
        evidence("sheet-empty")
        compose.tap(hasTestTag("atlas-person-role-daughter"))
        compose.tap(hasTestTag("atlas-person-association-own"))
        compose.typeText(hasTestTag("atlas-person-association-field"), "Rowing club", KeyboardAfter.Shown)
        evidence("sheet-typing")
        compose.tap(hasTestTag("atlas-person-groups-save"))
        gone(SHEET)
        line("Daughter, Family, Rowing club")
        evidence("under-the-name")

        // One association less, and back with Undo.
        compose.tap(hasTestTag(LINE))
        compose.waitForNode(hasTestTag(SHEET), WAIT_MS, useUnmergedTree = true)
        evidence("sheet-chosen")
        compose.tap(hasTestTag("atlas-person-association-family"))
        compose.tap(hasTestTag("atlas-person-groups-save"))
        gone(SHEET)
        line("Daughter, Rowing club")
        compose.waitForNode(hasText("Role and association saved"), WAIT_MS, useUnmergedTree = true)
        evidence("undo")
        compose.tap(hasTestTag("atlas-person-undo"))
        line("Daughter, Family, Rowing club")
    }

    private fun line(words: String) = compose.awaitThat("\"$words\" under the name", WAIT_MS) {
        compose.exists(hasTestTag(LINE), useUnmergedTree = true) && text(LINE) == words
    }

    private companion object {
        const val SHEET = "atlas-person-groups-sheet"
        const val LINE = "atlas-person-groups"
    }
}
