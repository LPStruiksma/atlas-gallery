package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.scopedMediaMatches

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
    roster: Any?
): List<MediaRecord>? {
    val query = search.query
    val scope = search.scope
    val facets = search.facets
    LaunchedEffect(search, named, facets.nativePersonKeys) { search.follow(named) }
    val nativeUris = rememberNamedPersonPhotos(named, if (active) facets.nativePersonKeys else emptySet(), roster)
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
 * Each chosen person's photo URIs under the live grant, or null until all are
 * known. Read again when People changes, keeping the last ones meanwhile, so a
 * running scan does not empty the page every few seconds.
 */
@Composable
private fun rememberNamedPersonPhotos(
    named: ScopedNamedPeople, keys: Set<String>, roster: Any?
): Map<String, Set<String>>? {
    val read by produceState<Pair<Set<String>, Map<String, Set<String>>>?>(null, named, keys, Same(roster)) {
        if (value?.first != keys) value = null
        // People turned off: nobody is known any more, so this person has no photos here.
        if (keys.isNotEmpty()) value = keys to keys.associateWith { named.awaitPhotoUris(it).orEmpty() }
    }
    return if (keys.isEmpty()) emptyMap() else read?.takeIf { it.first == keys }?.second
}

/** The people named in Atlas as search candidates, their photos read under [galleryGrant] only when asked. */
@Composable
internal fun rememberScopedNamedPeople(
    host: PeopleDiscoveryHost, galleryGrant: String?, named: List<SearchPerson>, status: PeopleDiscoveryStatus?
): ScopedNamedPeople {
    val roster = namedRoster(status)
    return remember(host, galleryGrant, named, roster) {
        val photos = { key: String -> host.personAlbumUris(galleryGrant, PersonKey(key)) }
        ScopedNamedPeople(named, photos, { key ->
            // Without a readable library there is no answer to wait for: its next publication asks again.
            if (galleryGrant == null) awaitCancellation()
            host.readWhenPeopleFollows(keepWaiting = true) { photos(key) }
        }, roster)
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
        scopeLabel = scopeLabel, named = search.chipNames(named.named), preview = preview)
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
