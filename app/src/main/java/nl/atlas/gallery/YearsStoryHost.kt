package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.IdentityHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.GalleryNavigation
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroupsRead
import nl.atlas.gallery.featurepeople.groups.PersonRoleWords
import nl.atlas.gallery.featurepeople.groups.groupLabelKey
import nl.atlas.gallery.featurepersistence.StoredYearsFace
import nl.atlas.gallery.featurestories.GroupStories
import nl.atlas.gallery.featurestories.PEOPLE_STORY_KEY
import nl.atlas.gallery.featurestories.PeopleStories
import nl.atlas.gallery.featurestories.PeopleStory
import nl.atlas.gallery.featurestories.PersonYears
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryGroup
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryPerson
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurestories.THEME_STORY_KEY
import nl.atlas.gallery.featurestories.ThemeStories
import nl.atlas.gallery.featurestories.momentsPerDay
import nl.atlas.gallery.featurestories.YearsCandidate
import nl.atlas.gallery.featurestories.YearsEyes
import nl.atlas.gallery.featurestories.YearsFace
import nl.atlas.gallery.featurestories.YearsStory
import nl.atlas.gallery.featurestories.YearsStoryPlanner
import nl.atlas.gallery.featurestories.arrangeStories

/*
 * YEARS-1 (#586): joins what People knows about a named person to the Stories deck. The planner
 * (featurestories/YearsStoryPlanner.kt) decides which photos; this file reads the faces, matches
 * them with the photos on screen (no hidden photo, hidden album or trash is among those) and keeps
 * the planned cards for as long as the photo list and People stay the same. Nothing is stored.
 */

private const val YEARS_KEY = "years:"

internal fun yearsStoryKey(person: PersonKey) = YEARS_KEY + person.value

/** Stories shows this many people at most, those with the most photos. Anybody's own page has it. */
internal const val MAX_YEARS_CARDS = 12

/** Everybody whose photos are read for stories about more than one person: those with the most photos. */
internal const val MAX_STORY_PEOPLE = 24

/** Everybody whose photos are read for the stories of groups: those with the most photos. */
internal const val MAX_GROUP_PEOPLE = 48

/**
 * STORY-5 (#2556): the associations that at least three of [named] have, under the spelling most of
 * them have it in; whoever has a family role is in the family too.
 */
internal fun storyGroups(state: PersonGroupState, named: Set<String>): List<StoryGroup> {
    val words = HashMap<String, MutableList<String>>()
    val people = sortedMapOf<String, MutableSet<String>>()
    for ((person, labels) in state.members.toSortedMap()) if (person in named) {
        for (word in labels.groups) groupLabelKey(word).let { key ->
            words.getOrPut(key) { ArrayList() } += word
            people.getOrPut(key) { HashSet() } += person
        }
        if (PersonRoleWords.isFamily(labels.relationship))
            people.getOrPut(groupLabelKey(PersonRoleWords.FAMILY)) { HashSet() } += person
    }
    return people.filterValues { it.size >= GroupStories.SEVERAL }.map { (key, members) ->
        val spellings = words[key].orEmpty().groupingBy { it }.eachCount()
        StoryGroup(key, spellings.maxByOrNull { it.value }?.key ?: PersonRoleWords.FAMILY, members)
    }
}

/** STORY-2 (#2532): somebody and the photos on screen they are in, each photo once. */
internal fun storyPerson(person: PersonKey, name: String, faces: PersonYearsFaces, records: RecordsByUri,
                         checkpoint: () -> Unit = {}): StoryPerson =
    StoryPerson(person.value, name, faces.born, storyMediaFromAuthorized(
        faces.uris.filterNotNull().distinct().mapNotNull(records::find), checkpoint))

/** When everything on screen that says so was taken, oldest first. */
internal fun takenTimes(records: List<MediaRecord>, checkpoint: () -> Unit = {}): LongArray {
    val times = LongArray(records.size)
    var size = 0
    records.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        record.takenAtOrNull()?.let { times[size++] = it }
    }
    return times.copyOf(size).also { it.sort() }
}

/** The day the library had begun, by its [takenTimes]: a few photos with an impossible old date do not make it older. */
internal fun libraryStart(times: LongArray, zone: ZoneId): LocalDate? =
    times.getOrNull(minOf(20, times.size - 1))?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

/** The person whose page a Story was opened from: the page right under Stories on the back stack. */
internal fun storyOfPersonPage(navigation: GalleryNavigation): PersonKey? =
    if (!navigation.state.storiesOpen || navigation.state.tab != 1) null
    else navigation.pages.getOrNull(navigation.pages.size - 2)?.pageState?.nativePersonAlbum?.person

/** Opens the Story on top of the person's page, which Back or its end returns to. */
internal fun GalleryViewModel.openYears(playback: StoryPlaybackState, person: PersonKey) {
    playback.openWhenReady(yearsStoryKey(person))
    jumpNav()
    editNav { it.copy(nativePersonAlbum = null, hiddenPeopleOpen = false, ignoredPeople = false, tab = 1, storiesOpen = true) }
}

/** A photo by its URI in [records], without a URI string for each of 150,000 photos. */
internal class RecordsByUri(private val records: List<MediaRecord>, checkpoint: () -> Unit = {}) {
    private val places = LongArray(records.size) {
        if ((it and 1023) == 0) checkpoint()
        (records[it].uriHashCodeWithoutAllocation().toLong() shl 32) or it.toLong()
    }.also { it.sort() }

    fun find(uri: String): MediaRecord? {
        val hash = uri.hashCode().toLong() shl 32
        var at = places.binarySearch(hash).let { if (it >= 0) it else -it - 1 }
        while (at < places.size && places[at] shr 32 == hash shr 32) {
            val record = records[places[at].toInt()]
            if (record.uri == uri) return record
            at++
        }
        return null
    }
}

/** The date of a photo that says when it was taken; one that only has a file date says nothing about a year. */
private fun MediaRecord.takenAtOrNull(): Long? = takenAtMillis.takeIf {
    it > 0L && dateSource in setOf(MediaDateSource.TAKEN, MediaDateSource.FILENAME_TIMESTAMP, MediaDateSource.FILENAME_DATE)
}

/** [face] with what [record] says about its photo; null for a screenshot: that is no photo of somebody. */
private fun yearsCandidate(face: StoredYearsFace, record: MediaRecord): YearsCandidate? {
    val media = storyMediaFromAuthorized(listOf(record)).single()
    if (media.isScreenshot) return null
    return YearsCandidate(record.uri, record.takenAtOrNull() ?: 0L, face.confirmed, face.quality, face.belowSizeFloor,
        YearsFace(face.box.left, face.box.top, face.box.right, face.box.bottom,
            face.eyes?.let { YearsEyes(it.rightX, it.rightY, it.leftX, it.leftY) }), record.displayAspectRatioOrNull(),
        isVideo = media.isVideo, isHidden = media.isHidden, isTrashed = media.isTrashed)
}

/** [faces] with what [records] says about their photos; a photo that is not among them is left out. */
internal fun yearsCandidates(faces: PersonYearsFaces, records: RecordsByUri): List<YearsCandidate> =
    faces.faces.mapIndexedNotNull { index, face ->
        faces.uris[index]?.let(records::find)?.let { yearsCandidate(face, it) }
    }

/**
 * #2344: the faces that the Story of one person shows, of all [faces] of theirs; none without a
 * Story. [record] is the photo of the face at that place, null when it may not be shown.
 */
internal fun yearsStoryFaces(faces: List<StoredYearsFace>, zone: ZoneId, nowMillis: Long,
                             checkpoint: () -> Unit = {}, record: (Int) -> MediaRecord?): List<StoredYearsFace> {
    val of = IdentityHashMap<YearsFace, StoredYearsFace>()
    val candidates = faces.mapIndexedNotNull { index, face ->
        if ((index and 1023) == 0) checkpoint()
        record(index)?.let { yearsCandidate(face, it) }?.also { it.face?.let { shown -> of[shown] = face } }
    }
    return YearsStoryPlanner.plan(candidates, zone, nowMillis, checkpoint = checkpoint)
        ?.frames.orEmpty().mapNotNull { it.face?.let(of::get) }
}

/** The person's card in Stories, or null when they have no Story. */
internal fun yearsCard(person: PersonKey, name: String, faces: PersonYearsFaces, records: RecordsByUri,
                       zone: ZoneId, nowMillis: Long, checkpoint: () -> Unit = {}): StoryCard? {
    val story = YearsStoryPlanner.plan(yearsCandidates(faces, records), zone, nowMillis, faces.born,
        checkpoint = checkpoint) ?: return null
    return StoryCard(yearsStoryKey(person), name, story.range, StoryKind.PERSON_YEARS,
        storyMediaFromAuthorized(story.frames.map { checkNotNull(records.find(it.uri)) }),
        years = PersonYears(name, story))
}

/** False for somebody People already knows too few photos, or only one year, of: their faces need not be read. */
internal fun mayHaveYears(person: PeopleHomePerson, zone: ZoneId): Boolean {
    if (person.photoCount < YearsStoryPlanner.MIN_YEARS * YearsStoryPlanner.MIN_PHOTOS_PER_YEAR) return false
    fun year(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).year
    val first = person.firstAppearanceMs ?: return true
    val last = person.mostRecentAppearanceMs ?: return true
    return first <= 0L || year(first) != year(last)
}

/**
 * The planned "Through the years" cards: of the person whose page is open, and of the people in
 * Stories. Bound to the tokens of the Stories deck, and shown only for people who are in People
 * now, so somebody who was just hidden or ignored is out of it at once.
 */
@Stable
internal class YearsStories {
    private data class Held(
        val tokens: StoryPlanTokens,
        val cards: Map<PersonKey, StoryCard> = emptyMap(),
        /** Who Stories shows, in order; null until they have all been planned. */
        val shown: List<PersonKey>? = null,
        /** STORY-2 (#2532): the stories about more than one person, about somebody new, and birthdays; STORY-5 (#2556): and groups. */
        val shared: List<PeopleStory> = emptyList(),
        /** STORY-3 (#2533): what comes back over the years, from the tags. */
        val themes: List<StoryCard> = emptyList(),
        /** What [shown] and [shared] were made of. */
        val basis: Basis? = null,
        /** #2344: [PeopleDiscoveryHost.storyEyesFound] when they were. */
        val eyes: Int = 0,
        /** The one whose own page is open, with every photo of theirs; no card for somebody who has no Story. */
        val page: Pair<PersonKey, StoryCard?>? = null
    )

    /** The state of People, who the owner put together, and what the owner left out. */
    private data class Basis(val generation: String?, val groups: List<StoryGroup>, val left: Any)

    private var held by mutableStateOf<Held?>(null, referentialEqualityPolicy())
    private var people by mutableStateOf<PeopleHomeSummary?>(null, referentialEqualityPolicy())
    private var tokens by mutableStateOf<StoryPlanTokens?>(null)
    /** The player's place, once there is one: a Story that is to come back is planned, and waited for. */
    var playback by mutableStateOf<StoryPlaybackState?>(null)
    /** Of everything, and of what Stories may have. */
    private var records: List<Pair<List<MediaRecord>, RecordsByUri>> = emptyList()
    /** STORY-4 (#2555): what the owner left out. */
    private val leftOut = StoriesLeftOut()
    /** TABLE-1 (#2413): the gatherings that come back, made of the same people. */
    private val tables = TableYearsStories()

    private suspend fun recordsOf(source: List<MediaRecord>): RecordsByUri = withContext(Dispatchers.Default) {
        val worker = currentCoroutineContext()
        records.firstOrNull { it.first === source }?.second
            ?: RecordsByUri(source) { worker.ensureActive() }.also { records = records.takeLast(1) + (source to it) }
    }

    /** What the person's page shows; null without a Story, and while it is being planned. */
    fun of(person: PersonKey?): YearsStory? = person?.takeIf { it in people?.people.orEmpty() }
        ?.let { held?.takeIf { now -> now.tokens == tokens }?.of(it) }?.years?.story

    private fun Held.of(person: PersonKey): StoryCard? = page?.takeIf { it.first == person }?.second ?: cards[person]

    private fun keep(tokens: StoryPlanTokens, person: PersonKey, card: StoryCard?) {
        val before = held?.takeIf { it.tokens == tokens } ?: Held(tokens)
        held = before.copy(page = person to card)
    }

    /** [stories] with only the photos that everybody they name is still on: a face that was taken away takes its photo along. */
    private suspend fun stillOn(stories: List<PeopleStory>, host: PeopleDiscoveryHost, galleryGrant: String?,
                                source: List<MediaRecord>): List<PeopleStory> {
        val photos = stories.flatMapTo(LinkedHashSet()) { it.people }.associateWith { who ->
            plan(host, galleryGrant, source, PersonKey(who)) { faces, _, _ -> faces.uris.filterNotNullTo(HashSet()) }.orEmpty()
        }
        return stories.mapNotNull { it.with(photos) }
    }

    private suspend fun <T> plan(host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>,
                                 person: PersonKey, use: (PersonYearsFaces, RecordsByUri, () -> Unit) -> T): T? {
        val faces = host.readWhenPeopleFollows(keepWaiting = true) { host.personYears(galleryGrant, person) } ?: return null
        return withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            use(faces, recordsOf(source)) { worker.ensureActive() }
        }
    }

    private suspend fun themes(host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>,
                               times: suspend () -> LongArray, today: LocalDate, zone: ZoneId): List<StoryCard> {
        val tagged = host.readWhenPeopleFollows(keepWaiting = false) {
            host.taggedUris(galleryGrant, ThemeStories.THEMES.map { it.tag })
        }?.takeIf { found -> found.values.any { it.isNotEmpty() } } ?: return emptyList()
        return withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val index = recordsOf(source)
            val moments = momentsPerDay(times(), zone)
            ThemeStories.find(tagged.mapValues { (_, uris) ->
                storyMediaFromAuthorized(uris.mapNotNull(index::find), { worker.ensureActive() })
            }, moments, today, zone) { worker.ensureActive() }
        }
    }

    /**
     * [base], the deck of [tokens], with the people's cards among its suggestions. Everything
     * is planned off the main thread, and again only when the photo list or something in People
     * changed. [overview] is true while Stories may be shown. They are looked for while it is open,
     * and leaving it stops that; the person whose page is open is planned at any time.
     *
     * A Story opened from a person's page has a deck of its own, at once: it need not wait for the
     * rest of Stories. While an open Story of a person is still to come back (a turned phone, a new
     * photo, a restarted app) there is no deck yet, so its place is not dropped for want of a card.
     */
    @Composable
    fun deck(base: StoryDeck?, host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>,
             tokens: StoryPlanTokens?, people: PeopleHomeSummary?, navigation: GalleryNavigation, overview: Boolean): StoryDeck? {
        SideEffect {
            this.tokens = tokens
            this.people = people
        }
        val alone = storyOfPersonPage(navigation)
        val left = leftOut.now(base, host, galleryGrant, source, tokens, people, overview, ::recordsOf)
        val waited = playback?.waitingFor(tokens?.grantEpoch, tokens?.catalogRevision)
            ?.takeIf { key -> listOf(YEARS_KEY, PEOPLE_STORY_KEY, THEME_STORY_KEY).any(key::startsWith) }
        val page = alone ?: navigation.state.nativePersonAlbum?.person
            ?: waited?.takeIf { it.startsWith(YEARS_KEY) }?.let { PersonKey(it.removePrefix(YEARS_KEY)) }
        val generation = people?.sourceGeneration
        LaunchedEffect(host, overview) { if (overview) withContext(Dispatchers.IO) { host.personGroups.load() } }
        val written by host.personGroups.state.collectAsState()
        // Null until the file was read; a file that cannot be read (its holder says why) gives no groups.
        val groups = remember(written, people) {
            when (val read = written) {
                PersonGroupsRead.NotYet -> null
                is PersonGroupsRead.Unreadable -> emptyList()
                is PersonGroupsRead.Ready -> storyGroups(read.groups, people?.people.orEmpty().keys.mapTo(HashSet()) { it.value })
            }
        }
        LaunchedEffect(tokens, generation, page) {
            val name = page?.let { people?.people?.get(it) }?.name
            if (tokens != null && page != null && name != null)
                keep(tokens, page, plan(host, galleryGrant, source, page) { faces, index, checkpoint ->
                    yearsCard(page, name, faces, index, ZoneId.systemDefault(), System.currentTimeMillis(), checkpoint)
                })
        }
        val open = overview && navigation.state.storiesOpen && alone == null
        val basis = if (groups == null || left.key == null) null else Basis(generation, groups, left.key)
        LaunchedEffect(tokens, basis, open) {
            if (tokens == null || people == null || basis == null) return@LaunchedEffect
            val before = held?.takeIf { it.tokens == tokens && it.shown != null }
            val zone = ZoneId.systemDefault()
            val today = Instant.now().atZone(zone).toLocalDate()
            // How old the library is and how full a day was do not change with what is left out.
            suspend fun times() = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                takenTimes(source) { worker.ensureActive() }
            }
            // #2344: eyes that were found in the meantime are no change in People either. They are for the
            // next time Stories opens: what is open stays as it is.
            val eyes = host.storyEyesFound
            if (before?.basis == basis && (!open || before.eyes == eyes)) {
                // New tags are no change in People: they are looked at whenever Stories opens.
                if (open) themes(host, galleryGrant, left.source, ::times, today, zone).let { now ->
                    held?.takeIf { it.tokens == tokens && it.themes != now }?.let { held = it.copy(themes = now) }
                }
                return@LaunchedEffect
            }
            if (!open) {
                // People changed while nobody looked: Stories does not open with what was made before that.
                if (before != null) held = before.copy(shown = null, shared = emptyList())
                return@LaunchedEffect
            }
            // While Stories is open its cards stay, but a photo somebody was taken off goes first of all.
            if (before != null && before.shared.isNotEmpty())
                stillOn(before.shared, host, galleryGrant, source).let { now ->
                    held?.takeIf { it.tokens == tokens }?.let { held = it.copy(shared = now) }
                }
            val everybody = withContext(Dispatchers.Default) {
                people.people.entries.filter { it.key.value !in left.choices?.people.orEmpty() }
                    .sortedWith(compareByDescending<Map.Entry<PersonKey, PeopleHomePerson>> { it.value.photoCount }
                        .thenBy { it.key.value })
            }
            val cards = LinkedHashMap<PersonKey, StoryCard>()
            val known = ArrayList<StoryPerson>()
            val inGroups = basis.groups.flatMapTo(HashSet()) { it.people }
            val members = ArrayList<StoryPerson>()
            for ((person, summary) in everybody) {
                val years = cards.size < MAX_YEARS_CARDS && mayHaveYears(summary, zone)
                val shares = known.size < MAX_STORY_PEOPLE || PeopleStories.mayBeNew(summary.firstAppearanceMs, today, zone)
                val member = members.size < MAX_GROUP_PEOPLE && person.value in inGroups
                if (!years && !shares && !member) continue
                plan(host, galleryGrant, left.source, person) { faces, index, checkpoint ->
                    if (shares || member) storyPerson(person, summary.name, faces, index, checkpoint).let {
                        if (shares) known += it
                        if (member) members += it
                    }
                    if (years) yearsCard(person, summary.name, faces, index, zone, System.currentTimeMillis(), checkpoint) else null
                }?.let { cards[person] = it }
            }
            val times = times()
            val shared = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                PeopleStories.find(known, today, zone, libraryStart(times, zone)) { worker.ensureActive() } +
                    GroupStories.find(basis.groups, members, today, zone) { worker.ensureActive() }
            }
            val themes = themes(host, galleryGrant, left.source, { times }, today, zone)
            held = Held(tokens, cards, cards.keys.toList(), shared, themes, basis, eyes,
                held?.takeIf { it.tokens == tokens }?.page)
        }
        val off = people == null && !host.discoveryOptedIn()
        val held = held?.takeIf { it.tokens == tokens }
        val deck = remember(base, tokens, alone, held, people, waited, off, groups, left) {
            if (tokens == null) return@remember base
            fun card(person: PersonKey) = held?.of(person)?.takeIf { person in people?.people.orEmpty() }
            fun deckOf(cards: List<StoryCard>) = StoryDeck(tokens.grantEpoch, tokens.catalogRevision, cards)
            if (alone != null) return@remember when {
                off || people != null && alone !in people.people -> deckOf(emptyList())
                people == null || held == null || held.page?.first != alone && alone !in held.cards -> null
                else -> deckOf(listOfNotNull(card(alone)))
            }
            // Null too while it is not known which photos are left out.
            if (left.base == null || storyDeckNeedsPlan(left.base, tokens)) return@remember left.base
            fun shows(card: StoryCard) = left.shows(card, about(card))
            val suggested = left.base.cards.filter(::shows)
            val back = waited?.let { key -> held?.let { it.cards.keys + listOfNotNull(it.page?.first) }.orEmpty().firstOrNull { yearsStoryKey(it) == key } }
            if (waited != null && !off && back == null && held?.shown == null) return@remember null
            val shown = held?.shown.orEmpty().mapNotNull { person -> held?.cards?.get(person)?.takeIf { person in people?.people.orEmpty() } }
            // Somebody who was just hidden or ignored takes every story about them along at once, and
            // whoever is no longer in a group takes that of the group.
            val shared = held?.shared.orEmpty().filter { story ->
                story.people.all { PersonKey(it) in people?.people.orEmpty() } &&
                    (story.group == null || groups.orEmpty().any { it.key == story.group && it.people.containsAll(story.people) })
            }
            val own = back?.let(::card)?.takeIf { one -> shown.none { it.key == one.key } }
            val cards = (shown + listOfNotNull(own) + shared.map { it.card } + held?.themes.orEmpty()).filter(::shows)
            if (cards.isEmpty()) left.base.takeIf { suggested.size == it.cards.size } ?: deckOf(suggested) else {
                val zone = ZoneId.systemDefault()
                deckOf(arrangeStories(suggested + cards, Instant.now().atZone(zone).toLocalDate(), zone))
            }
        }
        val all = tables.deck(deck, host, galleryGrant, source, tokens, people,
            shown = open, playback, left, ::recordsOf)
        val choices = remember(host, left.choices, people, held) { StoryChoicesOfHost(host, left.choices, people, ::about) }
        return remember(all, choices, alone) { if (alone != null) all else all?.copy(choices = choices) }
    }

    /** Who [card] is about; nobody for a story of days and places. */
    private fun about(card: StoryCard): Set<String> = when {
        card.years != null -> setOf(card.key.removePrefix(YEARS_KEY))
        card.table != null -> card.table.people.mapTo(HashSet()) { it.key }
        else -> held?.shared.orEmpty().firstOrNull { it.card.key == card.key }?.people.orEmpty()
    }
}
