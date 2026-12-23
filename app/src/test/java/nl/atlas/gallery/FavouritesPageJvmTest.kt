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
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.FavouritesEmptyPage
import nl.atlas.gallery.featurealbums.FavouritesScope
import nl.atlas.gallery.featurealbums.buildFavouritesProjection
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurealbums.rememberFavouritesCollection
import nl.atlas.gallery.featurealbums.rememberFavouritesEmpty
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
import nl.atlas.gallery.featuresearch.SearchStartSummary
import java.util.concurrent.CountDownLatch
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
 * goes away with the last favourite; it stays while the next library is counted, but not after a
 * change of access or hiding; a failed count says so and Retry works; the page keeps its place when
 * photos leave it; the Search chip combines and clears, and is not offered for hidden albums only.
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
    private val full = FavouritesScope(GalleryMediaGrant(images = true, videos = true, selected = false),
        emptySet(), emptySet())
    private var scope by mutableStateOf<FavouritesScope?>(full)
    private var enabled by mutableStateOf(true)
    /** Holds a count in the background until the test lets it go. */
    @Volatile private var gate: CountDownLatch? = null

    private fun showLanding() = compose.setContent {
        MaterialTheme {
            val favourites = rememberFavouritesCollection(library, epoch, retry, enabled, scope) { source, at, check ->
                gate?.await()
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
                favouritesState = favourites.state, favouritesFailure = favourites.failure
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

    private val row = hasTestTag("atlas-collections-favourites")
    private fun albumTop() = compose.onNodeWithText("Synthetic album").fetchSemanticsNode().positionInRoot.y

    /** Runs [change] with every count held back, so the screen shows what stays meanwhile. */
    private fun whileCounting(change: () -> Unit, check: () -> Unit) {
        val held = CountDownLatch(1)
        gate = held
        try {
            compose.runOnIdle(change)
            compose.waitForIdle()
            check()
        } finally {
            gate = null
            held.countDown()
        }
    }

    @Test fun theRowStaysWhileTheNextLibraryIsCounted() {
        library = listOf(photo(1), photo(2))
        showLanding()
        await("two favourites") { exists(hasText("2 photos")) }
        val top = albumTop()
        // As the app does it: the hidden albums are applied first, then the list is counted.
        whileCounting({ library = null; epoch++ }) {
            assertTrue("before the new list", exists(row) && exists(hasText("2 photos")))
            whileCounting({ library = listOf(photo(1), photo(2), photo(3)) }) {
                assertTrue("while it is counted", exists(row) && exists(hasText("2 photos")))
                assertEquals("the rows below do not move", top, albumTop(), 0.5f)
            }
        }
        await("the new count") { exists(hasText("3 photos")) && exists(row) }
        // A failed count says so instead of showing the old row.
        broken = true
        compose.runOnIdle { library = listOf(photo(1)); epoch++ }
        await("the failure line") { exists(hasTestTag("atlas-collections-source-failed-favourites")) }
        assertTrue(!exists(row))
    }

    @Test fun theRowNeverStaysAfterAccessOrHidingChanges() {
        library = listOf(photo(1), photo(2))
        showLanding()
        val changes = listOf<Pair<String, FavouritesScope?>>(
            "a hidden photo" to full.copy(hiddenPhotos = setOf(photo(2).uri)),
            "a hidden album" to full.copy(hiddenAlbums = setOf(AlbumBucketKey("external_primary", "Pictures/ATLAS-TEST/"))),
            "a smaller grant" to full.copy(grant = full.grant.copy(videos = false)),
            // No scope at all: picked photos only, where another pick can look like the same grant.
            "picked photos only" to null, "another pick" to null)
        await("the row") { exists(row) }
        changes.forEach { (what, next) ->
            whileCounting({ scope = next; library = listOf(photo(1)); epoch++ }) {
                assertTrue("no old row after $what", !exists(row))
            }
            await("the new count after $what") { exists(row) }
        }
        // Access goes and comes back: nothing from before is shown, also under the same grant.
        compose.runOnIdle { scope = full; epoch++ }
        await("the row again") { exists(row) }
        compose.runOnIdle { enabled = false }
        compose.waitForIdle()
        assertTrue("no row without access", !exists(row))
        whileCounting({ enabled = true }) {
            assertTrue("the old list was dropped with the access", !exists(row))
        }
        await("counted again") { exists(row) }
    }

    @Test fun theEmptyPageStaysWhileTheNextLibraryIsFiltered() {
        var open by mutableStateOf(true)
        var selected by mutableStateOf<List<MediaRecord>?>(null)
        var settled by mutableStateOf(true)
        var empty = false
        compose.setContent { empty = rememberFavouritesEmpty(open, selected, settled, scope) }
        fun after(change: () -> Unit): Boolean {
            compose.runOnIdle(change)
            compose.waitForIdle()
            return empty
        }
        assertTrue("nothing known yet", !after {})
        assertTrue("a library still being read", !after { selected = emptyList(); settled = false })
        assertTrue("settled on none", after { settled = true })
        assertTrue("stays while the next one is filtered", after { selected = null })
        assertTrue("a new favourite ends it", !after { selected = listOf(photo(1)) })
        assertTrue("and it does not come back", !after { selected = null })
        assertTrue(after { selected = emptyList() })
        assertTrue("not after hiding changes", !after {
            selected = null; scope = full.copy(hiddenPhotos = setOf(photo(1).uri)) })
        assertTrue(after { selected = emptyList() })
        assertTrue("not when access allows picked photos only", !after { selected = null; scope = null })
        after { selected = emptyList(); scope = full }
        assertTrue("another page", !after { open = false })
        assertTrue("opened again", !after { open = true; selected = null })
    }

    @Test fun searchOffersFavouritesOnlyWhenPicturesShowsOne() {
        val inHidden = photo(1)
        val other = photo(2, favourite = false, video = true)
        val media = listOf(inHidden, other)
        var pictures by mutableStateOf<List<MediaRecord>?>(null)
        var summary: SearchStartSummary? = null
        compose.setContent { summary = rememberSearchStartSummary(media, pictures, "1", allowed = true) }
        await("the other shortcuts") { summary?.available?.contains(SearchStartChoice.VIDEOS) == true }
        assertTrue("not before the hidden albums are applied", SearchStartChoice.FAVOURITES !in summary!!.available)
        val floor = summary!!.largestFileFloorBytes

        compose.runOnIdle { pictures = listOf(other) }
        compose.waitForIdle()
        assertTrue("the only favourite is in a hidden album", SearchStartChoice.FAVOURITES !in summary!!.available)
        assertEquals("the rest stays as it was", floor, summary!!.largestFileFloorBytes)

        compose.runOnIdle { pictures = media }
        await("offered after Unhide") { SearchStartChoice.FAVOURITES in summary!!.available }
        compose.runOnIdle { pictures = listOf(other) }
        compose.waitForIdle()
        assertTrue("gone after Hide", SearchStartChoice.FAVOURITES !in summary!!.available)
    }

    @Test fun aFailedCountSaysSoAndRetryBringsTheRow() {
        broken = true
        library = listOf(photo(1))
        showLanding()
        await("the failure line") { exists(hasTestTag("atlas-collections-source-failed-favourites")) }
        assertTrue(exists(hasText("Favourites could not load")))
        assertTrue("and why", exists(hasText("IllegalStateException: synthetic catalogue failure")))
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
