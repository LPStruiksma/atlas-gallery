package nl.atlas.gallery

import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.StoredYearsFace
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** YEARS-1 (#586): how a person's faces and the photos on screen become a Story. Invented rows only. */
class YearsStoryHostTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = millis(2026, 11, 6)
    private val mila = PersonKey("native-mila")

    private fun millis(year: Int, month: Int, day: Int) =
        LocalDate.of(year, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun photo(id: Long, year: Int, day: Int = 1, name: String = "IMG_$id.jpg", path: String = "DCIM/Camera/",
                      video: Boolean = false, dates: MediaDateSource = MediaDateSource.TAKEN) =
        MediaRecord(id = id, uri = "content://media/external_primary/images/media/$id", name = name, relativePath = path,
            sizeBytes = 1_000L, takenAtMillis = millis(year, 3, day), isVideo = video, dateSource = dates)

    private fun faces(photos: List<MediaRecord?>, born: LocalDate? = null) = PersonYearsFaces(born, photos.mapIndexed { at, _ ->
        StoredYearsFace(IndexedMedia("synthetic/$at", "1"), true, null, false, IndexedFaceBox(.2f, .2f, .6f, .7f))
    }, photos.map { it?.uri })

    private fun years(vararg years: Int, each: Int = 4) =
        years.flatMapIndexed { at, year -> (1..each).map { photo(at * 100L + it, year, it) } }

    private fun card(shown: List<MediaRecord>, of: List<MediaRecord?> = shown, born: LocalDate? = null) =
        yearsCard(mila, "Mila", faces(of, born), RecordsByUri(shown), zone, now)

    @Test fun aPhotoIsFoundByItsUriEvenAmongEqualHashes() {
        // "Aa" and "BB" have the same hash code in Java.
        val twins = listOf("Aa", "BB", "AaBB", "BBAa", "AaAa", "BBBB").mapIndexed { at, end ->
            photo(at + 1L, 2020).copy(uri = "content://media/external_primary/images/media/$end") }
        val all = years(2018, 2019) + twins
        val index = RecordsByUri(all)
        for (record in all) assertSame(record, index.find(record.uri))
        assertNull(index.find("content://media/external_primary/images/media/AaCC"))
        assertNull(RecordsByUri(emptyList()).find(all[0].uri))
    }

    @Test fun theCardHoldsTheYearsAndTheirPhotosInOrder() {
        val photos = years(2018, 2026)
        val card = checkNotNull(card(photos.reversed(), photos, born = LocalDate.of(2002, 8, 20)))
        assertEquals("Mila", card.title)
        assertEquals("2018 to 2026", card.caption)
        assertEquals(StoryKind.PERSON_YEARS, card.kind)
        assertEquals(6, card.items.size)
        val story = checkNotNull(card.years).story
        assertEquals("what plays is what the years say", story.frames.map { it.uri }, card.items.map { it.uri })
        assertEquals(listOf("Age 15", "Age 23"), story.stops.map { story.frames[it.first].ageLabel })
        assertTrue("the newest year is on the card", "/10" in card.cover!!.uri)
    }

    /** STORY-1 (#2531): a screenshot with somebody's face on it is no photo of them. */
    @Test fun aScreenshotIsNoYearOfThem() {
        val photos = years(2018, 2026)
        val screenshots = (1..4).map { photo(300L + it, 2022, it, path = "Pictures/Screenshots/") }
        assertNull(card(years(2018) + screenshots))
        assertTrue(checkNotNull(card(photos + screenshots)).items.none { item -> screenshots.any { it.uri == item.uri } })
    }

    /** What is hidden, in a hidden album or in the trash is not among the photos on screen. */
    @Test fun onlyPhotosOnScreenCount() {
        val photos = years(2018, 2026)
        assertNotNull(card(photos))
        assertNull("one photo of 2018 is hidden", card(photos.drop(1), photos))
        assertNull("a photo the grant does not have", card(photos, listOf(null) + photos.drop(1)))
        fun first(changed: MediaRecord) = listOf(changed) + photos.drop(1)
        for (no in listOf(photo(1, 2018, path = "Pictures/.private/"), photo(1, 2018, name = ".trashed-1767225600-IMG_1.jpg"),
            photo(1, 2018, video = true))) assertNull(no.name, card(first(no)))
    }

    /** A copied file has the date of the copy: that says nothing about how old somebody is on it. */
    @Test fun aFileDateIsNoDate() {
        val photos = years(2018, 2026)
        for (source in MediaDateSource.entries) {
            val with = card(photos.map { if (it.id == 1L) it.copy(dateSource = source) else it })
            val counts = source in setOf(MediaDateSource.TAKEN, MediaDateSource.FILENAME_TIMESTAMP, MediaDateSource.FILENAME_DATE)
            assertEquals("$source", counts, with != null)
        }
    }

    @Test fun aLargeLibraryIsPlannedInStepsThatCanBeStopped() {
        val library = List(150_000) { photo(it + 1L, 2010 + it % 17, 1 + it % 28) }
        val hers = List(20_000) { library[it * 7] }
        var steps = 0
        val start = System.nanoTime()
        val index = RecordsByUri(library) { steps++ }
        val card = yearsCard(mila, "Mila", faces(hers), index, zone, now) { steps++ }
        println("150,000 photos and 20,000 faces planned in ${(System.nanoTime() - start) / 1_000_000} ms, $steps steps")
        assertEquals("one photo of each of 17 years", 17, card?.items?.size)
        assertTrue("it can be stopped at $steps places", steps > 150_000 / 1_024)
        class Stopped : RuntimeException()
        assertThrows(Stopped::class.java) { RecordsByUri(library) { throw Stopped() } }
    }

    @Test fun peopleWithTooLittleAreNotReadAtAll() {
        fun person(photos: Int, first: Long?, last: Long?) = PeopleHomePerson("Mila", photos, "f", photos, first, last)
        assertTrue(mayHaveYears(person(8, millis(2018, 1, 1), millis(2019, 1, 1)), zone))
        assertFalse(mayHaveYears(person(7, millis(2018, 1, 1), millis(2019, 1, 1)), zone))
        assertFalse(mayHaveYears(person(90, millis(2018, 1, 1), millis(2018, 12, 1)), zone))
        assertTrue("unknown dates are looked at", mayHaveYears(person(8, null, null), zone))
    }

    // ---- The open Story -------------------------------------------------------

    private fun deck(card: StoryCard?, revision: String) = StoryDeck("grant", revision, listOfNotNull(card))
    private fun StoryPlaybackState.at(deck: StoryDeck?, revision: String) = resolvedOrNull(deck, "grant", revision)
        ?.let { at -> deck!!.cards.single().items[at.index].uri }

    @Test fun aStoryAskedForOpensOnceItIsPlanned() {
        val photos = years(2018, 2026)
        val card = checkNotNull(card(photos))
        val playback = StoryPlaybackState()
        playback.openWhenReady(card.key)
        assertEquals(card.key, playback.waitingFor("grant", "1"))
        assertTrue(playback.awaitingDeck(null, "grant", "1"))
        assertNull(playback.resolvedOrNull(null, "grant", "1"))
        playback.settleRestored(deck(card, "1"), "grant", "1")
        assertEquals(0, playback.currentOrNull("grant", "1")?.index)
        assertNull("nothing is waited for any more", playback.waitingFor("grant", "1"))
    }

    @Test fun anotherLibraryKeepsThePhotoOnScreenOrTakesTheNextOne() {
        val photos = years(2018, 2022, 2026, each = 5)
        val before = checkNotNull(card(photos))
        val playback = StoryPlaybackState()
        playback.openWhenReady(before.key)
        playback.settleRestored(deck(before, "1"), "grant", "1")
        playback.position = before.positionAtForTest(4)
        val shown = before.items[4].uri
        assertEquals(shown, playback.at(deck(before, "1"), "1"))
        // The library changed: nothing to show until the Story is planned again.
        assertEquals(before.key, playback.waitingFor("grant", "2"))
        assertTrue(playback.awaitingDeck(deck(before, "1"), "grant", "2"))
        assertNull(playback.at(deck(before, "1"), "2"))
        // Four photos of the first year are gone: the same photo, two places earlier.
        val after = checkNotNull(card(photos.drop(4)))
        playback.settleRestored(deck(after, "2"), "grant", "2")
        assertEquals(shown, playback.at(deck(after, "2"), "2"))
        assertEquals(before.items.indexOfFirst { it.uri == shown } - 2, playback.position?.index)
        // Now this photo too: another one, not a closed Story.
        val without = checkNotNull(card(photos.drop(4).filterNot { it.uri == shown }))
        playback.settleRestored(deck(without, "3"), "grant", "3")
        assertTrue(playback.at(deck(without, "3"), "3").let { it != null && it != shown })
        // No Story any more: closed.
        playback.settleRestored(deck(null, "4"), "grant", "4")
        assertNull(playback.position)
        assertNull(playback.waitingFor("grant", "4"))
    }

    /** What a restarted app gets back: the place, never a name or a photo's address. */
    @Test fun theSavedPlaceComesBackOnlyInTheSameStory() {
        val photos = years(2018, 2026)
        val card = checkNotNull(card(photos))
        val playback = StoryPlaybackState()
        playback.openWhenReady(card.key)
        playback.settleRestored(deck(card, "1"), "grant", "1")
        playback.position = card.positionAtForTest(3)
        val saved = checkNotNull(playback.savedOrNull(deck(card, "1")))
        assertFalse(saved.toString(), "Mila" in saved.toString() || "content://" in saved.toString())
        val again = StoryPlaybackState().apply { restore(saved) }
        again.settleRestored(deck(card, "2"), "grant", "2")
        assertEquals(3, again.position?.index)
        val other = StoryPlaybackState().apply { restore(saved) }
        other.settleRestored(deck(card(photos.drop(1) + photo(9, 2018, 9)), "2"), "grant", "2")
        assertNull(other.position)
    }

    private fun StoryCard.positionAtForTest(index: Int) =
        nl.atlas.gallery.featurestories.StoryPlaybackPosition("grant", "1", key, index, uri = items[index].uri)
}
