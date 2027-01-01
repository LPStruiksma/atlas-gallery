package nl.atlas.gallery.featuresearch

import java.util.Calendar
import java.util.TimeZone
import kotlin.random.Random
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a typed search asks of every photo, in its short form, against the long form it replaces:
 * both texts folded for each photo, and a calendar set to each photo's date. Invented names only.
 */
class TypedSearchRowTest {
    private val random = Random(41)
    private val names = listOf("IMG_20190614_101010.JPG", "img-20200101-WA0003.jpg", "  Beach Day.heic ", "Zoë's café.PNG",
        "Zoe\u0308 2.jpg", "ＰＸＬ_2021.jpg", "ǅungla.jpg", "İstanbul 2018.jpg", "straße.jpg", "ﬁnal.jpg", "", " ", "a", "Ab", "aab")
    private val words = listOf("2019", "img", "beach", "zoe", "cafe", "pxl", "istanbul", "i\u0307", "final", "ab", "b", "strasse",
        "straße", "jpg", ".", "day.heic", "ab.", "june", "20190614_101010.jpg.more")

    @Test fun aNameIsComparedAsItsFoldedTextIs() {
        val letters = "abAB20_ .-éË"
        val made = List(3_000) { String(CharArray(random.nextInt(14)) { letters[random.nextInt(letters.length)] }) }
        val parts = List(60) { String(CharArray(1 + random.nextInt(3)) { "ab20_.-e"[random.nextInt(8)] }) }
        for (name in names + made) for (word in words + parts)
            assertEquals("'$name' holds '$word'", plainSearchText(name).contains(word), plainSearchTextContains(name, word))
    }

    @Test fun aDateIsReadAsTheCalendarReadsIt() {
        // Havana and the Azores put the clock back at midnight, on the first of November in 2020; Apia left a day out.
        for (id in listOf("Europe/Amsterdam", "America/Havana", "Atlantic/Azores", "Pacific/Apia", "Asia/Kolkata", "America/Sao_Paulo", "UTC")) {
            val zone = TimeZone.getTimeZone(id)
            val calendar = Calendar.getInstance(zone)
            val turns = (0 until 24 * 12).map { month ->
                calendar.clear(); calendar.set(2004, month, 1); calendar.timeInMillis
            }
            val dates = turns.flatMap { turn -> listOf(-90L, -45L, -1L, 0L, 1L, 45L, 90L, 1_500L, 20_000L).map { turn + it * 60_000 } } +
                List(3_000) { random.nextLong(1L, 1_900_000_000_000L) } + listOf(-5L, 0L, 1L)
            for (ordered in listOf(dates.sortedDescending(), dates.shuffled(random))) {
                val matcher = SearchDateMatcher(zone)
                for (date in ordered) {
                    calendar.timeInMillis = date
                    val year = calendar.get(Calendar.YEAR)
                    val month = calendar.get(Calendar.MONTH) + 1
                    for (add in -1..1) {
                        assertEquals("$id $date", date > 0 && add == 0, matcher.matches(SearchDateToken.Year(year + add), date))
                        assertEquals("$id $date", date > 0 && add == 0, matcher.matches(SearchDateToken.Month(month + add), date))
                    }
                }
            }
        }
    }

    @Test fun aSearchFindsWhatTheFoldedTextsAndDatesHold() {
        val zone = TimeZone.getTimeZone("Europe/Amsterdam")
        val calendar = Calendar.getInstance(zone)
        val folders = listOf("DCIM/Camera/", "Pictures/Zoë/", "Download/2019/", "WhatsApp/Media/WhatsApp Images/", "", "DCIM/june/")
        val photos = List(4_000) { i ->
            MediaRecord(i.toLong(), "content://media/external/images/media/$i", names[random.nextInt(names.size)], folders[random.nextInt(folders.size)],
                100, if (i % 50 == 0) 0L else random.nextLong(1_500_000_000_000L, 1_650_000_000_000L), false)
        }
        for (typed in listOf("2019", "zoe", "june", "2019 june", "camera img", "whatsapp 2020", "june zoe jpg", "beach", "nothing like it")) {
            val asked = typed.split(" ")
            val expected = photos.filter { photo ->
                calendar.timeInMillis = photo.takenAtMillis
                asked.all { word ->
                    plainSearchText(photo.name).contains(word) || plainSearchText(photo.album).contains(word) || photo.takenAtMillis > 0 &&
                        (word == calendar.get(Calendar.YEAR).toString() || word == "june" && calendar.get(Calendar.MONTH) == Calendar.JUNE)
                }
            }
            assertEquals(typed, expected, searchWithFacets(photos, emptyList(), LocalSearchFacets(text = typed), timeZone = zone))
        }
    }
}
