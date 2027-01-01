package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** PEOPLE-GROUPS (#1756) in the real MainActivity: a role and associations, chosen, seen, undone and followed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PersonGroupsInTheAppJvmTest : PersonYearsDriver() {
    private fun saved() = people.groupsFile().read().members
    private fun selected(tag: String) = node(tag).config.getOrNull(SemanticsProperties.Selected)

    private fun openSheet() {
        choose("atlas-person-groups-open")
        waitFor("the sheet") { exists(SHEET) }
    }
    private fun save() {
        click("atlas-person-groups-save")
        waitFor("the sheet is closed") { !exists(SHEET) }
    }

    @Test fun aRoleAndAnAssociationStandUnderTheNameAndUndoTakesThemAway() {
        openPeople()
        openPerson("Mila")
        assertFalse("the page looks as it did", exists(LINE))
        openSheet()
        click("atlas-person-role-daughter")
        assertEquals("filled in, in sight", true, selected("atlas-person-association-family"))
        click("atlas-person-association-own")
        type("atlas-person-association-field", "Rowing")
        save()
        waitFor("the words under the name") { exists(LINE) }
        assertEquals("Daughter, Family, Rowing", text(LINE))
        assertEquals(PersonGroups("Daughter", setOf("Family", "Rowing")), saved()[mila.value])
        // The words themselves open the sheet again, with what is chosen.
        click(LINE)
        waitFor("the sheet") { exists(SHEET) }
        assertEquals(true, selected("atlas-person-role-daughter"))
        click("atlas-person-association-rowing")
        save()
        waitFor("one association less") { text(LINE) == "Daughter, Family" }
        click("atlas-person-undo")
        waitFor("it is back") { text(LINE) == "Daughter, Family, Rowing" }
        assertTrue(exists(hasText("Role and association are as they were")))
        systemBack()
        openPerson("Daan")
        assertFalse("nobody else has them", exists(LINE))
        openSheet()
        assertEquals("but they are offered", false, selected("atlas-person-association-rowing"))
    }

    @Test fun turningThePhoneKeepsWhatWasTypedAndClosingSavesNothing() {
        openPeople()
        openPerson("Mila")
        openSheet()
        click("atlas-person-role-own")
        type("atlas-person-role-field", "Goddaughter")
        turnThePhone()
        waitFor("the sheet again") { exists(SHEET) }
        assertEquals("Goddaughter", node("atlas-person-role-field").config.getOrNull(SemanticsProperties.EditableText)?.text)
        click("atlas-person-groups-close")
        waitFor("the sheet is closed") { !exists(SHEET) }
        assertFalse(exists(LINE))
        assertEquals(emptyMap<String, PersonGroups>(), saved())
    }

    @Test fun theyFollowAMergeAndARename() {
        openPeople()
        openPerson("Mila")
        openSheet()
        click("atlas-person-role-daughter")
        save()
        val daan = people.review().names.entries.single { it.value == "Daan" }.key
        people.edit(PeopleReviewAction.RenamePerson(daan, "Daniel"))
        people.edit(PeopleReviewAction.MergePeople(mila, daan))
        assertEquals(mapOf(daan.value to PersonGroups("Daughter", setOf("Family"))), saved())
    }

    @Test fun aRoleTappedAfterTypingOneIsTheOneThatIsSaved() {
        openPeople()
        openPerson("Mila")
        openSheet()
        click("atlas-person-role-own")
        type("atlas-person-role-field", "Nanny")
        click("atlas-person-role-friend")
        assertEquals(true, selected("atlas-person-role-friend"))
        save()
        waitFor("the words under the name") { exists(LINE) }
        assertEquals("Friend", text(LINE))
        assertEquals(PersonGroups("Friend"), saved()[mila.value])
    }

    @Test fun anUnreadableFileIsSaidAndKept() {
        val file = java.io.File(org.robolectric.RuntimeEnvironment.getApplication().filesDir, "people/person-groups-v1.txt")
        file.parentFile!!.mkdirs()
        file.writeText("not this one")
        openPeople()
        openPerson("Mila")
        waitFor("what is wrong") { exists(LINE) }
        assertEquals("Role and association could not be read", text(LINE))
        openSheet()
        click("atlas-person-role-friend")
        click("atlas-person-groups-save")
        waitFor("why") { exists("atlas-person-groups-note") }
        assertEquals("Your roles and associations could not be read. Nothing was changed.", text("atlas-person-groups-note"))
        assertEquals("not this one", file.readText())
    }

    private companion object {
        const val SHEET = "atlas-person-groups-sheet"
        const val LINE = "atlas-person-groups"
    }
}
