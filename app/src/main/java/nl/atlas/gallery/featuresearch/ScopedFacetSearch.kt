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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featurealbums.albumStorageCaption
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featurepeopleui.peopleMediaCountLabel
import java.text.NumberFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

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
    cancellationCheckpoint: () -> Unit = {},
    own: ScopedOwn = ScopedOwn(),
    /** Filled with the paths two photos of the screen claim; they attribute to nobody. */
    ambiguousPaths: MutableSet<String> = HashSet(),
    /** What the chosen chips leave: an album or person without a photo there is not offered. */
    left: ScopedLeft = ScopedLeft(screen, screen)
): List<SearchSuggestionSource> {
    val out = ArrayList<SearchSuggestionSource>()
    val seenAlbums = HashSet<Pair<String, String>>()
    // Person suggestions use EXACTLY the matcher's attribution rule: only a
    // primary-volume image row may carry a reviewed path, and a path claimed by
    // two different URIs is ambiguous and attributes to nobody. Otherwise a
    // suggestion could be offered whose chip then deterministically matches nothing.
    // The matcher proves a path on the whole screen, so that is where it is proven here too.
    val firstUriByPath = HashMap<String, String>()
    screen.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val path = item.absolutePath
        if (mayAttributeReviewedPerson(item.uri, item.isVideo, item.volumeName, path)) {
            val earlier = firstUriByPath.putIfAbsent(path, item.uri)
            if (earlier != null && earlier != item.uri) ambiguousPaths.add(path)
        }
    }
    val leftPaths: Set<String> = if (left.forPeople === screen) firstUriByPath.keys else HashSet<String>().apply {
        left.forPeople.forEachIndexed { index, item ->
            if ((index and 511) == 0) cancellationCheckpoint()
            val path = item.absolutePath
            if (mayAttributeReviewedPerson(item.uri, item.isVideo, item.volumeName, path)) add(path)
        }
    }
    left.forAlbums.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val key = item.volumeName to item.relativePath
        if (item.volumeName.isBlank() || item.relativePath.isBlank() || !seenAlbums.add(key)) return@forEachIndexed
        if (chosen.albumLocations.any { it.volumeName == key.first && it.relativePath == key.second }) return@forEachIndexed
        if (chosen.excludedAlbumLocations.any { it.volumeName == key.first && it.relativePath == key.second }) return@forEachIndexed
        if (own.isAlbum(item)) return@forEachIndexed
        out.add(SearchSuggestionSource(
            kind = SearchSuggestionKind.ALBUM,
            title = albumDisplayName(item.relativePath),
            albumRelativePath = item.relativePath,
            albumVolume = item.volumeName))
    }
    people.forEachIndexed { index, person ->
        if ((index and 31) == 0) cancellationCheckpoint()
        if (person.name.isBlank() || person.id in chosen.confirmedPersonIds ||
            person.id == own.personId) return@forEachIndexed
        if (person.imagePaths.any { it in leftPaths && it !in ambiguousPaths }) {
            out.add(SearchSuggestionSource(
                kind = SearchSuggestionKind.CONFIRMED_PERSON,
                title = person.name, personId = person.id))
        }
    }
    cancellationCheckpoint()
    return out
}

/**
 * #1920: what the page itself already is: a folder page's own folder, an
 * imported person's page's own person. Neither can narrow the page, so neither
 * is offered on it.
 */
internal data class ScopedOwn(val album: SearchAlbumLocation? = null, val personId: Long? = null) {
    fun isAlbum(item: MediaRecord): Boolean = album != null &&
        item.relativePath == album.relativePath && item.volumeName == album.volumeName
}

/** #1920: what the chosen chips leave of a screen. The number on a suggestion is counted there. */
internal class ScopedLeft(
    /** Without the album chips: one more album adds its photos to theirs. */
    val forAlbums: List<MediaRecord>,
    /** With every chip; without the people under Either, where one more person adds theirs. */
    val forPeople: List<MediaRecord>,
    /** #2364: with every chip: the photos on the page now. */
    val shown: List<MediaRecord> = forPeople
)

/** [chosenUris] are the photos of the chosen people named in Atlas. The shared matcher decides, on a worker thread. */
internal fun scopedLeft(
    screen: List<MediaRecord>,
    people: List<PersonEntry>,
    chosen: LocalSearchFacets,
    chosenUris: Map<String, Set<String>> = emptyMap(),
    cancellationCheckpoint: () -> Unit = {}
): ScopedLeft {
    fun left(chips: LocalSearchFacets) = scopedMediaMatches(screen, screen, people, "",
        cancellationCheckpoint = cancellationCheckpoint, facets = chips, nativePersonUris = chosenUris)
    val forAlbums = left(chosen.copy(albumLocations = emptySet()))
    val shown = if (chosen.albumLocations.isEmpty()) forAlbums else left(chosen)
    return ScopedLeft(forAlbums, if (chosen.normalizedPeopleMode().peopleMode != SearchPeopleMode.EITHER) shown
        else left(chosen.copy(confirmedPersonIds = emptySet(), nativePersonKeys = emptySet(), groupIds = emptySet(),
            peopleMode = SearchPeopleMode.TOGETHER)), shown)
}

/** What a list of people named in Atlas says about somebody who is not in it. */
internal enum class NamedRoster {
    /** Everybody named now: whoever is missing was merged, forgotten or is no longer visible. */
    COMPLETE,
    /** People is off: nobody has a name here now, and that says nothing about who was merged or forgotten. */
    OFF,
    /** The names cannot be read yet; that is not "nobody". */
    PENDING,
    /** People cannot say, and will not by itself (a stopped scan). */
    UNREADABLE
}

/**
 * #1920: people the user named in Atlas itself, next to the imported ones.
 * [photoUris] is a store read under the current grant (null: not readable now);
 * it blocks and is only called on an IO worker, for people whose name matches.
 * [awaitPhotoUris] waits until it can be read; null when People was turned off.
 */
internal class ScopedNamedPeople(
    val named: List<SearchPerson>,
    val photoUris: (String) -> Set<String>?,
    val awaitPhotoUris: suspend (String) -> Set<String>? = { photoUris(it) },
    val roster: NamedRoster = NamedRoster.COMPLETE,
    /** #2519: what first names, roles and associations mean among [named]. */
    val groups: SearchPeople = SearchPeople(named),
    who: Any? = null
) {
    /** The same object as long as only the places in [groups] differ: these are still the same people. */
    val who: Any = who ?: this

    /**
     * The photos of everybody [facets] chose, and of each chosen group under its id. It waits as
     * [awaitPhotoUris] does; People turned off, or a group of nobody, has no photos here.
     */
    suspend fun awaitPhotos(facets: LocalSearchFacets): Map<String, Set<String>> {
        // Another list of people comes with the roles and associations once they are read.
        if (!groups.knows(facets)) awaitCancellation()
        // Somebody left out (#578) has no entry then: without knowing their photos none may be shown.
        val photos = HashMap<String, Set<String>>()
        groups.needed(facets).forEach { key ->
            val theirs = awaitPhotoUris(key)
            if (theirs != null || key !in facets.excludedNativePersonKeys) photos[key] = theirs.orEmpty()
        }
        return groups.withPlacePhotos(
            facets.groupIds.associateWith { emptySet<String>() } + groups.withGroupPhotos(photos, facets.groupIds), facets)
    }

    /** Named people the typed words match, a name that starts with them first. */
    fun matching(typed: String, chosen: LocalSearchFacets, limit: Int = Int.MAX_VALUE): List<SearchPerson> {
        val words = admittedSearchQueryWordsOrNull(typed)?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val query = plainSearchText(typed)
        return named.asSequence().filter { it.key !in chosen.nativePersonKeys && it.key !in chosen.excludedNativePersonKeys }
            .map { it to plainSearchText(it.name) }
            .filter { (_, name) -> words.all(name::contains) }
            .sortedWith(compareBy<Pair<SearchPerson, String>> { !it.second.startsWith(query) }
                .thenBy { it.second }.thenBy { it.first.key })
            .take(limit).map { it.first }.toList()
    }

    companion object { val None = ScopedNamedPeople(emptyList(), { null }) }
}

/**
 * Typed words -> at most [limit] suggestions drawn from this screen's own
 * content, each with what its chip will show next to the chosen ones; one that
 * would show nothing is not offered. [named] are the people named in Atlas
 * whose name matches, with their photos under the current grant.
 */
internal fun scopedFacetSuggestions(
    screen: List<MediaRecord>,
    people: List<PersonEntry>,
    chosen: LocalSearchFacets,
    typed: String,
    limit: Int = MAX_SCOPED_SUGGESTIONS,
    cancellationCheckpoint: () -> Unit = {},
    named: List<Pair<SearchPerson, Set<String>>> = emptyList(),
    own: ScopedOwn = ScopedOwn(),
    /** What the chosen chips leave; a chosen person named in Atlas needs their photos for it. */
    left: ScopedLeft = scopedLeft(screen, people, chosen, cancellationCheckpoint = cancellationCheckpoint)
): List<SearchSuggestion> {
    if (typed.isBlank()) return emptyList()
    val ambiguousPaths = HashSet<String>()
    val sources = scopedFacetSuggestionSources(screen, people, chosen, cancellationCheckpoint, own,
        ambiguousPaths, left)
    // Every match is counted, not only the best few: a named person without a
    // photo here must not take the place of a suggestion that has one.
    val planned = planLocalSearchSuggestions(sources + named.map { (person, _) ->
        SearchSuggestionSource(SearchSuggestionKind.CONFIRMED_PERSON, person.name, personKey = person.key)
    }, typed, (limit + named.size).coerceAtMost(40))
    val inside = countInside(left, people, planned.map { it.source },
        named.associate { (person, uris) -> person.key to uris }, ambiguousPaths, cancellationCheckpoint)
    return planned.mapIndexedNotNull { index, suggestion ->
        inside[index]?.let { suggestion.copy(inside = it) }
    }.take(limit)
}

/** One pass over what is [left]: photos, videos and the first picture of each source; null for none at all. */
private fun countInside(
    left: ScopedLeft,
    people: List<PersonEntry>,
    sources: List<SearchSuggestionSource>,
    namedUris: Map<String, Set<String>>,
    ambiguousPaths: Set<String>,
    cancellationCheckpoint: () -> Unit
): List<SuggestionInside?> {
    if (sources.isEmpty()) return emptyList()
    val photos = IntArray(sources.size)
    val videos = IntArray(sources.size)
    val cover = arrayOfNulls<MediaRecord>(sources.size)
    val byAlbum = HashMap<Pair<String?, String>, Int>()
    val paths = ArrayList<Pair<Int, Set<String>>>()
    val uris = ArrayList<Pair<Int, Set<String>>>()
    val peopleById = people.associateBy { it.id }
    sources.forEachIndexed { index, source ->
        when {
            source.albumRelativePath != null -> byAlbum[source.albumVolume to source.albumRelativePath] = index
            source.personId != null -> peopleById[source.personId]?.let { paths.add(index to it.imagePaths) }
            else -> namedUris[source.personKey]?.let { uris.add(index to it) }
        }
    }
    fun count(index: Int, item: MediaRecord) {
        if (item.isVideo) videos[index]++ else photos[index]++
        if (cover[index] == null) cover[index] = item
    }
    if (byAlbum.isNotEmpty()) left.forAlbums.forEachIndexed { row, item ->
        if ((row and 511) == 0) cancellationCheckpoint()
        byAlbum[item.volumeName to item.relativePath]?.let { count(it, item) }
    }
    if (paths.isNotEmpty() || uris.isNotEmpty()) left.forPeople.forEachIndexed { row, item ->
        if ((row and 511) == 0) cancellationCheckpoint()
        if (paths.isNotEmpty()) {
            val path = item.absolutePath
            // The matcher's own attribution, so the count is what the chip will show.
            if (path !in ambiguousPaths && paths.any { path in it.second } &&
                mayAttributeReviewedPerson(item.uri, item.isVideo, item.volumeName, path))
                paths.forEach { (index, owned) -> if (path in owned) count(index, item) }
        }
        if (uris.isNotEmpty()) {
            val uri = item.uri
            uris.forEach { (index, owned) -> if (uri in owned) count(index, item) }
        }
    }
    return sources.indices.map { index ->
        if (cover[index] == null) null
        else SuggestionInside(photos[index], videos[index], cover = cover[index])
    }
}

/**
 * Pick a suggestion: the chip is added and the words that produced it are
 * consumed by the caller (it clears the typed text). Different people AND
 * together by default (FIND-COMBO amendment: Mila + Daan = photos with both).
 */
internal fun LocalSearchFacets.withSuggestion(source: SearchSuggestionSource): LocalSearchFacets =
    when (source.kind) {
        SearchSuggestionKind.ALBUM -> copy(albumLocations = albumLocations +
            SearchAlbumLocation(source.albumVolume!!, source.albumRelativePath!!)).chosenNotLeftOut()
        SearchSuggestionKind.CONFIRMED_PERSON ->
            if (source.personKey != null) copy(nativePersonKeys = nativePersonKeys + source.personKey).chosenNotLeftOut()
            else copy(confirmedPersonIds = confirmedPersonIds + source.personId!!)
        SearchSuggestionKind.DATE -> copy(dateWindow = source.dateWindow)
        SearchSuggestionKind.PEOPLE_GROUP -> copy(groupIds = groupIds + source.groupId!!)
        SearchSuggestionKind.PLACE -> copy(placeIds = placeIds + source.placeId!!)
        // A file name is text for the field, never a chip.
        SearchSuggestionKind.FILE_NAME -> this
    }

/** The most months and years, and the most file names, under a screen's search field. */
internal const val MAX_SCOPED_DATES = 2
internal const val MAX_SCOPED_FILE_NAMES = 1

/**
 * #2364 (FIND-3B2): the months, years and beginnings of file names among [shown], the photos the page
 * shows with its present chips. They are read here once, on a worker thread, and then asked letter by
 * letter; nothing outside [shown] can be offered and nothing is stored.
 */
internal class ScopedMonthsAndNames(
    shown: List<MediaRecord>,
    /** False beside a date chip: a page has one date. */
    offersDates: Boolean = true,
    private val timeZone: TimeZone = TimeZone.getDefault(),
    cancellationCheckpoint: () -> Unit = {}
) {
    /** Photos and videos of each month and year. */
    private val inside = HashMap<AutocompleteIdentity.Date, SuggestionInside>()
    private val years: AutocompleteCandidateIndex
    private val months: AutocompleteCandidateIndex
    private val names: AutocompleteCandidateIndex

    init {
        val page = autocompleteSources(shown, timeZone, cancellationCheckpoint)
        val dates = if (offersDates) page.dates else emptyList()
        val videos = if (dates.isEmpty()) emptyMap()
            else autocompleteSources(shown.filter { it.isVideo }, timeZone, cancellationCheckpoint).dates
                .associate { (it.year to it.month) to it.mediaCount }
        dates.forEach { date ->
            val clips = videos[date.year to date.month] ?: 0
            for (month in listOf(date.month, null)) inside.merge(AutocompleteIdentity.Date(date.year, month),
                SuggestionInside(date.mediaCount - clips, clips)) { a, b ->
                SuggestionInside(a.photos + b.photos, a.videos + b.videos)
            }
        }
        years = index(dates = dates.distinctBy { it.year }.map { it.copy(month = null) })
        months = index(dates = dates)
        names = index(names = page.filePrefixes)
        cancellationCheckpoint()
    }

    private fun index(dates: List<AutocompleteDate> = emptyList(), names: List<String> = emptyList()) =
        AutocompleteCandidateIndex(SearchHistoryScope.ALBUM, dates = dates, filePrefixes = names)

    /** [offeredDate] is the period the Date row above already offers for these words. */
    fun matching(typed: String, offeredDate: SearchDateWindow? = null): List<SearchSuggestion> {
        // "20" names years before months; words with a letter name no year at all.
        val periods = (years.search(typed) + months.search(typed)).distinctBy { it.identity }.asSequence()
            .mapNotNull(::period).filter { it.source.dateWindow != offeredDate }.take(MAX_SCOPED_DATES)
        val text = plainSearchText(typed)
        val files = names.search(typed).asSequence()
            .filter { plainSearchText(it.display) != text && admittedSearchQueryWordsOrNull(it.display) != null }
            .take(MAX_SCOPED_FILE_NAMES)
            .map { SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.FILE_NAME, it.display), "File name") }
        return (periods + files).toList()
    }

    /** The date a person would type for it, so the row, the Date row and the chip mean the same period. */
    private fun period(candidate: AutocompleteCandidate): SearchSuggestion? =
        parseSearchDatePhrase(candidate.display, System.currentTimeMillis(), timeZone)?.let {
            SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.DATE, it.label, dateWindow = it.window),
                "Date", inside[candidate.identity])
        }
}

/**
 * One removable chip as shown to the user; [spoken] is its name for TalkBack where that says more.
 * #578: [turn] makes an album or a person named in Atlas left out, or asked for again; null for any other chip.
 */
internal data class ScopedFacetChip(
    val label: String, val kindLabel: String, val spoken: String = label,
    val leftOut: Boolean = false,
    val turn: ((LocalSearchFacets) -> LocalSearchFacets)? = null,
    val remove: (LocalSearchFacets) -> LocalSearchFacets
)

/** The albums among [albums] whose shown name another one of them has too (phone and SD card). */
private fun albumTwins(albums: Collection<SearchAlbumLocation>): Map<SearchAlbumLocation, List<SearchAlbumLocation>> =
    albums.distinct().groupBy { albumDisplayName(it.relativePath).lowercase(Locale.ROOT) }.values
        .filter { it.size > 1 }.flatMap { same -> same.map { it to (same - it) } }.toMap()

/** The folder and the storage it is on: what tells two albums of one name apart. */
private fun SearchAlbumLocation.folder(): String = relativePath.trimEnd('/').ifEmpty { "Not in a folder" }
private fun SearchAlbumLocation.storage(): String = albumStorageCaption(volumeName)

internal fun scopedFacetChips(
    facets: LocalSearchFacets,
    people: List<PersonEntry>,
    timeZone: TimeZone = TimeZone.getDefault(),
    /** #1920: names of the people named in Atlas itself. */
    named: List<SearchPerson> = emptyList(),
    /** #2519: what the chosen groups are called and who they are. */
    groups: SearchPeople = SearchPeople.None
): List<ScopedFacetChip> {
    val chips = ArrayList<ScopedFacetChip>()
    val albums = facets.albumLocations + facets.excludedAlbumLocations
    val twins = albumTwins(albums)
    albums.sortedWith(compareBy({ it.relativePath }, { it.volumeName })).forEach { loc ->
        val name = albumDisplayName(loc.relativePath)
        val same = twins[loc].orEmpty()
        // A chip is short: it shows only what differs. TalkBack says both.
        val differs = listOfNotNull(loc.folder().takeIf { same.any { it.relativePath != loc.relativePath } },
            loc.storage().takeIf { same.any { it.relativePath == loc.relativePath } })
        chips.add(ScopedFacetChip((listOf(name) + differs).joinToString(", "), "Album",
            if (same.isEmpty()) name else "$name, ${loc.folder()}, ${loc.storage()}",
            leftOut = loc in facets.excludedAlbumLocations, turn = { it.turned(loc) }) { it.without(loc) })
    }
    facets.confirmedPersonIds.sorted().forEach { id ->
        chips.add(ScopedFacetChip(people.firstOrNull { it.id == id }?.name ?: "Person", "Person") {
            it.copy(confirmedPersonIds = it.confirmedPersonIds - id).normalizedPeopleMode()
        })
    }
    (facets.nativePersonKeys + facets.excludedNativePersonKeys).sorted().forEach { key ->
        chips.add(ScopedFacetChip(named.firstOrNull { it.key == key }?.name ?: "Person", "Person",
            leftOut = key in facets.excludedNativePersonKeys, turn = { it.turnedPerson(key) }) { it.withoutPerson(key) })
    }
    facets.groupIds.sorted().forEach { id ->
        val group = groups.group(id)
        chips.add(ScopedFacetChip(group?.chip ?: groups.labelOf(id), "People",
            group?.let { "${it.title}, ${it.count}" } ?: groups.labelOf(id)) {
            it.copy(groupIds = it.groupIds - id).normalizedPeopleMode()
        })
    }
    facets.placeIds.sorted().forEach { id ->
        chips.add(ScopedFacetChip(groups.places.labelOf(id), "Place") { it.copy(placeIds = it.placeIds - id) })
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
    albumLocations.isNotEmpty() || confirmedPersonIds.isNotEmpty() ||
        nativePersonKeys.isNotEmpty() || groupIds.isNotEmpty() || placeIds.isNotEmpty() || dateWindow != null ||
        excludedAlbumLocations.isNotEmpty() || excludedNativePersonKeys.isNotEmpty()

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
    onSaveAsLivingAlbum: (() -> Unit)? = null,
    /** #1920: names the page the search stays in, over the suggestions; null shows no heading. */
    scopeLabel: String? = null,
    /** #1920: the people named in Atlas itself, for the names on their chips. */
    named: List<SearchPerson> = emptyList(),
    /** #1920: draws a suggestion's own picture; null keeps the rows text only. */
    preview: (@Composable (MediaRecord, Modifier) -> Unit)? = null,
    /** #2519: what the chosen groups are called and who they are. */
    groups: SearchPeople = SearchPeople.None
) {
    val chips = scopedFacetChips(facets, people, named = named, groups = groups)
    val dateSuggestion = remember(facets.dateWindow, typed, nowMillis / 60_000L) {
        typed?.let { scopedDateSuggestion(facets, it, nowMillis) }
    }
    ReportOfferedSuggestions(typed, suggestions, date = dateSuggestion != null)
    val change: (LocalSearchFacets) -> Unit = { onFacetsChange(it.normalizedPeopleMode()) }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth().testTag("atlas-scoped-facets"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.forEach { chip ->
                    val turn = chip.turn
                    if (turn != null) LeaveOutChip(chip.label, "${chip.kindLabel} ${chip.spoken}", chip.leftOut,
                        onTurn = { change(turn(facets)) }, onRemove = { change(chip.remove(facets)) },
                        tag = "atlas-scoped-chip")
                    else InputChip(
                        selected = true,
                        onClick = { change(chip.remove(facets)) },
                        label = { Text(chip.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (chip.kindLabel == "Date" || chip.kindLabel == "Place") ({
                            Icon(if (chip.kindLabel == "Date") Icons.Filled.CalendarMonth else Icons.Outlined.Place,
                                contentDescription = null,
                                modifier = Modifier.size(InputChipDefaults.IconSize))
                        }) else null,
                        trailingIcon = {
                            Icon(Icons.Filled.Close, contentDescription = null,
                                modifier = Modifier.padding(0.dp))
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "${chip.kindLabel} ${chip.spoken}, remove filter"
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
        if (scopeLabel != null && (suggestions.isNotEmpty() || dateSuggestion != null)) Text(
            "Inside $scopeLabel, also matching",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() }.testTag("atlas-scoped-heading")
        )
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
        // While the last letter is read its rows still stand: a month never shows twice.
        val rows = suggestions.filter { it.source.dateWindow == null || it.source.dateWindow != dateSuggestion?.window }
        val twins = remember(suggestions, facets.albumLocations, facets.excludedAlbumLocations) {
            albumTwins(facets.albumLocations + facets.excludedAlbumLocations + suggestions.mapNotNull { it.source.albumLocation() })
        }
        rows.forEach { suggestion ->
            val source = suggestion.source
            // Another album here has the same name: only the folder and its storage tell them apart.
            val place = source.albumLocation()?.takeIf { it in twins }
            val isName = source.kind == SearchSuggestionKind.FILE_NAME
            val kind = when (source.kind) {
                SearchSuggestionKind.ALBUM -> "Album"
                SearchSuggestionKind.CONFIRMED_PERSON -> "Person"
                SearchSuggestionKind.DATE -> "Date"
                SearchSuggestionKind.FILE_NAME -> "File name"
                SearchSuggestionKind.PEOPLE_GROUP, SearchSuggestionKind.PLACE -> suggestion.subtitle
            }
            val saysItself = source.groupId != null || source.placeId != null
            val detail = if (isName) kind else suggestion.inside?.let { "$kind, ${suggestionCount(it, locale)}" }
                ?: if (saysItself) kind else "$kind, ${suggestion.subtitle}"
            val cover = suggestion.inside?.cover
            Row(
                Modifier.fillMaxWidth().heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                    .clickable { if (isName) onTypedChange(source.title) else onPick(source) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = (if (saysItself) source.title else "$kind ${source.title}") +
                            place?.let { ", ${it.folder()}, ${it.storage()}" }.orEmpty() +
                            if (isName) ", search for this" else ", add as filter"
                        if (!isName) stateDescription = detail
                    }
                    .testTag(when (source.kind) {
                        SearchSuggestionKind.DATE -> "atlas-scoped-month-suggestion"
                        SearchSuggestionKind.FILE_NAME -> "atlas-scoped-name-suggestion"
                        SearchSuggestionKind.PEOPLE_GROUP -> "atlas-scoped-group-suggestion"
                        SearchSuggestionKind.PLACE -> "atlas-scoped-place-suggestion"
                        else -> "atlas-scoped-suggestion"
                    }),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (preview != null && cover != null) Box(
                    Modifier.padding(vertical = 4.dp).size(44.dp)
                        .clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                        .testTag("atlas-scoped-suggestion-picture")
                ) { preview(cover, Modifier.fillMaxSize()) }
                // #2364: neither a month nor a file name has one picture; their words keep the edge of the rows above.
                else if (preview != null && (isName || source.kind == SearchSuggestionKind.DATE)) Box(
                    Modifier.padding(vertical = 4.dp).size(44.dp), contentAlignment = Alignment.Center
                ) {
                    if (!isName) Icon(Icons.Filled.CalendarMonth, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(source.title, style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (place != null) Text("${place.folder()}, ${place.storage()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("atlas-scoped-suggestion-place"))
                }
            }
        }
    }
}

/** The album a suggestion adds; null for a person. */
private fun SearchSuggestionSource.albumLocation(): SearchAlbumLocation? =
    if (kind != SearchSuggestionKind.ALBUM) null else SearchAlbumLocation(albumVolume!!, albumRelativePath!!)

/** "38 photos", "1 photo and 2 videos", or "3 people" for an album on the People tab. */
internal fun suggestionCount(inside: SuggestionInside, locale: Locale): String = inside.people?.let {
    "${NumberFormat.getInstance(locale).format(it)} ${if (it == 1) "person" else "people"}"
} ?: peopleMediaCountLabel(inside.photos, inside.videos, locale)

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
 * While only the words change, or the places Atlas is still reading, the last
 * ones stay until the next are ready, so the list above the keyboard does not
 * collapse on every letter, nor under a finger that is choosing from it.
 */
@Composable
internal fun rememberScopedFacetSuggestions(
    screen: List<MediaRecord>?,
    people: List<PersonEntry>,
    facets: LocalSearchFacets,
    typed: String,
    named: ScopedNamedPeople = ScopedNamedPeople.None,
    own: ScopedOwn = ScopedOwn()
): State<List<SearchSuggestion>> {
    // Identity keys: comparing two 150,000-row lists by content is main-thread work.
    val source = CatalogSourceKey(screen ?: emptyList<MediaRecord>())
    val roster = CatalogSourceKey(people)
    val state = remember(source, roster, facets, named.who, own) {
        mutableStateOf<List<SearchSuggestion>>(SuggestionsFor(null, emptyList()))
    }
    val suggester = remember(state) { ScopedSuggester(screen.orEmpty(), people, facets, named, own) }
    LaunchedEffect(state, named, typed) {
        suggester.follow(named)
        val found = suggester.suggestions(typed)
        // #2364: people and albums do not wait for the first reading of a large page's months and names.
        if (!suggester.monthsAndNamesRead) state.value = SuggestionsFor(null, found)
        state.value = SuggestionsFor(typed, found + suggester.monthsAndNames(typed))
    }
    return state
}

/** The most people and albums under a screen's search field. */
internal const val MAX_SCOPED_SUGGESTIONS = 6

/** #2553: the most places among them. */
internal const val MAX_SCOPED_PLACES = 2

/** #2519: the most groups of people among them. */
internal const val MAX_SCOPED_GROUPS = 2

/**
 * The suggestions of one screen with its present chips, letter after letter.
 * All of it runs off the main thread; the next letter cancels the last one's
 * work, and finds what that had already read.
 */
internal class ScopedSuggester(
    private val screen: List<MediaRecord>,
    private val people: List<PersonEntry>,
    private val chosen: LocalSearchFacets,
    @Volatile private var named: ScopedNamedPeople,
    private val own: ScopedOwn = ScopedOwn()
) {
    private companion object { const val MOST_PLACES_COUNTED = 20 }

    @Volatile private var left: ScopedLeft? = null
    @Volatile private var monthsAndNames: ScopedMonthsAndNames? = null
    val monthsAndNamesRead: Boolean get() = monthsAndNames != null
    /** Everyone looked up since the field was last empty: their photos, or none when none is here. */
    private val read = ConcurrentHashMap<String, Set<String>>()
    private val readGroups = ConcurrentHashMap<String, SuggestionInside>()

    /** The same people with what is known of the places by now. */
    fun follow(now: ScopedNamedPeople) {
        if (now === named) return
        named = now
        readGroups.clear()
    }

    suspend fun suggestions(typed: String): List<SearchSuggestion> {
        if (typed.isBlank() || screen.isEmpty()) {
            read.clear()
            readGroups.clear()
            return emptyList()
        }
        val worker = currentCoroutineContext()
        val checkpoint = { worker.ensureActive() }
        val left = readLeft(checkpoint)
        val here = if (named.named.isEmpty()) emptyList()
            else withContext(Dispatchers.IO) { namedHere(typed, left.forPeople, checkpoint) }
        val groups = withContext(Dispatchers.IO) { groupsHere(typed, left.forPeople, checkpoint) }
        val places = withContext(Dispatchers.Default) { placesHere(typed, left.forPeople, checkpoint) }
        return groups + places + withContext(Dispatchers.Default) {
            scopedFacetSuggestions(screen, people, chosen, typed, MAX_SCOPED_SUGGESTIONS - groups.size - places.size,
                cancellationCheckpoint = checkpoint, named = here, own = own, left = left)
        }
    }

    /** #2519: the groups all the typed words mean, with their photos in [rows]; one without any is not offered. */
    private fun groupsHere(typed: String, rows: List<MediaRecord>, checkpoint: () -> Unit): List<SearchSuggestion> =
        named.groups.suggest(typed, chosen.groupIds, MAX_SCOPED_GROUPS).filter { it.remainder.isEmpty() }.mapNotNull { (group, _) ->
            val inside = readGroups[group.id] ?: groupInside(group, rows, checkpoint)?.also { readGroups[group.id] = it }
            if (inside?.cover == null) null else SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.PEOPLE_GROUP,
                group.title, groupId = group.id), group.count, inside)
        }

    /** #2553: the places all the typed words mean, with their photos in [rows]. A page takes one place at a time. */
    private fun placesHere(typed: String, rows: List<MediaRecord>, checkpoint: () -> Unit): List<SearchSuggestion> {
        val places = named.groups.places
        if (chosen.placeIds.isNotEmpty()) return emptyList()
        return places.suggest(typed, limit = Int.MAX_VALUE).asSequence().filter { it.remainder.isEmpty() }.take(MOST_PLACES_COUNTED)
            .mapNotNull { (place, _) ->
                val inside = readGroups.getOrPut(place.id) { countHere(places.photos(place.id), rows, checkpoint) }
                if (inside.cover == null) null else SearchSuggestion(SearchSuggestionSource(SearchSuggestionKind.PLACE,
                    place.label, placeId = place.id), place.detail, inside)
            }.take(MAX_SCOPED_PLACES).toList()
    }

    /** Null while People cannot say it of all of them: the next letter asks again. */
    private fun groupInside(group: PeopleGroup, rows: List<MediaRecord>, checkpoint: () -> Unit): SuggestionInside? {
        val theirs = HashSet<String>()
        for (person in group.members) {
            checkpoint()
            theirs.addAll(photosHere(person, rows) ?: return null)
        }
        return countHere(theirs, rows, checkpoint)
    }

    private fun countHere(theirs: Set<String>, rows: List<MediaRecord>, checkpoint: () -> Unit): SuggestionInside {
        var photos = 0
        var videos = 0
        var cover: MediaRecord? = null
        rows.forEachIndexed { index, item ->
            if ((index and 511) == 0) checkpoint()
            if (item.uri !in theirs) return@forEachIndexed
            if (item.isVideo) videos++ else photos++
            if (cover == null) cover = item
        }
        return SuggestionInside(photos, videos, cover = cover)
    }

    /** #2364: at most two months or years and one file name of this screen with its chips, after [suggestions]. */
    suspend fun monthsAndNames(typed: String): List<SearchSuggestion> {
        if (typed.isBlank() || screen.isEmpty()) return emptyList()
        val worker = currentCoroutineContext()
        val checkpoint = { worker.ensureActive() }
        val shown = readLeft(checkpoint).shown
        return withContext(Dispatchers.Default) {
            val page = monthsAndNames ?: ScopedMonthsAndNames(shown, offersDates = chosen.dateWindow == null,
                cancellationCheckpoint = checkpoint).also { monthsAndNames = it }
            page.matching(typed, parseSearchDatePhrase(typed, System.currentTimeMillis())?.window)
        }
    }

    private suspend fun readLeft(checkpoint: () -> Unit): ScopedLeft =
        left ?: named.awaitPhotos(chosen).let { uris ->
            withContext(Dispatchers.Default) { scopedLeft(screen, people, chosen, uris, checkpoint) }
        }.also { left = it }

    /** The photos of [person], none when no photo in [rows] is theirs; null when People cannot say now. */
    private fun photosHere(person: SearchPerson, rows: List<MediaRecord>): Set<String>? =
        read[person.key] ?: named.photoUris(person.key)?.let { uris ->
            (if (uris.isNotEmpty() && rows.any { it.uri in uris }) uris else emptySet()).also { read[person.key] = it }
        }

    /**
     * The best matching people who have a photo in [rows], as many as can be
     * shown. In a small album most of a large roster has none, so it looks on
     * until it has enough instead of taking the first few names.
     */
    private fun namedHere(
        typed: String, rows: List<MediaRecord>, checkpoint: () -> Unit
    ): List<Pair<SearchPerson, Set<String>>> {
        val here = ArrayList<Pair<SearchPerson, Set<String>>>()
        for (person in named.matching(typed, chosen)) {
            checkpoint()
            val photos = photosHere(person, rows)
            if (!photos.isNullOrEmpty()) here.add(person to photos)
            if (here.size == MAX_SCOPED_SUGGESTIONS) break
        }
        return here
    }
}
