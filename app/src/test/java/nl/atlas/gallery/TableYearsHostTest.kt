package nl.atlas.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.awaitCancellation
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.StoredYearsFace
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurestories.tableCell
import nl.atlas.gallery.testkit.FakePeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TABLE-1 (#2413): how the faces of named people and the photos on screen become a gathering. Invented rows only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class TableYearsHostTest {
    private val people = FakePeople()
    @get:Rule(order = 0) val setup get() = people
    @get:Rule(order = 1) val compose = createComposeRule()

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = millis(2026, 11, 6)

    private fun millis(year: Int, month: Int, day: Int, hour: Int = 18) =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun photo(id: Long, at: Long, name: String = "IMG_$id.jpg", path: String = "DCIM/Camera/",
                      video: Boolean = false, dates: MediaDateSource = MediaDateSource.TAKEN) =
        MediaRecord(id = id, uri = "content://media/external_primary/images/media/$id", name = name, relativePath = path,
            sizeBytes = 1_000L, takenAtMillis = at, isVideo = video, dateSource = dates)

    private fun faces(photos: List<MediaRecord>, confirmed: Boolean = true) = PersonYearsFaces(null, photos.mapIndexed { at, _ ->
        StoredYearsFace(IndexedMedia("synthetic/$at", "1"), confirmed, null, false, IndexedFaceBox(.2f, .2f, .6f, .7f))
    }, photos.map { it.uri })

    /** One photo of each of three people on 25 December of these years. */
    private fun evenings(vararg years: Int): Map<Int, List<MediaRecord>> = years.associateWith { year ->
        (0..2).map { photo(year * 10L + it, millis(year, 12, 25) + it * 60_000L) } }

    private fun photos(shown: List<MediaRecord>, all: Map<Int, List<MediaRecord>>): List<TablePhotoOf> = (0..2).flatMap { who ->
        tablePhotos(PersonKey("native-$who"), NAMES[who], faces(all.values.map { it[who] }), RecordsByUri(shown), now) }

    private fun cards(shown: List<MediaRecord>, all: Map<Int, List<MediaRecord>>): List<StoryCard> =
        photos(shown, all).let { tableCards(planTables(it, zone), it, RecordsByUri(shown)) }

    @Test fun aGatheringBecomesOneCardWithAPlainDate() {
        val all = evenings(2018, 2020, 2025)
        val card = cards(all.values.flatten(), all).single()
        assertEquals("Around 25 December", card.title)
        assertEquals("2018 to 2025, three years", card.caption)
        assertEquals(StoryKind.TABLE_YEARS, card.kind)
        assertEquals("table:12-25", card.key)
        assertEquals(NAMES, card.table!!.people.map { it.name })
        assertEquals(all.values.flatten().map { it.uri }, card.items.map { it.uri })
        assertTrue("the newest year is on the card", "/2025" in card.cover.uri)
    }

    /** What is hidden, in a hidden album or in the trash is not among the photos on screen; the rest has no date to trust. */
    @Test fun onlyPhotosOnScreenWithTheirOwnDateCount() {
        val all = evenings(2018, 2020, 2025)
        val shown = all.values.flatten()
        fun first(changed: MediaRecord?) = cards(listOfNotNull(changed) + shown.drop(1), all)
        assertTrue("a photo of 2018 that is not on screen", first(null).isEmpty())
        val at = shown[0].takenAtMillis
        for (no in listOf(photo(20180, at, path = "Pictures/.private/"), photo(20180, at, name = ".trashed-1767225600-IMG_1.jpg"),
            photo(20180, at, video = true), photo(20180, at, dates = MediaDateSource.MODIFIED))) assertTrue("$no", first(no).isEmpty())
        assertEquals("and with it", 1, first(shown[0]).size)
    }

    /** Of two photos of one evening: the one the owner confirmed. */
    @Test fun theBestPhotoOfAnEveningIsTaken() {
        val all = evenings(2018, 2020, 2025)
        val better = photo(7, millis(2020, 12, 25) + 600_000L)
        val shown = all.values.flatten() + better
        val records = RecordsByUri(shown)
        val hers = tablePhotos(PersonKey("native-0"), "Ada", faces(all.values.map { it[0] }, confirmed = false), records, now) +
            tablePhotos(PersonKey("native-0"), "Ada", faces(listOf(better)), records, now)
        val all3 = hers + photos(shown, all).filter { it.person != "native-0" }
        val table = tableCards(planTables(all3, zone), all3, records).single().table!!
        assertEquals(better.uri, table.years[1].cells[table.people.indexOfFirst { it.name == "Ada" }]!!.uri)
    }

    @Test fun planningCanBeStopped() {
        val all = evenings(2018, 2020, 2025)
        class Stopped : RuntimeException()
        assertThrows(Stopped::class.java) { planTables(photos(all.values.flatten(), all), zone) { throw Stopped() } }
    }

    @Test fun aHiddenPhotoLeavesItsPlaceAndNobodyMoves() {
        val all = evenings(2018, 2020, 2025)
        val table = cards(all.values.flatten(), all).single().table!!
        val gone = all.getValue(2020)[1].uri
        val left = table.visible({ key -> table.people.first { it.key == key }.name }) { _, uri -> uri != gone }
        assertEquals(table.people, left.people)
        assertNull(left.years[1].cells[1])
        assertEquals(8, left.cells.size)
        assertTrue(left.enough)
        val two = table.visible({ it.takeIf { key -> key != "native-1" } }) { _, _ -> true }
        assertEquals(2, two.people.size)
        assertFalse("two people are no gathering", two.enough)
    }

    @Test fun manyPeopleShowThatThereAreMore() {
        assertEquals("three fit", 82.dp, tableCell(250.dp, 3))
        assertEquals("never larger", 96.dp, tableCell(500.dp, 3))
        assertTrue("room for a name in large text", tableCell(190.dp, 6, largeText = true) >= 92.dp)
        val six = tableCell(262.dp, 6)
        assertTrue("$six", six >= 64.dp)
        assertTrue("the last in sight is cut", (262.dp / (six + 2.dp)) % 1f in 0.1f..0.9f)
    }

    /** Looked for only while Stories is open, and stopped with it. */
    @Test fun closingStoriesStopsTheSearch() {
        var shown by mutableStateOf(false)
        var started by mutableIntStateOf(0)
        var stopped = 0
        val all = evenings(2018, 2020, 2025)
        val summary = PeopleHomeSummary("grant", "1",
            NAMES.withIndex().associate { (at, name) -> PersonKey("native-$at") to PeopleHomePerson(name, 3, "f$at", 3) })
        val stories = TableYearsStories()
        val playback = StoryPlaybackState()
        compose.setContent {
            stories.deck(null, people.host, "grant", all.values.flatten(), StoryPlanTokens("grant", "1"), summary, shown, playback) {
                started++
                try { awaitCancellation() } finally { stopped++ }
            }
        }
        compose.waitForIdle()
        assertEquals("not while Stories is closed", 0, started)
        shown = true
        compose.waitForIdle()
        assertEquals(1 to 0, started to stopped)
        shown = false
        compose.waitForIdle()
        assertEquals("stopped", 1 to 1, started to stopped)
    }

    @Test fun diagnosticsSayNumbersOnly() {
        assertEquals("not looked for this session", TableYearsCounts.line(null))
        assertEquals("found=1 too_few_years=4 too_few_people=2 named_people=6",
            TableYearsCounts.line(TableYearsCounts.Last(1, 4, 2, 6)))
    }

    private companion object { val NAMES = listOf("Ada", "Ben", "Mei") }
}
