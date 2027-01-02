package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featuredesign.AtlasPageHeadline
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord

/** Up to this many suggestion sources are matched while composing; more go to a worker. */
private const val FEW_SUGGESTION_SOURCES = 40

/** "Your groups" on the page Search opens with. */
private const val MAX_GROUPS_AT_START = 8

/**
 * No search engine inside Compose. Lane I drives an off-main-thread,
 * permission-generation-bound searchWithFacets call and uses results to
 * render the existing GalleryGrid. Never recompute 150k rows on a keystroke.
 */
@Composable
fun LocalSearchControls(
    filters: LocalSearchFacets,
    people: List<PersonEntry>,
    history: EphemeralSearchHistory,
    onlyTheseFacesAvailable: Boolean,
    onFiltersChange: (LocalSearchFacets) -> Unit,
    onSubmittedQuery: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
    /** Prepared on a worker: reviewed People + accessible album summaries only. */
    suggestionSources: List<SearchSuggestionSource> = emptyList(),
    /** Optional exact-volume album navigation, supplied only by Lane I. */
    onOpenAlbumSuggestion: ((String, String?) -> Unit)? = null,
    /** Required to display formerly entered queries; null means none are trusted. */
    currentPermissionEpoch: String? = null,
    /** Testable presentation clock; only affects offered calendar choices. */
    dateNowMillis: Long = System.currentTimeMillis(),
    /** VS-F2b (#468): opens search by face (choose a reference photo); null hides it. */
    onSearchByFace: (() -> Unit)? = null,
    /** VS-S2b (#468): opens Find similar (choose a reference photo); null hides it. */
    onFindSimilar: (() -> Unit)? = null,
    /** #554: native People with a name, for name suggestions and person chips. */
    namedPeople: List<SearchPerson> = emptyList(),
    /** #554: the person's round face, filling the given circle. */
    personAvatar: @Composable (SearchPerson) -> Unit = {
        Icon(Icons.Filled.Person, null, Modifier.fillMaxSize().padding(6.dp))
    },
    /**
     * #644: a search is on, and the All · Photos · Videos filter shows only then (or while a
     * type is picked, so it can be undone). #177: also when it finds nothing, or the row above
     * the results jumps in and out while typing.
     */
    hasResults: Boolean = false,
    /** #644: Search has no title bar, so its one ⋮ also opens Library status. */
    /** ONE-3 (#1212): starts choosing among the photos found; null while there is nothing to choose. */
    onSelect: (() -> Unit)? = null,
    /**
     * FIND-3a (#182): persistent recents for this scope, already filtered for
     * the current grant and named people. Non-null replaces [history]'s terms
     * with removable pills; null keeps the older in-memory pills. The pills are the
     * first ten; #182: while typing, the others are offered too.
     */
    recentSearches: List<SearchHistoryEntry>? = null,
    /** FIND-3a: the pill's ✕ (the caller offers Undo). */
    onRemoveRecent: (SearchHistoryEntry) -> Unit = {},
    /** FIND-3a: a submitted search as words plus picked people, for history. */
    onSubmittedSearch: ((SearchHistoryEntry) -> Unit)? = null,
    /**
     * BRAND-L7 (#660): the bottom bar's Details entry asked for the extra
     * filters. They open as the ⋮ Filters item opens them, then
     * [onFiltersRequestHandled] lets the caller drop the request.
     */
    openFiltersRequested: Boolean = false,
    onFiltersRequestHandled: () -> Unit = {},
    /** Count of accessible photos in the current named People publication. */
    personPhotoCounts: Map<String, Int> = emptyMap(),
    /** Grant-bound, previously computed quick choices; never scan media in Compose. */
    quickMedia: Set<SearchStartChoice> = emptySet(),
    onAllPeople: (() -> Unit)? = null,
    /**
     * ORG-LIVE slice 3 (#1788): saves this search's chips as a living album.
     * Null when the search holds something a living rule cannot mean exactly.
     */
    onSaveAsLivingAlbum: (() -> Unit)? = null,
    /** #2519: [namedPeople] with their roles and associations; null knows them by their names only. */
    peopleWords: SearchPeople? = null,
    /** #182: the photos this search may show, for the months and file names among them; empty offers none. */
    photos: List<MediaRecord> = emptyList()
) {
    val searchPeople = peopleWords ?: remember(namedPeople) { SearchPeople(namedPeople) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // #1919: Either resets to Together once fewer than two people are picked,
    // on every path that changes the facets (chip ✕, Clear people, recents).
    @Suppress("NAME_SHADOWING")
    val onFiltersChange: (LocalSearchFacets) -> Unit = { next ->
        onFiltersChange(next.normalizedPeopleMode().chosenNotLeftOut())
    }
    val submitted: (LocalSearchFacets) -> Unit = { next ->
        onSubmittedQuery(personSearchLabel(namedPeople, next, searchPeople))
        onSubmittedSearch?.invoke(
            SearchHistoryEntry(next.text.trim(), next.nativePersonKeys.toList(),
                // #1931: Either is kept only when the native chips are the whole
                // people selection, so the replay means exactly what was run.
                if (next.nativePersonKeys.size + next.groupIds.size >= 2 && next.confirmedPersonIds.isEmpty())
                    next.peopleMode else SearchPeopleMode.TOGETHER, next.groupIds.toList(), next.placeIds.toList()))
    }
    val places = searchPeople.places
    // #2553: "in Paris" and Search, before Atlas knew its places: what is left of the words is read once more.
    var beforePlaces by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(places.known == PlacesKnown.Starting) {
        val words = beforePlaces
        if (places.known == PlacesKnown.Starting || words == null) return@LaunchedEffect
        beforePlaces = null
        if (words == filters.text) searchPeople.read(words)?.takeIf { it.places.isNotEmpty() }?.let { onFiltersChange(filters.withPeople(it)) }
    }
    // This private, transient picker input must not survive either a photo
    // regrant OR a reviewed People-catalog replacement. The identity wrapper
    // makes the key O(1), never List.equals over a large publication.
    var personQuery by remember(currentPermissionEpoch, CatalogSourceKey(people)) {
        mutableStateOf("")
    }
    val currentRecents = history.forGrant(currentPermissionEpoch)
    var extraFilters by remember { mutableStateOf(false) }
    LaunchedEffect(openFiltersRequested) {
        if (openFiltersRequested) {
            extraFilters = true
            onFiltersRequestHandled()
        }
    }
    var overflowOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier.fillMaxWidth().testTag("atlas-local-search"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // EDITORIAL-0B (#2044): Search start opens with the 52 sp headline;
        // it folds away once a word, person, date or filter is picked, and
        // while the keyboard is up, so recents stay above the keyboard.
        if (filters == LocalSearchFacets() && !hasResults) AtlasPageHeadline("Search")
        // Samsung Search: one rounded field with ⋮ beside it; × resets.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = filters.text,
                onValueChange = {
                    onFiltersChange(filters.copy(text = boundSearchQueryInput(it)))
                },
                placeholder = { Text("Search") },
                singleLine = true,
                // #134: one fully rounded, filled field without an outline.
                shape = CircleShape,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                // #134: × only while there is text. Every other facet keeps its
                // own undo (person chip, All, Clear date/filters/albums/people).
                trailingIcon = if (filters.text.isNotEmpty()) ({
                    IconButton(onClick = { onFiltersChange(LocalSearchFacets()) },
                        modifier = Modifier.testTag("atlas-search-reset-all")) {
                        Icon(Icons.Filled.Close, contentDescription = "Reset search and filters")
                    }
                }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    // "Susanne 2019" + Search: the name becomes her chip. #2519: "my family at the beach"
                    // becomes the family's chip, and "Lotte" that of everybody called Lotte.
                    val read = searchPeople.read(filters.text, filters.nativePersonKeys + filters.groupIds)
                    val next = if (read != null) filters.withPeople(read) else filters
                    if (read != null) onFiltersChange(next)
                    beforePlaces = next.text.takeIf { places.known == PlacesKnown.Starting }
                    submitted(next)
                    // As in the bar of every other page (#1599): the keyboard makes room for the answer.
                    keyboard?.hide()
                    focusManager.clearFocus()
                }),
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("atlas-search-field"),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                )
            )
            Box {
                IconButton(onClick = { overflowOpen = true },
                    modifier = Modifier.testTag("atlas-search-overflow")) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More search options")
                }
                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                    if (onSelect != null) DropdownMenuItem(text = { Text("Select") },
                        onClick = { overflowOpen = false; keyboard?.hide(); focusManager.clearFocus(); onSelect() },
                        modifier = Modifier.testTag("atlas-search-select"))
                    DropdownMenuItem(text = { Text("Filters") },
                        onClick = { overflowOpen = false; extraFilters = !extraFilters },
                        modifier = Modifier.testTag("atlas-search-more-filters"))
                }
            }
        }
        // #554: picked people sit as removable chips right under the field.
        val pickedPeople = remember(namedPeople, filters.nativePersonKeys) {
            filters.nativePersonKeys.mapNotNull { key -> namedPeople.firstOrNull { it.key == key } }
        }
        // #578: a name stays on the chip of somebody left out while People is read anew: the chip is why photos are missing.
        val namesSeen = remember { HashMap<String, SearchPerson>() }
        val leftOutPeople = remember(namedPeople, filters.excludedNativePersonKeys) {
            namedPeople.forEach { if (it.key in filters.excludedNativePersonKeys) namesSeen[it.key] = it }
            filters.excludedNativePersonKeys.map { key -> namesSeen[key] ?: SearchPerson(key, "Person") }
        }
        val pickedGroups = remember(filters.groupIds) { filters.groupIds.toList() }
        val pickedPlaces = remember(filters.placeIds) { filters.placeIds.toList() }
        val picked = pickedPeople.isNotEmpty() || leftOutPeople.isNotEmpty() || pickedGroups.isNotEmpty() || pickedPlaces.isNotEmpty()
        if (picked || filters.dateWindow != null) {
            val chipRow = rememberLazyListState()
            // #1931: a newly picked date is brought into view even if the row
            // was scrolled along the people before it was picked.
            LaunchedEffect(filters.dateWindow) {
                if (filters.dateWindow != null) chipRow.scrollToItem(0)
            }
            LazyRow(
                state = chipRow,
                modifier = Modifier.testTag("atlas-search-chip-row"),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // #1919: the picked date sits with the people, one removable chip.
                // #1931: FIRST in the row, so a newly picked date is on screen
                // without scrolling, however long the person chips are.
                filters.dateWindow?.let { window ->
                    item {
                        val label = describeSearchDateWindow(window)
                        InputChip(
                            selected = true,
                            onClick = { onFiltersChange(filters.clearDateFilter()) },
                            label = { Text(label, maxLines = 1) },
                            leadingIcon = {
                                Icon(Icons.Filled.CalendarMonth, null,
                                    Modifier.size(InputChipDefaults.IconSize))
                            },
                            trailingIcon = {
                                Icon(Icons.Filled.Close, "Remove date $label",
                                    Modifier.size(InputChipDefaults.IconSize))
                            },
                            shape = SearchChipShape,
                            modifier = Modifier.testTag("atlas-search-date-chip")
                        )
                    }
                }
                items(pickedGroups.size) { index ->
                    val id = pickedGroups[index]
                    val without = filters.copy(groupIds = filters.groupIds - id)
                    PeopleGroupChip(searchPeople.group(id), searchPeople.labelOf(id), personAvatar,
                        onRemove = { onFiltersChange(without) },
                        onOnly = { person ->
                            val next = without.copy(nativePersonKeys = without.nativePersonKeys + person.key)
                            onFiltersChange(next); submitted(next)
                        })
                }
                items(pickedPeople.size + leftOutPeople.size) { index ->
                    val leftOut = index >= pickedPeople.size
                    val person = if (leftOut) leftOutPeople[index - pickedPeople.size] else pickedPeople[index]
                    LeaveOutChip(person.name, "Person ${person.name}", leftOut,
                        onTurn = { onFiltersChange(filters.turnedPerson(person.key)) },
                        onRemove = { onFiltersChange(filters.withoutPerson(person.key)) },
                        tag = "atlas-search-person-chip", shape = SearchChipShape, widestLabel = WIDEST_CHIP_LABEL,
                        avatar = {
                            Box(Modifier.size(InputChipDefaults.AvatarSize).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center) { personAvatar(person) }
                        })
                }
                items(pickedPlaces.size) { index ->
                    PlaceChip(places.labelOf(pickedPlaces[index])) {
                        onFiltersChange(filters.copy(placeIds = filters.placeIds - pickedPlaces[index]))
                    }
                }
            }
        }
        PlaceNote(places, filters)
        // #1919: two or more people (native chips and reviewed picks alike).
        if (filters.offersPeopleModeSwitch()) {
            SearchPeopleModeSwitch(filters.peopleMode, Modifier.padding(horizontal = 16.dp)) {
                onFiltersChange(filters.withPeopleMode(it))
            }
        }
        // #554: name suggestions, face circle plus name, above everything else.
        val personMatches = remember(namedPeople, filters.nativePersonKeys, filters.excludedNativePersonKeys, filters.text) {
            matchPeopleByName(namedPeople.filter {
                it.key !in filters.nativePersonKeys && it.key !in filters.excludedNativePersonKeys },
                filters.text, limit = 5)
        }
        // #2519: above them the words that mean several of them at once.
        val groupMatches = remember(searchPeople, filters.groupIds, filters.text) {
            searchPeople.suggest(filters.text, filters.groupIds)
        }
        // #2553: below them the places the library has photos of.
        val placeMatches = remember(places, filters.placeIds, filters.text) { places.suggest(filters.text, filters.placeIds) }
        val searchAgain: (SearchHistoryEntry) -> Unit = { entry ->
            val next = replayRecentSearch(filters, entry)
            onFiltersChange(next)
            submitted(next)
        }
        // #182: first of all the earlier searches these letters begin, by the names and places in them
        // too. Not beside a picked person or place: an earlier search brings its own, and would take this one away.
        val earlier = remember(recentSearches, namedPeople, searchPeople, filters.text, picked) {
            if (picked) emptyList() else matchingRecentSearches(recentSearches.orEmpty(), filters.text) { entry ->
                (entry.groupIds.map(searchPeople::labelOf) +
                    namedPeople.filter { it.key in entry.personKeys }.map { it.name } +
                    entry.placeIds.map(places::labelOf) + entry.text).joinToString(" ")
            }
        }
        RecentSearchRows(earlier, searchAgain, Modifier.padding(horizontal = 16.dp),
            labelOf = { recentPillLabel(namedPeople, it, searchPeople) })
        if (personMatches.isNotEmpty() || groupMatches.isNotEmpty() || placeMatches.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().testTag("atlas-search-person-suggestions")) {
                groupMatches.forEach { match ->
                    PeopleGroupRow(match.group, personAvatar) {
                        val next = filters.copy(text = match.remainder, groupIds = filters.groupIds + match.group.id)
                        onFiltersChange(next)
                        submitted(next)
                    }
                }
                personMatches.forEach { match ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                val next = filters.copy(text = match.remainder,
                                    nativePersonKeys = filters.nativePersonKeys + match.person.key)
                                onFiltersChange(next)
                                submitted(next)
                            }
                            // #134: 56 dp row (not 56 + padding), 16 dp screen inset.
                            .heightIn(min = 56.dp).padding(horizontal = 16.dp)
                            .testTag("atlas-search-person-suggestion"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(Modifier.size(40.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center) { personAvatar(match.person) }
                        Text(match.person.name, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                placeMatches.forEach { match ->
                    PlaceRow(match.place) {
                        val next = filters.copy(text = match.remainder, placeIds = filters.placeIds + match.place.id)
                        onFiltersChange(next)
                        submitted(next)
                    }
                }
            }
        }
        // #182: nor beside a date, where they stood between a month you tapped and its photos.
        val offersRecents = filters.text.isBlank() && !picked && filters.dateWindow == null
        if (recentSearches != null) {
            if (offersRecents) RecentSearchPills(
                entries = recentSearches,
                labelOf = { entry -> recentPillLabel(namedPeople, entry, searchPeople) },
                onPick = searchAgain,
                onRemove = onRemoveRecent,
                onClear = onClearHistory
            )
        } else if (offersRecents && currentRecents.terms.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                SearchSectionHeader("Recent searches")
                TextButton(onClick = onClearHistory) { Text("Clear") }
            }
            // #134: compact pills that wrap (200% font keeps every chip whole).
            SearchChipFlow {
                // Query text is potentially a private Person name. Never put it in
                // a saveable key or Android saved-state Bundle: no keys here.
                currentRecents.terms.take(10).forEach { term ->
                    AssistChip(onClick = {
                        // A recent "Susanne 2019" comes back as her chip plus "2019".
                        val exact = exactPersonInQuery(namedPeople, term)
                        onFiltersChange(if (exact != null) filters.copy(text = exact.remainder,
                            nativePersonKeys = setOf(exact.person.key))
                            else filters.copy(text = term, nativePersonKeys = emptySet()))
                        onSubmittedQuery(term)
                    }, label = { Text(term, maxLines = 1) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-recent"))
                }
            }
        }
        // SEARCH-START: at-rest destinations appear even when history is disabled.
        if (filters == LocalSearchFacets()) {
            val eligiblePeople = remember(namedPeople, personPhotoCounts) {
                rankSearchStartPeople(namedPeople, personPhotoCounts)
            }
            if (eligiblePeople.isNotEmpty()) {
                SearchSectionHeader("People")
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.testTag("atlas-search-start-people")) {
                    items(eligiblePeople) { person ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                val next = filters.copy(nativePersonKeys = setOf(person.key))
                                onFiltersChange(next); submitted(next)
                            }.testTag("atlas-search-start-person")) {
                            Box(Modifier.size(56.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center) { personAvatar(person) }
                            Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (onAllPeople != null) item {
                        TextButton(onClick = { onAllPeople?.invoke() },
                            modifier = Modifier.testTag("atlas-search-start-all-people")) {
                            Text("All people")
                        }
                    }
                }
            }
            // #2519: signature idea 4, "Your groups": the associations in use, the largest first.
            if (searchPeople.associations.isNotEmpty()) {
                SearchSectionHeader("Your groups")
                SearchChipFlow {
                    searchPeople.associations.take(MAX_GROUPS_AT_START).forEach { group ->
                        AssistChip(onClick = {
                            val next = filters.copy(groupIds = setOf(group.id))
                            onFiltersChange(next); submitted(next)
                        }, label = { Text(group.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = SearchChipShape,
                            modifier = Modifier.semantics { contentDescription = "${group.title}, ${group.count}" }
                                .testTag("atlas-search-start-group"))
                    }
                }
            }
            PlacesAtStart(places) { place ->
                val next = filters.copy(placeIds = setOf(place.id))
                onFiltersChange(next); submitted(next)
            }
            if (quickMedia.isNotEmpty()) {
                SearchSectionHeader("Shortcuts")
                SearchChipFlow {
                    SearchStartChoice.entries.filter { it in quickMedia }.forEach { choice ->
                        AssistChip(onClick = {
                            val next = when (choice) {
                                SearchStartChoice.VIDEOS -> filters.copy(kind = SearchMediaKind.VIDEOS)
                                SearchStartChoice.FAVOURITES -> filters.withFavourites(true)
                                SearchStartChoice.SCREENSHOTS -> filters.copy(quickFacet = SearchQuickFacet.SCREENSHOTS)
                                SearchStartChoice.THIS_MONTH_EARLIER_YEARS -> filters.copy(quickFacet = SearchQuickFacet.THIS_MONTH_EARLIER_YEARS)
                                SearchStartChoice.LARGEST_FILES -> filters.copy(quickFacet = SearchQuickFacet.LARGEST_FILES)
                            }
                            onFiltersChange(next); submitted(next)
                        }, label = { Text(choice.label) },
                            shape = SearchChipShape,
                            modifier = Modifier.testTag("atlas-search-start-${choice.name}"))
                    }
                }
            }
        }
        if (filters.quickFacet != null && filters.quickFacet != SearchQuickFacet.FAVOURITES) {
            FilterChip(selected = true,
                onClick = { onFiltersChange(filters.copy(quickFacet = null)) },
                label = { Text(filters.quickFacet.name.replace('_', ' ').lowercase()
                    .replaceFirstChar { it.titlecase() } + " ×") },
                shape = SearchChipShape,
                modifier = Modifier.padding(horizontal = 16.dp)
                    .testTag("atlas-search-quick-facet-remove"))
        }
        if (filters.text.length > MAX_SEARCH_QUERY_CHARS ||
            filters.text.trim().split(Regex("\\s+"))
                .count { it.isNotEmpty() } > MAX_SEARCH_QUERY_TERMS
        ) {
            Text(
                "Search is limited to $MAX_SEARCH_QUERY_CHARS characters and " +
                    "$MAX_SEARCH_QUERY_TERMS words. Shorten the query to see matches.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp)
                    .testTag("atlas-search-query-limit")
            )
        }
        // Build this immutable index once per authorized summary publication.
        // While it builds, display no private suggestions; never search the
        // entire catalog on the Compose thread after each typed character.
        val suggestionKey = CatalogSourceKey(suggestionSources)
        val publicationKey = remember(currentPermissionEpoch, suggestionKey) {
            currentPermissionEpoch to suggestionKey
        }
        val indexState by androidx.compose.runtime.produceState(
            initialValue = Pair<Any?, IndexedSearchSuggestions?>(null, null),
            key1 = publicationKey
        ) {
            value = Pair(null, null)
            if (!currentPermissionEpoch.isNullOrBlank()) {
                val index = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    IndexedSearchSuggestions(suggestionSources)
                }
                value = Pair(publicationKey, index)
            }
        }
        val indexedSuggestions = if (indexState.first == publicationKey)
            indexState.second else null
        // Using produceState for matching as well keeps posting scans and sort
        // off Compose's frame. A changed query starts with an empty value,
        // rather than briefly showing the previous query's private names.
        val typedSuggestions = filters.text
        val suggestionState by androidx.compose.runtime.produceState(
            initialValue = Triple<Any?, String, List<SearchSuggestion>>(null, "", emptyList()),
            key1 = publicationKey, key2 = indexedSuggestions,
            key3 = typedSuggestions
        ) {
            value = Triple(null, "", emptyList())
            val index = indexedSuggestions
            if (index != null && !currentPermissionEpoch.isNullOrBlank()) {
                // A short debounce prevents stale work while typing rapidly.
                kotlinx.coroutines.delay(20)
                val matches = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    index.search(typedSuggestions)
                }
                value = Triple(publicationKey, typedSuggestions, matches)
            }
        }
        // The completed worker answer is fenced to both the query and the
        // publication/grant identity, including on the first recomposition.
        // #2266: a handful is matched at once, and the app never hands over more than ten. A page that comes
        // back from the folder picker, or that reads a changed library, has its suggestions in the very same
        // frame; the results under them jumped up and down with every favourite.
        val few = remember(publicationKey, typedSuggestions) {
            if (suggestionSources.size > FEW_SUGGESTION_SOURCES) null
            else IndexedSearchSuggestions(suggestionSources).search(typedSuggestions)
        }
        val suggestions = when {
            currentPermissionEpoch.isNullOrBlank() -> emptyList()
            few != null -> few
            suggestionState.first == publicationKey && suggestionState.second == typedSuggestions &&
                indexedSuggestions != null -> suggestionState.third
            else -> emptyList()
        }
        // #644: at rest, Search by face and Find similar are Search suggestions
        // (Samsung's place for them), not a row of extra chrome above results.
        val atRest = filters == LocalSearchFacets() && personMatches.isEmpty() && groupMatches.isEmpty() && placeMatches.isEmpty()
        val showFace = atRest && onSearchByFace != null
        val showSimilar = atRest && onFindSimilar != null
        // #1919: the same date parser as every scoped bar; one Date suggestion.
        val datePhrase = remember(filters.text, filters.dateWindow, dateNowMillis / 60_000L) {
            scopedDateSuggestion(filters, filters.text, dateNowMillis)
        }
        if (suggestions.isNotEmpty() || showFace || showSimilar || datePhrase != null) {
            SearchSectionHeader("Suggestions")
            SearchChipFlow {
                if (datePhrase != null) {
                    AssistChip(
                        onClick = { onFiltersChange(filters.withDatePhrase(datePhrase)
                            .copy(text = datePhrase.remainder)) },
                        label = { Text(datePhrase.label, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Filled.CalendarMonth, null) },
                        shape = SearchChipShape,
                        modifier = Modifier.semantics {
                            contentDescription = "Date ${datePhrase.label}, add as filter"
                        }.testTag("atlas-search-date-suggestion"))
                }
                // Stateless chips without keys: a SearchSuggestionSource key is
                // not Bundle-saveable and could write private album paths into
                // saved state.
                if (showFace) {
                    AssistChip(
                        onClick = { onSearchByFace?.invoke() },
                        label = { Text("Search by face") },
                        leadingIcon = { Icon(Icons.Filled.Face, null) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-by-face"))
                }
                if (showSimilar) {
                    AssistChip(
                        onClick = { onFindSimilar?.invoke() },
                        label = { Text("Find similar") },
                        leadingIcon = { Icon(Icons.Filled.ImageSearch, null) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-find-similar"))
                }
                suggestions.forEach { suggestion ->
                    val source = suggestion.source
                    AssistChip(
                        onClick = {
                            if (source.kind == SearchSuggestionKind.CONFIRMED_PERSON) {
                                onFiltersChange(filters.copy(
                                    confirmedPersonIds = filters.confirmedPersonIds +
                                        requireNotNull(source.personId),
                                    onlyTheseIndexedFaces = false))
                            } else {
                                val path = requireNotNull(source.albumRelativePath)
                                val volume = source.albumVolume
                                if (onOpenAlbumSuggestion != null) {
                                    onOpenAlbumSuggestion.invoke(path, volume)
                                } else if (volume != null) {
                                    onFiltersChange(filters.copy(albumLocations =
                                        filters.albumLocations + SearchAlbumLocation(volume, path)))
                                } else {
                                    // Explicitly all provider volumes, never a claimed
                                    // uniquely identified album from one particular mount.
                                    onFiltersChange(filters.copy(albumPaths = filters.albumPaths + path))
                                }
                            }
                        },
                        label = { Text(source.title, maxLines = 1) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-suggestion")
                    )
                }
            }
        }
        // #182: the months and one file name of this library, as the search inside a page offers them (#2364).
        val monthsAndNames = rememberSearchTabMonthsAndNames(photos, currentPermissionEpoch, filters.text, datePhrase?.window)
            .filter { it.source.dateWindow == null ||
                filters.dateWindow == null && it.source.dateWindow != datePhrase?.window }
        if (monthsAndNames.isNotEmpty()) {
            // Counted over the whole library, so beside another filter the number would promise too much.
            val countHolds = filters.copy(text = "") == LocalSearchFacets()
            val locale = LocalConfiguration.current.locales[0]
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                monthsAndNames.forEach { suggestion ->
                    val title = suggestion.source.title
                    if (suggestion.source.kind == SearchSuggestionKind.DATE) {
                        val detail = suggestion.inside?.takeIf { countHolds }
                            ?.let { "Date, ${suggestionCount(it, locale)}" } ?: "Date"
                        SearchOfferRow(Icons.Filled.CalendarMonth, title, detail,
                            "Date $title, add as filter", "atlas-search-month-row", state = detail) {
                            onFiltersChange(filters.withSuggestion(suggestion.source).copy(text = ""))
                        }
                    } else SearchOfferRow(null, title, "File name",
                        "File name $title, search for this", "atlas-search-name-row") {
                        onFiltersChange(filters.copy(text = boundSearchQueryInput(title)))
                    }
                }
            }
        }
        if (hasResults || filters.kind != SearchMediaKind.ALL || filters.favouritesOn) LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // FAV-1 (#1189): combines with the type and every other filter.
            if (filters.offersFavourites(quickMedia)) item { FavouritesFilterChip(filters, onFiltersChange) }
            items(SearchMediaKind.entries) { kind ->
                FilterChip(
                    selected = filters.kind == kind,
                    onClick = { onFiltersChange(filters.copy(kind = kind)) },
                    label = { Text(when (kind) {
                        SearchMediaKind.ALL -> "All"
                        SearchMediaKind.PHOTOS -> "Photos"
                        SearchMediaKind.VIDEOS -> "Videos"
                    }) },
                    shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-kind-${kind.name}")
                )
            }
        }
        if (extraFilters || filters.hasActiveFilterFacets() || filters.dateWindow != null || filters.confirmedPersonIds.isNotEmpty()) {
        val dateOptions = localSearchDateOptions(dateNowMillis)
        if (dateOptions.size > 1) {
            Text(
                "Photos and videos with unknown dates are left out when you filter by date.",
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(dateOptions) { option ->
                    FilterChip(
                        selected = filters.dateWindow == option.window,
                        onClick = {
                            onFiltersChange(filters.copy(dateWindow = option.window))
                        },
                        label = { Text(option.label, maxLines = 1) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-date-${option.choice.name}")
                    )
                }
            }
        }
        if (filters.dateWindow != null) {
            // The saved interval remains absolute across a New Year, even if
            // none of today's year chips match it. Never render an apparently
            // unfiltered state without offering a way to clear that interval.
            if (dateOptions.none { it.window == filters.dateWindow }) {
                Text(
                    "Date, ${describeSearchDateWindow(filters.dateWindow)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                        .testTag("atlas-search-date-historical")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = { onFiltersChange(filters.clearDateFilter()) },
                    modifier = Modifier.testTag("atlas-search-date-clear")
                ) { Text("Clear date") }
            }
        }
        if (filters.hasActiveFilterFacets()) {
            // #1788 review: a FlowRow, so at 200% text "Clear filters" moves to its own line
            // instead of being squeezed beside "Save as living album" one letter per line.
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.Center
            ) {
                if (onSaveAsLivingAlbum != null) SaveAsLivingAlbumButton(onSaveAsLivingAlbum)
                TextButton(
                    onClick = { onFiltersChange(filters.clearFiltersKeepingQuery()) },
                    modifier = Modifier.testTag("atlas-search-clear-filters")
                ) { Text("Clear filters (keep search words)") }
            }
        }
        val chosenAlbums = filters.albumPaths.isNotEmpty() || filters.albumLocations.isNotEmpty()
        if (chosenAlbums || filters.excludedAlbumLocations.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                // The label takes what the button leaves, so at 200% "Clear albums" keeps its words.
                Text(if (filters.excludedAlbumLocations.isEmpty()) "Selected albums, any of them" else "Albums", style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    onFiltersChange(filters.copy(albumPaths = emptySet(),
                        albumLocations = emptySet(), excludedAlbumLocations = emptySet()))
                }, modifier = Modifier.testTag("atlas-search-albums-clear")) { Text("Clear albums") }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // #578: named as on every page, and turned there too.
                items(scopedFacetChips(LocalSearchFacets(albumLocations = filters.albumLocations,
                    excludedAlbumLocations = filters.excludedAlbumLocations), emptyList())) { chip ->
                    LeaveOutChip(chip.label, "Album ${chip.spoken}", chip.leftOut,
                        onTurn = { onFiltersChange(requireNotNull(chip.turn)(filters)) },
                        onRemove = { onFiltersChange(chip.remove(filters)) },
                        tag = "atlas-search-album-facet", shape = SearchChipShape, widestLabel = WIDEST_CHIP_LABEL)
                }
                items(filters.albumPaths.sorted()) { path ->
                    FilterChip(
                        selected = true,
                        onClick = {
                            onFiltersChange(filters.copy(albumPaths = filters.albumPaths - path))
                        },
                        label = { Text(
                            "${path.trimEnd('/').substringAfterLast('/').ifEmpty { "Not in a folder" }}, on all storage",
                            maxLines = 1) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-album-facet")
                    )
                }
            }
        }
        if (people.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (filters.peopleMode == SearchPeopleMode.EITHER) "People, any of them"
                    else "People together, all of them", style = MaterialTheme.typography.labelMedium)
                if (filters.confirmedPersonIds.isNotEmpty()) {
                    TextButton(onClick = {
                        onFiltersChange(filters.copy(confirmedPersonIds = emptySet(),
                            onlyTheseIndexedFaces = false))
                    }) { Text("Clear people") }
                }
            }
            OutlinedTextField(
                value = personQuery,
                onValueChange = { personQuery = boundSearchQueryInput(it) },
                label = { Text("Find a person to combine") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .testTag("atlas-search-people-picker")
            )
            // Use the SAME accent/term admission as Search. A 161-char paste
            // leaves the overflow sentinel; no truncated restrictive suffix
            // can broaden the visible picker. All selected IDs remain visible.
            if (admittedSearchQueryWordsOrNull(personQuery) == null) {
                Text(
                    "Use searchable name text (up to 160 characters and 12 words).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                        .testTag("atlas-people-picker-limit")
                )
            }
            val visiblePeople = remember(
                CatalogSourceKey(people), filters.confirmedPersonIds, personQuery
            ) {
                selectReviewedPeopleForPicker(
                    people, filters.confirmedPersonIds, personQuery
                )
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visiblePeople, key = { it.id }) { person ->
                    val selected = person.id in filters.confirmedPersonIds
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val selectedIds = if (selected)
                                filters.confirmedPersonIds - person.id
                            else filters.confirmedPersonIds + person.id
                            onFiltersChange(filters.copy(confirmedPersonIds = selectedIds,
                                onlyTheseIndexedFaces = false))
                        },
                        label = { Text(person.name, maxLines = 1) },
                        shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-person-facet-${person.id}")
                    )
                }
            }
        }
        if (filters.confirmedPersonIds.isNotEmpty() &&
            (filters.peopleMode == SearchPeopleMode.TOGETHER || filters.onlyTheseIndexedFaces)) {
            Column(Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FilterChip(
                    selected = filters.onlyTheseIndexedFaces && onlyTheseFacesAvailable,
                    enabled = onlyTheseFacesAvailable,
                    onClick = { onFiltersChange(filters.copy(
                        onlyTheseIndexedFaces = !filters.onlyTheseIndexedFaces)) },
                    label = { Text("Only these detected faces") },
                    shape = SearchChipShape,
                        modifier = Modifier.testTag("atlas-search-indexed-faces")
                )
                Text(
                    if (onlyTheseFacesAvailable)
                        "Uses the number of faces found in each photo. Some faces may have been missed."
                    else "Available when face counts for your photos are ready.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (filters.onlyTheseIndexedFaces && !onlyTheseFacesAvailable) {
                    Text(
                        "Your photos or Atlas's access to them changed, so this filter can no longer be checked. It stays on until you remove it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("atlas-search-stale-face-filter")
                    )
                    TextButton(
                        onClick = {
                            onFiltersChange(filters.copy(onlyTheseIndexedFaces = false))
                        }
                    ) { Text("Remove unavailable filter") }
                }
            }
        }
        }
    }
}

/**
 * #554: what a person search reads like as a recent search, e.g.
 * "Susanne 2019": picked names in pick order of [people], then the words.
 */
internal fun personSearchLabel(
    people: List<SearchPerson>, filters: LocalSearchFacets, groups: SearchPeople = SearchPeople.None
): String = searchHistoryDisplay(
    filters.groupIds.map(groups::labelOf) + people.filter { it.key in filters.nativePersonKeys }.map { it.name },
    filters.text, if (filters.nativePersonKeys.size + filters.groupIds.size >= 2) filters.peopleMode else SearchPeopleMode.TOGETHER,
    filters.placeIds.map(groups.places::labelOf))

/**
 * #1931: "Mila Daan 2019" for Together, "Mila or Daan 2019" for Either, so a
 * recent pill says which of the two it replays.
 */
internal fun searchHistoryDisplay(
    names: List<String>, text: String, mode: SearchPeopleMode, places: List<String> = emptyList()
): String {
    val people = names.filter { it.isNotBlank() }
        .joinToString(if (mode == SearchPeopleMode.EITHER && names.size >= 2) " or " else " ")
    // "Family in Paris", and "Paris" alone.
    val where = places.joinToString(" or ").let { if (people.isEmpty() || it.isEmpty()) it else "in $it" }
    return listOf(people, where, text.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}

/**
 * #1931: a one-line recent pill for two or more people names each by their
 * first name ("Mila or Daan beach"), so the Together/Either word stays in view
 * even when full names are long. One person keeps the full name.
 */
internal fun recentPillLabel(
    people: List<SearchPerson>, entry: SearchHistoryEntry, groups: SearchPeople = SearchPeople.None
): String {
    val names = people.filter { it.key in entry.personKeys }.map { it.name }
    val shown = entry.groupIds.map(groups::labelOf) +
        if (names.size + entry.groupIds.size >= 2) names.map { it.trim().substringBefore(' ') } else names
    return searchHistoryDisplay(shown, entry.text, entry.effectivePeopleMode, entry.placeIds.map(groups.places::labelOf))
}

/**
 * #1931: a recent search comes back exactly as it ran: its words, its people
 * and their Together/Either. Every other facet keeps the caller's state, as before.
 */
internal fun replayRecentSearch(filters: LocalSearchFacets, entry: SearchHistoryEntry): LocalSearchFacets =
    filters.copy(text = entry.text, nativePersonKeys = entry.personKeys.toSet(), groupIds = entry.groupIds.toSet(),
        placeIds = entry.placeIds.toSet(),
        peopleMode = entry.effectivePeopleMode).normalizedPeopleMode()

/** #134: Samsung-style pill. Chips stay M3's 32 dp; M3 adds the 48 dp touch area. */
internal val SearchChipShape: Shape = CircleShape

/** #134: section header: titleSmall, sentence case, 16 dp start inset. */
@Composable
internal fun SearchSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(start = 16.dp, end = 16.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** #134: chips wrap with an 8 dp gap inside the 16 dp screen inset. */
@Composable
private fun SearchChipFlow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

/**
 * ORG-LIVE slice 3 (#1788): the one "Save as living album" action of a search
 * with chips, in Search and in the scoped search bars. Quiet text action (the
 * Search page keeps its own primary), 48 dp target.
 */
@Composable
internal fun SaveAsLivingAlbumButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics {
            contentDescription = "Save as living album: an album that fills itself from these chips"
        }.testTag("atlas-search-save-living")) {
        Icon(Icons.Outlined.Autorenew, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Save as living album", maxLines = 1)
    }
}
