package nl.atlas.gallery

import android.content.Context
import android.content.SharedPreferences
import nl.atlas.gallery.SortDirection.ASCENDING
import nl.atlas.gallery.SortDirection.DESCENDING
import nl.atlas.gallery.featurealbums.hiddenSort
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.atlasOrderDirectionLabel
import nl.atlas.gallery.featuredesign.atlasOrderLineText
import nl.atlas.gallery.featuresearch.face.faceResultsSort
import nl.atlas.gallery.featuresearch.visual.similarResultsSort
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.asSortRecord
import nl.atlas.gallery.featurestories.storySort
import nl.atlas.gallery.featuretrash.trashSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** SORT-1R (#177): what each sorted screen offers, opens on and keeps. Invented records only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GridSortTest {
    private lateinit var prefs: SharedPreferences
    private val size = MediaSortSelection("size", ASCENDING)

    @Before fun freshStore() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("grid-sort-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    @Test fun resultsOpenOnRelevanceWhichHasNoDirectionAndNoShuffle() {
        for (results in listOf(faceResultsSort, similarResultsSort)) {
            assertEquals(MediaSortSelection(RELEVANCE, DESCENDING), results.default)
            assertEquals(results.default, results.read(prefs, search = "a"))
            assertNull("Relevance is the search's own order", results.default.asStandardSort())
            val keys = mediaOrderKeys(results.options)
            assertEquals(listOf("Relevance", "Date taken", "Date modified", "File name", "Size", "Random"),
                keys.map { it.label })
            assertEquals("the five keys are Pictures' own", mediaOrderKeys(), keys.drop(1))
            assertEquals(AtlasOrderDirection.FIXED, keys[0].direction)
            assertNull(atlasOrderDirectionLabel(keys[0].direction, descending = true))
            assertEquals("Relevance", atlasOrderLineText(keys[0], descending = false))
        }
    }

    @Test fun aChoiceCountsForItsOwnSearchOnly() {
        faceResultsSort.write(prefs, size, search = "a")
        assertEquals(size, faceResultsSort.read(prefs, search = "a"))
        assertEquals("another face", faceResultsSort.default, faceResultsSort.read(prefs, search = "b"))
        assertEquals("another screen", similarResultsSort.default, similarResultsSort.read(prefs, search = "a"))
        // Back to Relevance is a choice like any other.
        faceResultsSort.write(prefs, faceResultsSort.default, search = "a")
        assertEquals(faceResultsSort.default, faceResultsSort.read(prefs, search = "a"))
    }

    @Test fun everyScreenKeepsItsOwnChoice() {
        val screens = listOf(trashSort, hiddenSort, storySort, faceResultsSort, similarResultsSort)
        prefs.writeMediaSort("pictures", MediaSort(MediaSortKey.FILE_NAME, ASCENDING))
        for (screen in screens) {
            val others = (screens - screen).map { it.read(prefs, "a") }
            val name = MediaSortSelection("file_name", ASCENDING)
            assertNotEquals(name, screen.read(prefs, "a"))
            screen.write(prefs, name, "a")
            screen.writeSeed(prefs, 77L)
            assertEquals(name, screen.read(prefs, "a"))
            assertEquals(77L, screen.readSeed(prefs))
            assertEquals(others, (screens - screen).map { it.read(prefs, "a") })
        }
        assertEquals(MediaSort(MediaSortKey.FILE_NAME, ASCENDING), prefs.readMediaSort("pictures"))
        assertEquals(setOf("pictures", "trash", "hidden", "stories", "face_results", "find_similar"),
            prefs.all.keys.map { it.substringBefore('.') }.toSet())
    }

    @Test fun hiddenOffersPicturesKeysAndOpensNewestFirst() {
        assertEquals(standardMediaSortOptions, hiddenSort.options)
        assertEquals(MediaSort.default.asSelection(), hiddenSort.read(prefs))
        assertEquals(hiddenSort.default, hiddenSort.decode("NOT_A_KEY", "ASCENDING"))
    }

    @Test fun storiesOfferOnlyTheKeysACardHasDataFor() {
        assertEquals(listOf("Suggested", "Date taken", "Name", "Random"),
            mediaOrderKeys(storySort.options).map { it.label })
        assertEquals("Suggested", storySort.options.single { it.key == storySort.read(prefs).key }.label)
        // A size kept by some other build is not a story key.
        assertEquals(storySort.default, storySort.decode("SIZE", "ASCENDING"))
    }

    private fun card(key: String, title: String, vararg taken: Long) = StoryCard(key, title, "caption",
        StoryKind.MANUAL, taken.mapIndexed { i, at -> StoryMedia("content://media/$key/$i", at) })

    @Test fun storiesSortByTheirNewestMomentAndTheirTitle() {
        // The last card's moments are in the person's own order, its newest one first.
        val cards = listOf(card("on-this-day", "On this day", 10, 400), card("trip", "Azores", 500, 510),
            card("own", "beach 10", 450, 5), card("own-2", "Beach 2", 700))
        fun keys(key: MediaSortKey, direction: SortDirection) =
            sortedByMedia(cards, MediaSort(key, direction), 7L) { it.asSortRecord() }.map { it.key }
        assertEquals(listOf("own-2", "trip", "own", "on-this-day"), keys(MediaSortKey.DATE_CREATED, DESCENDING))
        assertEquals(listOf("on-this-day", "own", "trip", "own-2"), keys(MediaSortKey.DATE_CREATED, ASCENDING))
        assertEquals(listOf("trip", "own-2", "own", "on-this-day"), keys(MediaSortKey.FILE_NAME, ASCENDING))
        assertEquals(cards.toSet(), sortedByMedia(cards, MediaSort(MediaSortKey.RANDOM, DESCENDING), 7L) {
            it.asSortRecord() }.toSet())
        assertEquals("a story keeps its own moments", listOf(450L, 5L), cards[2].items.map { it.takenAtMillis })
    }

    @Test fun everyMediaKeyUsesTheSharedComparator() {
        val records = (1..40).map { SortScreensRule.photo(it, video = it % 9 == 0) }
        for (key in MediaSort.standardOptions) for (direction in SortDirection.entries) for (seed in 1L..3L) {
            val sort = MediaSort(key, direction)
            assertEquals("$sort seed $seed", records.sortedWith(mediaComparator(sort, seed)),
                sortedByMedia(records, sort, seed) { it })
        }
    }

    /** #603: a large library is sorted on all cores; the outcome is that of one core. */
    @Test fun aLargeLibrarySortsAsItWouldOnOneCore() {
        val random = java.util.Random(603)
        val records = (1..20_000).map { i ->
            SortScreensRule.photo(1 + random.nextInt(12_000), video = i % 9 == 0)
                .copy(takenAtMillis = random.nextInt(500) * 1_000L, sizeBytes = random.nextInt(50).toLong())
        }
        for (key in MediaSort.standardOptions) for (direction in SortDirection.entries) {
            val sort = MediaSort(key, direction)
            val one = records.sortedWith(mediaComparator(sort, 5L))
            val all = sortMedia(records, sort, 5L) { }
            assertEquals(one.size, all.size)
            // Equal photos, too, stay as they were given: the very same objects in the very same places.
            assertTrue("$sort", one.indices.all { one[it] === all[it] })
        }
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val stopped = runCatching {
            sortMedia(records, MediaSort.default, 5L) {
                if (asked.incrementAndGet() == 3) throw java.util.concurrent.CancellationException("no longer wanted")
            }
        }.exceptionOrNull()
        assertTrue("$stopped", stopped is java.util.concurrent.CancellationException)
    }
}
