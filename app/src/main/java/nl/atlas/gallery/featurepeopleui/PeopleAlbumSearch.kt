package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.AtlasSearchScopeChip
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchSuggestion
import nl.atlas.gallery.featuresearch.SuggestionInside
import nl.atlas.gallery.featuresearch.mayAttributeReviewedV4Person
import nl.atlas.gallery.featuresearch.scopedFacetSuggestions
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.withSuggestion

/** FIND-COMBO-3 (#1920): what the People tab's album and date chips work on, as its host has read it. */
sealed interface PeopleAlbumSearch {
    /** Reading who is on which photo; chips wait for it and never show "nobody" meanwhile. */
    data object Loading : PeopleAlbumSearch
    class Ready internal constructor(internal val index: PeoplePhotoIndex) : PeopleAlbumSearch
}

/** The people on some photos: imported ones by id, those named in Atlas by key. */
internal data class PeoplePresent(val imported: Set<Long>, val named: Set<String>) {
    val size: Int get() = imported.size + named.size
}

/**
 * The photos and videos that show somebody of the People tab, each with who.
 * Chips narrow [photos] with the shared matcher, and the tab keeps exactly the
 * people on what is left.
 */
internal class PeoplePhotoIndex(
    private val photos: List<MediaRecord>,
    private val imported: Map<String, List<Long>>,
    private val named: Map<String, List<String>>
) {
    /** The people on the photos [facets] leaves. Worker thread. */
    fun present(facets: LocalSearchFacets, cancellationCheckpoint: () -> Unit = {}): PeoplePresent {
        val ids = HashSet<Long>()
        val keys = HashSet<String>()
        scopedMediaMatches(photos, photos, emptyList(), "", AtlasSearchScope.THIS_SCREEN,
            cancellationCheckpoint, facets).forEach { photo ->
            imported[photo.uri]?.let(ids::addAll)
            named[photo.uri]?.let(keys::addAll)
        }
        return PeoplePresent(ids, keys)
    }

    /**
     * #181: the photos [facets] leaves that show one of [people] (imported ids) or
     * [named] (keys), in the library's order. Worker thread.
     */
    fun photosOf(facets: LocalSearchFacets, people: Set<Long>, named: Set<String>,
        cancellationCheckpoint: () -> Unit = {}): List<MediaRecord> =
        scopedMediaMatches(photos, photos, emptyList(), "", AtlasSearchScope.THIS_SCREEN,
            cancellationCheckpoint, facets).filter { photo ->
            imported[photo.uri]?.any(people::contains) == true ||
                this.named[photo.uri]?.any(named::contains) == true
        }

    /** Albums the typed words name that show somebody, each with how many people its chip adds. Worker thread. */
    fun suggestions(typed: String, chosen: LocalSearchFacets,
        cancellationCheckpoint: () -> Unit = {}): List<SearchSuggestion> =
        scopedFacetSuggestions(photos, emptyList(), chosen, typed,
            cancellationCheckpoint = cancellationCheckpoint).map { suggestion ->
            // A date chip counts too; another album chip does not, as albums add up.
            val album = chosen.copy(albumLocations = emptySet()).withSuggestion(suggestion.source)
            suggestion.copy(inside = SuggestionInside(people = present(album, cancellationCheckpoint).size,
                cover = suggestion.inside?.cover))
        }
}

/** The fixed chip in the People tab's field. */
internal val PEOPLE_SCOPE_CHIP = AtlasSearchScopeChip("People")

/** The chips wait for who is on which photo; that is not "nobody". */
@Composable
internal fun PeopleChipsProgress() = Row(
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 4.dp)
        .testTag("atlas-people-chips-loading"),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    AtlasLoadingArc(null, size = 28.dp, tag = "atlas-people-chips-loading-arc")
    Text("Looking through the photos", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The people on the photos [chips] leaves, worked out off the main thread; null meanwhile. */
@Composable
internal fun producePeoplePresent(index: PeoplePhotoIndex?, chips: LocalSearchFacets?): State<PeoplePresent?> {
    // Newly read photos replace the old answer when ready; other chips blank it at once.
    val present = remember(chips) { mutableStateOf<PeoplePresent?>(null) }
    LaunchedEffect(present, index) {
        if (index == null || chips == null) return@LaunchedEffect
        val worker = currentCoroutineContext()
        present.value = withContext(Dispatchers.Default) { index.present(chips) { worker.ensureActive() } }
    }
    return present
}

/** The shared chip panel of the People tab: albums and dates; the words keep filtering names. */
@Composable
internal fun PeopleAlbumPanel(
    search: ScopedSearchState,
    index: PeoplePhotoIndex?,
    preview: @Composable (MediaRecord, Modifier) -> Unit
) {
    val typed = search.query
    val chips = search.facets
    val state = remember(chips) { mutableStateOf(emptyList<SearchSuggestion>()) }
    LaunchedEffect(state, index, typed) {
        val worker = currentCoroutineContext()
        state.value = if (index == null || typed.isBlank()) emptyList() else withContext(Dispatchers.Default) {
            index.suggestions(typed, chips) { worker.ensureActive() }
        }
    }
    ScopedFacetPanel(chips, emptyList(), state.value,
        onFacetsChange = { search.facets = it },
        onPick = search::pick,
        typed = typed, onTypedChange = { search.query = it },
        scopeLabel = PEOPLE_SCOPE_CHIP.label, preview = preview)
}

/**
 * Who is on which photo of [media]. [namedUris] are the photos of each person
 * named in Atlas under the current grant. An imported person's photo counts by
 * the matcher's own rule: a primary-volume image whose path one photo claims,
 * in a roster without duplicate ids. Worker thread; 150,000 records are one pass
 * to prove the paths and one to collect.
 */
internal fun buildPeoplePhotoIndex(
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    namedUris: Map<String, Set<String>>,
    cancellationCheckpoint: () -> Unit = {}
): PeoplePhotoIndex {
    val idsByPath = HashMap<String, MutableList<Long>>()
    if (people.distinctBy { it.id }.size == people.size) people.forEach { person ->
        cancellationCheckpoint()
        person.imagePaths.forEach { path -> idsByPath.getOrPut(path) { ArrayList(1) }.add(person.id) }
    }
    val keysByUri = HashMap<String, MutableList<String>>()
    namedUris.forEach { (key, uris) ->
        cancellationCheckpoint()
        uris.forEach { uri -> keysByUri.getOrPut(uri) { ArrayList(1) }.add(key) }
    }
    val uriByPath = HashMap<String, String>()
    val ambiguous = HashSet<String>()
    media.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val path = item.absolutePath
        if (path in idsByPath && mayAttributeReviewedV4Person(item.uri, item.isVideo, item.volumeName, path)) {
            val earlier = uriByPath.putIfAbsent(path, item.uri)
            if (earlier != null && earlier != item.uri) ambiguous.add(path)
        }
    }
    val photos = ArrayList<MediaRecord>()
    val imported = HashMap<String, List<Long>>()
    val named = HashMap<String, List<String>>()
    media.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val path = item.absolutePath
        val ids = idsByPath[path]?.takeIf { uriByPath[path] == item.uri && path !in ambiguous &&
            mayAttributeReviewedV4Person(item.uri, item.isVideo, item.volumeName, path) }
        val keys = keysByUri[item.uri]
        if (ids != null) imported[item.uri] = ids
        if (keys != null) named[item.uri] = keys
        if (ids != null || keys != null) photos.add(item)
    }
    return PeoplePhotoIndex(photos, imported, named)
}
