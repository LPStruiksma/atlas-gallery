package nl.atlas.gallery.featurestories

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import android.graphics.Matrix
import android.view.TextureView
import androidx.media3.common.VideoSize
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import nl.atlas.gallery.CoverableBackHandler
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.core.Animatable
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.PlaybackKeepScreenOn
import nl.atlas.gallery.RELEVANCE
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.rememberSearchOrder
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import nl.atlas.gallery.PageScenes
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.atlasBarSaysNoMatch
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.scopedNamedMatches

/**
 * Where an open slideshow is: which story, which moment, paused or playing.
 * It is bound to the grant epoch and catalogue revision it was opened under,
 * so a replaced or revoked publication never reopens a stale story.
 */
@Immutable
data class StoryPlaybackPosition(
    val grantEpoch: String,
    val catalogRevision: String,
    val storyKey: String,
    val index: Int,
    val playing: Boolean = true,
    /**
     * YEARS-1 (#586): the photo on screen in a person's years. That Story lasts as long as the
     * person has one: a new photo in the library, or one deleted elsewhere, does not close it.
     */
    val uri: String? = null
)

/**
 * TRIP-ROUTE (#1786): an open route page, bound to its tokens like a
 * slideshow position. [selectedDay] is the day last opened or played (marked
 * on the route); [openDay] is set while that day's page is showing.
 */
@Immutable
data class TripRoutePosition(
    val grantEpoch: String,
    val catalogRevision: String,
    val storyKey: String,
    val selectedDay: Int? = null,
    val openDay: Int? = null
)

/** The saved form of an open route page: no grant or catalogue token. */
@Immutable
internal data class RestoredTripRoute(
    val storyKey: String,
    val fingerprint: String,
    val selectedDay: Int?,
    val openDay: Int?
)

/**
 * Hoistable slideshow position (#444). A host that unmounts the Stories
 * screen to show the viewer keeps this above that route, so Back from the
 * viewer returns to the same story at the same moment.
 *
 * #451: [rememberStoryPlaybackState] also saves it across rotation and
 * process death. The tokens a position was bound to never survive a
 * recreate (a new catalogue revision is minted), so a restored position
 * waits in [restored] until a deck planned for the live tokens arrives; it is
 * re-bound only when that deck still has a story with the same key AND the
 * same items, otherwise it is dropped and the grid shows.
 */
@Stable
class StoryPlaybackState {
    private var live by mutableStateOf<StoryPlaybackPosition?>(null)

    /** A saved position not yet matched against a live deck (#451). */
    internal var restored by mutableStateOf<RestoredStoryPosition?>(null)
        private set

    private var liveRoute by mutableStateOf<TripRoutePosition?>(null)
    internal var restoredRoute by mutableStateOf<RestoredTripRoute?>(null)
        private set

    /** TRIP-ROUTE (#1786): the open route page, if any. Setting it replaces a pending route restore. */
    var route: TripRoutePosition?
        get() = liveRoute
        set(value) {
            liveRoute = value
            restoredRoute = null
        }

    /** TABLE-1 (#2413): the open page of a gathering, if any. */
    var table: OpenTable? by mutableStateOf(null)

    /** The page of one story that is open over the cards: a search of the cards does not belong to it. */
    internal val openPage: String? get() = route?.storyKey ?: table?.key

    /** The route page while it belongs to the live tokens, or a restored one re-bound to [deck]. */
    fun resolvedRouteOrNull(deck: StoryDeck?, grantEpoch: String?, catalogRevision: String?): TripRoutePosition? {
        liveRoute?.let {
            return it.takeIf { grantEpoch != null && catalogRevision != null &&
                it.grantEpoch == grantEpoch && it.catalogRevision == catalogRevision }
        }
        val saved = restoredRoute ?: return null
        if (!deckIsLive(deck, grantEpoch, catalogRevision)) return null
        val card = deck!!.cards.firstOrNull { it.key == saved.storyKey && it.route != null } ?: return null
        if (storyFingerprint(card) != saved.fingerprint) return null
        return TripRoutePosition(grantEpoch!!, catalogRevision!!, card.key, saved.selectedDay, saved.openDay)
    }

    /** Any explicit change (open, step, close, tab switch) replaces a pending restore. */
    var position: StoryPlaybackPosition?
        get() = live
        set(value) {
            live = value
            restored = null
        }

    /** The position only while it still belongs to the live tokens. */
    fun currentOrNull(grantEpoch: String?, catalogRevision: String?): StoryPlaybackPosition? =
        live?.takeIf {
            grantEpoch != null && catalogRevision != null &&
                it.grantEpoch == grantEpoch && it.catalogRevision == catalogRevision
        }

    /**
     * Read-only (safe during composition): the live position, or the restored
     * one re-bound to [deck] when that deck belongs to the live tokens and
     * still holds the same story with the same items.
     */
    fun resolvedOrNull(
        deck: StoryDeck?,
        grantEpoch: String?,
        catalogRevision: String?
    ): StoryPlaybackPosition? {
        currentOrNull(grantEpoch, catalogRevision)?.let { return it }
        if (!deckIsLive(deck, grantEpoch, catalogRevision)) return null
        live?.takeIf { it.uri != null }?.let { was ->
            val card = deck!!.cards.firstOrNull { it.key == was.storyKey && it.years != null } ?: return null
            // The photo that was on screen, or the one that took its place.
            val index = card.items.indexOfFirst { it.uri == was.uri }.takeIf { it >= 0 }
                ?: was.index.coerceIn(card.items.indices)
            return was.copy(grantEpoch = grantEpoch!!, catalogRevision = catalogRevision!!,
                index = index, uri = card.items[index].uri)
        }
        val saved = restored ?: return null
        val card = deck!!.cards.firstOrNull { it.key == saved.storyKey } ?: return null
        if (saved.fingerprint != ANY_ITEMS && storyFingerprint(card) != saved.fingerprint) return null
        return card.positionAt(grantEpoch!!, catalogRevision!!,
            saved.index.coerceIn(card.items.indices), saved.playing)
    }

    /** YEARS-1 (#586): opens [storyKey] at its start once a live deck holds it; it may be in one already. */
    fun openWhenReady(storyKey: String) = restore(RestoredStoryPosition(storyKey, ANY_ITEMS, 0, true))

    /**
     * Commit a pending restore once a live deck is known: re-bind it, or drop
     * it when its story is gone or changed. Call from an effect, never from
     * composition itself.
     */
    fun settleRestored(deck: StoryDeck?, grantEpoch: String?, catalogRevision: String?) {
        if (!deckIsLive(deck, grantEpoch, catalogRevision)) return
        if (restoredRoute != null) route = resolvedRouteOrNull(deck, grantEpoch, catalogRevision)
        if (restored != null || movedOn(grantEpoch, catalogRevision))
            position = resolvedOrNull(deck, grantEpoch, catalogRevision)
    }

    /** A person's years are open, and the library has changed under them. */
    private fun movedOn(grantEpoch: String?, catalogRevision: String?): Boolean =
        live?.uri != null && currentOrNull(grantEpoch, catalogRevision) == null

    /** The story whose place still has to be found in a live deck. */
    internal fun waitingFor(grantEpoch: String?, catalogRevision: String?): String? = restored?.storyKey
        ?: live?.takeIf { movedOn(grantEpoch, catalogRevision) }?.storyKey

    /**
     * #457: true while a restored position waits for a deck planned for the
     * live tokens. Without live tokens nothing will be planned, so this is
     * false and the screen shows its normal empty state instead of waiting.
     */
    fun awaitingDeck(deck: StoryDeck?, grantEpoch: String?, catalogRevision: String?): Boolean =
        (restored != null || restoredRoute != null || live?.uri != null) &&
            grantEpoch != null && catalogRevision != null && !deckIsLive(deck, grantEpoch, catalogRevision)

    /** #457: closing Stories by any route forgets the open story and a pending restore. */
    fun close() {
        position = null
        route = null
        table = null
    }

    internal fun restore(saved: RestoredStoryPosition) {
        live = null
        restored = saved
    }

    internal fun restoreRoute(saved: RestoredTripRoute) {
        liveRoute = null
        restoredRoute = saved
    }

    /** What survives a recreate of an open route page (#1786). */
    internal fun savedRouteOrNull(deck: StoryDeck?): RestoredTripRoute? {
        restoredRoute?.let { return it }
        val r = liveRoute ?: return null
        val card = deck?.takeIf {
            it.grantEpoch == r.grantEpoch && it.catalogRevision == r.catalogRevision
        }?.cards?.firstOrNull { it.key == r.storyKey } ?: return null
        return RestoredTripRoute(r.storyKey, storyFingerprint(card), r.selectedDay, r.openDay)
    }

    /** What survives a recreate: the open story's identity and moment, never tokens. */
    internal fun savedOrNull(deck: StoryDeck?): RestoredStoryPosition? {
        restored?.let { return it }
        val p = live ?: return null
        val card = deck?.takeIf {
            it.grantEpoch == p.grantEpoch && it.catalogRevision == p.catalogRevision
        }?.cards?.firstOrNull { it.key == p.storyKey } ?: return null
        return RestoredStoryPosition(p.storyKey, storyFingerprint(card), p.index, p.playing)
    }

    private fun deckIsLive(deck: StoryDeck?, grantEpoch: String?, catalogRevision: String?) =
        deck != null && grantEpoch != null && catalogRevision != null &&
            deck.grantEpoch == grantEpoch && deck.catalogRevision == catalogRevision
}

/** Where a tap on [this] story, or a step in it, leaves the player. */
internal fun StoryCard.positionAt(grantEpoch: String, catalogRevision: String, index: Int,
                                  playing: Boolean = true) = StoryPlaybackPosition(
    grantEpoch, catalogRevision, key, index, playing, uri = if (years != null) items[index].uri else null)

/** For [RestoredStoryPosition.fingerprint]: the story as it is now, whatever it holds. */
private const val ANY_ITEMS = "any"

/** The saved form of an open slideshow (#451): no grant or catalogue token. */
@Immutable
internal data class RestoredStoryPosition(
    val storyKey: String,
    val fingerprint: String,
    val index: Int,
    val playing: Boolean
)

/**
 * Same key is not enough: "On this day" tomorrow or after a library change
 * keeps its key but holds other moments. The fingerprint is the ordered item
 * URIs, so a changed story never reopens at a now-different moment.
 */
internal fun storyFingerprint(card: StoryCard): String =
    card.items.size.toString() + ":" +
        Integer.toHexString(card.items.map { it.uri }.hashCode())

private fun storyPlaybackSaver(deck: () -> StoryDeck?) = listSaver<StoryPlaybackState, Any>(
    save = { state ->
        val d = deck()
        val slideshow = state.savedOrNull(d)?.let {
            listOf(it.storyKey, it.fingerprint, it.index, it.playing)
        } ?: listOf("", "", -1, false)
        // TRIP-ROUTE (#1786): an open route page and its day survive too.
        val route = state.savedRouteOrNull(d)?.let {
            listOf(it.storyKey, it.fingerprint, it.selectedDay ?: -1, it.openDay ?: -1)
        } ?: listOf("", "", -1, -1)
        // TABLE-1 (#2413): and an open gathering, with the year and the person it is scrolled to.
        val table = state.table?.let {
            listOf(it.key, it.years.firstVisibleItemIndex, it.years.firstVisibleItemScrollOffset, it.people.value)
        } ?: listOf("", 0, 0, 0)
        if (slideshow[0] == "" && route[0] == "" && table[0] == "") emptyList() else slideshow + route + table
    },
    restore = { saved ->
        StoryPlaybackState().apply {
            if (saved.size >= 4 && saved[0] != "") restore(RestoredStoryPosition(saved[0] as String,
                saved[1] as String, saved[2] as Int, saved[3] as Boolean))
            if (saved.size >= 8 && saved[4] != "") restoreRoute(RestoredTripRoute(saved[4] as String,
                saved[5] as String, (saved[6] as Int).takeIf { it > 0 }, (saved[7] as Int).takeIf { it > 0 }))
            if (saved.size == 12 && saved[8] != "") table = OpenTable(saved[8] as String,
                year = saved[9] as Int, yearOffset = saved[10] as Int, across = saved[11] as Int)
        }
    }
)

/**
 * Saveable (#451). Pass the deck the host renders so a save can fingerprint
 * the open story; without it nothing is saved and a recreate shows the grid.
 */
@Composable
fun rememberStoryPlaybackState(deck: StoryDeck? = null): StoryPlaybackState {
    val currentDeck by rememberUpdatedState(deck)
    return rememberSaveable(saver = storyPlaybackSaver { currentDeck }) { StoryPlaybackState() }
}

/**
 * Independent, read-only Samsung-style Stories surface. Lane I owns nav + grant renewal;
 * it must pass the current epoch/revision (not a cached value) every time they change.
 * No media mutation, auto-upload, story music, or hidden album access.
 */
@Composable
internal fun AtlasStoriesScreen(
    deck: StoryDeck?,
    currentGrantEpoch: String?,
    currentCatalogRevision: String?,
    onBack: () -> Unit,
    onOpenMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    playback: StoryPlaybackState = rememberStoryPlaybackState(deck),
    /** Optional observer invoked after Media3 release (useful for lifecycle diagnostics). */
    onVideoPlayerReleased: () -> Unit = {},
    /**
     * BRAND-L7 (#660, #824 B5): Whole library leaves Stories for the existing
     * Search tab with a blank query. Stories clears its own query and closes
     * playback first; the host routes.
     */
    onSearchWholeLibrary: (() -> Unit)? = null,
    /** FIND-1 (#180): the host keeps the page's search, as it does for every other page (#1920). */
    search: ScopedSearchState = remember(currentGrantEpoch, currentCatalogRevision) { ScopedSearchState() },
    /** The scenes [search] found in the stories' moments ([rememberStoryScenes]). */
    scenes: PageScenes? = null,
    /** Draws the header with the scene line or card under it; it gets the line's words. */
    sceneHeader: @Composable (found: (Int) -> String, header: @Composable () -> Unit) -> Unit =
        { _, header -> header() },
    /**
     * YEARS-1 (#586): one Story, opened from a page of its own ([StoryPlaybackState.openWhenReady]).
     * Closing it, or its end, is [onBack]; the overview never shows.
     */
    alone: Boolean = false
) {
    var searchText by search.queryState
    val allCards = currentStoryCardsOrEmpty(deck, currentGrantEpoch, currentCatalogRevision)
    val titled = scopedNamedMatches(allCards, searchText) { it.title + " " + it.caption }
    val tiles = if (searchText.isBlank()) emptyList() else scenes?.tiles.orEmpty()
    // SORT-1R (#177): only the overview is sorted; a story plays its own moments in their order.
    // With scenes among the stories (#180) the search has an order of its own, best moment first.
    val sort = if (tiles.isEmpty()) rememberGridSort(storySort) else rememberSearchOrder(search, storySearchSort)
    val bestFirst = tiles.isNotEmpty() && sort.selection.key == RELEVANCE
    val matches = remember(allCards, titled, tiles, bestFirst) { storyMatches(allCards, titled, tiles, bestFirst) }
    val cards = matches.map { it.story }
    // Above the player's early return, so closing a story finds the page where it was. A search has a
    // list of its own: closing it brings the page back as it stood.
    val pageGrid = rememberLazyGridState()
    val gridState = if (searchText.isBlank()) pageGrid else rememberLazyGridState()
    val page = rememberStoriesPageState()
    val order = sort.order(matches, toTop = {
        gridState.requestScrollToItem(0)
        page.startOver()
    }) { it.story.asSortRecord() }
    // STORY-4 (#2555): held above an open story too, whose menu asks the same.
    val choices = deck?.choices?.takeIf { !alone }
    val choosing = rememberStoryChoicesOpen()
    val sheets = @Composable {
        StoryChoicesSheets(choosing, choices, allCards, onLeftOut = {
            playback.position = null
            playback.route = null
        })
    }
    // A position restored after a recreate (#451) settles once a live deck arrives.
    LaunchedEffect(playback, playback.restored, deck, currentGrantEpoch, currentCatalogRevision) {
        playback.settleRestored(deck, currentGrantEpoch, currentCatalogRevision)
    }
    // An expired permission or catalogue publication closes the player, not just its image.
    val position = playback.resolvedOrNull(deck, currentGrantEpoch, currentCatalogRevision)
    val opened = position?.let { p ->
        currentStoryCardsOrEmpty(deck, currentGrantEpoch, currentCatalogRevision)
            .firstOrNull { it.key == p.storyKey }
    }
    if (position != null && opened != null) {
        // A person's photos can change while they play, as the grouping goes on: the photo stays.
        val index = position.uri?.let { uri -> opened.items.indexOfFirst { it.uri == uri } }?.takeIf { it >= 0 }
            ?: position.index.coerceIn(opened.items.indices)
        StoryPlayback(
            story = opened,
            index = index,
            playing = position.playing,
            onPositionChange = { to, playing ->
                playback.position = opened.positionAt(position.grantEpoch, position.catalogRevision, to, playing)
            },
            onClose = {
                // TRIP-ROUTE (#1786): closing "Play the trip" returns to the route
                // with the last day played selected (frame 02).
                val route = playback.route
                if (route != null && route.storyKey == opened.key) {
                    val day = opened.items.getOrNull(index)?.let { opened.route?.dayOf(it.uri) }
                    playback.route = route.copy(selectedDay = day?.number ?: route.selectedDay)
                }
                playback.position = null
                if (alone) onBack()
            },
            onOpenMedia = onOpenMedia,
            onChoose = if (choices == null || opened.kind == StoryKind.MANUAL) null else ({ choosing.choose(opened, opened.items[index]) }),
            onVideoPlayerReleased = onVideoPlayerReleased,
            modifier = modifier
        )
        sheets()
        return
    }
    // TABLE-1 (#2413): the host says what of it may be seen now, so it needs no tokens of its own.
    playback.table?.takeIf { !alone }?.let { open ->
        val back = { playback.table = null }
        val table = deck?.table?.takeIf { it.key == open.key }?.table
        if (table != null) TableYearsPage(table, open, back, onOpenMedia, modifier) else {
            CoverableBackHandler(onBack = back)
            Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { StoriesPlanningPlaceholder() }
        }
        return
    }
    // TRIP-ROUTE (#1786): a trip with a route opens on its route page; its days
    // open as day pages. Both are bound to the live tokens like the player.
    val routePosition = playback.resolvedRouteOrNull(deck, currentGrantEpoch, currentCatalogRevision)
    val routeCard = routePosition?.let { p ->
        currentStoryCardsOrEmpty(deck, currentGrantEpoch, currentCatalogRevision)
            .firstOrNull { it.key == p.storyKey }
    }
    val tripRoute = routeCard?.route
    if (routePosition != null && routeCard != null && tripRoute != null) {
        val openDay = routePosition.openDay
        if (openDay != null) {
            TripDayPage(routeCard, tripRoute, openDay,
                onBack = { playback.route = routePosition.copy(openDay = null, selectedDay = openDay) },
                onOpenMedia = onOpenMedia, modifier = modifier)
        } else {
            TripRoutePage(routeCard, tripRoute, routePosition.selectedDay,
                onBack = { playback.route = null },
                onOpenDay = { day -> playback.route = routePosition.copy(openDay = day, selectedDay = day) },
                onPlay = {
                    playback.position = StoryPlaybackPosition(routePosition.grantEpoch,
                        routePosition.catalogRevision, routeCard.key, 0)
                },
                modifier = modifier)
        }
        return
    }
    // #457: Back from the grid (also while a restore waits) closes Stories for
    // good, so the next opening shows the grid, not the old slideshow.
    val close = {
        playback.close()
        onBack()
    }
    CoverableBackHandler(onBack = close)
    val waiting = playback.awaitingDeck(deck, currentGrantEpoch, currentCatalogRevision)
    if (alone) {
        // Without tokens the photo list is still being read, as just after a turn of the phone.
        val open = playback.waitingFor(currentGrantEpoch, currentCatalogRevision) != null
        // Its person no longer has this Story.
        if (!open || currentGrantEpoch != null && !waiting) LaunchedEffect(Unit) { close() }
    }
    // #792: today's story and the rows by subject; another order or a search is one list.
    val arranged = searchText.isBlank() && order?.flat != true
    val ready = page.ready(allCards, arranged)
    val open = { match: StoryMatch ->
        val story = match.story
        if (currentGrantEpoch != null && currentCatalogRevision != null) {
            val moment = match.momentIndex
            if (story.table != null) {
                playback.table = story.openTable(match.momentUri)
            } else if (moment != null) {
                // A described scene opens its story at that moment.
                playback.position = StoryPlaybackPosition(currentGrantEpoch, currentCatalogRevision, story.key, moment)
            } else if (story.route != null) {
                playback.route = TripRoutePosition(currentGrantEpoch, currentCatalogRevision, story.key)
            } else {
                playback.position = story.positionAt(currentGrantEpoch, currentCatalogRevision, 0)
            }
        }
    }
    val pageChoices = choices?.let { now ->
        StoriesPageChoices(now.leftOut?.size ?: 0, onList = { choosing.list = true }, onChoose = { choosing.choose(it) })
    }
    sheets()
    UnderTheBar(modifier.fillMaxSize()) { full ->
    Box(full) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
      if (alone) {
          StoriesPlanningPlaceholder()
          return@Surface
      }
      Column(Modifier.fillMaxSize()) {
        sceneHeader({ storiesFound(cards.size, bestFirst) }) {
        // EDITORIAL-0B (#2044): the shared header, Stories as a collection's
        // 52 sp headline (folded into the slim bar on a short window).
        AtlasGalleryHeader(
            title = "Stories",
            headline = AtlasHeadline.Page,
            onBack = close,
            backDescription = "Back to gallery",
            backTag = "atlas-stories-back",
            orderLine = if (cards.isNotEmpty()) ({ PhotosOrderLine(sort) }) else null,
            searchOrderLine = if (tiles.isNotEmpty() && cards.isNotEmpty()) ({ PhotosOrderLine(sort) }) else null,
            actions = {
                AtlasSearch(query = searchText, onQueryChange = { searchText = it },
                    historyScope = SearchHistoryScope.STORIES,
                    // After the Search key the page itself says what the scene search found.
                    barNoMatchText = if (searchText.isNotBlank() && cards.isEmpty() && scenes?.answers != true)
                        "No stories match “${searchText.trim()}”" else null,
                    kept = search,
                    onClosed = { search.clear() },
                    onSubmitted = {
                        search.submit()
                        // The best matches are at the top of the new list.
                        gridState.requestScrollToItem(0)
                    },
                    onScopeChange = { scope ->
                        if (scope == AtlasSearchScope.LIBRARY && onSearchWholeLibrary != null) {
                            searchText = ""
                            playback.close()
                            onSearchWholeLibrary()
                        }
                    })
            }
        )
        }
        if (scenes?.awaited == true || cards.isEmpty() && (waiting || deck == null && currentGrantEpoch != null) || !ready) {
            // #457: a restored slideshow waits for the re-planned deck, and a search for its scenes.
            StoriesPlanningPlaceholder()
        } else if (cards.isEmpty() && searchText.isNotBlank()) {
            // A search that hides every story is not an empty Stories page.
            // While a scene is looked for, or its card asks for something first, nothing is certain yet.
            val title = if (scenes?.answers != true) "No matching stories".takeUnless { atlasBarSaysNoMatch() }
                else scenes.nothingFor?.let { "No results for “$it”" }
            if (title != null) AtlasEmptyState(title = title, icon = Icons.Outlined.AutoStories,
                modifier = Modifier.testTag("atlas-stories-empty"))
        } else if (cards.isEmpty()) {
            // DESIGN-6 #136: the shared quiet state.
            AtlasEmptyState(title = "Your stories will appear here",
                icon = Icons.Outlined.AutoStories,
                modifier = Modifier.testTag("atlas-stories-empty"))
        } else if (order == null) {
            StoriesPlanningPlaceholder()
        } else {
            if (arranged) SuggestedStories(order.items.map { it.story }, page, gridState, pageChoices) { open(StoryMatch(it)) }
            else StoriesInColumns(order.items, gridState, pageChoices, open)
        }
      }
    }
    if (cards.isEmpty() && searchText.isBlank() && pageChoices != null && pageChoices.leftOut > 0)
        LeftOutLine(pageChoices.leftOut, Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 16.dp + LocalAtlasBottomChrome.current).padding(horizontal = AtlasSpace.Gutter), pageChoices.onList)
    SelectionResultSnackbarHost(choosing.messages, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalAtlasBottomChrome.current))
    }
    }
}

/** The scene line on a page of stories: how many it shows, and that the best come first. */
internal fun storiesFound(stories: Int, bestFirst: Boolean): String =
    "$stories ${if (stories == 1) "story" else "stories"}" + if (bestFirst) ", best match first" else ""

/**
 * Shown while a restored slideshow waits for its re-planned deck (#457), and
 * while the overview's kept order is worked out again (#177). A load like any
 * other (DESIGN-6 #136 state 7): quiet for 300 ms, then one line.
 */
@Composable
private fun StoriesPlanningPlaceholder() {
    AtlasGalleryLoading("Getting your stories ready…",
        modifier = Modifier.testTag("atlas-stories-planning"))
}

/**
 * Synthetic race-test observer: exposes the very same generation-bound completion
 * callback used by the photo timer and Media3 EOS. Null in ordinary playback.
 * A test may retain an outgoing callback to replay a late delivery.
 */
internal val LocalStoryCompletionObserver =
    staticCompositionLocalOf<((() -> Unit) -> Unit)?> { null }

/** UI-thread one-shot gate; consume before asking the host to recompose. */
internal class StoryMomentTransition {
    private var active = true
    fun commit(action: () -> Unit) {
        if (!active) return
        active = false
        action()
    }
    fun whileCurrent(action: () -> Unit) { if (active) action() }
    fun invalidate() { active = false }
}

/**
 * A photo timer and an inline, single-moment Media3 player share the same deck
 * position. Neither the Player nor its URI is persisted in the story state.
 */
@Composable
private fun StoryPlayback(
    story: StoryCard,
    index: Int,
    playing: Boolean,
    onPositionChange: (index: Int, playing: Boolean) -> Unit,
    onClose: () -> Unit,
    onOpenMedia: (String) -> Unit,
    /** STORY-4 (#2555): asks what to leave out; null for a story that cannot be. */
    onChoose: (() -> Unit)?,
    onVideoPlayerReleased: () -> Unit,
    modifier: Modifier = Modifier
) {
    val item = story.items[index]
    val generation = remember(story, index, playing) { StoryMomentTransition() }
    DisposableEffect(generation) { onDispose { generation.invalidate() } }
    val latestPositionChange by rememberUpdatedState(onPositionChange)
    val latestClose by rememberUpdatedState(onClose)
    val latestOpenMedia by rememberUpdatedState(onOpenMedia)
    val previous: () -> Unit = {
        if (index > 0) generation.commit { latestPositionChange(index - 1, playing) }
    }
    val next: () -> Unit = {
        generation.commit {
            if (index < story.items.lastIndex) latestPositionChange(index + 1, playing)
            else latestClose()
        }
    }
    val close: () -> Unit = { generation.commit { latestClose() } }
    val complete: () -> Unit = {
        if (playing) generation.commit {
            if (index < story.items.lastIndex) latestPositionChange(index + 1, true)
            else latestPositionChange(index, false)
        }
    }
    val completionObserver = LocalStoryCompletionObserver.current
    DisposableEffect(generation, completionObserver) {
        completionObserver?.invoke(complete)
        onDispose { }
    }
    CoverableBackHandler(onBack = close)
    // TRIP-ROUTE (#1786): a trip's progress is grouped per day, a day line sits
    // under the title, and stepping forward into a new day first shows the
    // route travelling there (frame 04; a stopless day shows its lede only, N4).
    val trip = story.route
    val dayOfItem = remember(story) { trip?.let { r -> story.items.map { r.dayOf(it.uri)?.number ?: 0 } } }
    val context = LocalContext.current
    val reduceMotion = remember(context) { AtlasMotion.animationsDisabled(context) }
    val previousIndex = remember(story.key) { IntArray(1) { -1 } }
    val enteringDay = dayOfItem != null && index > 0 && previousIndex[0] == index - 1 &&
        dayOfItem[index] != dayOfItem[index - 1]
    SideEffect { previousIndex[0] = index }
    val betweenMillis = if (reduceMotion) 1_000L else 1_600L
    // Decided when this moment is first composed (previousIndex still holds the
    // last one), so a video never starts under the overlay.
    var betweenShown by remember(story.key, index) { mutableStateOf(enteringDay) }
    LaunchedEffect(story.key, index) {
        if (betweenShown) {
            delay(betweenMillis)
            betweenShown = false
        }
    }
    // The moment's own time starts once the between-days overlay is gone (or skipped):
    // a photo's 5 s timer, and a video's playback and completion.
    val momentPlaying = playing && !betweenShown
    LaunchedEffect(generation, momentPlaying) {
        if (momentPlaying && !item.isVideo) {
            delay(5_000L)
            complete()
        }
    }
    // The story stands still under the sheet, as it does under an opened photo.
    val choose: (() -> Unit)? = onChoose?.let { ask ->
        {
            val open = { latestPositionChange(index, false); ask() }
            if (playing) generation.commit(open) else generation.whileCurrent(open)
        }
    }
    if (story.years != null) {
        // YEARS-1 (#586): the same position, timer and steps, on the person's own page.
        PlaybackKeepScreenOn(LocalView.current, playing)
        YearsPlayer(story.years, index, playing, onPrevious = previous, onNext = next,
            // The photo on screen is no step: it would use up the one that this moment has, and no button,
            // not even Back, would do anything after it.
            onJump = { to -> if (to != index) generation.commit { latestPositionChange(to, playing) } },
            onPlaying = { on -> generation.commit { latestPositionChange(index, on) } },
            onOpenPhoto = {
                val open = { latestPositionChange(index, false); latestOpenMedia(item.uri) }
                if (playing) generation.commit(open) else generation.whileCurrent(open)
            },
            onChoose = choose, onClose = close, modifier = modifier.testTag("atlas-story-player"))
        return
    }
    var topBarHeight by remember { mutableStateOf(0) }
    var bottomBarHeight by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    // Media remains full size; the pointer target excludes the entire bars.
    val tapLayer: @Composable () -> Unit = {
        if (topBarHeight > 0 && bottomBarHeight > 0) {
            Box(Modifier.fillMaxSize()
                .padding(top = with(density) { topBarHeight.toDp() },
                    bottom = with(density) { bottomBarHeight.toDp() })
                .testTag("atlas-story-tap-stage")
                .pointerInput(generation) {
                    detectTapGestures { point ->
                        if (point.x < size.width / 3f) previous() else next()
                    }
                })
        }
    }
    Surface(modifier.fillMaxSize().testTag("atlas-story-player"), color = Color.Black) {
        Box(Modifier.fillMaxSize()) {
            if (item.isVideo) {
                // A repeated URI at another position owns a new player.
                key(story, index) {
                    StoryVideoStage(
                        uri = item.uri,
                        playing = momentPlaying,
                        onPaused = {
                            if (playing) generation.commit { latestPositionChange(index, false) }
                        },
                        onReleased = onVideoPlayerReleased,
                        onCompleted = complete,
                        tapLayer = tapLayer
                    )
                }
            } else {
                // The photo timer has no platform video view. Its Compose host
                // owns the awake flag only while this slideshow moment plays.
                PlaybackKeepScreenOn(LocalView.current, playing)
                AsyncImage(
                    model = Uri.parse(item.uri),
                    contentDescription = "Moment " + (index + 1) + " of " + story.items.size,
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
                )
                tapLayer()
            }
            if (trip != null && betweenShown) {
                val day = trip.dayOf(item.uri)
                if (day != null) {
                    val travel = remember(index) { Animatable(if (reduceMotion) 1f else 0f) }
                    LaunchedEffect(index) {
                        if (!reduceMotion) travel.animateTo(1f, AtlasMotion.rigid((betweenMillis * 3 / 4).toInt()))
                    }
                    // A tap skips the between-days moment.
                    TripBetweenDays(trip, day, travel.value, rememberCoastline(), DefaultTripPhoto,
                        Modifier.clickable { betweenShown = false })
                }
            }
            // The video surface has no platform controller: the same accessible
            // story controls stay on top of either media kind.
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .onSizeChanged { topBarHeight = it.height }.testTag("atlas-story-top-bar")
                .background(Color.Black.copy(alpha = 0.68f)).padding(12.dp)) {
                if (dayOfItem != null) {
                    TripProgress(dayOfItem, index)
                } else Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    story.items.indices.forEach { step ->
                        Box(Modifier.weight(1f).height(3.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (step <= index) Color.White else Color.Gray))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(story.title, style = MaterialTheme.typography.titleMedium,
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val day = trip?.dayOf(item.uri)
                        if (day != null) {
                            Text(tripDayLine(day), style = MaterialTheme.typography.bodySmall,
                                color = AtlasTokens.Colors.Dark.InkSecondary,
                                modifier = Modifier.testTag("atlas-story-day-line"))
                        }
                    }
                    IconButton(onClick = { generation.commit { latestPositionChange(index, !playing) } },
                        modifier = Modifier.testTag("atlas-story-pause")) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (item.isVideo) {
                                if (playing) "Pause video" else "Resume video"
                            } else if (playing) "Pause slideshow" else "Resume slideshow",
                            tint = Color.White)
                    }
                    if (choose != null) IconButton(onClick = choose, modifier = Modifier.testTag("atlas-story-more")) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Leave out of Stories", tint = Color.White)
                    }
                    IconButton(onClick = close,
                        modifier = Modifier.testTag("atlas-story-close")) {
                        Icon(Icons.Filled.Close, contentDescription = "Close story", tint = Color.White)
                    }
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { bottomBarHeight = it.height }.testTag("atlas-story-bottom-bar")
                .background(Color.Black.copy(alpha = 0.68f)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = previous, enabled = index > 0, modifier = Modifier.testTag("atlas-story-previous")) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous moment", tint = Color.White)
                }
                if (!betweenShown) TextButton(onClick = {
                    // The optional Viewer route never leaves a playing video behind.
                    val open = {
                        latestPositionChange(index, false)
                        latestOpenMedia(item.uri)
                    }
                    if (playing) generation.commit(open) else generation.whileCurrent(open)
                }, modifier = Modifier.testTag("atlas-story-open-gallery")) {
                    Icon(Icons.Filled.OpenInFull, null, tint = Color.White,
                        modifier = Modifier.size(16.dp))
                    Text(if (item.isVideo) "Open video" else "Open photo", color = Color.White,
                        modifier = Modifier.padding(start = 8.dp))
                }
                IconButton(onClick = next, modifier = Modifier.testTag("atlas-story-next")) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next moment", tint = Color.White)
                }
            }
            // Video frames are a platform Surface, not Compose semantics. Keep
            // the same explicit moment description available to accessibility.
            if (item.isVideo) {
                Box(Modifier.align(Alignment.Center).size(1.dp)
                    .testTag("atlas-story-video-moment-" + (index + 1))
                    .semantics { contentDescription = "Moment " + (index + 1) + " of " + story.items.size })
            }
        }
    }
}

/**
 * One local media URI at a time. The player belongs to this composition only:
 * stepping, Back, Viewer handoff, token revocation and screen unmount all
 * dispose it. Pausing the app pauses the saved Story position as well, so a
 * foreground return never starts audio automatically.
 */
@Composable
private fun StoryVideoStage(
    uri: String,
    playing: Boolean,
    onPaused: () -> Unit,
    onCompleted: () -> Unit,
    onReleased: () -> Unit,
    tapLayer: @Composable () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestPlaying by rememberUpdatedState(playing)
    val latestPaused by rememberUpdatedState(onPaused)
    val latestCompleted by rememberUpdatedState(onCompleted)
    val latestReleased by rememberUpdatedState(onReleased)
    var fitApplied by remember(uri) { mutableStateOf(false) }
    var firstFrame by remember(uri) { mutableStateOf(false) }
    var isPlaying by remember(uri) { mutableStateOf(false) }
    var failed by remember(uri) { mutableStateOf(false) }
    var ended by remember(uri) { mutableStateOf(false) }
    // A still poster covers the TextureView until playback has actually
    // started. A paused, not-yet-played texture may hold no drawable frame
    // (emulator GPU buffers, slow decoders), which would show a black stage.
    // Once playback has started the texture keeps its last decoded frame, so a
    // later pause shows that frame instead of jumping back to the poster.
    var playbackStarted by remember(uri) { mutableStateOf(false) }
    var posterReady by remember(uri) { mutableStateOf(false) }
    val player = remember(uri) {
        ExoPlayer.Builder(context)
            .setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
                playWhenReady = false
            }
    }

    // Render decoded frames in the same hierarchy as the Story controls.
    // SurfaceView can occlude Compose chrome and yield a black emulator capture.
    val textureView = remember(uri) {
        TextureView(context).apply {
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                fitApplied = fitStoryVideoTexture(this, player.videoSize.width, player.videoSize.height)
            }
        }
    }
    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                fitApplied = fitStoryVideoTexture(textureView, videoSize.width, videoSize.height)
            }
            override fun onRenderedFirstFrame() {
                fitApplied = fitStoryVideoTexture(textureView, player.videoSize.width, player.videoSize.height)
                firstFrame = true
            }
            override fun onIsPlayingChanged(value: Boolean) {
                isPlaying = value
                if (value) playbackStarted = true
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && latestPlaying && !ended) {
                    ended = true
                    latestCompleted()
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                player.pause()
                latestPaused()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Audio-focus loss or a disconnected headset must not leave the
                // UI advertising "Pause video" when playback has stopped.
                if (!playWhenReady && latestPlaying &&
                    (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) {
                    latestPaused()
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                player.pause()
                latestPaused()
            }
        }
        player.addListener(listener)
        // Observe video size before preparing, then reconcile known dimensions.
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        fitApplied = fitStoryVideoTexture(textureView, player.videoSize.width, player.videoSize.height)
        lifecycleOwner.lifecycle.addObserver(observer)
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            player.pause()
            latestPaused()
        }
        onDispose {
            // An owner can change while the same video remains mounted.
            // Rewire observers only; do not release the remembered player.
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
        }
    }
    DisposableEffect(player, textureView) {
        player.setVideoTextureView(textureView)
        onDispose {
            player.clearVideoTextureView(textureView)
            player.pause()
            player.release()
            latestReleased()
        }
    }
    LaunchedEffect(player, playing, failed, lifecycleOwner) {
        if (playing && !failed &&
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            if (player.playbackState == Player.STATE_ENDED) {
                ended = false
                player.seekTo(0L)
            }
            player.play()
        } else {
            player.pause()
        }
    }
    PlaybackKeepScreenOn(textureView, isPlaying)
    Box(Modifier.fillMaxSize()) {
        key(uri) {
            AndroidView(
                factory = { textureView },
                modifier = Modifier.fillMaxSize().testTag("atlas-story-video-surface")
            )
        }
        if (!playbackStarted) {
            // Same Fit letterbox as fitStoryVideoTexture, so the hand-over to
            // decoded frames does not shift the picture.
            AsyncImage(
                model = Uri.parse(uri), contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { posterReady = true },
                modifier = Modifier.fillMaxSize().testTag("atlas-story-video-poster")
            )
            if (posterReady) {
                Box(Modifier.align(Alignment.TopStart).size(1.dp)
                    .testTag("atlas-story-video-poster-ready"))
            }
        }
        if (firstFrame && fitApplied) {
            Box(Modifier.align(Alignment.TopStart).size(1.dp)
                .testTag("atlas-story-video-first-frame"))
        }
        if (isPlaying) {
            Box(Modifier.align(Alignment.TopStart).size(1.dp)
                .testTag("atlas-story-video-is-playing"))
        }
        // Above the AndroidView/poster, below the existing retry control.
        tapLayer()
        if (failed) {
            Column(Modifier.align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.86f))
                .padding(24.dp).testTag("atlas-story-video-error"),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("This video could not be played", color = Color.White)
                TextButton(onClick = {
                    failed = false
                    ended = false
                    player.prepare()
                    // Explicit retry: never silently loop an inaccessible URI.
                    latestPaused()
                }, modifier = Modifier.testTag("atlas-story-video-retry")) {
                    Text("Retry video", color = Color.White)
                }
            }
        }
    }
}

/** Letterbox the decoded frame without stretching square media to a phone display. */
private fun fitStoryVideoTexture(view: TextureView, videoWidth: Int, videoHeight: Int): Boolean {
    if (view.width == 0 || view.height == 0 || videoWidth <= 0 || videoHeight <= 0) return false
    val frameRatio = videoWidth.toFloat() / videoHeight
    val viewRatio = view.width.toFloat() / view.height
    val scaleX = if (frameRatio < viewRatio) frameRatio / viewRatio else 1f
    val scaleY = if (frameRatio > viewRatio) viewRatio / frameRatio else 1f
    view.setTransform(Matrix().apply {
        setScale(scaleX, scaleY, view.width / 2f, view.height / 2f)
    })
    return true
}
