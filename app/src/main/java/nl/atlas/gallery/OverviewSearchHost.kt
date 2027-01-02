package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.PeopleAlbumSearch
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.buildPeoplePhotoIndex
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.AtlasSearchScopeChip
import nl.atlas.gallery.featuresearch.NamedRoster
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.ScopedMediaSearchSnapshot
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedOwn
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.atlasBarSaysNoMatch
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.whyNothing
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost

/** A suggestion's or the scope chip's picture: at most 44 dp, so one small cached thumbnail serves both. */
internal val SearchPicture: @Composable (MediaRecord, Modifier) -> Unit = { record, modifier ->
    MediaPreview(record, modifier, ContentScale.Crop, 160)
}

/**
 * FIND-COMBO-3 (#1920): the photos of [base] that [search]'s words and chips
 * leave, in [base]'s own order; null while they are being worked out. The
 * filter only ever sees [base], so a page never shows more than it held.
 *
 * A chip for a person named in Atlas waits until People can say which photos
 * are theirs; it is never shown as "no photos" meanwhile.
 */
@Composable
internal fun rememberOverviewMatches(
    search: ScopedSearchState,
    active: Boolean,
    base: List<MediaRecord>,
    library: List<MediaRecord>,
    people: List<PersonEntry>,
    epoch: Long,
    galleryGrant: String?,
    named: ScopedNamedPeople,
    /** The People publication: a new one may have other photos of the same person. */
    roster: Any?,
    /** The chosen people's photos; null while they are being read. */
    nativeUris: Map<String, Set<String>>? = rememberNamedPersonPhotos(named, search.facets.takeIf { active }, roster)
): List<MediaRecord>? {
    val query = search.query
    val scope = search.scope
    val facets = search.facets
    LaunchedEffect(search, named, facets.nativePersonKeys, facets.excludedNativePersonKeys) { search.follow(named) }
    var result by remember {
        mutableStateOf<ScopedMediaSearchSnapshot?>(null, referentialEqualityPolicy())
    }
    // Identity keys only: comparing 150,000 records or URIs by content is main-thread work.
    LaunchedEffect(CatalogSourceKey(base), CatalogSourceKey(library), CatalogSourceKey(people),
        epoch, query, scope, facets, Same(nativeUris), active, galleryGrant != null) {
        // Only a chosen person's photos were read again: the old answer stays until the new one is ready.
        if (!active || galleryGrant == null || currentScopedMediaSearchOrNull(result, base, library, people,
                epoch.toString(), query, scope, facets) == null) result = null
        if (active && galleryGrant != null && nativeUris != null) {
            val worker = currentCoroutineContext()
            val matches = withContext(Dispatchers.Default) {
                scopedMediaMatches(base, library, people, query, AtlasSearchScope.THIS_SCREEN,
                    cancellationCheckpoint = { worker.ensureActive() },
                    facets = facets, nativePersonUris = nativeUris)
            }
            worker.ensureActive()
            result = ScopedMediaSearchSnapshot(base, library, people, epoch.toString(),
                query, scope, matches, facets)
        }
    }
    return currentScopedMediaSearchOrNull(result, base, library, people, epoch.toString(), query, scope, facets)
}

/**
 * FIND-1 (#180): one page (Pictures, an album, a folder or an imported person)
 * with its own search: the photos on it, and what its words, chips and
 * described scenes made of them. It only ever holds photos of [base].
 */
@Stable
internal class PageSearch(
    private val search: ScopedSearchState,
    /** Words or chips narrow the page. */
    val active: Boolean,
    /** The page's own photos, in its order: what search and its suggestions work on. */
    val base: List<MediaRecord>,
    /** What words and chips leave of [base]; null while that is being worked out. */
    private val words: List<MediaRecord>?,
    private val scenes: PageScenes?,
    /** #2519: a chosen word that means nobody any more: then no photo can be here, and this is why. */
    private val nobody: String? = null,
    /** PEOPLE-FILTER-2 (#2529): an album's row of faces and photos or videos, which leave [base]; else null. */
    val album: AlbumPageFilter? = null
) {
    /** Words, chips or faces changed and their photos are not known yet, or the page came back and waits for its scenes. */
    val pending: Boolean = album != null && album.items == null ||
        active && (words == null || scenes?.awaited == true)

    /** Something narrows the page, so an empty one is not an empty album. */
    val narrowed: Boolean get() = active || album?.active == true

    /** What the page shows. The words' own matches stay until the scenes are there. */
    val shown: List<MediaRecord> = if (pending) emptyList() else if (!active) base
        else scenes?.items ?: words.orEmpty()

    /** The Search key took these words: the scene line or card tells how it goes. */
    private val asked: Boolean get() = active && scenes?.answers == true

    /** What an emptied page says; null while it shows photos of its own, or nothing is certain yet. */
    val emptyTitle: String? get() = when {
        pending -> null
        !active -> album?.takeIf { it.active && base.isEmpty() }?.emptyTitle
        nobody != null -> nobody
        !asked -> "No matching pictures"
        else -> scenes?.nothingFor?.let { "No results for \u201C$it\u201D" }
    }

    /** An empty grid is no answer yet: photos are looked for, or the card above says what is needed first. */
    val searching: Boolean get() = pending || asked && shown.isEmpty() && emptyTitle == null

    /** Scenes answered the words, so a photo can be here for what it shows and not for its name. */
    val byScenes: Boolean get() = active && scenes?.items != null

    /** What [shown] is sorted by: [page]'s own sort, or with scenes among the photos theirs. Null: Relevance, no date order. */
    fun sortOf(page: MediaSort): MediaSort? = if (active && scenes != null) scenes.sortOf(page) else page

    /**
     * The order somebody picked for the photos and the scenes among them. Null without scenes and for best first:
     * the first scenes come beside the words' own matches, so those stay on screen until the longer list is laid out.
     */
    fun pickedOrder(page: MediaSort): MediaSort? = if (order == null) null else sortOf(page)

    /** The order of the scenes among the photos, in place of the page's; null without them. */
    val order: GridSortState? get() = if (active) scenes?.order else null

    /** "Not right?": the marked photos, or null while a tap opens them. */
    val marked: Set<String>? get() = if (active) scenes?.marked else null
    fun mark(record: MediaRecord): Boolean = active && scenes?.mark(record) == true

    /**
     * What a grid keeps its photos on screen for, in a changed library (GridPlaces, #2241): Pictures' access
     * and order. A search on any page (#2266), and a [visit] to an album, a folder, a type (#576) or Favourites
     * (#1189), has its own place: one visit has its own [search], and other words, chips or order are another place.
     */
    fun placeIn(grants: GalleryMediaGrant, sort: Any, seed: Long, visit: Boolean): Any =
        if (active || visit) listOf(grants, sort, seed, search, search.query, search.facets, scenes?.sorting, album?.shown)
        else Triple(grants, sort, seed)

    /** Where the videos of [shown] start: their best matching moment; null when no scene was looked for. */
    val startPositions: Map<String, Long>? get() = if (active) scenes?.startPositions?.takeIf { it.isNotEmpty() } else null

    /** The bar's sentence for words or chips that found nothing. After the Search key the page answers. */
    @Composable
    fun barNoMatchText(): String? = steadyNoMatchText(
        if (active && !pending && !asked && shown.isEmpty()) nobody ?: "No pictures match ${search.described}" else null,
        pending = pending, page = search)

    /** The bar says [barNoMatchText]: the page does not repeat it (#2303). */
    @Composable
    fun barSays(): Boolean = active && !pending && !asked && shown.isEmpty() && atlasBarSaysNoMatch()

    /** The order line: the scenes' own while they are among the photos, else the [page]'s. Then an album's faces. */
    @Composable
    fun OrderLine(page: @Composable () -> Unit) = Column {
        val own = order
        if (own != null) PhotosOrderLine(own) else page()
        album?.Faces()
    }

    /** The page's [header] with the scene line or card under it; [shown] is false while another screen has it. */
    @Composable
    fun Header(
        people: PeopleDiscoveryHost, galleryGrant: String?, epoch: Long, shown: Boolean, grid: LazyGridState?,
        onOpenLibraryStatus: () -> Unit, header: @Composable () -> Unit
    ) = HeaderWithScenes(scenes.takeIf { shown && active }, people, galleryGrant, epoch, onOpenLibraryStatus,
        grid, header = header)
}

/** The [PageSearch] of the page on screen; [active] is false on a page without a search of its own. */
@Composable
internal fun rememberPageSearch(
    search: ScopedSearchState,
    active: Boolean,
    page: List<MediaRecord>,
    library: List<MediaRecord>,
    people: List<PersonEntry>,
    epoch: Long,
    galleryGrant: String?,
    named: ScopedNamedPeople,
    roster: PeopleHomeSummary?,
    host: PeopleDiscoveryHost,
    sceneSearch: @Composable () -> SceneSearchHost = { rememberPageSceneSearch(host, galleryGrant, search) },
    /** An album, folder, type or Favourites is open: the page offers its faces, and photos or videos (#2529). */
    inAlbum: Boolean = false,
    /** Another order is drawn: the page's grids go to their top. */
    toTop: () -> Unit
): PageSearch {
    // The keyboard's letters do not pass through the Activity ([AtlasInUse]).
    LaunchedEffect(search, search.query) { if (active && search.query.isNotEmpty()) AtlasInUse.touched() }
    val album = if (!inAlbum) null else rememberAlbumPageFilter(search, page, host, galleryGrant, roster, toTop)
    val base = if (album == null) page else album.items.orEmpty()
    WantSearchPlaces(active)
    val nativeUris = rememberNamedPersonPhotos(named, search.facets.takeIf { active }, roster)
    val words = rememberOverviewMatches(search, active, base, library, people, epoch, galleryGrant,
        named, roster, nativeUris)
    val scenes = if (!active || galleryGrant == null) null else rememberPageScenes(search, base, words, people,
        epoch.toString(), nativeUris, sceneSearch, toTop = toTop)
    return PageSearch(search, active, base, words, scenes, named.groups.whyNothing(search.facets), album)
}

/**
 * Each chosen person's photo URIs under the live grant, or null until all are
 * known. Read again when People changes, keeping the last ones meanwhile, so a
 * running scan does not empty the page every few seconds.
 */
@Composable
private fun rememberNamedPersonPhotos(
    named: ScopedNamedPeople, chosen: LocalSearchFacets?, roster: Any?
): Map<String, Set<String>>? {
    // Who is left out is asked by itself (#578): somebody whose photos cannot be read has none as a chosen person,
    // and that answer, used for leaving them out, would show them.
    val keys = chosen?.let { it.nativePersonKeys + it.groupIds + it.placeIds to it.excludedNativePersonKeys }
        ?: (emptySet<String>() to emptySet())
    val none = keys.first.isEmpty() && keys.second.isEmpty()
    val read by produceState<Pair<Pair<Set<String>, Set<String>>, Map<String, Set<String>>>?>(null, named, keys, Same(roster)) {
        if (value?.first != keys) value = null
        // People turned off: nobody is known any more, so this person has no photos here.
        if (chosen != null && !none) value = keys to named.awaitPhotos(chosen)
    }
    return if (none) emptyMap() else read?.takeIf { it.first == keys }?.second
}

/** The people named in Atlas as search candidates, their photos read under [galleryGrant] only when asked. */
@Composable
internal fun rememberScopedNamedPeople(
    host: PeopleDiscoveryHost, galleryGrant: String?, groups: SearchPeople, status: PeopleDiscoveryStatus?
): ScopedNamedPeople {
    val roster = namedRoster(status)
    val named = groups.named
    val who = remember(host, galleryGrant, groups.who, roster) { Any() }
    return remember(who, groups) {
        val photos = { key: String -> host.personAlbumUris(galleryGrant, PersonKey(key)) }
        ScopedNamedPeople(named, photos, { key ->
            // Without a readable library there is no answer to wait for: its next publication asks again.
            if (galleryGrant == null) awaitCancellation()
            host.readWhenPeopleFollows(keepWaiting = true) { photos(key) }
        }, roster, groups, who)
    }
}

/**
 * Whether the names [status] gives are everybody named in Atlas. Each library
 * publication takes the people away for a moment (#585: they were read under
 * the last hidden set), as does a recreated Activity's first frame.
 */
internal fun namedRoster(status: PeopleDiscoveryStatus?): NamedRoster = when {
    status == null || status.peoplePending -> NamedRoster.PENDING
    status.people != null ->
        if (status.people.permissionEpoch == status.displayEpoch) NamedRoster.COMPLETE else NamedRoster.PENDING
    // Never started or turned off: nobody is named.
    status.ui.phase == FaceDiscoveryPhase.READY -> NamedRoster.COMPLETE
    else -> NamedRoster.UNREADABLE
}

/** What the page itself is: its own folder or its own imported person is never offered on it. */
internal fun overviewOwn(route: AlbumRoute?, personId: Long?): ScopedOwn = ScopedOwn(
    album = route?.takeIf { it.volumeName.isNotBlank() }?.let { SearchAlbumLocation(it.volumeName, it.relativePath) },
    personId = personId)

/** The fixed chip in the field: the page's name, with its first photo where it is one album or person. */
@Composable
internal fun rememberOverviewScopeChip(
    label: String, cover: MediaRecord?, preview: @Composable (MediaRecord, Modifier) -> Unit = SearchPicture
): AtlasSearchScopeChip = remember(label, cover, preview) {
    AtlasSearchScopeChip(label, cover?.let { record -> { modifier -> preview(record, modifier) } })
}

/** The shared chip panel of Pictures, an album page and an imported person's page. */
@Composable
internal fun OverviewFacetPanel(
    search: ScopedSearchState,
    scopeLabel: String,
    base: List<MediaRecord>,
    people: List<PersonEntry>,
    named: ScopedNamedPeople,
    own: ScopedOwn,
    preview: @Composable (MediaRecord, Modifier) -> Unit = SearchPicture
) {
    val suggestions by rememberScopedFacetSuggestions(base, people, search.facets, search.query, named, own)
    ScopedFacetPanel(search.facets, people, suggestions,
        onFacetsChange = { search.facets = it },
        onPick = search::pick,
        typed = search.query, onTypedChange = { search.query = it },
        scopeLabel = scopeLabel, named = search.chipNames(named.named), preview = preview, groups = named.groups)
}

/**
 * #1920: who is on which photo, for the People tab's chips. Read only while
 * the tab's search is in use, as it opens every named person's photos once. A
 * newer library or roster replaces it when that one is complete, so a running
 * scan neither blanks the tab nor starves the reading.
 */
@Composable
internal fun rememberPeopleAlbumSearch(
    active: Boolean,
    media: List<MediaRecord>?,
    people: List<PersonEntry>,
    named: ScopedNamedPeople,
    roster: Any?,
    grants: GalleryMediaGrant,
    /** Moves when People can answer again ([PeopleDiscoveryHost.changes]). */
    changes: StateFlow<Long>
): PeopleAlbumSearch {
    var shown by remember(grants) { mutableStateOf<PeopleAlbumSearch>(PeopleAlbumSearch.Loading) }
    val latest by rememberUpdatedState(PeopleSources(media, people, named, roster))
    LaunchedEffect(active, grants) {
        while (active) {
            val from = latest
            val seen = changes.value
            val photos = withContext(Dispatchers.IO) { from.namedPhotos() }
            if (photos != null && from.media != null) shown = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                PeopleAlbumSearch.Ready(buildPeoplePhotoIndex(from.media, from.people, photos) {
                    worker.ensureActive()
                })
            }
            // Again for a newer library or roster, or once People can answer.
            merge(snapshotFlow { latest }.filter { it != from },
                changes.filter { photos == null && it != seen }).first()
        }
    }
    return shown
}

/** One reading's inputs, compared by identity: the library list alone can hold 150,000 records. */
private class PeopleSources(
    val media: List<MediaRecord>?, val people: List<PersonEntry>, val named: ScopedNamedPeople, val roster: Any?
) {
    override fun equals(other: Any?): Boolean = other is PeopleSources && other.media === media &&
        other.people === people && other.named === named && other.roster === roster
    override fun hashCode(): Int = System.identityHashCode(media)

    /**
     * Every named person's photos, or null while People cannot say who is named
     * or answer for one of them: a list without anybody on it is only an answer
     * once it is known to be the whole list. Blocking; IO only.
     */
    fun namedPhotos(): Map<String, Set<String>>? = if (named.roster == NamedRoster.PENDING) null
        else named.named.associate { person ->
            person.key to (named.photoUris(person.key) ?: return null)
        }
}
