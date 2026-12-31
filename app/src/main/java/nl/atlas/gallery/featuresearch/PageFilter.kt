package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord

/**
 * PEOPLE-FILTER-1 (#2528): what a page of photos shows of itself: the [people] tapped in its row of
 * faces (all of them on one photo) and photos, videos or both. Search, order, selection and the
 * viewer then work on what is left, so this only ever narrows the page's own list.
 */
data class PageFilter(
    /** Opaque keys of people named in Atlas. */
    val people: Set<String> = emptySet(),
    val kind: SearchMediaKind = SearchMediaKind.ALL
) {
    val active: Boolean get() = people.isNotEmpty() || kind != SearchMediaKind.ALL

    /** Taps [person] on or off. */
    fun toggled(person: String): PageFilter =
        copy(people = if (person in people) people - person else people + person)
}

/** One face of the row; [photos] is how many of the photos shown now this person is on. */
data class PageFace(val key: String, val name: String, val photos: Int)

/** One page as [filter] leaves it. */
internal class FilteredPage(
    val source: List<MediaRecord>,
    val filter: PageFilter,
    val onPhoto: Map<String, Set<String>>?,
    /** Null while the faces chosen cannot be read yet. */
    val items: List<MediaRecord>?,
    val faces: List<PageFace>,
    /** The page holds photos as well as videos. */
    val mixed: Boolean
)

private const val CHECK_EVERY = 511

/**
 * [source] narrowed to [filter]. [onPhoto] is who is on which photo (null: not known yet), [names]
 * everybody who may stand in the row, [own] the person whose page it is.
 *
 * The row's order is that of the whole page, most photos first, so a tap never moves the other
 * faces about; a face without a photo in what is left goes, a chosen one always stays.
 * [before] itself comes back while the same photos are left, so the grid keeps its layout.
 */
internal fun filterPage(
    source: List<MediaRecord>, filter: PageFilter, onPhoto: Map<String, Set<String>>?,
    names: Map<String, String>, own: String? = null, before: List<MediaRecord>? = null, checkpoint: () -> Unit = {}
): FilteredPage {
    val whole = HashMap<String, Int>()
    val left = HashMap<String, Int>()
    val waits = filter.people.isNotEmpty() && onPhoto == null
    val items = if (filter.active && !waits) ArrayList<MediaRecord>() else null
    var photos = false
    var videos = false
    source.forEachIndexed { index, record ->
        if (index and CHECK_EVERY == 0) checkpoint()
        if (record.isVideo) videos = true else photos = true
        val here = onPhoto?.get(record.uri).orEmpty()
        val stays = when (filter.kind) {
            SearchMediaKind.ALL -> true
            SearchMediaKind.PHOTOS -> !record.isVideo
            SearchMediaKind.VIDEOS -> record.isVideo
        } && (filter.people.isEmpty() || here.containsAll(filter.people))
        for (person in here) {
            whole.merge(person, 1, Int::plus)
            if (stays) left.merge(person, 1, Int::plus)
        }
        if (stays) items?.add(record)
    }
    checkpoint()
    val faces = (whole.keys + filter.people).asSequence()
        .filter { it != own && (it in filter.people || (left[it] ?: 0) > 0) }
        .mapNotNull { key -> names[key]?.let { PageFace(key, it, left[key] ?: 0) } }
        .sortedWith(compareByDescending<PageFace> { whole[it.key] ?: 0 }.thenBy { it.name }.thenBy { it.key })
        .toList()
    return FilteredPage(source, filter, onPhoto, if (waits) null else items?.let { if (it == before) before else it } ?: source, faces, photos && videos)
}

/** This search and [filter] as one, for a rule that means what the page shows; null when one rule cannot. */
internal fun LocalSearchFacets.narrowedBy(filter: PageFilter): LocalSearchFacets? = when {
    !filter.active -> this
    filter.kind != SearchMediaKind.ALL && kind != SearchMediaKind.ALL && kind != filter.kind -> null
    // "Ada or Bo, and Mila": the row means together.
    filter.people.isNotEmpty() && peopleMode == SearchPeopleMode.EITHER &&
        nativePersonKeys.size + confirmedPersonIds.size > 1 -> null
    else -> copy(kind = if (filter.kind == SearchMediaKind.ALL) kind else filter.kind,
        nativePersonKeys = nativePersonKeys + filter.people,
        peopleMode = if (filter.people.isEmpty()) peopleMode else SearchPeopleMode.TOGETHER)
}
