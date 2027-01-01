package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featureplaces.PlaceAtlas
import nl.atlas.gallery.featureplaces.SameSpotCoordinate

/** PLACE-SEARCH (#2553): a town, region or country the library has photos of. [id] is what a search keeps. */
class LibraryPlace internal constructor(
    val id: String, val label: String, val kind: PlaceAtlas.Kind,
    /** A part of a town ("Montmartre"). */
    val part: Boolean,
    /** Roughly how many live there; 0 for anything but a town. */
    internal val people: Int,
    /** Where it lies: "Noord-Holland, The Netherlands". */
    val within: String?,
    internal val spellings: List<String>,
    /** The larger places around it, as [id]s. */
    internal val inside: Set<String>,
    /** Rows of the library, in its order. */
    internal val rows: IntArray,
    val lastTakenMillis: Long,
    /** Ids of the same place under another number: the municipality Texel of the island Texel. */
    internal val twins: Set<String> = emptySet()
) {
    internal fun with(twin: LibraryPlace) = LibraryPlace(id, label, kind, part, people, within, spellings,
        inside - twin.id, rows, lastTakenMillis, twins + twin.id)
    internal fun with(rows: IntArray, lastTakenMillis: Long) =
        LibraryPlace(id, label, kind, part, people, within, spellings, inside, rows, lastTakenMillis, twins)
    internal fun isIn(area: LibraryPlace) = area.id in inside || area.twins.any(inside::contains)

    val count: Int get() = rows.size

    /** "Town" is what a place is when nothing else is said. */
    val detail: String get() = when (kind) {
        PlaceAtlas.Kind.COUNTRY -> "Country"
        PlaceAtlas.Kind.REGION -> listOfNotNull("Region", within).joinToString(" · ")
        PlaceAtlas.Kind.DISTRICT -> listOfNotNull("District", within).joinToString(" · ")
        PlaceAtlas.Kind.ISLAND -> listOfNotNull("Island", within).joinToString(" · ")
        PlaceAtlas.Kind.TOWN -> within ?: "Town"
    }
}

/** A [place] the typed words offer; [remainder] is what stays in the field after a tap. */
data class PlaceMatch(val place: LibraryPlace, val remainder: String)

/** How far Atlas is with reading where photos were taken. */
sealed interface PlacesKnown {
    /** The first answer is on its way. */
    data object Starting : PlacesKnown
    /** Android was not asked, or said no: Atlas sees no positions. */
    data object NoAccess : PlacesKnown
    /** [read] of [total] photos and videos are looked at. */
    data class Reading(val read: Int, val total: Int) : PlacesKnown
    data object All : PlacesKnown
}

fun isPlaceId(key: String): Boolean = key.startsWith(PLACE) && key.count { it == ':' } >= 2 && placeLabelOf(key).isNotBlank()

/** The name in an id, for a place that has no photos (any more). */
internal fun placeLabelOf(id: String): String = id.removePrefix(PLACE).substringAfter(':')

private const val PLACE = "place:"

/**
 * The places [library] has photos of, and what typed words mean among them. A place without a photo is not
 * known here, so an ordinary word can only be read as a place somebody has been to.
 *
 * Build it on a worker with [of]; it holds no coordinates.
 */
class SearchPlaces private constructor(
    private val library: List<MediaRecord>, val all: List<LibraryPlace>, private val ordinary: Set<String>, val known: PlacesKnown
) {
    private val byId = HashMap<String, LibraryPlace>().apply { all.forEach { place -> (place.twins + place.id).forEach { put(it, place) } } }
    private val byName = HashMap<String, ArrayList<LibraryPlace>>().apply {
        all.forEach { place -> place.spellings.forEach { getOrPut(it) { ArrayList(1) }.add(place) } }
    }
    private val uris = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    fun place(id: String): LibraryPlace? = byId[id]

    /** What [id] is called, also when the library has no photos of it (any more). */
    fun labelOf(id: String): String = byId[id]?.label ?: placeLabelOf(id)

    /** The photos of [id]; none when the library has none there. */
    fun photos(id: String): Set<String> = byId[id]?.let { place ->
        uris.getOrPut(id) { place.rows.mapTo(HashSet(place.rows.size * 2)) { library[it].uri } } }.orEmpty()

    /** The towns and small islands of the latest visits, without the one most photos are from: home. */
    val lately: List<LibraryPlace> by lazy {
        val towns = all.filter { !it.part && (it.kind == PlaceAtlas.Kind.TOWN || it.kind == PlaceAtlas.Kind.ISLAND) }
        val home = towns.maxByOrNull { it.count }?.takeIf { towns.size > 1 }
        // A city and its boroughs, or a village and the island it lies on, are one visit.
        towns.filter { it.count >= LATELY_LEAST }.groupBy { it.lastTakenMillis }.entries.sortedByDescending { it.key }
            .filter { home !in it.value }.take(LATELY).map { (_, visit) ->
                val town = visit.filter { it.kind == PlaceAtlas.Kind.TOWN }.maxByOrNull { it.people }
                val island = visit.firstOrNull { it.kind == PlaceAtlas.Kind.ISLAND }
                if (island != null && (town == null || town.people < CITY)) island else town!!
            }
    }

    // Reading a sentence -------------------------------------------------------------------------

    internal class Claim(val from: Int, val until: Int, val place: LibraryPlace)

    /**
     * The places in [words] (each folded), where nothing else was read in them yet ([taken]).
     * "in Paris" is Paris. A name that is a word as well ("nice") is a place only after such a small word,
     * with the sentence going no further, and a part of a town ("Centrum") only after one.
     */
    internal fun claims(words: List<String>, taken: BooleanArray): List<Claim> {
        if (all.isEmpty()) return emptyList()
        val out = ArrayList<Claim>()
        var without = false
        var at = 0
        while (at < words.size) {
            if (words[at] in WITHOUT) without = true
            else if (without && isConnector(words[at]) && words[at] !in MINE && words[at] !in ARTICLES) without = false
            val claim = if (without || taken[at]) null else claimAt(words, taken, at)
            if (claim == null) at++ else { out.add(claim); at = claim.until }
        }
        return out
    }

    private fun claimAt(words: List<String>, taken: BooleanArray, at: Int): Claim? {
        for (until in minOf(words.size, at + MAX_WORDS) downTo at + 1) {
            if ((at until until).any { taken[it] }) continue
            val name = words.subList(at, until).flatMap(::placeWords).joinToString(" ")
            val called = byName[name] ?: continue
            if (until == at + 1 && (isConnector(words[at]) || searchDateToken(words[at]) != null)) continue
            // "Paris, France", "Bergen Noorwegen": the second says which, and is no second place.
            var next = until
            var which = called.toList()
            for (end in minOf(words.size, until + MAX_WORDS) downTo until + 1) {
                val around = byName[words.subList(until, end).flatMap(::placeWords).joinToString(" ")] ?: continue
                val there = called.filter { place -> around.any(place::isIn) }
                if (there.isNotEmpty()) { which = there; next = end; break }
            }
            val article = at > 0 && words[at - 1] in ARTICLES
            val before = words.getOrNull(if (article) at - 2 else at - 1)
            val led = before != null && before in LEADS_TO_PLACE
            // "In the park" is not Park, but "in the Ardennes" and "on the Veluwe" are where they are.
            if (article && which.none { it.kind != PlaceAtlas.Kind.TOWN }) continue
            val ends = next == words.size || taken[next] || isConnector(words[next]) || searchDateToken(words[next]) != null
            if (next == until) {
                val word = name in ordinary
                which = which.filter { !it.part || led && !word }.ifEmpty { continue }
                if (word && !(led && ends && !article)) continue
                if (name.length < 3 && !led) continue
            }
            return Claim(if (led) (if (article) at - 2 else at - 1) else at, next, best(which))
        }
        return null
    }

    /** Of places with one name the one with most photos, and rather the town than the province around it. */
    private fun best(called: List<LibraryPlace>): LibraryPlace {
        val most = called.sortedWith(compareBy<LibraryPlace> { it.part }.thenByDescending { it.count }.thenByDescending { it.people }).first()
        if (most.kind == PlaceAtlas.Kind.COUNTRY) return most
        return called.filter { !it.part && it.isIn(most) }.maxByOrNull { it.count } ?: most
    }

    /** Places the words typed so far may mean, best first. */
    fun suggest(typed: String, chosen: Set<String> = emptySet(), limit: Int = 2): List<PlaceMatch> {
        if (all.isEmpty() || admittedSearchQueryWordsOrNull(typed).isNullOrEmpty()) return emptyList()
        val raw = typed.trim().split(blank)
        val words = raw.map(::foldedWord)
        class Hit(val place: LibraryPlace, val from: Int, val until: Int, val exact: Boolean, val led: Boolean)
        val hits = ArrayList<Hit>()
        for (at in words.indices) {
            val led = at > 0 && (words[at - 1] in LEADS_TO_PLACE || words[at - 1] in ARTICLES && words.getOrNull(at - 2) in LEADS_TO_PLACE)
            if (isConnector(words[at]) && at < words.lastIndex) continue
            // The word being typed: its beginning is enough. A name of more words takes the earlier ones too.
            val start = words.subList(at, words.size).flatMap(::placeWords).joinToString(" ")
            if (words.size - at <= MAX_WORDS && start.length >= if (led) 1 else 2) byName.forEach { (name, places) ->
                if (name.startsWith(start) && (!endsInDate(words) || name == start))
                    places.forEach { hits.add(Hit(it, at, words.size, name == start, led)) }
            }
            for (until in minOf(words.size - 1, at + MAX_WORDS) downTo at + 1)
                byName[words.subList(at, until).flatMap(::placeWords).joinToString(" ")]
                    ?.takeIf { until > at + 1 || searchDateToken(words[at]) == null }
                    ?.forEach { hits.add(Hit(it, at, until, true, led)) }
        }
        val offered = ArrayList<LibraryPlace>()
        return hits.asSequence().filter { it.place.id !in chosen }
            .sortedWith(compareByDescending<Hit> { it.led }.thenByDescending { it.exact }.thenBy { it.place.part }
                .thenByDescending { it.until - it.from }
                .thenBy { it.place.kind == PlaceAtlas.Kind.REGION || it.place.kind == PlaceAtlas.Kind.DISTRICT }.thenByDescending { it.place.count }
                .thenByDescending { it.place.people }.thenBy { it.place.id })
            .filter { hit ->
                // "Paris 16 Passy" says nothing new beside Paris where all its photos are.
                offered.none { it === hit.place || it.rows.contentEquals(hit.place.rows) }.also { if (it) offered.add(hit.place) }
            }.take(limit).map { hit ->
                val from = (hit.from - 1 downTo maxOf(0, hit.from - 2)).firstOrNull { words[it] in LEADS_TO_PLACE }
                    ?.takeIf { hit.led } ?: hit.from
                val used = BooleanArray(raw.size) { it in from until hit.until }
                PlaceMatch(hit.place, SearchPeople.leftOver(raw, used))
            }.toList()
    }

    private fun endsInDate(words: List<String>) = searchDateToken(words.last()) != null

    /** Whether [typed] sounds like it: "family in Paris", and not "a dog in the park". */
    internal fun mayAskFor(typed: String): Boolean {
        val words = typed.trim().split(blank).map(::foldedWord)
        return words.indices.any { at -> words[at] in ONLY_BEFORE_PLACES && words.getOrNull(at + 1).orEmpty().let {
            it.length > 2 && !isConnector(it) && it !in MINE && it !in ARTICLES && searchDateToken(it) == null } }
    }

    /** Why a search in [ids] finds nothing; null when Atlas knows photos of them. */
    fun whyNone(ids: Set<String>): String? {
        val gone = ids.sorted().firstOrNull { it !in byId } ?: return null
        val name = placeLabelOf(gone)
        return when (known) {
            PlacesKnown.NoAccess -> "Atlas may not see where photos were taken"
            is PlacesKnown.Reading -> "No photos of $name yet. ${known.sentence}"
            PlacesKnown.Starting -> null
            PlacesKnown.All -> "No photos with a location in $name"
        }
    }

    companion object {
        private const val MAX_WORDS = 5
        private const val LATELY = 6
        private const val CITY = 100_000
        private const val LATELY_LEAST = 3
        private val blank = Regex("\\s+")
        val None = SearchPlaces(emptyList(), emptyList(), emptySet(), PlacesKnown.All)
        fun unknown(why: PlacesKnown) = SearchPlaces(emptyList(), emptyList(), emptySet(), why)

        internal fun foldedWord(raw: String): String = foldPlace(raw).trim { !it.isLetterOrDigit() }.replace('’', '\'')

        /** For [library] in its own order. [locate] is where a photo or video was taken, null when that is not known. */
        fun of(
            library: List<MediaRecord>, atlas: PlaceAtlas, known: PlacesKnown = PlacesKnown.All,
            checkpoint: () -> Unit = {}, locate: (MediaRecord) -> SameSpotCoordinate?
        ): SearchPlaces {
            // A hundred photos of one square are one question.
            val spots = HashMap<Long, IntArray>()
            val rows = HashMap<Int, IntList>()
            val nowhere = IntList()
            library.forEachIndexed { row, record ->
                if ((row and 255) == 0) checkpoint()
                val spot = locate(record)
                if (spot == null) { nowhere.add(row); return@forEachIndexed }
                val lat = Math.round(spot.latitude * SPOTS)
                val lon = Math.round(spot.longitude * SPOTS)
                spots.getOrPut(lat * 1_000_000 + lon) { atlas.at(lat / SPOTS, lon / SPOTS) }
                    .forEach { rows.getOrPut(it) { IntList() }.add(row) }
            }
            if (rows.isEmpty()) return SearchPlaces(library, emptyList(), emptySet(), known)
            checkpoint()
            val label = HashMap<Int, String>()
            fun labelOf(place: Int): String = label.getOrPut(place) { shortName(atlas.names(place)) }
            fun idOf(place: Int) = "$PLACE${atlas.id(place)}:${labelOf(place)}"
            val spelled = rows.keys.associateWith { place -> atlas.names(place).map { placeWords(it).joinToString(" ") }.filter { it.isNotEmpty() }.distinct() }
            // Every place whose photos are among another's: what lies around it.
            val around = HashMap<Int, HashSet<Int>>()
            spots.values.forEach { here ->
                here.forEach { place ->
                    val others = around[place]
                    if (others == null) around[place] = here.filterTo(HashSet()) { it != place } else others.retainAll(here.toHashSet())
                }
            }
            val places = rows.entries.map { (place, of) ->
                val found = of.sorted()
                val region = atlas.region(place)
                LibraryPlace(idOf(place), labelOf(place), atlas.kind(place), atlas.isPart(place), atlas.people(place),
                    listOfNotNull(region?.let(::labelOf)?.takeIf { it != labelOf(place) }, atlas.country(place)?.let(::labelOf))
                        .distinct().joinToString(", ").ifEmpty { null },
                    spelled.getValue(place), around[place].orEmpty().filter { atlas.kind(it) != PlaceAtlas.Kind.TOWN }.mapTo(HashSet(), ::idOf),
                    found, found.maxOf { library[it].takenAtMillis })
            }
            return SearchPlaces(library, withAlbums(library, nowhere, withoutTwins(places), atlas.ordinaryWords, checkpoint),
                atlas.ordinaryWords, known)
        }

        /**
         * An album called after a place holds its photos: those in "Paris 2015" without a position are of Paris
         * too, and of France. A photo with a position is only where that says.
         */
        private fun withAlbums(
            library: List<MediaRecord>, nowhere: IntList, places: List<LibraryPlace>, ordinary: Set<String>, checkpoint: () -> Unit
        ): List<LibraryPlace> {
            if (nowhere.size == 0) return places
            val byName = HashMap<String, LibraryPlace>()
            // Two towns of one name: the one with more photos. A town goes before the province called the same.
            places.filter { !it.part }.sortedWith(compareByDescending<LibraryPlace> { it.kind == PlaceAtlas.Kind.TOWN }.thenByDescending { it.count })
                .forEach { place -> place.spellings.filter { it.length > 3 && it !in ordinary }.forEach { byName.putIfAbsent(it, place) } }
            val more = HashMap<String, IntList>()
            val ofAlbum = HashMap<String, Set<LibraryPlace>>()
            nowhere.sorted().forEachIndexed { index, row ->
                if ((index and 255) == 0) checkpoint()
                ofAlbum.getOrPut(library[row].relativePath) {
                    val words = placeWords(albumDisplayName(library[row].relativePath))
                    val found = HashSet<LibraryPlace>()
                    for (from in words.indices) for (until in from + 1..minOf(words.size, from + MAX_WORDS))
                        byName[words.subList(from, until).joinToString(" ")]?.let(found::add)
                    found.flatMapTo(HashSet()) { place -> places.filter { it === place || place.isIn(it) } }
                }.forEach { more.getOrPut(it.id) { IntList() }.add(row) }
            }
            return places.map { place -> more[place.id]?.let { extra ->
                val rows = (place.rows + extra.sorted()).also { it.sort() }
                place.with(rows, rows.maxOf { library[it].takenAtMillis })
            } ?: place }
        }

        /**
         * Texel the island and Texel the municipality, or Paris and its department, are one place to whoever
         * looks for it: with one name and the same photos only the nearest to a town stays.
         */
        private fun withoutTwins(places: List<LibraryPlace>): List<LibraryPlace> {
            val kept = ArrayList<LibraryPlace>()
            val called = HashMap<String, ArrayList<Int>>()
            val rows = HashMap<Int, HashSet<Int>>()
            for (place in places.sortedWith(compareBy<LibraryPlace> { it.part }.thenBy { TWINS.indexOf(it.kind) }.thenByDescending { it.count })) {
                val twin = place.spellings.flatMap { called[it].orEmpty() }.distinct().firstOrNull { at ->
                    val other = kept[at]
                    val least = SAME * maxOf(place.count, other.count)
                    minOf(place.count, other.count) >= least &&
                        rows.getOrPut(at) { other.rows.toHashSet() }.let { here -> place.rows.count(here::contains) } >= least
                }
                if (twin != null) kept[twin] = kept[twin].with(place)
                else { kept.add(place); place.spellings.forEach { called.getOrPut(it) { ArrayList(1) }.add(kept.lastIndex) } }
            }
            return kept
        }
        private const val SAME = .97
        private val TWINS = listOf(PlaceAtlas.Kind.TOWN, PlaceAtlas.Kind.ISLAND, PlaceAtlas.Kind.REGION,
            PlaceAtlas.Kind.DISTRICT, PlaceAtlas.Kind.COUNTRY)

        /** "Île-de-France Region" is called Île-de-France where that is one of its names. */
        private fun shortName(names: List<String>): String = names.first().let { name ->
            KINDS.firstNotNullOfOrNull { kind -> name.removeSuffix(" $kind").takeIf { it != name && it in names } } ?: name }
        private val KINDS = listOf("Region", "Province", "Department", "Municipality", "District", "Prefecture", "State")

        /** About a hundred metres. */
        private const val SPOTS = 1000.0
    }
}

internal val PlacesKnown.Reading.sentence: String
    get() = "Atlas has looked where %,d of %,d photos were taken.".format(java.util.Locale.getDefault(), read, total)

/** What follows is a place: "in Paris", "rond Utrecht". */
internal val LEADS_TO_PLACE = ("in at to from near around by naar te uit van bij rond rondom nabij op on").split(' ').toSet()

private val ONLY_BEFORE_PLACES = setOf("in", "naar", "near", "around", "rond", "rondom", "nabij")

private val placeWordSplit = Regex("[\\s\\-_.,'’/()]+")

/** [plainSearchText], and the letters that have no accent to take off: "Łódź" is typed Lodz. */
private fun foldPlace(value: String): String {
    val plain = plainSearchText(value)
    if (plain.all { it.code < 128 }) return plain
    return buildString(plain.length) {
        plain.forEach { append(when (it) { 'ł' -> "l"; 'ø' -> "o"; 'đ' -> "d"; 'ı' -> "i"; 'ß' -> "ss"; 'æ' -> "ae"; 'œ' -> "oe"; else -> it }) }
    }
}

internal fun placeWords(name: String): List<String> = foldPlace(name).split(placeWordSplit).filter { it.isNotEmpty() }

private class IntList {
    private var items = IntArray(8)
    var size = 0
        private set
    fun add(value: Int) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }
    fun sorted(): IntArray = items.copyOf(size).also { it.sort() }
}
