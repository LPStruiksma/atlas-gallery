package nl.atlas.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.CollectionsSnapshot
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.buildPeoplePhotoIndex
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.NamedRoster
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.describedSearch
import nl.atlas.gallery.featuresearch.filterPage
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.scopedNameMatches

/*
 * FIND-2 (#181): which photos each screen holds. Every rule narrows the library the
 * app shows now (permission-gated, without hidden items), so none can add to it.
 */

private const val PICTURES_ORDER = "Pictures order"

private fun narrowedBy(
    words: String, chips: Boolean, filter: AlbumMediaFilter = AlbumMediaFilter.ALL,
    /** The names of the faces chosen on the page (#2528). */
    faces: List<String> = emptyList()
): String? =
    (faces + listOfNotNull(describedSearch(words).takeIf { words.isNotBlank() || chips }, when (filter) {
        AlbumMediaFilter.ALL -> null
        AlbumMediaFilter.PHOTOS -> "only photos"
        AlbumMediaFilter.VIDEOS -> "only videos"
    })).joinToString(" and ").ifEmpty { null }

/** Pictures, an album or folder, or an imported person: the grid MainActivity itself draws. */
internal fun searchInsideGrid(
    title: String, album: Boolean, person: Boolean, route: String, search: ScopedSearchState,
    filter: AlbumMediaFilter = AlbumMediaFilter.ALL
): SearchInside = SearchInside(SearchInsidePlace(
    name = if (person) photosOf(title) else title,
    orderName = when { person -> "Page order"; album -> "Album order"; else -> PICTURES_ORDER },
    narrowed = narrowedBy(search.query, search.facets.hasScopedChips(), filter)), route = route)

/** "Ada's photos"; the page of a group without a name says "these photos". */
private fun photosOf(name: String?): String = if (name.isNullOrBlank()) "these photos" else "$name’s photos"

/**
 * A person's page: that person's photos and videos, with the page's words, chips and order.
 * The photos its scene search (#2098) added to the words' own stay part of the place after a
 * change of the library, as far as they are still this person's, in the order they stood in.
 */
internal fun searchInsidePerson(
    target: PersonPageTarget, name: String?, words: String, facets: LocalSearchFacets,
    sort: MediaSort, seed: Long, shown: List<MediaRecord>?,
    page: PageScenes? = null,
    filter: PageFilter = PageFilter(), faces: List<String> = emptyList()
): SearchInside {
    val order = page?.order
    val scenes = if (order == null) emptyList() else page.tiles.orEmpty().map { it.record }
    return searchInsidePerson(target, name, words, facets, sort, seed, shown, scenes,
        order?.mediaSort?.let { it to order.seed }, filter, faces)
}

internal fun searchInsidePerson(
    target: PersonPageTarget, name: String?, words: String, facets: LocalSearchFacets,
    sort: MediaSort, seed: Long, shown: List<MediaRecord>?,
    scenes: List<MediaRecord>,
    /** The key and shuffle the words' photos and the scenes were sorted by together; null is Relevance. */
    together: Pair<MediaSort, Long>?,
    /** PEOPLE-FILTER-1 (#2528): the [faces] and the kind the page was narrowed to; a changed library keeps to them. */
    filter: PageFilter = PageFilter(), faces: List<String> = emptyList()
): SearchInside = SearchInside(
    SearchInsidePlace(photosOf(name), "Page order", narrowedBy(words, facets.hasScopedChips(), when (filter.kind) {
        SearchMediaKind.ALL -> AlbumMediaFilter.ALL
        SearchMediaKind.PHOTOS -> AlbumMediaFilter.PHOTOS
        SearchMediaKind.VIDEOS -> AlbumMediaFilter.VIDEOS
    }, faces)),
    atFirst = shown,
    again = { from ->
        val library = from.library
        val found = if (library == null) null else from.host.readWhenPeopleFollows(keepWaiting = from.grant != null) {
            when (target) {
                is PersonPageTarget.Named -> from.host.personAlbumUris(from.grant, target.person)
                is PersonPageTarget.Unnamed -> from.host.publishedAvatarEpoch(from.grant)
                    ?.let(from.host::reviewState)
                    // A group that is no longer there has no photos; that is an answer.
                    ?.let { state -> personPageFacts(state, target)?.faces.orEmpty() }
                    ?.let { faces -> from.host.personPageFaces(from.grant, faces)?.keys }
            }
        }
        val onPhoto = if (filter.people.isEmpty() || found == null) emptyMap()
            else from.host.readWhenPeopleFollows(keepWaiting = from.grant != null) {
                from.host.namedPeopleByPhoto(from.grant, (target as? PersonPageTarget.Named)?.person)
            }
        if (library == null || found == null || onPhoto == null) null else withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val theirs = filterPage(selectPersonPageMedia(library, found) { worker.ensureActive() }, filter, onPhoto,
                emptyMap()) { worker.ensureActive() }.items.orEmpty()
            val all = withScenes(personPageOrder(scopedMediaMatches(theirs, theirs, from.people, words, facets = facets,
                cancellationCheckpoint = { worker.ensureActive() }), sort, seed) { worker.ensureActive() }, theirs, scenes)
            if (together == null) all
            else sortMedia(all, together.first, together.second, cancellationCheckpoint = { worker.ensureActive() })
        }
    })

/** [page], then those of [scenes] it does not hold yet, as [theirs] has them now. */
internal fun withScenes(page: List<MediaRecord>, theirs: List<MediaRecord>, scenes: List<MediaRecord>): List<MediaRecord> {
    if (scenes.isEmpty()) return page
    val wanted = scenes.mapTo(HashSet()) { it.uri }
    page.forEach { wanted.remove(it.uri) }
    val now = theirs.filter { it.uri in wanted }.associateBy { it.uri }
    return page + scenes.mapNotNull { now[it.uri] }
}

/**
 * The People list: the photos of everybody whose row it shows, in Pictures' order.
 * Its chips narrow those photos as they narrow the rows. A group nobody has named
 * yet is not somebody in the list, so its photos are not either, and neither are
 * those in an album hidden from Pictures: the list does not count them.
 */
internal fun searchInsidePeople(
    words: String, facets: LocalSearchFacets,
    /** #2519: the association the list shows alone. */
    group: String? = null
): SearchInside = SearchInside(
    SearchInsidePlace("these people", PICTURES_ORDER, narrowedBy(words, facets.hasScopedChips() || group != null)),
    again = { from ->
        val listed = { name: String -> words.isBlank() || name.isNotBlank() && scopedNameMatches(name, words) }
        val shown = group?.let { from.named.groups.group(it)?.members.orEmpty().mapTo(HashSet()) { person -> person.key } }
        val labelled = from.named.groups.withLabelLike(words)
        // Names that cannot be read yet are not "nobody": the page waits for them.
        val pictures = from.pictures
        val photos = if (pictures == null || from.named.roster == NamedRoster.PENDING) null else {
            val byPerson = HashMap<String, Set<String>>()
            for (person in from.named.named)
                if ((shown == null || person.key in shown) && (listed(person.name) || person.key in labelled))
                from.named.awaitPhotoUris(person.key)?.let { byPerson[person.key] = it }
            byPerson
        }
        if (pictures == null || photos == null) null else withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            // The whole roster is needed to judge a photo path; the names only choose among it.
            buildPeoplePhotoIndex(pictures, from.people, photos) { worker.ensureActive() }
                .photosOf(facets, from.people.filter { group == null && listed(it.name) }.mapTo(HashSet()) { it.id }, photos.keys) {
                    worker.ensureActive()
                }
        }
    })

/** The Albums list: what is in the folders and Atlas albums it shows, in Pictures' order. */
internal fun searchInsideAlbums(
    folders: List<AlbumSummary>, words: String, filter: AlbumMediaFilter
): SearchInside {
    val shown = folders.mapTo(HashSet()) { AlbumBucketKey(it.volumeName, it.relativePath) }
    return SearchInside(
        SearchInsidePlace("these albums", PICTURES_ORDER, narrowedBy(words, chips = false, filter)),
        again = { from ->
            val library = from.library
            val lists = from.listAlbums
            if (library == null || lists == null) null else withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                albumsUnion(library, shown, lists.filter {
                    words.isBlank() || scopedNameMatches(it.title, words)
                }, filter) { worker.ensureActive() }
            }
        })
}

/**
 * The Atlas albums on screen, or null while the last reading of them is of an older
 * library than [published]. Without a reading there are no Atlas albums to wait for.
 */
internal fun albumsOf(
    snapshot: CollectionsSnapshot?, published: Any?, albums: List<AlbumEntry>
): List<AlbumEntry>? = albums.takeIf { snapshot == null || snapshot.takeIfFor(published) != null }

/**
 * What is in [folders] (exact volume and path, never a title) and in [albums], from
 * [library] and in its order. Worker thread.
 */
internal fun albumsUnion(
    library: List<MediaRecord>, folders: Set<AlbumBucketKey>, albums: List<AlbumEntry>, filter: AlbumMediaFilter,
    checkpoint: () -> Unit = {}
): List<MediaRecord> {
    val members = HashSet<MediaKey>()
    for (album in albums) {
        checkpoint()
        members.addAll(album.memberKeys)
    }
    return library.filterIndexed { index, item ->
        if ((index and 511) == 0) checkpoint()
        filter.accepts(item) && (AlbumBucketKey(item.volumeName, item.relativePath) in folders ||
            members.isNotEmpty() && MediaKey(item.volumeName, item.id) in members)
    }
}
