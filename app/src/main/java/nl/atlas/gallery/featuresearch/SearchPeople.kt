package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.groupLabelKey

/**
 * GROUPS-1C (#2519): several people one word stands for. [id] is what a search keeps. It holds the
 * word and not the people, so somebody who joins or leaves later is in or out of the same search.
 */
data class PeopleGroup(val id: String, val label: String, val kind: Kind, val members: List<SearchPerson>) {
    enum class Kind { NAME, ROLE, ASSOCIATION }

    /** The row that offers it. */
    val title: String get() = when (kind) {
        Kind.NAME -> "Everyone called $label"
        Kind.ROLE -> label
        Kind.ASSOCIATION -> "People in $label"
    }

    /** "Anna, Ben and Cas", or "Anna, Ben and 4 more". */
    val who: String get() {
        val names = members.map { it.name.trim() }
        return when {
            names.size <= 1 -> names.joinToString()
            names.size <= 3 -> names.dropLast(1).joinToString() + " and " + names.last()
            else -> names.take(2).joinToString() + " and ${names.size - 2} more"
        }
    }

    /** On its chip: "Lotte (3)", or the word alone when that is one person. */
    val chip: String get() = if (members.size > 1) "$label (${members.size})" else label

    val count: String get() = if (members.size == 1) "1 person" else "${members.size} people"
}

/** A [group] the typed words offer; [remainder] is what stays in the field after a tap. */
data class PeopleGroupMatch(val group: PeopleGroup, val remainder: String)

/** What the Search key read in the typed words: who, where, and the [text] that is still to be looked for. */
data class PeopleRead(
    val people: Set<String>, val groups: Set<String>, val either: Boolean, val videos: Boolean, val text: String,
    val places: Set<String> = emptySet()
)

fun isPeopleGroupId(key: String): Boolean = key.startsWith(GROUP)

private const val GROUP = "group:"
private const val NAME = GROUP + "name:"
private const val LABEL = GROUP + "label:"

/**
 * Everybody the owner named, and what their names, roles and associations mean in a search.
 *
 * Nobody says which part of a name is the first name, and with double names nobody could: a phrase
 * is looked for in whole words, first where names begin, then where they end, then in between.
 * "Lotte" is everybody whose name begins with Lotte; only when nobody's does, somebody it ends with.
 *
 * [named] must be the people who may be shown now. [groups] null: the roles and associations are not
 * read yet, or [unreadable].
 */
class SearchPeople(
    val named: List<SearchPerson>,
    private val groups: PersonGroupState? = PersonGroupState(),
    private val unreadable: Boolean = false,
    /** PLACE-SEARCH (#2553): the places the library has photos of. */
    val places: SearchPlaces = SearchPlaces.None,
    who: Any? = null
) {
    /** The same object as long as only [places] differ. */
    val who: Any = who ?: this

    /** The same people beside other [places]. */
    fun with(places: SearchPlaces): SearchPeople =
        if (places === this.places) this else SearchPeople(named, groups, unreadable, places, who)

    /** One word of a name: as written, folded, and the small words that stand before it ("van", "de"). */
    private class NameWord(val from: Int, val to: Int, val folded: String, val before: List<Pair<Int, String>>)

    private class Named(val person: SearchPerson) {
        val words: List<NameWord>
        init {
            val all = nameWordRanges(person.name).map { Triple(it.first, it.last + 1,
                plainSearchText(person.name.substring(it))) }.filter { it.third.isNotEmpty() }
            val real = all.filter { !isNameParticle(it.third) }.ifEmpty { all }
            val before = ArrayList<Pair<Int, String>>()
            words = all.mapNotNull { word ->
                if (word !in real) { before.add(word.first to word.third); null }
                else NameWord(word.first, word.second, word.third, before.toList()).also { before.clear() }
            }
        }

        /** Where [phrase] stands in this name, best place first; whole words only, however they are joined. */
        fun find(phrase: Phrase): Found? {
            var best: Found? = null
            for (start in words.indices) {
                if (phrase.leading.isNotEmpty() && words[start].before.map { it.second }.takeLast(phrase.leading.size) != phrase.leading)
                    continue
                var joined = ""
                for (end in start until words.size) {
                    joined += words[end].folded
                    if (joined.length > phrase.joined.length) break
                    if (joined != phrase.joined) continue
                    val place = if (start == 0) 0 else if (end == words.lastIndex) 1 else 2
                    if (best == null || place < best.place) best = Found(this, start, end, place)
                }
            }
            return best
        }

        fun shown(start: Int, end: Int, leading: Int): String {
            val from = words[start].before.takeLast(leading).firstOrNull()?.first ?: words[start].from
            return person.name.substring(from, words[end].to)
        }
    }

    private class Found(val who: Named, val start: Int, val end: Int, val place: Int) {
        val whole: Boolean get() = start == 0 && end == who.words.lastIndex
    }

    /** Typed words as a name: [leading] small words, then the rest in one piece. */
    private class Phrase(val leading: List<String>, val joined: String, val words: Int)

    private fun phrase(words: List<String>): Phrase? {
        val leading = words.takeWhile(::isNameParticle)
        val rest = words.drop(leading.size)
        // Somebody may be called El or Do and nothing else.
        if (rest.isEmpty()) return if (words.size == 1) Phrase(emptyList(), words[0], 1) else null
        if (isNameParticle(rest.last())) return null
        val real = rest.filterNot(::isNameParticle)
        return Phrase(leading, real.joinToString(""), real.size)
    }

    private val names = named.distinctBy { it.key }.map(::Named).filter { it.words.isNotEmpty() }

    private fun holders(phrase: Phrase): List<Found> {
        val found = names.mapNotNull { it.find(phrase) }
        val place = found.minOfOrNull { it.place } ?: return emptyList()
        return found.filter { it.place == place }
    }

    private fun nameGroup(found: List<Found>, leading: Int): PeopleGroup {
        val first = found.first()
        val words = first.who.words
        val lead = words[first.start].before.takeLast(leading).map { it.second }
        return PeopleGroup(NAME + (lead + words.subList(first.start, first.end + 1).map { it.folded }).joinToString(" "),
            first.who.shown(first.start, first.end, leading), PeopleGroup.Kind.NAME,
            found.map { it.who.person }.sortedBy { plainSearchText(it.name) })
    }

    /** One stored label: how it is written most, its idea, and who has it as a role or an association. */
    private class Label(val shown: String, val folded: String, val idea: String,
        val roleOf: Set<String>, val associationOf: Set<String>) {
        val members: Set<String> get() = roleOf + associationOf
    }

    private val labels: List<Label> = run {
        val keys = named.mapTo(HashSet()) { it.key }
        val held = ArrayList<Triple<String, String, Boolean>>()
        groups?.members?.forEach { (key, of) ->
            if (key !in keys) return@forEach
            of.relationship?.let { held.add(Triple(it, key, true)) }
            of.groups.forEach { held.add(Triple(it, key, false)) }
        }
        held.groupBy { ideaOf(groupLabelKey(it.first)) }.map { (idea, all) ->
            // The word most people have; between equals an association, then the alphabet.
            val shown = all.groupBy { groupLabelKey(it.first) }.values.sortedWith(
                compareByDescending<List<Triple<String, String, Boolean>>> { it.size }
                    .thenBy { it.all { (_, _, role) -> role } }.thenBy { groupLabelKey(it.first().first) }
            ).first().first().first
            Label(shown, groupLabelKey(shown), idea, all.filter { it.third }.mapTo(HashSet()) { it.second },
                all.filter { !it.third }.mapTo(HashSet()) { it.second })
        }
    }

    private fun labelled(typed: String): List<Label> {
        val ideas = ideasOf(typed)
        val same = labels.filter { it.idea in ideas }
        if (same.isNotEmpty() || typed.length < 4) return same
        // "University" for "University of Amsterdam".
        return labels.filter { it.folded.startsWith("$typed ") }
    }

    private fun labelGroup(typed: String): PeopleGroup? {
        val found = labelled(typed).ifEmpty { return null }
        val keys = found.flatMapTo(HashSet()) { it.members }
        return PeopleGroup(LABEL + (found.singleOrNull()?.folded ?: typed),
            found.singleOrNull()?.shown ?: typed.replaceFirstChar { it.titlecase() },
            if (found.any { it.associationOf.isNotEmpty() }) PeopleGroup.Kind.ASSOCIATION else PeopleGroup.Kind.ROLE,
            named.filter { it.key in keys }.distinctBy { it.key }.sortedBy { plainSearchText(it.name) })
    }

    /** The same roles and associations, among these people only. */
    fun among(people: List<SearchPerson>): SearchPeople = SearchPeople(people, groups, unreadable, places)

    /** Whom a list of people shows for a role or an association: "fam" and "my family" are all in Family. */
    fun withLabelLike(typed: String): Set<String> {
        val words = plainSearchText(typed).split(blank).filter { it.isNotEmpty() && it !in MINE }.joinToString(" ")
        if (words.length < 2) return emptySet()
        return (labels.filter { " $words" in " ${it.folded}" } + labelled(words)).flatMapTo(HashSet()) { it.members }
    }

    /** Who [id] means now; null when that is nobody (any more), or cannot be known ([knows]). */
    fun group(id: String): PeopleGroup? = when {
        id.startsWith(NAME) -> phrase(id.removePrefix(NAME).split(' '))?.let { phrase ->
            holders(phrase).takeIf { it.isNotEmpty() }?.let { nameGroup(it, phrase.leading.size).copy(id = id) } }
        id.startsWith(LABEL) -> labelGroup(id.removePrefix(LABEL))?.copy(id = id)
        else -> null
    }

    /** False while the roles and associations that [id] needs are still being read. */
    fun knows(id: String): Boolean = !id.startsWith(LABEL) || groups != null || unreadable

    /** The word of [id], also when nobody has it any more. */
    fun labelOf(id: String): String = group(id)?.label
        ?: id.substringAfterLast(':').split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase() } }

    /** Why a search with these [ids] finds nothing; null when they all still mean somebody. */
    fun whyNobody(ids: Set<String>): String? {
        val gone = ids.sorted().firstOrNull { group(it) == null } ?: return null
        return when {
            gone.startsWith(LABEL) && unreadable -> "Your roles and associations could not be read"
            !knows(gone) -> null
            gone.startsWith(NAME) -> "Nobody is called ${labelOf(gone)} any more"
            else -> "Nobody has ${labelOf(gone)} as a role or association any more"
        }
    }

    /** The associations in use, the largest first: what Search opens with. */
    val associations: List<PeopleGroup> = labels.filter { it.associationOf.isNotEmpty() }
        .sortedWith(compareByDescending<Label> { it.members.size }.thenBy { it.folded })
        .mapNotNull { labelGroup(it.folded) }

    // Reading a whole sentence -------------------------------------------------------------------

    private class Token(val raw: String) {
        val folded: String = plainSearchText(raw).trim { !it.isLetterOrDigit() && it != '&' && it != '+' }.replace('’', '\'')
        /** Without the 's of "Lotte's". */
        val words: List<String> = (if (folded in KEEP_S) folded else folded.removeSuffix("'s").removeSuffix("'"))
            .split(nameWordSplit).filter { it.isNotEmpty() }
        val plain: String = words.joinToString(" ")
        /** "Lotte's", of something that is hers. */
        val owns: Boolean = folded !in KEEP_S && (folded.endsWith("'s") || folded.endsWith("'"))

        private companion object {
            val KEEP_S = setOf("oma's", "opa's", "collega's", "foto's", "video's")
        }
    }

    private class Claim(val from: Int, val until: Int, val person: SearchPerson?, val group: PeopleGroup?)

    private fun nameClaim(tokens: List<Token>, at: Int): Claim? {
        val before = tokens.getOrNull(at - 1)?.folded
        if (before in INTO || before in ARTICLES) return null
        for (until in minOf(tokens.size, at + MAX_PHRASE) downTo at + 1) {
            val words = tokens.subList(at, until).flatMap { it.words }
            val phrase = phrase(words) ?: continue
            if (phrase.joined.length < 2) continue
            if (until == at + 1 && tokens.size > 1 && isConnector(tokens[at].folded)) continue
            val found = holders(phrase).ifEmpty { continue }
            if (until == at + 1 && searchDateToken(tokens[at].folded) != null && found.none { it.whole }) {
                // "June 2019" is a month; "June" and "June at the beach" may be somebody.
                val besideDate = listOf(at - 1, until).any { i ->
                    tokens.getOrNull(i)?.let { searchDateToken(it.folded) } != null }
                if (besideDate || tokens[at].folded.all(Char::isDigit)) continue
            }
            // A first and last name typed in full is that one person, whoever else's name goes on from there.
            val one = found.singleOrNull() ?: found.filter { it.whole }.singleOrNull()?.takeIf { phrase.words > 1 }
            return if (one != null) Claim(at, until, one.who.person, null)
                else Claim(at, until, null, nameGroup(found, phrase.leading.size))
        }
        return null
    }

    private fun labelClaim(tokens: List<Token>, at: Int): Claim? {
        // "Friends from university", "people in Family", "vrienden van de studie".
        if (tokens[at].folded in FRIENDS || tokens[at].folded in EVERYONE) {
            var next = at + 1
            if (tokens.getOrNull(next)?.folded in FROM) {
                next++
                while (tokens.getOrNull(next)?.folded.let { it in ARTICLES || it in MINE }) next++
                if (next < tokens.size) longestLabel(tokens, next)?.let { return Claim(at, it.until, null, it.group) }
            }
        }
        val before = tokens.getOrNull(at - 1)?.folded
        val mine = before in MINE
        val claim = longestLabel(tokens, at) ?: return null
        val typed = tokens.subList(at, claim.until).joinToString(" ") { it.folded }
        val whole = claim.from == 0 && claim.until == tokens.size
        if (whole || mine) return claim
        if (before in INDEFINITE || before in INTO || typed in NEEDS_MINE) return null
        val idea = ideaOf(typed)
        if (isSomebody(idea) || ideasOf(typed).any(::isSomebody)) return claim
        // Any other word may be a thing or a place ("school building"): it is people where it stands by itself.
        if (before in AT || before in ARTICLES) return null
        val after = tokens.getOrNull(claim.until)?.folded
        val company = tokens[claim.until - 1].folded in COMPANY && claim.until - claim.from > 1 || typed.endsWithFriends()
        return claim.takeIf { company || after == null || isConnector(after) || searchDateToken(after) != null }
    }

    private fun longestLabel(tokens: List<Token>, at: Int): Claim? {
        for (until in minOf(tokens.size, at + MAX_PHRASE) downTo at + 1) {
            val typed = tokens.subList(at, until).joinToString(" ") { it.folded }
            val group = labelGroup(typed) ?: tokens.subList(at, until).joinToString(" ") { it.plain }.let(::labelGroup)
                ?: typed.withoutFriends()?.filterNot { isSomebody(ideaOf(it)) }?.firstNotNullOfOrNull(::labelGroup) ?: continue
            // "University friends" is one thing; "family friends" are not the family.
            val more = tokens.getOrNull(until)?.folded
            val company = more != null && more in COMPANY &&
                (more !in FRIENDS || !isSomebody(ideaOf(typed))) && labelGroup("$typed $more") == null
            return Claim(at, if (company) until + 1 else until, null, group)
        }
        return null
    }

    private fun claims(tokens: List<Token>): List<Claim> {
        val out = ArrayList<Claim>()
        var at = 0
        var without = false
        while (at < tokens.size) {
            val word = tokens[at].folded
            if (word in WITHOUT) without = true
            else if (without && isConnector(word) && word !in MINE && word !in ARTICLES) without = false
            val claim = if (without) null else {
                val label = labelClaim(tokens, at)
                val name = nameClaim(tokens, at)
                if (label != null && (name == null || label.until >= name.until)) label else name
            }
            if (claim == null) at++ else { out.add(claim); at = claim.until }
        }
        return out
    }

    /**
     * What the Search key makes of [typed]: "my family in Paris at the zoo" is the family and Paris, and
     * "zoo" is left to look for. Null when it names nobody and no place. Nobody and nowhere is ever read
     * into a word that only begins like a name.
     * Once Mila is [chosen], "dad on Mila's shoulders" only says what is in the picture, and stays whole.
     */
    fun read(typed: String, chosen: Set<String> = emptySet()): PeopleRead? {
        if (admittedSearchQueryWordsOrNull(typed).isNullOrEmpty()) return null
        val tokens = typed.trim().split(blank).map(::Token)
        val claims = claims(tokens).filterNot { claim ->
            (claim.person?.key ?: claim.group?.id) in chosen && claim.until < tokens.size && tokens[claim.until - 1].owns
        }
        val used = BooleanArray(tokens.size)
        claims.forEach { for (i in it.from until it.until) used[i] = true }
        val where = places.claims(tokens.map { SearchPlaces.foldedWord(it.raw) }, used)
        if (claims.isEmpty() && where.isEmpty()) return null
        where.forEach { for (i in it.from until it.until) used[i] = true }
        val gaps = claims.zipWithNext { a, b -> tokens.subList(a.until, b.from).map { it.folded } }
        val lead = tokens.subList(0, used.indexOf(true)).map { it.folded }
        return PeopleRead(claims.mapNotNullTo(LinkedHashSet()) { it.person?.key },
            claims.mapNotNullTo(LinkedHashSet()) { it.group?.id },
            either = gaps.isNotEmpty() && gaps.all { gap -> gap.any { it in EITHER_WORDS } && gap.all(::isConnector) },
            videos = lead.any { it in VIDEOS } && lead.all(::isLead),
            text = leftOver(tokens.map { it.raw }, used),
            places = where.mapTo(LinkedHashSet()) { it.place.id })
    }

    // Offering while typing ----------------------------------------------------------------------

    private class Offer(val group: PeopleGroup, val words: List<List<String>>)

    private val offers: List<Offer> by lazy {
        val shared = LinkedHashMap<Set<String>, PeopleGroup>()
        for (who in names) for (length in 1..who.words.size) {
            for (start in setOf(0, who.words.size - length)) {
                val phrase = Phrase(emptyList(), who.words.subList(start, start + length).joinToString("") { it.folded }, length)
                val found = holders(phrase).takeIf { it.size > 1 } ?: continue
                // "Vries" is shown as everybody who has it writes it: "de Vries".
                val leading = found.map { hit -> hit.who.words[hit.start].before.map { it.second } }.distinct()
                    .singleOrNull()?.size ?: 0
                val group = nameGroup(found, leading)
                val members = group.members.mapTo(HashSet()) { it.key }
                // "Anne" and "Anne Marie" for the very same people is one choice, by the longer name.
                val same = shared[members]
                if (same == null || same.label.length < group.label.length) shared[members] = group
            }
        }
        val several = SEVERAL_OFFERED.mapNotNull { (word, ideas) ->
            labelGroup(plainSearchText(word))?.takeIf { labels.count { label -> label.idea in ideas } > 1 }
                ?.let { Offer(it, listOf(listOf(plainSearchText(word)))) }
        }
        labels.mapNotNull { label ->
            labelGroup(label.folded)?.let { group ->
                Offer(group, (listOf(label.folded) + wordsFor(label.idea)).distinct().map(::nameWords))
            }
        } + several + shared.values.map { Offer(it, listOf(nameWords(it.label), nameWords(it.label).filterNot(::isNameParticle))) }
    }

    /** Groups the words typed so far may mean, best first. [chosen] ones are not offered again. */
    fun suggest(typed: String, chosen: Set<String> = emptySet(), limit: Int = 3): List<PeopleGroupMatch> {
        if (admittedSearchQueryWordsOrNull(typed).isNullOrEmpty()) return emptyList()
        val tokens = typed.trim().split(blank).map(::Token)
        class Hit(val offer: Offer, val from: Int, val until: Int, val exact: Boolean)
        val hits = offers.filter { it.group.id !in chosen }.mapNotNull { offer ->
            offer.words.filter { it.isNotEmpty() }.flatMap { words ->
                tokens.indices.mapNotNull { at -> prefixOf(tokens, at, words)?.let { (until, exact) ->
                    Hit(offer, at, if (exact && offer.group.kind == PeopleGroup.Kind.ASSOCIATION) withCompany(tokens, until) else until, exact)
                } }
            }.maxWithOrNull(compareBy<Hit> { it.until - it.from }.thenBy { it.exact }.thenBy { -it.from })
        }
        // "University frie" is about the university; the role Friend is not meant as well.
        return hits.filter { hit -> hits.none { it.from <= hit.from && it.until >= hit.until && it.until - it.from > hit.until - hit.from } }
            .sortedWith(compareByDescending<Hit> { it.until - it.from }.thenBy { !it.exact }.thenBy { it.from }
                .thenByDescending { it.offer.group.members.size }.thenBy { plainSearchText(it.offer.group.label) }
                .thenBy { it.offer.group.id })
            .take(limit).map { hit ->
                PeopleGroupMatch(hit.offer.group, leftOver(tokens.map { it.raw }, BooleanArray(tokens.size) { it in hit.from until hit.until }))
            }
    }

    /** "University friends" as far as it is typed: the friends belong to the association before them. */
    private fun withCompany(tokens: List<Token>, until: Int): Int {
        val more = tokens.getOrNull(until)?.folded?.takeIf { it.length > 1 } ?: return until
        return if (COMPANY.any { if (until == tokens.lastIndex) it.startsWith(more) else it == more }) until + 1 else until
    }

    /** How far the tokens from [at] go along with [words]: their end, and whether nothing is missing. */
    private fun prefixOf(tokens: List<Token>, at: Int, words: List<String>): Pair<Int, Boolean>? {
        var next = 0
        var i = at
        while (i < tokens.size && next < words.size) {
            val token = tokens[i]
            var stopped = false
            for (part in token.words) {
                val word = words.getOrNull(next)
                val last = i == tokens.lastIndex
                if (word == part) { next++; continue }
                val may = word != null && word.startsWith(part) && searchDateToken(part) == null &&
                    (last && (tokens.size == 1 || part.length > 1) || part.length > 2) && !(isConnector(part) && !last)
                if (!may) return if (i > at) i to false else null
                next++
                stopped = true
            }
            i++
            if (stopped) return i to false
        }
        if (i == at) return null
        // A small word alone names nobody.
        if (i == at + 1 && tokens.size > 1 && isConnector(tokens[at].folded)) return null
        return i to (next == words.size)
    }

    companion object {
        private const val MAX_PHRASE = 6
        private val blank = Regex("\\s+")
        val None = SearchPeople(emptyList())

        private fun String.endsWithFriends(): Boolean = FRIENDS_ENDINGS.any { endsWith(it) && length > it.length + 2 }

        /** "Studievrienden" and "universiteitsvrienden" without the friends. */
        private fun String.withoutFriends(): List<String>? = FRIENDS_ENDINGS.firstOrNull { endsWith(it) && length > it.length + 2 }
            ?.let { ending -> removeSuffix(ending).trimEnd('-').let { listOf(it, it.removeSuffix("s")).distinct() } }

        private fun isLead(word: String) = isConnector(word) || word in PICTURES || word in VIDEOS || word in EVERYONE

        /**
         * The typed words that are not [used], in the owner's spelling, without the small words that only
         * tied them to a name: "Lotte at the beach" leaves "beach".
         */
        internal fun leftOver(raw: List<String>, used: BooleanArray): String {
            val out = ArrayList<String>()
            var at = 0
            while (at < raw.size) {
                if (used[at]) { at++; continue }
                var until = at
                while (until < raw.size && !used[until]) until++
                var from = at
                var to = until
                fun small(i: Int) = isConnector(plainSearchText(raw[i]).trim(',', '.', ';'))
                if (at == 0 && until < raw.size && (from until to).all { isLead(plainSearchText(raw[it])) }) from = to
                if (at > 0) while (from < to && small(from)) from++
                if (until < raw.size) while (to > from && small(to - 1)) to--
                out.addAll(raw.subList(from, to))
                at = until
            }
            return out.joinToString(" ")
        }
    }
}

/** These filters with what the Search key read in their words. */
fun LocalSearchFacets.withPeople(read: PeopleRead): LocalSearchFacets {
    val first = pickedPeopleCount() == 0
    val next = copy(text = read.text, nativePersonKeys = nativePersonKeys + read.people, groupIds = groupIds + read.groups, placeIds = placeIds + read.places,
        kind = if (read.videos && kind == SearchMediaKind.ALL) SearchMediaKind.VIDEOS else kind).chosenNotLeftOut()
    return if (read.either && first) next.withPeopleMode(SearchPeopleMode.EITHER).normalizedPeopleMode() else next
}

/** These photos of each person, and for each of [ids] those of everybody it means; a word for nobody has no entry. */
internal fun SearchPeople.withGroupPhotos(photos: Map<String, Set<String>>, ids: Set<String>): Map<String, Set<String>> =
    if (ids.isEmpty()) photos else photos + ids.mapNotNull { id ->
        group(id)?.members?.mapNotNull { photos[it.key] }?.takeIf { it.isNotEmpty() }
            ?.let { sets -> id to (sets.singleOrNull() ?: sets.flatMapTo(HashSet()) { it }) }
    }

/** And for each place [facets] chose the photos the library has of it, none when Atlas knows of none. */
internal fun SearchPeople.withPlacePhotos(photos: Map<String, Set<String>>, facets: LocalSearchFacets): Map<String, Set<String>> =
    if (facets.placeIds.isEmpty()) photos else photos + facets.placeIds.associateWith(places::photos)

/** False while what these filters mean is still being read: which photos are of whom, and from where. */
internal fun SearchPeople.knows(facets: LocalSearchFacets): Boolean =
    facets.groupIds.all(::knows) && (facets.placeIds.isEmpty() || places.known != PlacesKnown.Starting)

/** Why a search with [facets] finds nothing; null when all its words still mean something. */
internal fun SearchPeople.whyNothing(facets: LocalSearchFacets): String? =
    whyNobody(facets.groupIds) ?: places.whyNone(facets.placeIds)

/** Everybody whose photos these filters need: the chosen people, whoever is left out, and whoever the chosen words mean. */
internal fun SearchPeople.needed(facets: LocalSearchFacets): Set<String> =
    facets.nativePersonKeys + facets.excludedNativePersonKeys + facets.groupIds.flatMap { id -> group(id)?.members.orEmpty().map { it.key } }
