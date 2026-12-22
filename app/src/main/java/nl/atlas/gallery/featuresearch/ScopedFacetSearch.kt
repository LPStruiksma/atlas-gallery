package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import java.util.TimeZone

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

internal fun scopedFacetChips(
    facets: LocalSearchFacets,
    people: List<PersonEntry>,
    timeZone: TimeZone = TimeZone.getDefault()
): List<ScopedFacetChip> {
    val chips = ArrayList<ScopedFacetChip>()
    facets.albumLocations.sortedWith(compareBy({ it.relativePath }, { it.volumeName })).forEach { loc ->
        chips.add(ScopedFacetChip(albumDisplayName(loc.relativePath), "Album") {
            it.copy(albumLocations = it.albumLocations - loc)
        })
    }
    facets.confirmedPersonIds.sorted().forEach { id ->
        chips.add(ScopedFacetChip(people.firstOrNull { it.id == id }?.name ?: "Person", "Person") {
            it.copy(confirmedPersonIds = it.confirmedPersonIds - id).normalizedPeopleMode()
        })
    }
    facets.dateWindow?.let { window ->
        chips.add(ScopedFacetChip(describeSearchDateWindow(window, timeZone), "Date") {
            it.copy(dateWindow = null)
        })
    }
    return chips
}

/** The screen's own facets, with the typed text left to the search field. */
internal fun LocalSearchFacets.hasScopedChips(): Boolean =
    albumLocations.isNotEmpty() || confirmedPersonIds.isNotEmpty() || dateWindow != null

/**
 * #1919: pick the offered Date: one date chip (a new date replaces the old
 * one) and the field keeps only the words that were not part of the date.
 */
internal fun LocalSearchFacets.withDatePhrase(phrase: SearchDatePhrase): LocalSearchFacets =
    copy(dateWindow = phrase.window)

/** The Date row to offer for [typed], unless that exact window is already a chip. */
internal fun scopedDateSuggestion(
    facets: LocalSearchFacets,
    typed: String,
    nowMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault()
): SearchDatePhrase? =
    parseSearchDatePhrase(typed, nowMillis, timeZone)?.takeIf { it.window != facets.dateWindow }

/**
 * Chip row + suggestion rows for [AtlasSearch.suggestionsTool]. Chips use the
 * existing InputChip (Quiet Frame lapis), 48 dp touch area from M3, and each
 * has a TalkBack remove action. Suggestions sit directly below the field.
 * #1919: a Date row leads the suggestions when the typed words name a period,
 * and two or more people chips get the Together / Either switch.
 */
@Composable
internal fun ScopedFacetPanel(
    facets: LocalSearchFacets,
    people: List<PersonEntry>,
    suggestions: List<SearchSuggestion>,
    onFacetsChange: (LocalSearchFacets) -> Unit,
    onPick: (SearchSuggestionSource) -> Unit,
    /** The words in this screen's search field; null offers no Date row. */
    typed: String? = null,
    /** Called with the words left after a Date pick. */
    onTypedChange: (String) -> Unit = {},
    /** Testable clock for "last May" / "vorig jaar"; the stored window is absolute. */
    nowMillis: Long = System.currentTimeMillis(),
    /** ORG-LIVE slice 3: saves these chips as a living album; null hides it. */
    onSaveAsLivingAlbum: (() -> Unit)? = null
) {
    val chips = scopedFacetChips(facets, people)
    val dateSuggestion = remember(facets.dateWindow, typed, nowMillis / 60_000L) {
        typed?.let { scopedDateSuggestion(facets, it, nowMillis) }
    }
    val change: (LocalSearchFacets) -> Unit = { onFacetsChange(it.normalizedPeopleMode()) }
    Column(Modifier.fillMaxWidth().testTag("atlas-scoped-facets"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.forEach { chip ->
                    InputChip(
                        selected = true,
                        onClick = { change(chip.remove(facets)) },
                        label = { Text(chip.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (chip.kindLabel == "Date") ({
                            Icon(Icons.Filled.CalendarMonth, contentDescription = null,
                                modifier = Modifier.size(InputChipDefaults.IconSize))
                        }) else null,
                        trailingIcon = {
                            Icon(Icons.Filled.Close, contentDescription = null,
                                modifier = Modifier.padding(0.dp))
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "${chip.kindLabel} ${chip.label}, remove filter"
                        }.testTag(if (chip.kindLabel == "Date") "atlas-scoped-date-chip"
                            else "atlas-scoped-chip")
                    )
                }
            }
        }
        if (facets.offersPeopleModeSwitch()) {
            SearchPeopleModeSwitch(facets.peopleMode) { change(facets.withPeopleMode(it)) }
        }
        if (onSaveAsLivingAlbum != null && facets.hasScopedChips()) SaveAsLivingAlbumButton(onSaveAsLivingAlbum)
        dateSuggestion?.let { phrase ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable {
                        change(facets.withDatePhrase(phrase))
                        onTypedChange(phrase.remainder)
                    }
                    .semantics { contentDescription = "Date ${phrase.label}, add as filter" }
                    .testTag("atlas-scoped-date-suggestion"),
                verticalArrangement = Arrangement.Center
            ) {
                Text(phrase.label, style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Date", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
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
 * #1919: the one-tap Together / Either switch, shared by the global Search tab
 * and every scoped bar. Two FilterChips (the existing chip pattern, 48 dp
 * touch area), one selected; TalkBack reads what each choice shows.
 */
@Composable
internal fun SearchPeopleModeSwitch(
    mode: SearchPeopleMode,
    modifier: Modifier = Modifier,
    onModeChange: (SearchPeopleMode) -> Unit
) {
    Row(modifier.testTag("atlas-people-mode"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = mode == SearchPeopleMode.TOGETHER,
            onClick = { onModeChange(SearchPeopleMode.TOGETHER) },
            label = { Text("Together", maxLines = 1) },
            shape = SearchChipShape,
            modifier = Modifier.semantics {
                contentDescription = "Together: photos with all of these people"
            }.testTag("atlas-people-mode-together"))
        FilterChip(
            selected = mode == SearchPeopleMode.EITHER,
            onClick = { onModeChange(SearchPeopleMode.EITHER) },
            label = { Text("Either", maxLines = 1) },
            shape = SearchChipShape,
            modifier = Modifier.semantics {
                contentDescription = "Either: photos with any of these people"
            }.testTag("atlas-people-mode-either"))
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
