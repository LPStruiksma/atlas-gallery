package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.FavouritesEmptyPage
import nl.atlas.gallery.featurealbums.buildFavouritesProjection
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurealbums.rememberFavouritesCollection
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchStartChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FAV-1 (#1189) on the JVM, invented media only: the row follows each publication, is first and
 * goes away with the last favourite; a failed count says so and Retry works; the page keeps its
 * place when photos leave it; the Search chip combines and clears.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FavouritesPageJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun photo(id: Long, favourite: Boolean = true, video: Boolean = false, day: Long = 0L) = MediaRecord(
        id = id, uri = "content://media/external/images/media/$id", name = "Synthetic_$id.jpg",
        relativePath = "Pictures/ATLAS-TEST/", sizeBytes = 1024L,
        takenAtMillis = 1_760_000_000_000L - day * 86_400_000L - id * 1_000L, isVideo = video,
        modifiedAtSeconds = 1_760_000_000L, providerVersion = "synth-v1", generationModified = 42L,
        widthPixels = 800, heightPixels = 600, isFavorite = favourite, favoriteKnown = true)

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(20_000L) { compose.waitForIdle(); condition() }
    } catch (timeout: Throwable) {
        throw AssertionError("timed out waiting for $what", timeout)
    }

    private var library by mutableStateOf<List<MediaRecord>?>(null)
    private var epoch by mutableLongStateOf(1L)
    private var retry by mutableIntStateOf(0)
    private var broken = false
    private var opened = 0

    private fun showLanding() = compose.setContent {
        MaterialTheme {
            val favourites = rememberFavouritesCollection(library, epoch, retry, enabled = true) { source, at, check ->
                if (broken) throw IllegalStateException("synthetic catalogue failure")
                buildFavouritesProjection(source, at, check)
            }
            CollectionsLanding(
                members = listOf(CollectionLandingMember("Synthetic album", "Album", "3 photos", null,
                    emptyList(), onOpen = {})),
                access = CollectionAccess.FULL, load = CollectionLoad.READY,
                listState = rememberLazyListState(),
                onCategory = {}, onSettings = {}, onPhotoDna = {}, onHideAlbums = {}, onRetry = { retry++ },
                favourites = favouritesLandingMember(favourites.projection, { null }) { opened++ },
                favouritesState = favourites.state
            ) { _, modifier -> Box(modifier) }
        }
    }

    @Test fun theRowIsFirstAndFollowsEveryPublication() {
        showLanding()
        compose.waitForIdle()
        assertTrue("nothing before the library is read", !exists(hasText("Favourites")))

        library = listOf(photo(1), photo(2), photo(3, favourite = false))
        await("two favourites") { exists(hasText("2 photos")) }
        val row = compose.onNodeWithTag("atlas-collections-favourites")
        assertTrue("above the albums", row.fetchSemanticsNode().positionInRoot.y <
            compose.onNodeWithText("Synthetic album").fetchSemanticsNode().positionInRoot.y)
        row.performClick()
        compose.runOnIdle { assertEquals(1, opened) }

        // Another app marks a video: a new publication, no restart.
        compose.runOnIdle { library = listOf(photo(1), photo(2), photo(4, video = true)); epoch++ }
        await("the new count") { exists(hasText("2 photos and 1 video")) }
        // The last heart goes: no row.
        compose.runOnIdle { library = listOf(photo(1, favourite = false)); epoch++ }
        await("no row") { !exists(hasTestTag("atlas-collections-favourites")) }
        assertTrue("and no line about it", !exists(hasText("Favourites", substring = true)))
        assertTrue(exists(hasText("Synthetic album")))
    }

    @Test fun aFailedCountSaysSoAndRetryBringsTheRow() {
        broken = true
        library = listOf(photo(1))
        showLanding()
        await("the failure line") { exists(hasTestTag("atlas-collections-source-failed-favourites")) }
        assertTrue(exists(hasText("Favourites could not load")))
        assertTrue("the rest of Collections stays", exists(hasText("Synthetic album")))
        broken = false
        compose.onNodeWithText("Retry").performClick()
        await("the row after Retry") { exists(hasText("1 photo")) }
        assertTrue(!exists(hasTestTag("atlas-collections-source-failed-favourites")))
    }

    @Test fun thePageKeepsItsPlaceWhenPhotosLeaveIt() {
        val all = (1L..240L).map { photo(it, day = it / 20) }
        var items by mutableStateOf(all)
        val grid = LazyGridState()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides epoch) {
                    Box(Modifier.size(360.dp, 640.dp)) {
                        AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST, gridState = grid,
                            onOpen = {}, modifier = Modifier.fillMaxSize(), viewKey = "favourites-place",
                            busy = items.isEmpty(), catalogueEpoch = epoch, entryDensity = GridDensity.MEDIUM,
                            preserveScrollOnIncremental = true)
                    }
                }
            }
        }
        fun tag(id: Long) = "atlas-timeline-media-$id"
        fun shownIds() = compose.onAllNodes(SemanticsMatcher("tile") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }, useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.height > 1f }
            .map { it.config[SemanticsProperties.TestTag].removePrefix("atlas-timeline-media-").toLong() }.sorted()
        fun top(id: Long) = compose.onNodeWithTag(tag(id), useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        // As the app does it: the old list goes, then the new one is published.
        fun publishWithout(gone: Set<Long>) {
            val next = items.filter { it.id !in gone }
            compose.runOnIdle { items = emptyList(); epoch++ }
            compose.waitForIdle()
            compose.runOnIdle { items = next }
            await("the list without $gone") { shownIds().isNotEmpty() && gone.none { exists(hasTestTag(tag(it))) } }
        }
        await("the first photo") { exists(hasTestTag(tag(1))) }
        compose.runOnIdle { grid.requestScrollToItem(100, 30) }
        await("a place halfway") { shownIds().let { it.isNotEmpty() && it.first() > 60 } }

        // Seven hearts far above go: nothing on screen moves.
        val before = shownIds()
        val middle = before[before.size / 2]
        val y = top(middle)
        publishWithout((3L..9L).toSet())
        assertEquals("photo $middle after seven above it went", y, top(middle), 1f)
        assertEquals(before, shownIds())

        // The photo at the top and more above it go: the nearest one left stays where it was.
        val first = shownIds().first()
        val next = shownIds()[1]
        val nextY = top(next)
        publishWithout((21L..32L).toSet() + first)
        assertEquals("photo $next after $first went", nextY, top(next), 1f)
    }

    @Test fun theSearchChipCombinesAndClears() {
        var filters by mutableStateOf(LocalSearchFacets(text = "beach"))
        var hasResults by mutableStateOf(true)
        var quick by mutableStateOf(setOf(SearchStartChoice.FAVOURITES))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    LocalSearchControls(filters = filters, people = emptyList(), history = EphemeralSearchHistory(),
                        onlyTheseFacesAvailable = false, onFiltersChange = { filters = it }, onSubmittedQuery = {},
                        onClearHistory = {}, hasResults = hasResults, quickMedia = quick)
                }
            }
        }
        val chip = compose.onNodeWithTag("atlas-search-favourites")
        chip.assertIsNotSelected().performClick()
        compose.onNodeWithTag("atlas-search-kind-VIDEOS").performClick()
        chip.assertIsSelected()
        compose.runOnIdle {
            assertEquals(LocalSearchFacets(text = "beach", favouritesOnly = true, kind = SearchMediaKind.VIDEOS), filters)
            // No match: the chip stays, so it can be turned off.
            hasResults = false
            quick = emptySet()
        }
        chip.assertIsSelected()
        compose.onNodeWithTag("atlas-search-clear-filters").performClick()
        compose.runOnIdle { assertEquals(LocalSearchFacets(text = "beach"), filters) }
        chip.assertDoesNotExist()
    }

    @Test fun theStartShortcutTurnsTheChipOn() {
        var filters by mutableStateOf(LocalSearchFacets())
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    LocalSearchControls(filters = filters, people = emptyList(), history = EphemeralSearchHistory(),
                        onlyTheseFacesAvailable = false, onFiltersChange = { filters = it }, onSubmittedQuery = {},
                        onClearHistory = {}, hasResults = filters != LocalSearchFacets(),
                        quickMedia = setOf(SearchStartChoice.FAVOURITES))
                }
            }
        }
        compose.onNodeWithTag("atlas-search-start-FAVOURITES").performClick()
        compose.onNodeWithTag("atlas-search-favourites").assertIsSelected()
        compose.onNodeWithTag("atlas-search-quick-facet-remove").assertDoesNotExist()
        compose.runOnIdle { assertEquals(LocalSearchFacets(favouritesOnly = true), filters) }
    }

    @Test fun theEmptyPageSaysWhatToDo() {
        compose.setContent { MaterialTheme { FavouritesEmptyPage() } }
        compose.onNodeWithText("No favourites").assertExists()
        compose.onNodeWithText("Tap the heart on a photo or video to\u00a0add\u00a0it\u00a0here.").assertExists()
    }
}
