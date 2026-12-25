package nl.atlas.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.scene.Panel
import nl.atlas.gallery.featuresearch.scene.SceneFeedbackUi
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchProblem
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.SceneTile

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
    private val merge: PageSceneMerge?,
    /** What the page still shows while [awaited]: the list the scenes were in before its photos changed. */
    before: PageSceneMerge?,
    /** Relevance at first; another key sorts the words' matches and the scenes together (#177). */
    private val chosen: GridSortState,
    /**
     * The page came back (Back, a rotation) and its scenes are being asked for again, or its photos
     * changed and the scenes are put among them again. It waits for that: its place is a place in
     * that list, and the shorter one without scenes would lose it.
     */
    val awaited: Boolean,
    /** The words found photos of the page by themselves. */
    private val matches: Boolean
) {
    /** Words and scenes together, or null while either is unknown. */
    val items: List<MediaRecord>? get() = merge?.items

    /** The list on the page, so that its order and dates never change for the moment another is made. */
    private val onPage = merge ?: before

    /** Scenes added photos the words did not find. */
    private val added: Boolean get() = onPage?.added == true

    /** The order of a list with scenes in it, which the page's line then shows and sets; else null. */
    val order: GridSortState? get() = chosen.takeIf { added }

    /** The order chosen for this search, also while its scenes are looked for again in a changed library. */
    val sorting: Any get() = chosen.selection to chosen.seed

    /** What [items] are sorted by: null is Relevance, which is no date order; [page] without scenes. */
    fun sortOf(page: MediaSort): MediaSort? = if (added) onPage?.sort else page

    /** The scenes found, best first, as the page's photos are now; null while unknown. */
    val tiles: List<SceneTile>? get() = merge?.results?.tiles

    /** Where a video opens: its best matching moment. */
    val startPositions: Map<String, Long> get() = onPage?.results?.startPositions.orEmpty()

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
                onOpenLibraryStatus = onOpenLibraryStatus,
                // Without scenes of its own the list is still the page's.
                ranked = chosen.mediaSort == null && (merge == null || added), found = found, matches = matches)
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
    /** The key [items] are sorted by and its shuffle; null is Relevance: the words' matches, then the best scenes. */
    val sort: MediaSort?,
    val seed: Long,
    val added: Boolean,
    /** [words] itself when no scene adds a photo. */
    val items: List<MediaRecord>
)

/**
 * The scenes of [search] on a page that holds [photos]; null until the first
 * Search key on that page. A page that comes back with the words of its last
 * Search key looks for them again (#2266). [toTop] runs when another order is
 * drawn; photos that come and go never move the grid.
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
    /** People still reads this library, so its scenes are asked in a moment. */
    waiting: Boolean = false,
    /** What a list with scenes in it can be sorted by; it opens on Relevance. */
    sorts: GridSort = pageSearchSort,
    toTop: () -> Unit = {}
): PageScenes? {
    // Words that were taken before this page came on screen: it came back.
    var resuming by remember(search) { mutableStateOf(search.asked > 0) }
    if (search.submits == 0) return null
    LaunchedEffect(search, search.query) { search.forgetOtherWords() }
    val host = key(search) { sceneSearch() }
    val state by host.session.state.collectAsState()
    SceneSearchEffects(host, search.asked, active = photos != null, waiting = waiting,
        facets = search.facets.copy(text = search.query), media = photos.orEmpty(),
        people = people, epoch = epoch, nativePersonUris = nativePersonUris)
    val results = (state as? SceneSearchState.Results)?.takeIf { it.query == search.query.trim() }
    val order = rememberSearchOrder(search, sorts)
    val sort = order.mediaSort
    val seed = order.seed
    val merge by produceState<PageSceneMerge?>(null, search, results, sort, seed,
        words?.let { CatalogSourceKey(it) }, photos?.let { CatalogSourceKey(it) }) {
        if (results == null || words == null || photos == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val best = personSceneMatches(words, results.tiles, photos) { worker.ensureActive() }
            val added = best !== words
            PageSceneMerge(words, photos, results, sort, seed, added,
                items = if (sort == null || !added) best
                    else sortMedia(best, sort, seed, cancellationCheckpoint = { worker.ensureActive() }))
        }
    }
    // Another order, and the same scenes found again, keep the photos on screen until they are there.
    val current = merge?.takeIf { it.words === words && it.photos === photos && it.results.query == results?.query }
    val drawn = remember(search) { arrayOfNulls<PageSceneMerge>(1) }
    val awaited = resuming && search.asked > 0 && (photos == null || !waiting) && when (state) {
        SceneSearchState.Idle, is SceneSearchState.Searching -> true
        is SceneSearchState.Results -> current == null
        else -> false
    } || results != null && current == null && drawn[0]?.results?.query == results.query
    SideEffect {
        if (!awaited) resuming = false
        if (current == null) return@SideEffect
        val before = drawn[0]
        if (before != null && before.added && current.added && before.results.query == current.results.query &&
            (before.sort != current.sort || before.seed != current.seed)) toTop()
        drawn[0] = current
    }
    return PageScenes(search, host, state, current, drawn[0].takeIf { awaited }, order, awaited,
        matches = !words.isNullOrEmpty())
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
