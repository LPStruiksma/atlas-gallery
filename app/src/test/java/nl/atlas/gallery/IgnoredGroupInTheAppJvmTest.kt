package nl.atlas.gallery

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2343 in the real MainActivity: a stranger, on [DAANS] photos and without a name, is ignored from the page of
 * their group and stays away. What the store makes of scans and models is in IgnoredFacesStoreTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class IgnoredGroupInTheAppJvmTest : PersonYearsDriver() {

    private fun openPeopleWithAStranger() {
        openPeople(mapOf(MILAS.toInt() to "Mila"))
        waitFor("the stranger in People") { exists(STRANGER) }
    }

    private fun openStranger(row: String = STRANGER) {
        click(row)
        waitFor("the page of the stranger") { exists("atlas-person-page") }
        settle()
    }

    private fun ignoreStranger() {
        openPeopleWithAStranger()
        openStranger()
        choose("atlas-person-ignore")
        waitFor("People without the stranger") { exists(person("Mila")) && !exists(STRANGER) }
    }

    private fun aNewPhotoOf(identity: Int) {
        libraryIs(library.pictures + ChangingPicture(50, "IMG_2343_new.png", "Pictures/ATLAS-Years/", taken(2026, 4, 1)))
        people.scanPhotos(mapOf(50L to listOf(FakeFace(identity))))
        settle()
    }

    private fun row(photos: String) = hasContentDescription("Person without a name, $photos")

    @Test fun twoTapsTakeAStrangerOutOfPeopleAndOneBringsThemBack() {
        openPeopleWithAStranger()
        openStranger()
        openMenu()
        assertEquals(listOf("atlas-person-select", "atlas-person-edit-name", "atlas-person-merge", "atlas-person-remove", "atlas-person-ignore"), menu())
        assertEquals("Ignore this person", text("atlas-person-ignore"))
        click("atlas-person-ignore")
        waitFor("People without the stranger") { exists(person("Mila")) && !exists(STRANGER) }
        assertFalse(exists("atlas-person-page"))
        waitFor("the message") { exists(hasText("This person is ignored")) }
        click("atlas-person-undo")
        waitFor("the stranger is back") { exists(STRANGER) && exists(hasText("This person is back in People")) }
        assertEquals(emptySet<Any>(), people.review().ignoredFaces)
    }

    @Test fun aTurnOfThePhoneAndANewPhotoChangeNothing() {
        ignoreStranger()
        turnThePhone()
        waitFor("People again") { exists(person("Mila")) }
        aNewPhotoOf(1)
        waitFor("People") { exists(person("Mila")) }
        assertFalse("still away", exists(STRANGER))
        openLeftOut(ignored = true)
        waitFor("the stranger, with the new photo") { exists(row("4 photos")) }
        openStranger(IGNORED_GROUP)
        openMenu()
        assertEquals("Add name", text("atlas-person-edit-name"))
        assertEquals("Stop ignoring this person", text("atlas-person-ignore"))
        click("atlas-person-ignore")
        waitFor("the message") { exists(hasText("This person is back in People")) }
        assertTrue("the page stays", exists("atlas-person-page"))
        systemBack()
        waitFor("the list, which is empty now") { exists(hasText("No ignored people")) }
        systemBack()
        waitFor("the page Hidden without that row") { exists("atlas-hidden") && !exists("atlas-ignored-people-open") }
    }

    /** The message may still be there when a scan brings more of the same stranger. */
    @Test fun undoAlsoBringsBackWhatCameMeanwhile() {
        ignoreStranger()
        aNewPhotoOf(1)
        click("atlas-person-undo")
        waitFor("the stranger is back") { exists(STRANGER) && exists(hasText("This person is back in People")) }
        assertEquals(emptySet<Any>(), people.review().ignoredFaces)
    }

    @Test fun whoHasANameStandsFirstAndBackGoesToTheList() {
        ignoreStranger()
        openPerson("Mila")
        choose("atlas-person-ignore")
        waitFor("nobody in People") { !exists(person("Mila")) }
        openHiddenPage()
        assertTrue("both are counted", "2" in text("atlas-ignored-people-open"))
        click("atlas-ignored-people-open")
        waitFor("both") { exists(person("Mila", IGNORED)) && exists(row("3 photos")) }
        assertTrue(nodes(person("Mila", IGNORED)).single().positionInRoot.y < node(IGNORED_GROUP).positionInRoot.y)
        openStranger(IGNORED_GROUP)
        systemBack()
        waitFor("the list again") { exists(person("Mila", IGNORED)) && exists(row("3 photos")) }
    }

    @Test fun aNameEndsItWithOneMessage() {
        ignoreStranger()
        openLeftOut(ignored = true)
        openStranger(IGNORED_GROUP)
        choose("atlas-person-edit-name")
        waitFor("the name page") { exists("atlas-person-name-field") }
        type("atlas-person-name-field", "Daan")
        click("atlas-person-name-save")
        waitFor("the message") { exists(hasText("Named Daan")) }
        assertFalse(exists(hasText("back in People", substring = true)))
        openMenu()
        assertEquals("Ignore this person", text("atlas-person-ignore"))
        assertEquals(emptySet<Any>(), people.review().ignoredFaces)
    }

    @Test fun whenTheirPhotosAreGoneSoIsTheRow() {
        ignoreStranger()
        openLeftOut(ignored = true)
        waitFor("the stranger") { exists(IGNORED_GROUP) }
        libraryIs(library.pictures.filter { it.id <= MILAS })
        waitFor("no empty row") { !exists(IGNORED_GROUP) && exists(hasText("No ignored people")) }
    }

    private companion object {
        const val STRANGER = "atlas-people-unnamed"
        const val IGNORED_GROUP = "atlas-people-ignored-group"
    }
}
