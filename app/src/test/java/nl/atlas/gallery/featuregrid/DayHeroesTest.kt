package nl.atlas.gallery.featuregrid

import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.chooseDayHeroes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** EDITORIAL-1 (#2028): which photo opens a big day, and where it is kept until the next start. */
@RunWith(RobolectricTestRunner::class)
class DayHeroesTest {
    @get:Rule val folder = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Amsterdam")

    private fun photo(id: Long, ratio: Float = 1.5f, heart: Boolean = false, video: Boolean = false,
                      path: String = "DCIM/ATLAS-TEST/", date: String = "2026-06-14", modified: Long = 7L) =
        MediaRecord(id, "content://media/external_primary/images/media/$id", "p$id", path, 100L,
            LocalDate.parse(date).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), isVideo = video,
            modifiedAtSeconds = modified, volumeName = "external_primary", widthPixels = (ratio * 1000).toInt(),
            heightPixels = 1000, isFavorite = heart, favoriteKnown = true)

    private fun face(top: Float, bottom: Float, quality: Float? = .8f) = HeroFace(top, bottom, quality)

    private fun best(photos: List<MediaRecord>, faces: Map<Long, List<HeroFace>> = emptyMap()) =
        bestHero(heroCandidates(photos)) { faces[it.id].orEmpty() }

    @Test fun aHeartWinsThenTheBestPictureOfAFaceThenTheFirst() {
        val photos = listOf(photo(1), photo(2), photo(3), photo(4, heart = true))
        val faces = mapOf(2L to listOf(face(.3f, .5f, .7f)), 3L to listOf(face(.3f, .5f, .9f)))
        assertEquals(4L, best(photos, faces)?.id)
        assertEquals(3L, best(photos.dropLast(1), faces)?.id)
        assertEquals(1L, best(photos.dropLast(1))?.id)
        assertEquals("a poor picture of a face is no reason", 1L,
            best(photos.take(2), mapOf(2L to listOf(face(.3f, .5f, .4f))))?.id)
        assertEquals("nor is one that was not measured", 1L,
            best(photos.take(2), mapOf(2L to listOf(face(.3f, .5f, null))))?.id)
    }

    @Test fun nobodyLosesTheirHeadInTheLowFrame() {
        // Of a 1.5 photo the frame shows 71% of the height.
        val near = mapOf(1L to listOf(face(.15f, .75f, .95f)), 2L to listOf(face(.3f, .5f, .6f)))
        assertEquals(2L, best(listOf(photo(1, heart = true), photo(2)), near)?.id)
        assertEquals("nothing else to choose", 1L, best(listOf(photo(1, heart = true)), near)?.id)
    }

    @Test fun standingPhotosOnlyOnADayWithoutOthersAndNeverAScreenshotOrVideo() {
        val standing = photo(1, ratio = .75f, heart = true)
        assertEquals(2L, best(listOf(standing, photo(2)))?.id)
        assertEquals(1L, best(listOf(photo(3, ratio = 5f), standing))?.id)
        assertEquals(2L, best(listOf(photo(1, path = "DCIM/Screenshots/"), photo(4, video = true), photo(2)))?.id)
        assertNull(best(listOf(photo(1, path = "Pictures/Screenshots/"))))
    }

    @Test fun theFocusIsTheMiddleOfTheMainFacesNotOfPeopleFarBehind() {
        assertNull(best(listOf(photo(1)))?.focusY)
        val focus = best(listOf(photo(1)), mapOf(1L to listOf(face(.2f, .4f), face(.3f, .5f), face(.9f, .95f))))!!.focusY!!
        assertEquals((.13f + .53f) / 2, focus, .001f)
        assertEquals("above the photo there is nothing", 0, heroCropTop(1000, 600, .2f))
        assertEquals(150, heroCropTop(1000, 600, .45f))
        assertEquals(400, heroCropTop(1000, 600, .9f))
        assertEquals("a photo as high as its frame", 0, heroCropTop(600, 600, .9f))
    }

    @Test fun onlyBigDaysAreChosenForAndTheirFacesAreReadTogether() = runBlocking {
        fun day(date: String, from: Long, count: Int) = List(count) { photo(from + it, date = date) }
        val videos = day("2026-06-12", 200, 19) + photo(219, date = "2026-06-12", video = true)
        val items = day("2026-06-14", 0, 20) + day("2026-06-13", 100, 19) + videos + day("2026-05-01", 300, 500) +
            day("2026-04-01", 1000, 25)
        val asked = ArrayList<Int>()
        val heroes = chooseDayHeroes(items, { it.takenAtMillis }, zone) { photos ->
            asked += photos.size
            mapOf(7L to listOf(face(.3f, .5f)), 1003L to listOf(face(.3f, .5f)))
        }
        assertEquals(listOf(7L, 300L, 1003L), heroes.map { it.id })
        assertEquals(listOf(520, 25), asked)
    }

    @Test fun aChoiceShowsFromTheNextStartAndOnlyForTheSameFile() {
        val file = File(folder.root, "day-heroes")
        val now = DayHeroes(file)
        assertTrue(now.load().heroes.isEmpty())
        val chosen = listOf(photo(9), photo(2)).map { best(listOf(it), mapOf(2L to listOf(face(.3f, .5f))))!! }
        now.keep(chosen)
        assertNull("the page does not change while it is open", now.load().of(photo(2)))
        val next = DayHeroes(file)
        assertNull("not before it is read", next.focusOf(photo(2)))
        assertNull("the main thread never reads the file", next.ready)
        assertEquals(chosen.sortedBy { it.id }, next.load().heroes)
        assertEquals(chosen.sortedBy { it.id }, next.ready?.heroes)
        assertEquals(chosen[1].focusY, next.focusOf(photo(2)))
        assertNull("a photo without faces is cropped in the middle", next.focusOf(photo(9)))
        assertNull("another file under the same id", next.load().of(photo(2, modified = 8L)))
        assertNull(next.load().of(photo(3)))
        next.clear()
        assertTrue(DayHeroes(file).load().heroes.isEmpty())
    }

    @Test fun aDamagedFileIsNoChoice() {
        val file = File(folder.root, "day-heroes")
        DayHeroes(file).keep(listOf(best(listOf(photo(1)))!!))
        val whole = file.readBytes()
        for (bytes in listOf(ByteArray(0), whole.copyOf(whole.size - 1), whole.clone().also { it[12] = 5 },
            whole.clone().also { it[4] = 0x7f }, whole.clone().also { it[3] = 99 })) {
            file.writeBytes(bytes)
            assertTrue(DayHeroes(file).load().heroes.isEmpty())
        }
        file.writeBytes(whole)
        assertEquals(1, DayHeroes(file).load().heroes.size)
    }

    @Test fun thePlannerTakesTheChosenPhoto() {
        val items = List(20) { DayMedia("$it", if (it == 3) 1.5f else .75f, 1L, chosen = it == 11) }
        assertEquals(11, dayHeroIndex(items, 0, 20))
        assertEquals("not one of another day", 3, dayHeroIndex(items, 0, 10))
    }
}
