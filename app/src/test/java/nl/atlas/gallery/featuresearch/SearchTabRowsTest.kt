package nl.atlas.gallery.featuresearch

import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #182 (FIND-3): what the Search tab offers from the library and from earlier searches. Invented photos and people. */
class SearchTabRowsTest {
    private val day = 86_400_000L
    /** 1 July 2025, noon UTC. */
    private val july = 1_751_371_200_000L
    private fun photo(id: Long, at: Long, name: String = "IMG_$id.jpg", video: Boolean = false) = MediaRecord(id,
        "content://media/external/images/media/$id", name, "Pictures/Walk/", 1L, at, video)
    private fun offered(photos: List<MediaRecord>, typed: String) = runBlocking { readMonthsAndNames(photos) }
        .matching(typed).map { it.source.kind to it.source.title }

    @Test fun atMostTwoMonthsNewestFirstAndOneFileName() {
        val photos = (0L..3L).map { photo(it, july - it * 366 * day, "Julia_$it.jpg") }
        val rows = offered(photos, "ju")
        assertEquals(2, rows.count { it.first == SearchSuggestionKind.DATE })
        assertEquals("July 2025", rows.first().second)
        assertTrue(rows.count { it.first == SearchSuggestionKind.FILE_NAME } <= 1)
        assertEquals("dates before a file name", rows.sortedBy { it.first != SearchSuggestionKind.DATE }, rows)
    }

    @Test fun onlyWhatTheTabMayShow() {
        assertEquals(emptyList<Any>(), offered(emptyList(), "jul"))
        assertEquals("a month without a photo", emptyList<Any>(), offered(listOf(photo(1, july)), "jan"))
        val both = runBlocking { readMonthsAndNames(listOf(photo(1, july), photo(2, july), photo(3, july, video = true))) }
        assertEquals(SuggestionInside(photos = 2, videos = 1), both.matching("july").first().inside)
    }

    /** An earlier search with a person is found by their name and by its words; the label is never stored. */
    @Test fun earlierSearchesByTheNamesInThem() {
        val names = mapOf("a" to "Mila Vermeer", "b" to "Daan")
        val entries = listOf(SearchHistoryEntry("beach", listOf("a")), SearchHistoryEntry("", listOf("a", "b")),
            SearchHistoryEntry("mill in the rain"), SearchHistoryEntry("milk bottles"))
        fun rows(typed: String) = matchingRecentSearches(entries, typed) { entry ->
            (entry.personKeys.map(names::getValue) + entry.text).joinToString(" ")
        }
        assertEquals("two, the newest", entries.take(2), rows("mil"))
        assertEquals(listOf(entries[0]), rows("bea verm"))
        assertEquals(listOf(entries[1]), rows("daan"))
        assertEquals("the name itself is the person's own row", listOf(entries[1]),
            matchingRecentSearches(listOf(SearchHistoryEntry("", listOf("b"))) + entries, "Daan") { entry ->
                (entry.personKeys.map(names::getValue) + entry.text).joinToString(" ")
            })
    }

    @Test fun leavingStopsTheReading() = runBlocking {
        val begun = CountDownLatch(1)
        val real = List(4_096) { photo(it.toLong(), july) }
        /** Far more rows than a test would read; the first ones say that reading has begun. */
        val endless = object : AbstractList<MediaRecord>() {
            override val size = Int.MAX_VALUE
            override fun get(index: Int): MediaRecord { if (index == 1_000) begun.countDown(); return real[index and 4_095] }
        }
        var outcome: Result<ScopedMonthsAndNames>? = null
        val job = launch(Dispatchers.Default) { outcome = runCatching { readMonthsAndNames(endless) } }
        assertTrue(begun.await(10, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertNull(outcome!!.getOrNull())
        assertTrue(outcome!!.exceptionOrNull() is CancellationException)
    }

    @Test fun aQuarterMillionPhotos() {
        val photos = List(250_000) { photo(it.toLong(), july - it * (day / 40), "IMG_${it % 90_000}_$it.jpg", it % 20 == 0) }
        lateinit var read: ScopedMonthsAndNames
        val reading = measureTimeMillis { read = runBlocking { readMonthsAndNames(photos) } }
        val letters = listOf("j", "ju", "jun", "2", "20", "IMG_2")
        val answering = measureTimeMillis { letters.forEach { read.matching(it) } }
        println("ATLAS search tab: 250k photos read in $reading ms, ${letters.size} letters answered in $answering ms (JVM only)")
        assertEquals("June 2025", read.matching("jun").first().source.title)
    }
}
