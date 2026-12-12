package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featurealbums.albumDisplayName

/**
 * FIND-COMBO (#1757): in-screen "combine" search. The user types a name inside
 * a person/album/results screen, picks an Album or Person suggestion and gets a
 * removable chip. Every chip only NARROWS the screen's own ordered list; the
 * suggestions are derived from that list, so nothing outside the screen can be
 * offered, let alone shown (scope is never widened).
 *
 * Suggestion sources: albums that actually contain a photo of the screen, and
 * reviewed People who appear in at least one photo of the screen and are not
 * already chips. Same lexical engine as global Search ([planLocalSearchSuggestions]).
 */
internal fun scopedFacetSuggestionSources(
    screen: List<MediaRecord>,
    people: List<PersonEntry>,
    chosen: LocalSearchFacets,
    cancellationCheckpoint: () -> Unit = {}
): List<SearchSuggestionSource> {
    val out = ArrayList<SearchSuggestionSource>()
    val seenAlbums = HashSet<Pair<String, String>>()
    // Person suggestions use EXACTLY the matcher's attribution rule: only a
    // primary-volume image row may carry a reviewed path, and a path claimed by
    // two different URIs is ambiguous and attributes to nobody. Otherwise a
    // suggestion could be offered whose chip then deterministically matches nothing.
    val screenPaths = HashSet<String>()
    val firstUriByPath = HashMap<String, String>()
    val ambiguousPaths = HashSet<String>()
    screen.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val path = item.absolutePath
        if (mayAttributeReviewedV4Person(item.uri, item.isVideo, item.volumeName, path)) {
            screenPaths.add(path)
            val earlier = firstUriByPath.putIfAbsent(path, item.uri)
            if (earlier != null && earlier != item.uri) ambiguousPaths.add(path)
        }
        val key = item.volumeName to item.relativePath
        if (item.volumeName.isBlank() || item.relativePath.isBlank() || !seenAlbums.add(key)) return@forEachIndexed
        if (chosen.albumLocations.any { it.volumeName == key.first && it.relativePath == key.second }) return@forEachIndexed
        out.add(SearchSuggestionSource(
            kind = SearchSuggestionKind.ALBUM,
            title = albumDisplayName(item.relativePath),
            albumRelativePath = item.relativePath,
            albumVolume = item.volumeName))
    }
    people.forEachIndexed { index, person ->
        if ((index and 31) == 0) cancellationCheckpoint()
        if (person.name.isBlank() || person.id in chosen.confirmedPersonIds) return@forEachIndexed
        if (person.imagePaths.any { it in screenPaths && it !in ambiguousPaths }) {
            out.add(SearchSuggestionSource(
                kind = SearchSuggestionKind.CONFIRMED_PERSON,
                title = person.name, personId = person.id))
        }
    }
    cancellationCheckpoint()
    return out
}

/** Typed words -> at most [limit] suggestions drawn from this screen's own content. */
internal fun scopedFacetSuggestions(
    screen: List<MediaRecord>,
    people: List<PersonEntry>,
    chosen: LocalSearchFacets,
    typed: String,
    limit: Int = 6,
    cancellationCheckpoint: () -> Unit = {}
): List<SearchSuggestion> {
    if (typed.isBlank()) return emptyList()
    return planLocalSearchSuggestions(
        scopedFacetSuggestionSources(screen, people, chosen, cancellationCheckpoint),
        typed, limit)
}

/**
 * Pick a suggestion: the chip is added and the words that produced it are
 * consumed by the caller (it clears the typed text). Different people AND
 * together by default (FIND-COMBO amendment: Mila + Daan = photos with both).
 */
internal fun LocalSearchFacets.withSuggestion(source: SearchSuggestionSource): LocalSearchFacets =
    when (source.kind) {
        SearchSuggestionKind.ALBUM -> copy(albumLocations = albumLocations +
            SearchAlbumLocation(source.albumVolume!!, source.albumRelativePath!!))
        SearchSuggestionKind.CONFIRMED_PERSON ->
            copy(confirmedPersonIds = confirmedPersonIds + source.personId!!)
    }

/** One removable chip as shown to the user. */
internal data class ScopedFacetChip(val label: String, val kindLabel: String, val remove: (LocalSearchFacets) -> LocalSearchFacets)

internal fun scopedFacetChips(facets: LocalSearchFacets, people: List<PersonEntry>): List<ScopedFacetChip> {
    val chips = ArrayList<ScopedFacetChip>()
    facets.albumLocations.sortedWith(compareBy({ it.relativePath }, { it.volumeName })).forEach { loc ->
        chips.add(ScopedFacetChip(albumDisplayName(loc.relativePath), "Album") {
            it.copy(albumLocations = it.albumLocations - loc)
        })
    }
    facets.confirmedPersonIds.sorted().forEach { id ->
        chips.add(ScopedFacetChip(people.firstOrNull { it.id == id }?.name ?: "Person", "Person") {
            it.copy(confirmedPersonIds = it.confirmedPersonIds - id)
        })
    }
    return chips
}

/** The screen's own facets, with the typed text left to the search field. */
internal fun LocalSearchFacets.hasScopedChips(): Boolean =
    albumLocations.isNotEmpty() || confirmedPersonIds.isNotEmpty()

/**
 * Chip row + suggestion rows for [AtlasSearch.suggestionsTool]. Chips use the
 * existing InputChip (Quiet Frame lapis), 48 dp touch area from M3, and each
 * has a TalkBack remove action. Suggestions sit directly below the field.
 */
@Composable
internal fun ScopedFacetPanel(
    facets: LocalSearchFacets,
    people: List<PersonEntry>,
    suggestions: List<SearchSuggestion>,
    onFacetsChange: (LocalSearchFacets) -> Unit,
    onPick: (SearchSuggestionSource) -> Unit,
    scopeLabel: String? = null
) {
    val chips = scopedFacetChips(facets, people)
    Column(Modifier.fillMaxWidth().testTag("atlas-scoped-facets"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (scopeLabel != null || chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Screen identity is not a removable facet: the current screen
                // remains the immutable boundary for every suggestion and match.
                if (scopeLabel != null) {
                    InputChip(
                        selected = true,
                        onClick = {},
                        enabled = false,
                        label = { Text(scopeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.semantics {
                            contentDescription = "Inside $scopeLabel, fixed scope"
                        }.testTag("atlas-scoped-fixed-chip")
                    )
                }
                chips.forEach { chip ->
                    InputChip(
                        selected = true,
                        onClick = { onFacetsChange(chip.remove(facets)) },
                        label = { Text(chip.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(Icons.Filled.Close, contentDescription = null,
                                modifier = Modifier.padding(0.dp))
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "${chip.kindLabel} ${chip.label}, remove filter"
                        }.testTag("atlas-scoped-chip")
                    )
                }
            }
        }
        if (scopeLabel != null) {
            Text("Inside $scopeLabel, also matching",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("atlas-scoped-facet-heading"))
        }
        suggestions.forEach { suggestion ->
            val source = suggestion.source
            val kind = if (source.kind == SearchSuggestionKind.ALBUM) "Album" else "Person"
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable { onPick(source) }
                    .semantics { contentDescription = "$kind ${source.title}, add as filter" }
                    .testTag("atlas-scoped-suggestion"),
                verticalArrangement = Arrangement.Center
            ) {
                Text(source.title, style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("$kind · ${suggestion.subtitle}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Suggestions for the words typed in this screen's search field, computed off
 * the main thread and dropped as soon as the screen, people or chips change.
 */
@Composable
internal fun rememberScopedFacetSuggestions(
    screen: List<MediaRecord>?,
    people: List<PersonEntry>,
    facets: LocalSearchFacets,
    typed: String
): State<List<SearchSuggestion>> = produceState(emptyList(), screen, people, facets, typed) {
    value = emptyList()
    if (screen != null && typed.isNotBlank()) {
        val worker = currentCoroutineContext()
        value = withContext(Dispatchers.Default) {
            scopedFacetSuggestions(screen, people, facets, typed,
                cancellationCheckpoint = { worker.ensureActive() })
        }
    }
}
