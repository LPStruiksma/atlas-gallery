package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Suggestions are navigation/filter choices, NEVER face identity predictions.
 * [DATE] and [FILE_NAME] (#2364) come only from the page a search stays in ([ScopedMonthsAndNames]).
 */
enum class SearchSuggestionKind { CONFIRMED_PERSON, ALBUM, DATE, FILE_NAME, PEOPLE_GROUP, PLACE }

/** Only caller-supplied reviewed people and ALREADY-INDEXED album metadata. */
data class SearchSuggestionSource(
    val kind: SearchSuggestionKind,
    val title: String,
    val personId: Long? = null,
    val albumRelativePath: String? = null,
    val albumVolume: String? = null,
    /** #1920: a person named in Atlas itself (opaque key), instead of an imported [personId]. */
    val personKey: String? = null,
    /** #2364: the month or year a [SearchSuggestionKind.DATE] adds; its title says the same. */
    val dateWindow: SearchDateWindow? = null,
    /** #2519: the word for several people a [SearchSuggestionKind.PEOPLE_GROUP] adds ([PeopleGroup.id]). */
    val groupId: String? = null,
    /** #2553: the place a [SearchSuggestionKind.PLACE] adds ([LibraryPlace.id]). */
    val placeId: String? = null
) {
    init {
        require(title.isNotBlank())
        when (kind) {
            SearchSuggestionKind.CONFIRMED_PERSON ->
                require((personId != null) != (personKey != null) && albumRelativePath == null)
            SearchSuggestionKind.ALBUM ->
                require(personId == null && personKey == null && albumRelativePath != null)
            SearchSuggestionKind.DATE, SearchSuggestionKind.FILE_NAME ->
                require(personId == null && personKey == null && albumRelativePath == null &&
                    (dateWindow != null) == (kind == SearchSuggestionKind.DATE))
            SearchSuggestionKind.PEOPLE_GROUP, SearchSuggestionKind.PLACE -> require(personId == null && personKey == null && albumRelativePath == null)
        }
        require((groupId != null) == (kind == SearchSuggestionKind.PEOPLE_GROUP))
        require((placeId != null) == (kind == SearchSuggestionKind.PLACE))
    }
}

/** Exact path/volume or stable person ID, not a fuzzy lookup or inferred identity. */
data class SearchSuggestion(
    val source: SearchSuggestionSource,
    val subtitle: String,
    /** #1920: what the screen holds of it; null when the caller did not count. */
    val inside: SuggestionInside? = null
)

/** #1920: what one suggestion has inside the current screen, counted from the screen's own list. */
data class SuggestionInside(
    val photos: Int = 0,
    val videos: Int = 0,
    /** On the People tab an album is counted in people, not photos. */
    val people: Int? = null,
    /** The first photo of it on this screen, for the row's picture. */
    val cover: MediaRecord? = null
)

private val searchCombiningMarks = Regex("\\p{M}+")
private val searchQueryWhitespace = Regex("\\s+")

/**
 * Shared lexical normalization for Search results AND its suggestions.
 * Short ASCII names (the bulk of a 150k gallery) skip Unicode normalization
 * and regex allocation; accent-bearing or decomposed text uses NFKD.
 * This does not infer identities or combine reviewed People IDs.
 */
internal fun plainSearchText(value: String): String {
    val trimmed = value.trim()
    if (trimmed.all { it.code < 128 }) return trimmed.lowercase(Locale.ROOT)
    return Normalizer.normalize(trimmed, Normalizer.Form.NFKD)
        .replace(searchCombiningMarks, "").lowercase(Locale.ROOT)
}

/**
 * Whether [plainSearchText] of [value] holds [word], which is folded already. Asked for every photo of
 * the library while somebody types, so a plain ASCII [value] is compared where it stands.
 */
internal fun plainSearchTextContains(value: String, word: String): Boolean {
    for (i in value.indices) if (value[i].code >= 128) return plainSearchText(value).contains(word)
    var start = 0
    while (start <= value.length - word.length) {
        var same = 0
        while (same < word.length) {
            val c = value[start + same]
            if ((if (c in 'A'..'Z') c + 32 else c) != word[same]) break
            same++
        }
        if (same == word.length) return true
        start++
    }
    return false
}

/**
 * A single lexical admission shared by visible Search results, suggestions,
 * and session-only recent searches. Never drop restrictive terms to turn an
 * invalid search into a broader query; keep blank text valid for All photos.
 */
internal fun admittedSearchQueryWordsOrNull(typed: String): List<String>? {
    if (typed.length > MAX_SEARCH_QUERY_CHARS) return null
    val rawWords = typed.trim().split(searchQueryWhitespace)
        .filter { it.isNotBlank() }
    if (rawWords.size > MAX_SEARCH_QUERY_TERMS) return null
    return rawWords.map(::plainSearchText).takeIf { words ->
        words.none { it.isBlank() }
    }
}

/**
 * Immutable, grant-scoped suggestion lookup. Construct on Dispatchers.Default
 * when the caller publishes its already-authorized People/album summaries.
 * No MediaRecord, URI discovery, disk IO or face inference is done here.
 *
 * The inverted bigram postings are an exact *superset* of substring matches,
 * including Unicode after plainSearchText(). For 1-char tokens the search
 * visits every distinct title, preserving the original substring semantics.
 * Sorting uses the legacy comparator, so ranking and identity never change.
 */
class IndexedSearchSuggestions(sources: List<SearchSuggestionSource>) {
    private data class Identity(
        val kind: SearchSuggestionKind,
        val personId: Long?,
        val volume: String?,
        val relativePath: String?,
        val personKey: String?
    )
    private data class Candidate(val item: SearchSuggestionSource, val normalized: String)
    private val entries: List<Candidate>
    private val postings: Map<String, IntArray>

    init {
        val distinct = LinkedHashMap<Identity, Candidate>()
        sources.forEach { item ->
            distinct.putIfAbsent(
                Identity(item.kind, item.personId, item.albumVolume, item.albumRelativePath, item.personKey),
                Candidate(item, plainSearchText(item.title))
            )
        }
        entries = distinct.values.toList()
        val builders = HashMap<String, MutableList<Int>>()
        entries.forEachIndexed { index, item ->
            // One posting per title even when the same pair repeats.
            val grams = HashSet<String>()
            for (i in 0 until item.normalized.length - 1) {
                grams += item.normalized.substring(i, i + 2)
            }
            grams.forEach { gram -> builders.getOrPut(gram) { ArrayList() }.add(index) }
        }
        postings = builders.mapValues { (_, indices) -> indices.toIntArray() }
    }

    fun search(typed: String, limit: Int = 10): List<SearchSuggestion> {
        require(limit in 1..40)
        val words = admittedSearchQueryWordsOrNull(typed) ?: return emptyList()
        if (words.isEmpty()) return emptyList()
        val query = plainSearchText(typed)
        val grams = words.flatMap { word ->
            (0 until word.length - 1).map { word.substring(it, it + 2) }
        }.distinct()
        val smallest = grams.map { postings[it] ?: return emptyList() }
            .minByOrNull { it.size }
        val candidates = if (smallest == null) entries.asSequence()
            else smallest.asSequence().map { entries[it] }
        return candidates.filter { candidate ->
            words.all { token -> candidate.normalized.contains(token) }
        }.sortedWith(compareBy<Candidate> { !it.normalized.startsWith(query) }
            .thenBy { it.item.kind != SearchSuggestionKind.CONFIRMED_PERSON }
            .thenBy { it.normalized }
            .thenBy { it.item.personId ?: Long.MAX_VALUE }
            .thenBy { it.item.personKey.orEmpty() }
            .thenBy { it.item.albumVolume.orEmpty() }
            .thenBy { it.item.albumRelativePath.orEmpty() })
            .take(limit)
            .map { candidate ->
                val item = candidate.item
                SearchSuggestion(item, if (item.kind == SearchSuggestionKind.CONFIRMED_PERSON)
                    "Reviewed person" else
                    item.albumRelativePath!!.trimEnd('/').ifEmpty { "Root album" } +
                        (item.albumVolume?.let { " · $it" } ?: ""))
            }.toList()
    }
}

/**
 * Input is an independently precomputed small catalog, never MediaRecord[150k].
 * Duplicate names remain separate reviewed person IDs, duplicate album names
 * remain separate per-volume paths. Empty query doesn't surface private names.
 */
fun planLocalSearchSuggestions(
    sources: List<SearchSuggestionSource>,
    typed: String,
    limit: Int = 10
): List<SearchSuggestion> {
    require(limit in 1..40)
    val words = admittedSearchQueryWordsOrNull(typed) ?: return emptyList()
    if (words.isEmpty()) return emptyList()
    val query = plainSearchText(typed)

    data class Candidate(val item: SearchSuggestionSource, val normalized: String)
    // Typed tuple keys prevent e.g. album volume "a:b" + path "c" from
    // colliding with volume "a" + path "b:c".
    data class Identity(
        val kind: SearchSuggestionKind,
        val personId: Long?,
        val volume: String?,
        val relativePath: String?,
        val personKey: String?
    )
    val distinct = LinkedHashMap<Identity, Candidate>()
    sources.forEach { item ->
        val identity = Identity(
            item.kind, item.personId, item.albumVolume, item.albumRelativePath, item.personKey
        )
        // Keep first source for repeated exact IDs; never collapse homonyms.
        distinct.putIfAbsent(identity, Candidate(item, plainSearchText(item.title)))
    }
    return distinct.values.asSequence()
        .filter { candidate ->
            words.all { token -> candidate.normalized.contains(token) }
        }
        .sortedWith(compareBy<Candidate> { !it.normalized.startsWith(query) }
            .thenBy { it.item.kind != SearchSuggestionKind.CONFIRMED_PERSON }
            .thenBy { it.normalized }
            .thenBy { it.item.personId ?: Long.MAX_VALUE }
            .thenBy { it.item.personKey.orEmpty() }
            .thenBy { it.item.albumVolume.orEmpty() }
            .thenBy { it.item.albumRelativePath.orEmpty() })
        .take(limit)
        .map { candidate ->
            val item = candidate.item
            SearchSuggestion(item, if (item.kind == SearchSuggestionKind.CONFIRMED_PERSON)
                "Reviewed person" else
                item.albumRelativePath!!.trimEnd('/').ifEmpty { "Root album" } +
                    (item.albumVolume?.let { " · $it" } ?: ""))
        }.toList()
}

/** #182 (FIND-3): the months, years and file names of [photos], read off the main thread; leaving stops it. */
internal suspend fun readMonthsAndNames(photos: List<MediaRecord>): ScopedMonthsAndNames {
    val worker = currentCoroutineContext()
    return withContext(Dispatchers.Default) {
        ScopedMonthsAndNames(photos, cancellationCheckpoint = { worker.ensureActive() })
    }
}

/**
 * #182: the month, year and file name rows of the Search tab for [typed]. [photos] are what the tab may
 * show under [access]; they are read once, after the first letter, and again only for a changed library.
 * The next letter drops the unfinished answer to the last one, whose rows stand until it is there.
 */
@Composable
internal fun rememberSearchTabMonthsAndNames(
    photos: List<MediaRecord>, access: String?, typed: String,
    /** The period the Date suggestion already offers for these words. */
    offeredDate: SearchDateWindow?
): List<SearchSuggestion> {
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(typed.isNotBlank()) { if (typed.isNotBlank()) asked = true }
    val read by produceState<Pair<String, ScopedMonthsAndNames>?>(null, CatalogSourceKey(photos), access, asked) {
        value = if (!asked || access.isNullOrBlank()) null else access to readMonthsAndNames(photos)
    }
    val answer by produceState<Pair<String, List<SearchSuggestion>>?>(null, read, typed, offeredDate) {
        value = read?.takeIf { typed.isNotBlank() }?.let { (grant, library) ->
            grant to withContext(Dispatchers.Default) { library.matching(typed, offeredDate) }
        }
    }
    return answer?.takeIf { it.first == access && typed.isNotBlank() }?.second.orEmpty()
}
