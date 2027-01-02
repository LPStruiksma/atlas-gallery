package nl.atlas.gallery

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #2343, end to end in the real MainActivity on the S24+ display: a stranger, who has no name, is ignored from
 * the page of their group, comes back with Undo, and stands on the list of ignored people under who has a name.
 * The people and photos are those of [PersonYearsSetup]: drawn heads, invented names.
 */
@RunWith(AndroidJUnit4::class)
class IgnoredGroupLightEvidenceTest : IgnoredGroupEvidence(dark = false) {
    @Test fun ignoredUndoneAndFoundOnTheList() = wholeWay()
}

@RunWith(AndroidJUnit4::class)
class IgnoredGroupDarkEvidenceTest : IgnoredGroupEvidence(dark = true) {
    @Test fun ignoredUndoneAndFoundOnTheList() = wholeWay()
}

@RunWith(AndroidJUnit4::class)
class IgnoredGroupLargeTextEvidenceTest : IgnoredGroupEvidence(dark = false, fontScale = 2f) {
    @Test fun theMenuAndTheListWithLargeText() {
        seedPeople(stranger = "Daan")
        ignoreFromThePage()
        list()
    }
}

abstract class IgnoredGroupEvidence(dark: Boolean, fontScale: Float = 1f) :
    PersonYearsSetup(dark, "2343-ignored-group", fontScale) {

    protected fun wholeWay() {
        seedPeople(stranger = "Daan")
        ignoreFromThePage()
        says("This person is ignored")
        evidence("undo")
        compose.tap(hasTestTag("atlas-person-undo"))
        compose.awaitThat("the stranger is back", WAIT_MS) { there(STRANGER) }
        says("This person is back in People")
        assertEquals(emptySet<Any>(), review().ignoredFaces)

        ignoreFromThePage(shot = false)
        list()
        openStranger(IGNORED_GROUP)
        menu()
        evidence("menu-ignored")
        compose.tap(hasTestTag("atlas-person-ignore"))
        says("This person is back in People")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("the list without the stranger", WAIT_MS) { listed("Mila", IGNORED) && !there(IGNORED_GROUP) }
        ignore("Mila", false)
        says("No ignored people")
        evidence("nobody")
    }

    protected fun ignoreFromThePage(shot: Boolean = true) {
        // With large text their row stands below the screen.
        compose.awaitInList("atlas-people-home", hasTestTag(STRANGER), WAIT_MS)
        openStranger(STRANGER)
        menu()
        if (shot) evidence("menu")
        compose.tap(hasTestTag("atlas-person-ignore"))
        compose.awaitThat("the stranger ignored", WAIT_MS) { review().ignoredFaces.isNotEmpty() }
        compose.awaitInList("atlas-people-home", row("Mila", PERSON), WAIT_MS)
        compose.awaitThat("People without the stranger", WAIT_MS) { !there(STRANGER) }
    }

    /** The list of ignored people with the stranger only, and then with somebody who has a name. */
    protected fun list() {
        messageGone()
        compose.openLeftOutPeople(ignored = true)
        compose.awaitThat("the stranger with their photos", WAIT_MS) {
            compose.exists(hasContentDescription("Person without a name, 3 photos"), useUnmergedTree = true)
        }
        faces(1)
        evidence("only-groups")
        ignore("Mila", true)
        compose.awaitThat("both", WAIT_MS) { listed("Mila", IGNORED) && there(IGNORED_GROUP) }
        faces(2)
        evidence("list")
    }

    /** Every row shows the face, not the neutral picture of a person. */
    private fun faces(rows: Int) = compose.awaitThat("the faces of $rows", WAIT_MS) {
        compose.onAllNodes(hasTestTag("atlas-person-face"), useUnmergedTree = true).fetchSemanticsNodes().size == rows
    }

    private fun openStranger(row: String) {
        messageGone()
        compose.awaitScreenStill(LOG)
        compose.tap(hasTestTag(row))
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
    }

    /** The message of the step before lies over the lower rows for some seconds, and would take a tap on them. */
    private fun messageGone() =
        compose.awaitThat("no message over the rows", WAIT_MS) { !there("atlas-selection-result") }

    private fun menu() {
        compose.awaitScreenStill(LOG)
        compose.tap(hasTestTag("atlas-header-more"))
        compose.waitForNode(hasTestTag("atlas-person-ignore"), WAIT_MS, useUnmergedTree = true)
    }

    private fun there(tag: String) = compose.exists(hasTestTag(tag), useUnmergedTree = true)
    private fun says(words: String) = compose.waitForNode(hasText(words), WAIT_MS, useUnmergedTree = true)

    private companion object {
        const val STRANGER = "atlas-people-unnamed"
        const val IGNORED_GROUP = "atlas-people-ignored-group"
    }
}
