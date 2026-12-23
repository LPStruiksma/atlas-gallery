package nl.atlas.gallery.featurestories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PageScenes
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.AtlasOrderKey
import nl.atlas.gallery.featuredesign.AtlasOrderLine
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneTile
import nl.atlas.gallery.rememberPageScenes
import nl.atlas.gallery.rememberPersonSceneSearch

/** One story a search shows, and for a described scene the moment that looks most like it. */
internal data class StoryMatch(val story: StoryCard, val momentUri: String? = null) {
    /** Where the story opens for that moment, or null when it is not in the story. */
    val momentIndex: Int? get() = story.items.indexOfFirst { it.uri == momentUri }.takeIf { it >= 0 }
}

/**
 * FIND-1 (#180): what Stories shows for a search. First the stories whose [titled]
 * name or caption has the words, in the page's order, then the ones that hold a
 * scene of [tiles] (best first), by their best moment. [bestFirst] false puts them
 * all in the page's own order.
 */
internal fun storyMatches(
    cards: List<StoryCard>, titled: List<StoryCard>, tiles: List<SceneTile>, bestFirst: Boolean
): List<StoryMatch> {
    if (tiles.isEmpty()) return titled.map { StoryMatch(it) }
    val rank = HashMap<String, Int>()
    tiles.forEachIndexed { index, tile -> rank.putIfAbsent(tile.record.uri, index) }
    val named = titled.mapTo(HashSet()) { it.key }
    val found = cards.mapNotNull { card ->
        if (card.key in named) return@mapNotNull StoryMatch(card)
        card.items.filter { it.uri in rank }.minByOrNull { rank.getValue(it.uri) }?.let { StoryMatch(card, it.uri) }
    }
    return if (!bestFirst) found
        else found.sortedBy { match -> match.momentUri?.let { rank.getValue(it) } ?: -1 }
}

/** The photos and videos that [deck]'s stories show, as the [library]'s own current rows. */
internal fun storyPhotos(
    deck: StoryDeck, library: List<MediaRecord>, checkpoint: () -> Unit = {}
): List<MediaRecord> {
    val shown = HashSet<String>()
    deck.cards.forEach { card -> card.items.forEach { shown += it.uri } }
    return library.filterIndexed { index, record ->
        if ((index and 511) == 0) checkpoint()
        record.uri in shown
    }
}

/** The scenes of Stories' own [search], looked for among the stories' moments only. */
@Composable
internal fun rememberStoryScenes(
    search: ScopedSearchState,
    deck: StoryDeck?,
    /** The photos stories are made of, hidden ones left out. */
    library: List<MediaRecord>,
    galleryGrant: String?,
    host: PeopleDiscoveryHost,
    sceneSearch: @Composable () -> SceneSearchHost = { rememberPersonSceneSearch(host, galleryGrant) }
): PageScenes? {
    if (galleryGrant == null || search.submits == 0) return null
    // While a changed library's stories are being planned, the ones before keep what was found.
    val photos by produceState<List<MediaRecord>?>(null, deck?.let { CatalogSourceKey(it) }, CatalogSourceKey(library)) {
        if (deck != null) value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            storyPhotos(deck, library) { worker.ensureActive() }
        }
    }
    return rememberPageScenes(search, photos, NO_PHOTOS, emptyList(), galleryGrant, emptyMap(), sceneSearch)
}

/** Stories are found by their names; no photo of theirs is a word match by itself. */
private val NO_PHOTOS = emptyList<MediaRecord>()

private val storyOrders = listOf(
    AtlasOrderKey("best_match", "Best matches", AtlasOrderDirection.FIXED, "atlas-stories-sort-best_match"),
    AtlasOrderKey("stories", "Stories order", AtlasOrderDirection.FIXED, "atlas-stories-sort-stories"))

/** The one choice of order Stories has: while scenes are among them. */
@Composable
internal fun StoriesOrderLine(search: ScopedSearchState) = AtlasOrderLine(
    keys = storyOrders, selectedId = storyOrders[if (search.bestFirst) 0 else 1].id, descending = true,
    onSelectKey = { search.bestFirst = it == storyOrders[0].id }, onDirection = {},
    keyTag = "atlas-stories-sort", menuTag = "atlas-stories-sort-menu")
