package nl.atlas.gallery

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import java.time.LocalDate
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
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
 * YEARS-1 (#586) in the real MainActivity: a person through the years, their age, and ignoring
 * somebody. The emulator journey (PersonYearsJourneyTest) adds the real keyboard, bars and pixels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PersonYearsInTheAppJvmTest : PersonYearsDriver() {

    // ---- The Story ------------------------------------------------------------

    @Test fun theStoryOpensFromThePersonsPageAndClosesBackToIt() {
        openPeople()
        openPerson("Mila")
        waitFor("the row of the Story") { exists(ROW) }
        val row = node(ROW)
        assertEquals("Through the years, 2018 to 2026", said(row))
        assertEquals("TalkBack says it opens something", Role.Button, row.config.getOrNull(SemanticsProperties.Role))
        assertTrue("above the order line",
            row.positionInRoot.y + row.size.height <= node("atlas-photos-sort").positionInRoot.y + 1f)
        openYears()
        assertEquals("Mila, 2018, photo 1 of 10", photo())
        assertFalse("the bottom bar is away", exists("atlas-nav-albums"))
        assertFalse("no age without a birth date", exists("atlas-story-age"))
        assertEquals(YEARS.map { "$it, 2 photos" }, YEARS.map { said(node("atlas-story-year-$it")) })
        click("atlas-story-pause")
        click("atlas-story-year-2022")
        settle()
        assertEquals("Mila, 2022, photo 5 of 10", photo())
        assertEquals("2022", text("atlas-story-year"))
        assertTrue(node("atlas-story-year-2022").config[SemanticsProperties.Selected])
        click("atlas-story-next")
        click("atlas-story-next")
        settle()
        assertEquals("Mila, 2024, photo 7 of 10", photo())
        click("atlas-story-previous")
        settle()
        assertEquals("Mila, 2022, photo 6 of 10", photo())
        systemBack()
        waitFor("the person's page") { exists("atlas-person-page") && exists(ROW) }
        assertFalse(exists(PLAYER))
        systemBack()
        waitFor("People") { exists(person("Mila")) }
    }

    /** A tap on the year that is on screen used up the one step this photo may take: after it nothing worked any more, Back included. */
    @Test fun aTapOnTheYearOnScreenLeavesEveryButtonWorking() {
        openPeople()
        openPerson("Mila")
        openYears()
        click("atlas-story-pause")
        click("atlas-story-year-2018")
        settle()
        assertEquals("Mila, 2018, photo 1 of 10", photo())
        click("atlas-story-year-2022")
        settle()
        assertEquals("Mila, 2022, photo 5 of 10", photo())
        click("atlas-story-year-2022")
        click("atlas-story-next")
        settle()
        assertEquals("Mila, 2022, photo 6 of 10", photo())
        click("atlas-story-year-2022")
        settle()
        assertEquals("the first of that year", "Mila, 2022, photo 5 of 10", photo())
        click("atlas-story-year-2022")
        click("atlas-story-pause")
        assertEquals("Pause", text("atlas-story-pause"))
        click("atlas-story-year-2022")
        systemBack()
        waitFor("the person's page") { exists("atlas-person-page") && !exists(PLAYER) }
    }

    @Test fun theLastPhotoEndsOnThePersonsPage() {
        openPeople()
        openPerson("Mila")
        openYears()
        click("atlas-story-year-2026")
        click("atlas-story-next")
        settle()
        assertEquals("Mila, 2026, photo 10 of 10", photo())
        click("atlas-story-next")
        waitFor("the person's page") { exists("atlas-person-page") }
    }

    @Test fun nobodyWithoutEnoughYearsHasARow() {
        openPeople()
        openPerson("Daan")
        settle()
        settle()
        assertFalse(exists(ROW))
        assertTrue("the page is there", exists("atlas-photos-sort"))
    }

    @Test fun storiesHasTheSameStory() {
        openPeople()
        systemBack()
        waitFor("Collections") { exists("atlas-collections-landing") }
        compose.runOnUiThread { vm.editNav { it.copy(tab = 1, storiesOpen = true, collectionsLandingOpen = false) } }
        waitFor("Mila's card") { exists(hasText("Mila")) && exists(hasText("2018 to 2026")) }
        assertFalse("nobody else has one", exists(hasText("Daan")))
        click("atlas-story-person_years")
        waitFor("the player") { photo() == "Mila, 2018, photo 1 of 10" }
        // It ends where it was opened.
        systemBack()
        waitFor("the overview") { !exists(PLAYER) && exists(hasText("2018 to 2026")) }
    }

    @Test fun turningThePhoneKeepsThePhotoAndThePause() {
        openPeople()
        openPerson("Mila")
        openYears()
        click("atlas-story-pause")
        click("atlas-story-year-2024")
        settle()
        turnThePhone()
        waitFor("the same photo") { photo() == "Mila, 2024, photo 7 of 10" }
        assertEquals("Play", text("atlas-story-pause"))
        systemBack()
        waitFor("the person's page") { exists("atlas-person-page") && exists(ROW) }
    }

    @Test fun aPhotoThatIsGoneLeavesTheStoryAndAnEmptyStoryClosesItself() {
        openPeople()
        openPerson("Mila")
        openYears()
        click("atlas-story-pause")
        click("atlas-story-year-2022")
        settle()
        // Three of 2018 are deleted in another app: this photo stays, one place earlier.
        libraryIs(library.pictures.filterNot { it.id in 2L..4L })
        waitFor("the same photo") { photo() == "Mila, 2022, photo 4 of 9" }
        assertEquals("2018, 1 photo", said(node("atlas-story-year-2018")))
        assertEquals("still paused", "Play", text("atlas-story-pause"))
        // Then the photo on screen itself, with the rest of its year.
        libraryIs(library.pictures.filterNot { it.id in 9L..12L })
        waitFor("a photo of another year") { exists(PLAYER) && !exists("atlas-story-year-2022") && photo() != null }
        // Only one year is left: no Story any more.
        libraryIs(library.pictures.filter { it.id > 16 })
        waitFor("the person's page") { exists("atlas-person-page") && !exists(PLAYER) }
        settle()
        assertFalse(exists(ROW))
    }

    @Test fun aPhotoThatCannotBeReadSaysSoAndTheStoryGoesOn() {
        startWith(library.pictures.map { if (it.takenAtMillis < taken(2019, 1, 1)) it.copy(readable = false) else it })
        openPeople()
        openPerson("Mila")
        openYears()
        waitFor("the reason") { exists(hasText("This photo can't be opened")) }
        assertEquals("Mila, 2018, photo 1 of 10, can't be opened", photo())
        click("atlas-story-year-2020")
        settle()
        assertEquals("Mila, 2020, photo 3 of 10", photo())
        assertFalse(exists(hasText("This photo can't be opened")))
    }

    @Test fun theRowAndTheStoryAreThereWhileTheirPhotosStillLoad() {
        openPeople()
        library.holdImages = true
        openPerson("Mila")
        waitFor("the row of the Story") { exists(ROW) }
        settle()
        val height = node(ROW).size.height
        openYears()
        assertEquals("Mila, 2018, photo 1 of 10", photo())
        assertFalse("loading is not damaged", exists("atlas-years-unreadable"))
        systemBack()
        library.holdImages = false
        waitFor("the person's page") { exists(ROW) }
        settle()
        assertEquals("nothing moves when they arrive", height, node(ROW).size.height)
        assertFalse(exists("atlas-years-unreadable"))
    }

    // ---- The birth date -------------------------------------------------------

    @Test fun aTypedBirthDateGivesTheAgeOnEveryPhoto() {
        openPeople()
        openPerson("Mila")
        choose("atlas-person-birth-date")
        waitFor("the sheet") { exists("atlas-birth-date") }
        assertFalse("nothing to clear yet", exists("atlas-birth-date-clear"))
        type("atlas-birth-date-day", "20")
        type("atlas-birth-date-month", "8")
        type("atlas-birth-date-year", "2018")
        assertEquals("August 20, 2018", text("atlas-birth-date-note"))
        click("atlas-birth-date-save")
        waitFor("the sheet is closed") { !exists("atlas-birth-date") }
        assertEquals(LocalDate.of(2018, 8, 20), people.review().birthDates[mila])
        openYears()
        assertEquals("nothing but the year before that date", "Mila, 2018, photo 1 of 10", photo())
        click("atlas-story-pause")
        click("atlas-story-year-2020")
        settle()
        assertEquals("Mila, 2020, age 1, photo 3 of 10", photo())
        assertEquals("Age 1", text("atlas-story-age"))
        systemBack()
        waitFor("the person's page") { exists("atlas-person-page") }
        choose("atlas-person-birth-date")
        waitFor("the sheet with that date") { exists("atlas-birth-date-clear") }
        click("atlas-birth-date-clear")
        waitFor("the sheet is closed") { !exists("atlas-birth-date") }
        assertEquals(emptyMap<Any, Any>(), people.review().birthDates)
    }

    @Test fun aDateThatDoesNotExistIsRefusedAndTurningKeepsWhatWasTyped() {
        openPeople()
        openPerson("Mila")
        choose("atlas-person-birth-date")
        waitFor("the sheet") { exists("atlas-birth-date") }
        type("atlas-birth-date-day", "31")
        type("atlas-birth-date-month", "2")
        assertEquals("no complaint while it is being typed", "", text("atlas-birth-date-note"))
        type("atlas-birth-date-year", "2003")
        assertEquals("Enter a valid date.", text("atlas-birth-date-note"))
        click("atlas-birth-date-save")
        settle()
        assertTrue("it stays open", exists("atlas-birth-date"))
        assertEquals(emptyMap<Any, Any>(), people.review().birthDates)
        turnThePhone()
        waitFor("the sheet again") { exists("atlas-birth-date") }
        assertEquals(listOf("31", "2", "2003"), listOf("day", "month", "year").map { typed("atlas-birth-date-$it") })
        assertEquals("Enter a valid date.", text("atlas-birth-date-note"))
    }

    @Test fun saveOnAnEmptyFormSaysWhatIsMissing() {
        openPeople()
        openPerson("Mila")
        choose("atlas-person-birth-date")
        waitFor("the sheet") { exists("atlas-birth-date") }
        click("atlas-birth-date-save")
        settle()
        assertEquals("Enter a valid date.", text("atlas-birth-date-note"))
        assertTrue(exists("atlas-birth-date"))
    }

    // ---- Ignore ---------------------------------------------------------------

    @Test fun ignoringSomebodyTakesThemOutOfPeopleAndTurningThePhoneChangesNothing() {
        openPeople()
        openPerson("Mila")
        openMenu()
        assertEquals(listOf("atlas-person-select", "atlas-person-edit-name", "atlas-person-change-picture", "atlas-person-merge",
            "atlas-person-remove", "atlas-person-birth-date", "atlas-person-groups-open", "atlas-person-hide", "atlas-person-ignore"), menu())
        click("atlas-person-ignore")
        waitFor("People without Mila") { exists(person("Daan")) && !exists(person("Mila")) }
        assertFalse(exists("atlas-person-page"))
        waitFor("the message") { exists(hasText("Mila is ignored")) }
        assertEquals("Mila", people.review().names[mila])
        turnThePhone()
        waitFor("People again") { exists(person("Daan")) }
        settle()
        assertFalse("still out after a turn of the phone", exists(person("Mila")))
    }

    @Test fun undoBringsAnIgnoredPersonBackAlsoWhenAPhotoCameInMeanwhile() {
        openPeople()
        openPerson("Mila")
        choose("atlas-person-ignore")
        waitFor("the message") { exists(hasText("Mila is ignored")) && exists("atlas-person-undo") }
        libraryIs(library.pictures + ChangingPicture(50, "IMG_586_new.png", "Pictures/ATLAS-Years/", taken(2026, 4, 1)))
        people.scanPhotos(mapOf(50L to listOf(FakeFace(1))))
        click("atlas-person-undo")
        waitFor("Mila is back") { exists(person("Mila")) && exists(hasText("Mila is back in People")) }
    }

    @Test fun anIgnoredPersonStaysOutWhenANewPhotoOfThemArrives() {
        openPeople()
        openPerson("Mila")
        choose("atlas-person-ignore")
        waitFor("People without Mila") { exists(person("Daan")) && !exists(person("Mila")) }
        libraryIs(library.pictures + ChangingPicture(50, "IMG_586_new.png", "Pictures/ATLAS-Years/", taken(2026, 4, 1)))
        people.scanPhotos(mapOf(50L to listOf(FakeFace(0))))
        settle()
        waitFor("People") { exists(person("Daan")) }
        assertFalse(exists(person("Mila")))
        openLeftOut(ignored = true)
        waitFor("the ignored people") { exists(person("Mila", IGNORED)) }
        assertFalse("nothing to split here", exists("atlas-hidden-needs-splitting-open"))
        openPerson("Mila", IGNORED)
        assertFalse("no Story while ignored", exists(ROW))
        openMenu()
        assertFalse("nothing to hide", "atlas-person-hide" in menu())
        assertEquals("Stop ignoring this person", text("atlas-person-ignore"))
        click("atlas-person-ignore")
        waitFor("the message") { exists(hasText("Mila is back in People")) }
        waitFor("the Story is back") { exists(ROW) }
    }

    @Test fun whoIsHiddenAndIgnoredIsStillHiddenAfterwardsAndCanBeShown() {
        openPeople()
        people.edit(PeopleReviewAction.SetPersonHidden(mila, true))
        waitFor("People without Mila") { exists(person("Daan")) && !exists(person("Mila")) }
        openLeftOut(ignored = false)
        openPerson("Mila", HIDDEN)
        choose("atlas-person-ignore")
        waitFor("the list of hidden people without her") { exists("atlas-people-hidden") && !exists(person("Mila", HIDDEN)) }
        systemBack()
        // Nobody is hidden any more, but somebody is ignored.
        waitFor("the page Hidden") { exists("atlas-ignored-people-open") && !exists("atlas-hidden-people-open") }
        click("atlas-ignored-people-open")
        settle()
        openPerson("Mila", IGNORED)
        openMenu()
        assertFalse("neither Hide nor Show while ignored", "atlas-person-hide" in menu())
        click("atlas-person-ignore")
        waitFor("the message") { exists(hasText("Mila is no longer ignored, but still hidden")) }
        settle()
        openMenu()
        assertEquals("Show this person", text("atlas-person-hide"))
        click("atlas-person-hide")
        settle()
        assertEquals(emptySet<Any>(), people.review().hidden)
        assertEquals(emptySet<Any>(), people.review().ignored)
    }

    @Test fun anIgnoredPersonsOpenStoryCloses() {
        openPeople()
        openPerson("Mila")
        openYears()
        people.ignore(mila)
        waitFor("the player is closed") { !exists(PLAYER) && exists("atlas-person-page") }
        settle()
        assertFalse(exists(ROW))
    }

    @Test fun hiddenNamesPeopleOnlyOnceThereIsSomebody() {
        openPeople()
        openHiddenPage()
        settle()
        assertFalse("nobody is hidden", exists("atlas-hidden-people-open"))
        assertFalse("nobody is ignored", exists("atlas-ignored-people-open"))
        people.edit(PeopleReviewAction.SetPersonHidden(mila, true))
        waitFor("the row of hidden people") { exists("atlas-hidden-people-open") }
        click("atlas-hidden-people-open")
        waitFor("Mila") { exists(person("Mila", HIDDEN)) }
        turnThePhone()
        waitFor("the same page") { exists(person("Mila", HIDDEN)) }
        systemBack()
        waitFor("Hidden again") { exists("atlas-hidden-people-open") }
        systemBack()
        waitFor("Collections again") { exists("atlas-collections-landing") }
    }

    private fun typed(tag: String) = node(tag).config.getOrNull(SemanticsProperties.EditableText)?.text
}
