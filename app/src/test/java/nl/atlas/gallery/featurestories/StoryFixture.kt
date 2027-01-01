package nl.atlas.gallery.featurestories

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** STORY-1 (#2531): made-up photos on made-up days. */
internal class StoryFixture(val today: LocalDate = LocalDate.of(2026, 5, 14)) {
    val zone: ZoneId = ZoneId.of("Europe/Amsterdam")
    val now = millis(today.atTime(20, 0))
    val media = ArrayList<StoryMedia>()
    val home = 52.0 to 5.0

    fun millis(at: LocalDateTime) = at.atZone(zone).toInstant().toEpochMilli()

    fun add(at: LocalDateTime, place: Pair<Double, Double>? = null, video: Boolean = false, favorite: Boolean = false,
            date: StoryDate = StoryDate.TIME, screenshot: Boolean = false) = StoryMedia("content://atlas/story/${media.size}",
        millis(at), video, favorite, latitude = place?.first, longitude = place?.second, date = date,
        isScreenshot = screenshot).also { media += it }

    /** [count] photos on [day], [apart] minutes apart, from [hour]. */
    fun day(day: LocalDate, count: Int = 1, apart: Long = 20, hour: Int = 10, place: Pair<Double, Double>? = null,
            video: Boolean = false) = List(count) { add(day.atTime(hour, 0).plusMinutes(it * apart), place, video) }

    /** Enough days at home for Atlas to know where home is, away from every window the tests look at. */
    fun atHome(year: Int = 2025) = repeat(12) { day(LocalDate.of(year, 9, 1).plusDays(it * 2L), place = home) }

    fun library(policy: StorySuggestionPolicy = StorySuggestionPolicy()) =
        planStoriesWithPool(catalog(), "g", now, zone, suggestionPolicy = policy).let { StoryLibrary.of(it.pool, it.deck.cards, now, zone) }
    fun catalog() = StoryCatalog("g", "r", media.toList())
    fun planned() = planStories(catalog(), "g", now, zone).cards
    fun page() = library().let { found ->
        arrangeStories(planned() + libraryStorySources.flatMap { it.find(found) {} }, today, zone) }
    fun dayOf(item: StoryMedia): LocalDate = java.time.Instant.ofEpochMilli(item.takenAtMillis).atZone(zone).toLocalDate()
}
