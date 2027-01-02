package nl.atlas.gallery

import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PEOPLE-GROUPS-2 (#2548) in the real MainActivity: Ann and Bo row, and Cas is with one or both of them on
 * five of six days. Atlas offers Rowing for Cas, says why, and takes no for an answer.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class AssociationSuggestionsInTheAppJvmTest : PersonYearsDriver(PICTURES, ::faces) {
    private fun open() {
        openPeople(mapOf(8 to "Cas", 4 to "Ann", 3 to "Bo", 5 to "Dee"))
        listOf("Ann", "Bo").forEach { name ->
            people.host.setPersonGroups(person(name), PersonGroups(), PersonGroups(groups = setOf("Rowing")))
        }
        assertEquals(2, people.groupsFile().read().members.size)
    }
    private fun person(name: String) = people.review().names.entries.single { it.value == name }.key

    private fun openCas() {
        openPerson("Cas")
        waitFor("the hint") { exists(HINT) }
        assertEquals("Perhaps Rowing?", text(HINT))
        click(HINT)
        waitFor("the offer") { exists(OFFER) }
    }

    @Test fun rowingIsOfferedWithTheReasonAndAddedWithTwoTaps() {
        open()
        openCas()
        assertEquals("Perhaps Rowing? With Ann and Bo on 5 of 6 days Add", text(OFFER))
        assertEquals("nothing is written before Save", 2, people.groupsFile().read().members.size)
        click("atlas-person-suggestion-add")
        waitFor("a choice like the others") { !exists(OFFER) }
        click("atlas-person-groups-save")
        waitFor("under the name") { exists("atlas-person-groups") && text("atlas-person-groups") == "Rowing" }
        assertEquals(PersonGroups(groups = setOf("Rowing")), people.groupsFile().read().members[person("Cas").value])
    }

    @Test fun aNoIsForGood() {
        open()
        openCas()
        click("atlas-person-suggestion-no")
        waitFor("it is gone") { !exists(OFFER) }
        click("atlas-person-groups-close")
        waitFor("the sheet is closed") { !exists("atlas-person-groups-sheet") }
        assertFalse(exists(HINT))
        systemBack()
        openPerson("Cas")
        settle()
        assertFalse("not asked again", exists(HINT))
    }

    private fun offered(name: String) =
        people.host.associationSuggestions("${vm.publishedInventory.value.epoch}", person(name)).map { it.label to it.days }

    @Test fun aHiddenPhotoSaysNothing() {
        open()
        assertEquals(listOf("Rowing" to 5), offered("Cas"))
        people.host.setHiddenMedia(setOf(people.keyAndRevision(1L).first), "one photo")
        assertEquals("the day with only that photo of Ann does not count", listOf("Rowing" to 4), offered("Cas"))
    }

    /** Without Bo there is one rower left, and one friend in the club says nothing. */
    @Test fun somebodyWhoIsIgnoredSaysNothingFromThenOn() {
        open()
        assertEquals(listOf("Rowing" to 5), offered("Cas"))
        openCas()
        click("atlas-person-groups-close")
        val bo = person("Bo")
        people.ignore(bo)
        assertEquals(emptyList<Pair<String, Int>>(), offered("Cas"))
        waitFor("the hint is gone") { !exists(HINT) }
        people.ignore(bo, on = false)
        assertEquals(listOf("Rowing" to 5), offered("Cas"))
        waitFor("the hint is back") { exists(HINT) }
    }

    private companion object {
        const val HINT = "atlas-person-groups-hint"
        const val OFFER = "atlas-person-suggestion"
        /** Two photos a day. */
        val PICTURES = (1L..16L).map { n ->
            ChangingPicture(n, "IMG_$n.png", "Pictures/ATLAS-Years/", taken(2021, 5, ((n + 1) / 2).toInt()))
        }
        /** Cas is with Ann on days 1 to 4, with Bo on days 3 to 5 and with Dee, who does not row, on day 6. */
        fun faces(photo: Long): List<FakeFace> = when (photo) {
            1L, 3L, 5L, 7L -> listOf(cas, ann)
            6L, 8L, 10L -> listOf(cas, FakeFace(2, IndexedFaceBox(0.6f, 0.2f, 0.9f, 0.6f)))
            11L -> listOf(cas, FakeFace(3, IndexedFaceBox(0.6f, 0.2f, 0.9f, 0.6f)))
            in 12L..15L -> listOf(FakeFace(3))
            else -> emptyList()
        }
        private val cas = FakeFace(0, IndexedFaceBox(0.1f, 0.2f, 0.4f, 0.6f))
        private val ann = FakeFace(1, IndexedFaceBox(0.6f, 0.2f, 0.9f, 0.6f))
    }
}
