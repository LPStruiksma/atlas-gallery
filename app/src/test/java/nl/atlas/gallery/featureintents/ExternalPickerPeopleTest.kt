package nl.atlas.gallery.featureintents

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1477: the picker's People tab offers what Search offers, under the same grant. */
class ExternalPickerPeopleTest {
    private fun record(id: Long, video: Boolean = false) =
        MediaRecord(id, "content://media/external_primary/images/media/$id", "$id.jpg", "Pictures/A/",
            1L, id, video, volumeName = "external_primary")

    private val summary = PeopleHomeSummary(
        permissionEpoch = "7",
        sourceGeneration = "g1",
        people = mapOf(
            PersonKey("p-zoe") to PeopleHomePerson("Zoë", 4, "a1"),
            PersonKey("p-ada") to PeopleHomePerson("Ada", 9, "b2")
        )
    )

    @Test fun listsNamedPeopleSortedWithTheirCoverOnlyForTheCurrentGrant() {
        assertEquals(
            listOf(PickerPerson("p-ada", "Ada", "b2"), PickerPerson("p-zoe", "Zoë", "a1")),
            pickerPeopleFor(summary, "7"))
        // A summary from an older grant offers nobody.
        assertTrue(pickerPeopleFor(summary, "8").isEmpty())
        assertTrue(pickerPeopleFor(null, "7").isEmpty())
    }

    @Test fun nameSearchIsAccentAndCaseInsensitiveAndKeepsOrder() {
        val people = pickerPeopleFor(summary, "7")
        assertEquals(listOf("p-zoe"), pickerPeopleMatching(people, "zoe").map { it.key })
        assertEquals(listOf("p-ada"), pickerPeopleMatching(people, "AD").map { it.key })
        assertEquals(people, pickerPeopleMatching(people, "  "))
        assertTrue(pickerPeopleMatching(people, "bob").isEmpty())
    }

    @Test fun anOpenPersonClosesOnceTheyAreNoLongerOffered() {
        val people = pickerPeopleFor(summary, "7")
        assertEquals("Ada", pickerVisiblePerson("p-ada", people)?.name)
        // Hidden people are not in the summary (PEOPLE_HOME_SELECT skips people_hidden).
        val hidden = summary.copy(people = summary.people - PersonKey("p-ada"))
        assertNull(pickerVisiblePerson("p-ada", pickerPeopleFor(hidden, "7")))
        assertNull(pickerVisiblePerson("p-ada", null))
        assertNull(pickerVisiblePerson(null, people))
    }

    @Test fun personMediaIsTheIntersectionWithTheOfferInOfferOrder() {
        val offered = listOf(record(3), record(2), record(1))
        val uris = setOf(record(1).uri, record(3).uri, "content://media/external_primary/images/media/99")
        assertEquals(listOf(3L, 1L), pickerPersonMedia(offered, uris).map { it.id })
        // An unreadable person (scope gone) fails closed.
        assertTrue(pickerPersonMedia(offered, null).isEmpty())
        assertTrue(pickerPersonMedia(offered, emptySet()).isEmpty())
    }

    @Test fun aFailedReadFailsClosedButKeepsItsOwnReason() {
        val offered = listOf(record(2), record(1))
        val ok = readPickerPersonMedia(offered, "p") { setOf(record(1).uri) }
        assertEquals(listOf(1L), ok.items.map { it.id })
        assertNull(ok.failure)
        val gone = readPickerPersonMedia(offered, "p") { null }
        assertTrue(gone.items.isEmpty())
        assertNull(gone.failure)
        val broken = readPickerPersonMedia(offered, "p") { throw IllegalStateException("store closed: SQLITE_BUSY") }
        assertTrue(broken.items.isEmpty())
        assertEquals("java.lang.IllegalStateException: store closed: SQLITE_BUSY", broken.failure)
    }
}
