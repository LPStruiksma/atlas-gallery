package nl.atlas.gallery

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.SortDirection.ASCENDING
import nl.atlas.gallery.SortDirection.DESCENDING
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.album
import nl.atlas.gallery.featurecollections.COLLECTION_ROUTE_VOLUME
import nl.atlas.gallery.featurecollections.collectionRoutePath
import nl.atlas.gallery.featuresearch.UtilityType
import nl.atlas.gallery.featuresearch.scene.SceneTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** SORT-1S (#177): whose order a page follows, what it keeps, and what it draws meanwhile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageSortTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var prefs: SharedPreferences
    private val bySize = MediaSortSelection("size", DESCENDING)
    private val byName = MediaSort(MediaSortKey.FILE_NAME, ASCENDING)
    private val random = MediaSortSelection("random", DESCENDING)
    private val harbour = AlbumRoute("Pictures/Harbour/", AlbumMediaFilter.ALL, "external_primary")

    @Before fun freshStore() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("page-sort-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun sorts(seed: Long = 12345L) = PageSorts(prefs, mutableLongStateOf(seed))

    // ---------------------------------------------------------------- whose order

    @Test fun aPageFollowsPicturesUntilItHasAChoiceOfItsOwn() {
        val sorts = sorts()
        val before = sorts.album(harbour)!!
        assertEquals(MediaSort.default, before.shownSort)
        assertNull("Pictures' own list, not sorted again", before.mediaSort)
        assertSame("one album, one order", before, sorts.album(harbour))

        sorts.choosePictures(byName)
        assertEquals(byName, sorts.album(harbour)!!.shownSort)
        assertNull(sorts.album(harbour)!!.mediaSort)

        sorts.album(harbour)!!.choose(bySize)
        assertEquals(MediaSort(MediaSortKey.SIZE, DESCENDING), sorts.album(harbour)!!.mediaSort)
        assertEquals("Pictures", byName, sorts.pictures)
        assertEquals("another page", byName, sorts.of(DAY_PAGE).shownSort)
        sorts.choosePictures(MediaSort.default)
        assertEquals("its own from now on", MediaSortKey.SIZE, sorts.album(harbour)!!.shownSort.key)

        // The next start of the app, or a turned phone.
        val next = sorts()
        assertEquals(MediaSortKey.SIZE, next.album(harbour)!!.shownSort.key)
        assertEquals(MediaSort.default, next.pictures)
        assertEquals(MediaSort.default, next.importedPerson(77).shownSort)
    }

    /** #576: the grid has no "Date added" of its own, and it is no shuffle either: the page goes to its top. */
    @Test fun dateAddedAndRandomAreTwoOrders() {
        val page = sorts().album(UtilityType.RECENTLY_ADDED.album)!!
        assertEquals(MediaSortSelection(ADDED, DESCENDING), page.selection)
        assertNull("in the order it comes", page.mediaSort)
        for (direction in SortDirection.entries) {
            page.choose(MediaSortSelection(ADDED, direction))
            val added = page.shownSort
            assertFalse("no headers of the day it was taken", added.usesDateHeaders)
            page.choose(page.selection.copy(key = "random"))
            assertNotEquals("$direction", added, page.shownSort)
        }
    }

    @Test fun aPagesShuffleIsPicturesUntilItIsShuffledThere() {
        val sorts = sorts(seed = 5L)
        sorts.choosePictures(random.asStandardSort()!!)
        assertNull("the same shuffle", sorts.album(harbour)!!.mediaSort)
        assertEquals(5L, sorts.album(harbour)!!.seed)

        sorts.album(harbour)!!.shuffle()
        assertEquals(6L, sorts.album(harbour)!!.seed)
        assertEquals(MediaSortKey.RANDOM, sorts.album(harbour)!!.mediaSort?.key)
        assertEquals("Pictures' own", 5L, sorts.seed)
        sorts.seed = 40L
        assertEquals("not another shuffle", 6L, sorts.album(harbour)!!.seed)
        assertEquals("a page without one follows", 40L, sorts.of(DAY_PAGE).seed)
    }

    @Test fun aShufflePickedOnAPageStaysWhenPicturesIsShuffled() {
        val sorts = sorts(seed = 5L)
        sorts.album(harbour)!!.choose(random)
        sorts.seed = 6L
        assertEquals(5L, sorts.album(harbour)!!.seed)
        assertEquals(5L, sorts(seed = 9L).album(harbour)!!.seed)
    }

    @Test fun aGridFromLibraryInsightsHasTheOrderOfItsVisitAndLeavesTheAlbumAndPicturesAlone() {
        val sorts = sorts()
        sorts.album(harbour)!!.choose(random)
        assertNull("Pictures itself", sorts.album(null, insights = true))
        fun grid(of: PageSorts = sorts) = of.album(harbour, insights = true)!!
        sorts.openInsights()
        assertEquals(bySize, grid().selection)
        grid().choose(byName.asSelection())
        assertEquals("a turned phone", byName, grid(sorts()).shownSort)
        assertEquals("the album", random, sorts.album(harbour)!!.selection)
        assertEquals("Pictures", MediaSort.default, sorts.pictures)
        sorts.openInsights()
        assertEquals("the next row", bySize, grid().selection)

        // Pictures' own list is already in that order then, and is not sorted again.
        sorts.choosePictures(bySize.asStandardSort()!!)
        assertEquals(bySize, grid().selection)
        assertNull(grid().mediaSort)
    }

    @Test fun aSearchOpensOnRelevanceAndKeepsItsChoiceForItselfOnly() {
        val sorts = sorts()
        sorts.choosePictures(byName)
        val first = sorts.search("a")
        assertEquals(RELEVANCE, first.selection.key)
        assertEquals("RELEVANCE:DESCENDING", first.sourceSort)
        first.choose(bySize)
        assertSame(first, sorts.search("a"))
        assertEquals("a turned phone", bySize, sorts().search("a").selection)
        assertEquals("another search", RELEVANCE, sorts.search("b").selection.key)
    }

    /** The key goes into an XML file: one character it cannot hold loses every stored order. */
    @Test fun everyPageHasAKeyOfItsOwnThatTheStoreCanHold() {
        val list = AlbumRoute(collectionRoutePath("a b\u0000c"), AlbumMediaFilter.ALL, COLLECTION_ROUTE_VOLUME)
        val pages = listOf(harbour, harbour.copy(volumeName = "1a2b-3c4d"), harbour.copy(relativePath = "Pictures/"),
            harbour.copy(relativePath = "Pictures/Zoë & \u0001 <b>/"), list)
        val keys = pages.map { albumPage(it.volumeName, it.relativePath) }
        assertEquals(keys.size, keys.toSet().size)
        for (key in keys) assertTrue(key, key.all { it in ' '..'~' })
        assertEquals("the filter is not another album", keys[0],
            harbour.copy(mediaFilter = AlbumMediaFilter.VIDEOS).let { albumPage(it.volumeName, it.relativePath) })
    }

    // ---------------------------------------------------------------- what is drawn

    private fun photo(id: Int, name: String, size: Long, taken: Long) = MediaRecord(id = id.toLong(),
        uri = "content://media/external/images/media/$id", name = name, relativePath = "Pictures/",
        sizeBytes = size, takenAtMillis = taken, isVideo = false)

    private val a = photo(1, "a", 30, 100)
    private val b = photo(2, "b", 10, 300)
    private val c = photo(3, "c", 20, 200)
    private val d = photo(4, "d", 40, 400)
    private val e = photo(5, "e", 5, 50)
    private fun alike(photo: MediaRecord) = SceneTile(photo, frameMs = null, cosine = 0.3f)

    /** Every different list that was drawn, in the order it came; null is "not ready". */
    private val drawn = mutableListOf<List<MediaRecord>?>()
    private var tops = 0
    private fun note(list: List<MediaRecord>?) { if (drawn.isEmpty() || drawn.last() != list) drawn += list }
    private fun await(what: String, vararg photos: MediaRecord) = await(what) { it == photos.toList() }
    private fun await(what: String, reached: (List<MediaRecord>?) -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000L
        compose.waitForIdle()
        while (!reached(drawn.last())) {
            if (System.nanoTime() > until) throw AssertionError("$what; drawn ${drawn.map { l -> l?.map { it.name } }}")
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            compose.waitForIdle()
        }
    }

    @Test fun relevanceIsExactMatchesNewestFirstThenWhatLooksLikeTheSearch() {
        val sort = sorts().search("a")
        var pictures by mutableStateOf(MediaSort.default)
        var words by mutableStateOf<List<MediaRecord>?>(listOf(b, c, a))
        var tiles by mutableStateOf(emptyList<SceneTile>())
        compose.setContent { note(sort.orderSearch(words, tiles, pictures) { tops++ }?.photos) }
        await("newest first", b, c, a)
        assertSame("the list itself, not a copy", words, drawn.last())

        compose.runOnIdle { tiles = listOf(alike(e), alike(b), alike(d)) }
        await("then by likeness, nothing twice", b, c, a, e, d)
        compose.runOnIdle { words = listOf(a, b, c) }
        compose.runOnIdle { pictures = byName }
        await("whatever order Pictures is in", b, c, a, e, d)
        assertEquals("results that come in never move the grid", 0, tops)

        compose.runOnIdle { sort.choose(bySize) }
        await("a key sorts both together", d, a, c, b, e)
        assertEquals(1, tops)
        assertFalse("the old order stays until the new one is there", drawn.takeLast(2).contains(null))
        compose.runOnIdle { words = null }
        await("no photos") { it == null }
    }

    @Test fun aPageKeepsItsOrderUntilTheNextIsReadyAndNeverShowsOtherPhotos() {
        val sort = sorts().album(harbour)!!
        var photos by mutableStateOf<List<MediaRecord>?>(listOf(b, c, a))
        compose.setContent { note(sort.orderPage(photos) { tops++ }) }
        await("as it came", b, c, a)
        compose.runOnIdle { sort.choose(bySize) }
        await("largest first", a, c, b)
        assertEquals("no empty page in between", listOf(listOf(b, c, a), listOf(a, c, b)), drawn.toList())
        assertEquals(1, tops)

        compose.runOnIdle { photos = listOf(d, b) }
        await("other photos", d, b)
        assertEquals(listOf(null, listOf(d, b)), drawn.drop(2))
        assertEquals("other photos do not move the grid", 1, tops)
        compose.runOnIdle { photos = null }
        await("no photos") { it == null }
    }

    /** The open album waits for its new list, and puts its timeline at the top itself. */
    @Test fun anOpenAlbumNeverShowsTheOldOrderUnderTheNewLine() {
        val sort = sorts().album(harbour)!!
        val photos = listOf(b, c, a)
        compose.setContent { note(sort.orderAlbum(photos)) }
        await("as it came", b, c, a)
        compose.runOnIdle { sort.choose(bySize) }
        await("largest first", a, c, b)
        assertEquals(listOf(photos, null, listOf(a, c, b)), drawn.toList())
    }

    @Test fun aGridGoesToTheTopForAnotherPlaceAndNotForATurnedPhone() {
        val routes = RotationRoutes()
        val grid = LazyGridState(firstVisibleItemIndex = 40)
        var place by mutableStateOf("beach")
        var turned by mutableStateOf(0)
        routes.gridPlaces["search"] = "beach"
        compose.setContent {
            LazyVerticalGrid(GridCells.Fixed(4), state = grid) { items(200) { Box(Modifier.size(90.dp)) } }
            key(turned) { routes.TopOfEachPlace("search", grid, place) }
        }
        compose.waitForIdle()
        assertEquals("the place it came back with", 40, grid.firstVisibleItemIndex)
        compose.runOnIdle { turned++ }
        compose.waitForIdle()
        assertEquals(40, grid.firstVisibleItemIndex)
        compose.runOnIdle { place = "cliff" }
        compose.waitForIdle()
        assertEquals("another search", 0, grid.firstVisibleItemIndex)
    }

    @Test fun whatDependsOnTheResultsWaitsForThem() {
        var settled by mutableStateOf(true)
        var found by mutableStateOf(true)
        val seen = mutableListOf<Boolean>()
        compose.setContent { seen += rememberWhileSettled(settled, found) }
        compose.runOnIdle { settled = false; found = false }
        compose.waitForIdle()
        assertTrue("while typing", seen.last())
        compose.runOnIdle { settled = true }
        compose.waitForIdle()
        assertFalse("once nothing is found", seen.last())
    }
}
