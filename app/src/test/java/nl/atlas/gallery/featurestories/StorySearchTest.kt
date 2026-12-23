package nl.atlas.gallery.featurestories

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.scene.SceneTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** FIND-1 (#180): which stories a described scene brings, in what order, and where they open. */
class StorySearchTest {
    private val day = story("day", 1, 2, 3)
    private val month = story("month", 4, 2, 5)
    private val favorites = story("favorites", 6, 7)
    private val cards = listOf(day, month, favorites)

    private fun uri(id: Int) = "content://media/external/images/media/$id"
    private fun story(key: String, vararg ids: Int) = StoryCard(key, key, "", StoryKind.MANUAL,
        ids.map { StoryMedia(uri(it), 1_000L + it) })
    private fun record(id: Int) = MediaRecord(id.toLong(), uri(id), "$id.jpg", "Pictures/", 1, 1_000L + id, false)
    private fun tiles(vararg ids: Int) = ids.mapIndexed { place, id -> SceneTile(record(id), null, 0.9f - place * 0.1f) }

    @Test fun withoutScenesOnlyTheTitlesCount() =
        assertEquals(listOf(StoryMatch(month)), storyMatches(cards, listOf(month), emptyList(), bestFirst = true))

    @Test fun eachStoryStandsAtItsBestMoment() {
        // Photo 5 is best, then 7, then 2, which two stories show.
        val found = storyMatches(cards, emptyList(), tiles(5, 7, 2), bestFirst = true)
        assertEquals(listOf(month, favorites, day), found.map { it.story })
        assertEquals(listOf(uri(5), uri(7), uri(2)), found.map { it.momentUri })
        assertEquals(listOf(2, 1, 1), found.map { it.momentIndex })
    }

    @Test fun aStoryWithTheWordsInItsNameComesFirstAndOpensAtItsStart() {
        val found = storyMatches(cards, listOf(favorites), tiles(5, 7), bestFirst = true)
        assertEquals(listOf(favorites, month), found.map { it.story })
        assertNull(found.first().momentIndex)
    }

    @Test fun thePagesOwnOrderKeepsTheMoments() {
        val found = storyMatches(cards, emptyList(), tiles(5, 7, 1), bestFirst = false)
        assertEquals(listOf(day, month, favorites), found.map { it.story })
        assertEquals(listOf(uri(1), uri(5), uri(7)), found.map { it.momentUri })
    }

    @Test fun aSceneOutsideEveryStoryBringsNone() =
        assertEquals(emptyList<StoryMatch>(), storyMatches(cards, emptyList(), tiles(99), bestFirst = true))

    @Test fun onlyTheStoriesPhotosAreLookedThrough() {
        val library = (1..12).map(::record)
        assertEquals((1L..7L).toList(), storyPhotos(StoryDeck("g", "r", cards), library).map { it.id })
    }

    @Test fun theLineCountsStories() {
        assertEquals("1 story, best match first", storiesFound(1, bestFirst = true))
        assertEquals("3 stories", storiesFound(3, bestFirst = false))
    }
}
