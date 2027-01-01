package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasViewSection
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.FilteredPage
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.PeopleStrip
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.filterPage

/**
 * PEOPLE-FILTER-1 (#2528): [source] narrowed to the filter of [search], with the faces of who is on it, worked out
 * off the main thread. While the next answer is made the last one stays, so the row never blinks. [place] is the
 * page: another one starts without names. Null until the first answer.
 */
@Composable
internal fun rememberFilteredPage(
    host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>?, search: ScopedSearchState,
    people: PeopleHomeSummary?, place: Any?, own: PersonKey? = null, keepWaiting: Boolean = true
): FilteredPage? {
    val filter = search.filter
    // Read again with every new state of the page and of People: a face can have been named or taken away.
    // Only what is on this page is kept: the whole library can hold very many.
    val onPhoto by produceState<Map<String, Set<String>>?>(null, galleryGrant, own, Same(source), people?.sourceGeneration) {
        if (source == null) return@produceState
        val all = host.readWhenPeopleFollows(keepWaiting) { host.namedPeopleByPhoto(galleryGrant, own) }.orEmpty()
        value = if (all.isEmpty()) all else withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            HashMap<String, Set<String>>().also { here ->
                source.forEachIndexed { index, record ->
                    if (index and 511 == 0) worker.ensureActive()
                    val uri = record.uri
                    all[uri]?.let { here[uri] = it }
                }
            }
        }
    }
    // A library change takes the names away for a moment: the row keeps the last ones.
    val names = rememberLastLoaded(place to (galleryGrant != null), people?.people)
    val page by produceState<FilteredPage?>(null, Same(source), filter, Same(onPhoto), Same(names)) {
        if (source == null) return@produceState
        val before = value
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            filterPage(source, filter, onPhoto, names.orEmpty().entries.associate { it.key.value to it.value.name },
                own?.value, before?.items) { worker.ensureActive() }
        }
    }
    // Somebody merged away or forgotten has no face to tap off any more, so they stop narrowing the page.
    LaunchedEffect(Same(people), Same(onPhoto), filter, own) {
        val now = people?.people ?: return@LaunchedEffect
        if (onPhoto == null) return@LaunchedEffect
        val left = filter.people.filterTo(HashSet()) { it != own?.value && PersonKey(it) in now }
        if (left.size < filter.people.size && search.filter == filter) search.filter = filter.copy(people = left)
    }
    return page
}

/** The portrait People shows for [person]. */
internal fun stripCover(people: PeopleHomeSummary?, person: String): NativeFaceObservationId? =
    people?.people?.get(PersonKey(person))?.coverFaceUid
        ?.let { runCatching { NativeFaceObservationId(it) }.getOrNull() }

/**
 * PEOPLE-FILTER-2 (#2529): the row of faces and photos or videos of an open album, folder, type or Favourites.
 * It belongs to the page's [PageSearch], which searches and orders what it leaves.
 */
@Stable
internal class AlbumPageFilter(
    private val search: ScopedSearchState,
    source: List<MediaRecord>,
    private val page: FilteredPage?,
    private val toTop: () -> Unit,
    private val face: @Composable (String) -> Unit
) {
    private val wanted: PageFilter = search.filter
    val active: Boolean get() = wanted.active

    /** What is left of the album; null while that is being worked out. */
    val items: List<MediaRecord>? =
        if (!active) source else page?.takeIf { it.source === source && it.filter == wanted }?.items

    /** What the photos on screen are narrowed to: a tap keeps them until the next are there. */
    val shown: PageFilter = if (items != null) wanted else page?.filter ?: PageFilter()
    val kind: SearchMediaKind get() = wanted.kind

    /** What an emptied album says. */
    val emptyTitle: String get() = when (kind) {
        SearchMediaKind.ALL -> "No matching pictures"
        SearchMediaKind.PHOTOS -> "No photos"
        SearchMediaKind.VIDEOS -> "No videos"
    }

    /** Under the order line. The page stays where it is, so the next face is still under the finger. */
    @Composable
    fun Faces() = PeopleStrip(page?.faces.orEmpty(), wanted.people,
        onToggle = { search.filter = search.filter.toggled(it) }, face = face)

    /** "Show" in the View sheet; null in an album with only photos or only videos. */
    fun section(): AtlasViewSection? = if (page?.mixed != true && kind == SearchMediaKind.ALL) null
        else mediaKindSection(kind) {
            // Another list starts at its top, like another order.
            toTop()
            search.filter = search.filter.copy(kind = it)
        }
}

@Composable
internal fun rememberAlbumPageFilter(
    search: ScopedSearchState, source: List<MediaRecord>, host: PeopleDiscoveryHost, galleryGrant: String?,
    people: PeopleHomeSummary?, toTop: () -> Unit
): AlbumPageFilter = key(search) {
    val page = rememberFilteredPage(host, galleryGrant, source, search, people, search)
    val covers = rememberLastLoaded(search to (galleryGrant != null), people)
    AlbumPageFilter(search, source, page, toTop) { person ->
        PersonFaceImage(host, covers?.permissionEpoch, stripCover(covers, person))
    }
}

/** The count under an album's name. [filter] can leave nothing of an album that does hold photos. */
internal fun albumCountWords(items: List<MediaRecord>, filter: PageFilter): String {
    val videos = items.count { it.isVideo }
    return if (items.isEmpty() && filter.active)
        if (filter.kind == SearchMediaKind.VIDEOS) "0 videos" else "0 photos"
    else albumCountWords(items.size - videos, videos)
}
