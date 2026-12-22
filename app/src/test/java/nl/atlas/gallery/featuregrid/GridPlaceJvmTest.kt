package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import nl.atlas.gallery.showsRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * VIEW-R2 (#2241): a grid that left the screen (a photo was open) comes back with
 * the same photos at the same height, on an unchanged and on a changed library.
 * Mounts the real grids; the header folds from 240 dp to 60 dp like the shell's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GridPlaceJvmTest {

    @get:Rule val compose = createComposeRule()

    private enum class Kind { TIMELINE, ORIGINAL_ROWS, PLAIN }

    private var items by mutableStateOf(library(1L..200L), referentialEqualityPolicy())
    private var epoch by mutableStateOf(1L)
    private var shown by mutableStateOf(true)
    private var keepPlaceFor by mutableStateOf<Any?>("grant")
    private var aspectOf by mutableStateOf<(MediaRecord) -> Float?>({ it.displayAspectRatioOrNull() })
    private var gridState by mutableStateOf(LazyGridState())
    private var listState by mutableStateOf(LazyListState())
    private var arranged = -1

    /** Photos of one day, newest (highest id) first, as after a bulk import. */
    private fun library(ids: Iterable<Long>) = ids.sortedDescending().map(::photo)

    private fun photo(id: Long) = MediaRecord(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "Synthetic_$id.jpg",
        relativePath = "Pictures/ATLAS-TEST/",
        sizeBytes = 1024L,
        takenAtMillis = 1_760_000_000_000L + id * 1_000L,
        isVideo = false,
        modifiedAtSeconds = 1_760_000_000L,
        providerVersion = "synth-v1",
        generationModified = 42L,
        widthPixels = 800,
        heightPixels = 600
    )

    private fun mount(kind: Kind) = compose.setContent {
        MaterialTheme {
            Box(Modifier.size(360.dp, 720.dp)) {
                if (shown) when (kind) {
                    Kind.TIMELINE -> AtlasTimelineGallery(items, TimelineSort.NEWEST, gridState,
                        onOpen = {}, viewKey = "place-test", catalogueEpoch = epoch,
                        keepPlaceFor = keepPlaceFor,
                        header = {
                            Box(Modifier.fillMaxWidth()
                                .height(if (LocalAtlasHeaderCollapsed.current) 60.dp else 240.dp))
                        })
                    // Every publication mounts the rows anew, as in the host.
                    Kind.ORIGINAL_ROWS -> key(epoch) {
                        AtlasRatioGallery(items,
                            aspectRatioOf = aspectOf, onOpen = {},
                            state = listState, catalogueEpoch = epoch, keepPlaceFor = keepPlaceFor,
                            onLayoutReady = { arranged = it.mediaCount })
                    }
                    Kind.PLAIN -> AtlasFeatureGrid(items, gridState, busy = false, onOpen = {},
                        viewKey = "place-test", catalogueEpoch = epoch, showViewAs = false,
                        keepPlaceFor = keepPlaceFor)
                }
            }
        }
    }

    /** Tile tops in px by photo id, unclipped, reading order. */
    private fun tops(): Map<Long, Int> {
        compose.waitForIdle()
        return compose.onAllNodes(SemanticsMatcher("a media tile") { idOf(it.config.getOrNull(SemanticsProperties.TestTag)) != null },
            useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .associate { checkNotNull(idOf(it.config[SemanticsProperties.TestTag])) to it.positionInRoot.y.toInt() }
    }

    private fun idOf(tag: String?): Long? = when {
        tag == null -> null
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-ratio-media-") -> tag.removePrefix("atlas-ratio-media-").substringBefore('-').toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    private fun awaitTiles(what: String): Map<Long, Int> {
        compose.waitUntil(what, 10_000L) { tops().isNotEmpty() }
        return tops()
    }

    /** Scrolls away from the top, leaves for a photo while [change] happens, and comes back. */
    private fun leaveAndReturn(kind: Kind, change: (seen: List<Long>) -> Unit): Pair<Map<Long, Int>, Map<Long, Int>> {
        mount(kind)
        awaitTiles("the first tiles")
        compose.runOnIdle {
            runBlocking {
                if (kind == Kind.ORIGINAL_ROWS) listState.scrollToItem(15, 40) else gridState.scrollToItem(60, 40)
            }
        }
        val before = awaitTiles("tiles after the scroll")
        assertTrue("must be scrolled away from the newest photo: ${before.keys}", 200L !in before)
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        compose.runOnIdle { change(before.keys.toList()) }
        compose.runOnIdle { shown = true }
        return before to awaitTiles("tiles after coming back")
    }

    private fun publish(ids: Iterable<Long>) {
        items = library(ids)
        epoch++
    }

    private fun Map<Long, Int>.first() = entries.first()

    @Test fun anUnchangedLibraryComesBackAtTheSameHeight() {
        val (before, after) = leaveAndReturn(Kind.TIMELINE) { }
        assertEquals(before, after)
    }

    @Test fun aNewPhotoLeavesTheFirstRowWhereItWas() {
        val (before, after) = leaveAndReturn(Kind.TIMELINE) { publish(1L..201L) }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    @Test fun manyNewPhotosDoNotScrollTheGrid() {
        val (before, after) = leaveAndReturn(Kind.TIMELINE) { publish(1L..237L) }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    @Test fun whenTheFirstPhotosAreGoneTheNextOneKeepsItsHeight() {
        var next = 0L
        var gone = emptySet<Long>()
        val (before, after) = leaveAndReturn(Kind.TIMELINE) { seen ->
            gone = seen.take(5).toSet()
            next = seen[5]
            publish((1L..200L) - gone)
        }
        assertEquals("next photo $next", before[next], after[next])
        assertFalse(after.keys.any { it in gone })
    }

    @Test fun anotherAccessOrOrderKeepsTheRawPosition() {
        val (before, after) = leaveAndReturn(Kind.TIMELINE) {
            publish(1L..240L)
            keepPlaceFor = "another grant"
        }
        assertTrue("40 photos in front move other photos into the same slots",
            after[before.first().key] != before.first().value)
    }

    @Test fun originalRowsComeBackOnTheSamePhotos() {
        val (before, after) = leaveAndReturn(Kind.ORIGINAL_ROWS) { publish(1L..237L) }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    /** Async sorting briefly supplies an empty list before the changed library lands. */
    @Test fun originalRowsKeepTheirPlaceAcrossAnEmptyMoment() {
        mount(Kind.ORIGINAL_ROWS)
        awaitTiles("the first tiles")
        compose.runOnIdle { runBlocking { listState.scrollToItem(15, 40) } }
        val before = awaitTiles("tiles after the scroll")
        compose.runOnIdle { items = emptyList(); epoch++ }
        // The rows are arranged while laying out, which only runs when the main looper is drained.
        compose.waitUntil("the empty list is arranged", 10_000L) { compose.waitForIdle(); arranged == 0 }
        compose.runOnIdle { publish(1L..237L) }
        val after = awaitTiles("tiles of the changed library")
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    /** An album or a search opens on the rows Pictures scrolled: nothing to put back, so its top. */
    @Test fun originalRowsOpenAnAlbumAtItsTop() {
        mount(Kind.ORIGINAL_ROWS)
        awaitTiles("the first tiles")
        compose.runOnIdle { runBlocking { listState.scrollToItem(15, 40) } }
        assertTrue("scrolled away from the newest photo", 200L !in awaitTiles("tiles after the scroll"))
        compose.runOnIdle { keepPlaceFor = null; items = emptyList(); epoch++ }
        compose.waitUntil("the empty list is arranged", 10_000L) { compose.waitForIdle(); arranged == 0 }
        compose.runOnIdle { publish(1L..90L) }
        val album = awaitTiles("tiles of the album")
        assertTrue("the album's newest photo must be on screen: ${album.keys}", 90L in album)
    }

    /** Shapes learned from decoded previews are gone after a photo: the same row number shows other photos. */
    @Test fun originalRowsFindTheirPhotosWhenTheShapesInFrontChanged() {
        val (before, after) = leaveAndReturn(Kind.ORIGINAL_ROWS) { seen ->
            aspectOf = { if (it.id > seen.max()) 0.5f else it.displayAspectRatioOrNull() }
        }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    /** A rotation under the open photo restores the raw position in a new state object. */
    @Test fun aRecreatedScreenComesBackOnTheSamePhotos() {
        val (before, after) = leaveAndReturn(Kind.TIMELINE) {
            gridState = LazyGridState(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
            publish(1L..237L)
        }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    @Test fun recreatedOriginalRowsComeBackOnTheSamePhotos() {
        val (before, after) = leaveAndReturn(Kind.ORIGINAL_ROWS) {
            listState = LazyListState(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            publish(1L..237L)
        }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    /** A quarter of a row in view: enough for the photo that was tapped there, not for one swiped to. */
    @Test fun theTappedPhotoCountsAsShownHoweverLittleOfItIsInView() {
        mount(Kind.ORIGINAL_ROWS)
        awaitTiles("the first tiles")
        compose.runOnIdle { runBlocking { listState.scrollToItem(15, 40) } }
        val last = compose.runOnIdle { listState.layoutInfo.visibleItemsInfo.last() }
        compose.runOnIdle {
            listState.dispatchRawDelta(
                (last.offset + last.size / 4 - listState.layoutInfo.viewportEndOffset).toFloat())
        }
        compose.runOnIdle {
            assertTrue("the tapped photo", listState.showsRow(last.index, 0, opened = true))
            assertFalse("a photo swiped to", listState.showsRow(last.index, 0, opened = false))
            assertFalse("a row that is not there", listState.showsRow(last.index + 1, 0, opened = true))
        }
    }

    @Test fun aTapThatGoesToTheTopWhileTheRowsAreBeingArrangedWins() {
        mount(Kind.TIMELINE)
        awaitTiles("the first tiles")
        compose.runOnIdle { runBlocking { gridState.scrollToItem(60, 40) } }
        awaitTiles("tiles after the scroll")
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        compose.runOnIdle { publish(1L..237L) }
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { shown = true }
        // Mounted, but its rows are still being arranged.
        compose.mainClock.advanceTimeByFrame()
        assertTrue("no rows yet: ${gridState.firstVisibleItemIndex}", gridState.firstVisibleItemIndex > 0)
        compose.runOnUiThread { gridState.requestScrollToItem(0) }
        compose.mainClock.autoAdvance = true
        val after = awaitTiles("tiles after coming back")
        assertTrue("the newest photo must be on screen: ${after.keys}", 237L in after)
    }

    @Test fun thePlainGridComesBackOnTheSamePhotos() {
        val (before, after) = leaveAndReturn(Kind.PLAIN) { publish(1L..237L) }
        assertEquals("first photo ${before.first().key}", before.first().value, after[before.first().key])
    }

    @Test fun theFirstSurvivingPhotoInReadingOrderIsTheAnchor() {
        val marks = listOf(PlaceMark("a", 5), PlaceMark("b", 5), PlaceMark("c", 105))
        val now = listOf("x", "c", "y", "b")
        val anchor = placeAnchorOrNull(marks, now.size, { now[it].hashCode() }, { now[it] })
        assertEquals(3, anchor?.mediaIndex)
        assertEquals(5, anchor?.topPx)
        assertEquals(null, placeAnchorOrNull(marks, 1, { "z".hashCode() }, { "z" }))
        // Equal hashes ("Aa" and "BB") are told apart by the URI itself.
        assertEquals(1, placeAnchorOrNull(listOf(PlaceMark("BB", 0)), 2,
            { listOf("Aa", "BB")[it].hashCode() }, { listOf("Aa", "BB")[it] })?.mediaIndex)
    }

    @Test fun aPlaceIsForgottenWhenSomethingScrolledTheGridMeanwhile() {
        val state = Any()
        val source = Any()
        fun leave() = GridPlaces.leave(state,
            GridPlace("grant", GridDensity.MEDIUM, 60, 40, listOf(PlaceMark("a", -40)), source))
        leave()
        assertEquals(null, GridPlaces.take(state, "grant", GridDensity.MEDIUM, 0, 0))
        leave()
        assertEquals(null, GridPlaces.take(state, "grant", GridDensity.LARGE, 60, 40))
        leave()
        val place = GridPlaces.take(state, "grant", GridDensity.MEDIUM, 60, 40)
        assertEquals("the raw position is exact on the list it left", null, place?.marksFor(source))
        assertEquals(1, place?.marksFor(Any())?.size)
        assertEquals("taken once", null, GridPlaces.take(state, "grant", GridDensity.MEDIUM, 60, 40))
        assertEquals("taken once, also by a new state object", null,
            GridPlaces.take(Any(), "grant", GridDensity.MEDIUM, 60, 40))
        leave()
        assertEquals("another position is another grid", null,
            GridPlaces.take(Any(), "grant", GridDensity.MEDIUM, 61, 40))
        assertEquals("a recreated screen", 1,
            GridPlaces.take(Any(), "grant", GridDensity.MEDIUM, 60, 40)?.marks?.size)
        leave()
        GridPlaces.leave(state, null)
        assertEquals("forgotten by its own grid", null, GridPlaces.take(Any(), "grant", GridDensity.MEDIUM, 60, 40))
    }
}
