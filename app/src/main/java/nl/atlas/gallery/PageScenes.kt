package nl.atlas.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasOrderDirection
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.scene.Panel
import nl.atlas.gallery.featuresearch.scene.SceneFeedbackUi
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchProblem
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.SceneTile
import nl.atlas.gallery.featuresearch.scene.mergeSceneResults

/**
 * FIND-1 (#180): what the Search key found on one page (Pictures, an album, a
 * folder, a person, Stories): the words' own matches and the described scenes,
 * on the Search tab's index, language file and notes (FIND-1A #2098). The
 * search only ever reads the page's own photos, so the best of the page are
 * found, not the best of the library that happen to be on it.
 */
@Stable
internal class PageScenes(
    private val search: ScopedSearchState,
    private val host: SceneSearchHost,
    val state: SceneSearchState,
    private val merge: PageSceneMerge?
) {
    /** Words and scenes together, or null while either is unknown. */
    val items: List<MediaRecord>? get() = merge?.items

    /** Scenes added photos the words did not find, so there is an order to choose. */
    val added: Boolean get() = merge?.added == true

    /** The photos are in best-first order, which is no date order. */
    val ranked: Boolean get() = merge != null && merge.added && merge.bestFirst

    /** The scenes found, best first, as the page's photos are now; null while unknown. */
    val tiles: List<SceneTile>? get() = merge?.results?.tiles

    /** Where a video opens: its best matching moment. */
    val startPositions: Map<String, Long> get() = merge?.results?.startPositions.orEmpty()

    /** The Search key took these very words: what they found is for the page to say, not for the bar. */
    val answers: Boolean get() = search.asked > 0

    /** The words and their scenes are done and found nothing: the words; else null. */
    val nothingFor: String? get() = search.query.trim().takeIf { words ->
        if (merge != null) merge.items.isEmpty()
        else host.declined && state == SceneSearchState.Unavailable(words, SceneSearchProblem.NEEDS_LANGUAGE_FILE)
    }

    /** "A photo here doesn't fit": the marked photos, or null while not marking. */
    val marked: Set<String>? get() = (host.feedback as? SceneFeedbackUi.Marking)?.marked

    /** True when the tap was a mark. */
    fun mark(record: MediaRecord): Boolean {
        if (marked == null) return false
        host.toggleMark(record.uri)
        return true
    }

    /** The Search tab's own line, card or feedback panel; it folds away with the headline of a scrolled page. */
    @Composable
    fun Panel(
        people: PeopleDiscoveryHost, galleryGrant: String?, epoch: Long, onOpenLibraryStatus: () -> Unit,
        modifier: Modifier = Modifier, found: ((Int) -> String)? = null
    ) {
        if (state == SceneSearchState.Idle) return
        val version by people.changes.collectAsState()
        val progress = visualIndexProgress(people, galleryGrant, version, state)
        AnimatedVisibility(
            // The end of marking is in the panel: it stays within reach.
            visible = !LocalAtlasHeaderCollapsed.current || marked != null,
            modifier = modifier,
            enter = fadeIn(AtlasMotion.rigid(200)) + expandVertically(AtlasMotion.rigid(200)),
            exit = fadeOut(AtlasMotion.rigid(200)) + shrinkVertically(AtlasMotion.rigid(200))
        ) {
            host.Panel(granted = galleryGrant != null, epoch = epoch, indexProgress = progress,
                onOpenLibraryStatus = onOpenLibraryStatus, bestFirst = search.bestFirst || !added, found = found)
        }
    }
}

/**
 * A page's [header] with the scene line or card under it. A card can make it taller
 * than a small window or 200 % font leaves room for, so it scrolls then, and hands
 * on the drags it does not need to the [grid] that lies under it.
 */
@Composable
internal fun HeaderWithScenes(
    scenes: PageScenes?, people: PeopleDiscoveryHost, galleryGrant: String?, epoch: Long,
    onOpenLibraryStatus: () -> Unit, grid: LazyGridState? = null, found: ((Int) -> String)? = null,
    header: @Composable () -> Unit
) {
    val panel = scenes?.takeIf { it.state != SceneSearchState.Idle }
    Column(if (panel == null) Modifier else Modifier.scrollingHeader(grid)) {
        header()
        panel?.Panel(people, galleryGrant, epoch, onOpenLibraryStatus, found = found)
    }
}

/** One finished merge, and exactly what it was made of. */
internal class PageSceneMerge(
    val words: List<MediaRecord>,
    val photos: List<MediaRecord>,
    val results: SceneSearchState.Results,
    val bestFirst: Boolean,
    val added: Boolean,
    /** [words] itself when no scene adds a photo. */
    val items: List<MediaRecord>
)

/** The page's own order, for a page that shows its photos in another one than it holds them. */
internal data class PageOrder(val sort: MediaSort, val seed: Long)

/**
 * The scenes of [search] on a page that holds [photos]; null until the first
 * Search key on that page. A page that comes back with the words of its last
 * Search key looks for them again (#2266).
 */
@Composable
internal fun rememberPageScenes(
    search: ScopedSearchState,
    /** The page's photos, hidden ones left out; null while they are being read. */
    photos: List<MediaRecord>?,
    /** What words and chips leave of [photos], in the page's order; null while that is being worked out. */
    words: List<MediaRecord>?,
    people: List<PersonEntry>,
    epoch: String,
    /** The chosen people's photos ([SceneSearchEffects]); null while they are being read. */
    nativePersonUris: Map<String, Set<String>>?,
    sceneSearch: @Composable () -> SceneSearchHost,
    /** Null: [photos] are in the page's order already. */
    order: PageOrder? = null,
    /** People still reads this library, so its scenes are asked in a moment. */
    waiting: Boolean = false
): PageScenes? {
    if (search.submits == 0) return null
    val host = key(search) { sceneSearch() }
    val state by host.session.state.collectAsState()
    SceneSearchEffects(host, search.asked, active = photos != null, waiting = waiting,
        facets = search.facets.copy(text = search.query), media = photos.orEmpty(),
        people = people, epoch = epoch, nativePersonUris = nativePersonUris)
    val results = (state as? SceneSearchState.Results)?.takeIf { it.query == search.query.trim() }
    val bestFirst = search.bestFirst
    val merge by produceState<PageSceneMerge?>(null, search, results, bestFirst, order,
        words?.let { CatalogSourceKey(it) }, photos?.let { CatalogSourceKey(it) }) {
        if (results == null || words == null || photos == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val best = personSceneMatches(words, results.tiles, photos) { worker.ensureActive() }
            PageSceneMerge(words, photos, results, bestFirst, added = best !== words,
                items = if (bestFirst || best === words) best
                    else inPageOrder(best, photos, order) { worker.ensureActive() })
        }
    }
    // Another order keeps the photos on screen until it is there.
    val current = merge?.takeIf { it.words === words && it.photos === photos && it.results === results }
    return PageScenes(search, host, state, current)
}

/** [matches] in the order [photos] have on their page. */
internal fun inPageOrder(
    matches: List<MediaRecord>, photos: List<MediaRecord>, order: PageOrder?, checkpoint: () -> Unit = {}
): List<MediaRecord> {
    val wanted = matches.mapTo(HashSet()) { it.uri }
    val own = ArrayList<MediaRecord>(matches.size)
    photos.forEachIndexed { index, record ->
        if ((index and 511) == 0) checkpoint()
        if (record.uri in wanted) own += record
    }
    return if (order == null) own else personPageOrder(own, order.sort, order.seed, checkpoint)
}

/** Best-first as a key of the page's own order line, next to the page's sorts (as Trash adds "Days left"). */
private const val BEST_MATCH = "best_match"
private val withBestMatch: List<MediaSortOption> =
    listOf(MediaSortOption(BEST_MATCH, "Best matches", direction = AtlasOrderDirection.FIXED)) + standardMediaSortOptions

/**
 * The page's order line. While scenes are among the photos it also offers "Best
 * matches", chosen at first; any other key is the page's own sort, for the
 * matches now and for the page after the search.
 */
@Composable
internal fun PageOrderLine(
    search: ScopedSearchState, scenes: PageScenes?,
    sort: MediaSort, onSort: (MediaSort) -> Unit, onShuffle: () -> Unit, modifier: Modifier = Modifier
) {
    if (scenes?.added != true) {
        PhotosOrderLine(sort = sort, onSort = onSort, onShuffle = onShuffle, modifier = modifier)
        return
    }
    PhotosOrderLine(
        sort = if (search.bestFirst) MediaSortSelection(BEST_MATCH, sort.direction) else sort.asSelection(),
        onSort = { chosen ->
            search.bestFirst = chosen.key == BEST_MATCH
            chosen.asStandardSort()?.takeIf { it != sort }?.let(onSort)
        },
        onShuffle = onShuffle, options = withBestMatch, modifier = modifier)
}

/** Done of total while the visual index is still being built, read only when the panel says so. */
@Composable
internal fun visualIndexProgress(
    host: PeopleDiscoveryHost, galleryGrant: String?, version: Long, state: SceneSearchState
): Pair<Int, Int>? {
    val building = (state as? SceneSearchState.Unavailable)?.problem == SceneSearchProblem.INDEX_NOT_READY
    val progress by produceState<Pair<Int, Int>?>(null, host, galleryGrant, version, building) {
        value = if (!building) null else withContext(Dispatchers.IO) {
            val status = host.visualStatus(host.publishedAvatarEpoch(galleryGrant), mayEnableHere = false)
            val done = status?.done
            val total = status?.total
            if (done != null && total != null && done < total) done to total else null
        }
    }
    return progress
}
