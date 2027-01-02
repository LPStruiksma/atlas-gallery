package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurestories.TableCandidate
import nl.atlas.gallery.featurestories.TableCell
import nl.atlas.gallery.featurestories.TableFace
import nl.atlas.gallery.featurestories.TableYear
import nl.atlas.gallery.featurestories.TableYears
import nl.atlas.gallery.featurestories.TableYearsPlan
import nl.atlas.gallery.featurestories.TableYearsPlanner
import nl.atlas.gallery.featurestories.YearsCandidate
import nl.atlas.gallery.featurestories.arrangeStories

/*
 * TABLE-1 (#2413): joins what People knows about the named people to the Stories deck, for the gatherings
 * that come back. The planner (featurestories/TableYearsPlanner.kt) says what a gathering is; this file
 * hands it the photos on screen that these people are in, and keeps what it found for as long as the photo
 * list and People stay the same. It works while Stories is open and stops with it. Nothing is stored.
 */

/** One named person's photo that may be in a table. */
internal class TablePhotoOf(val person: String, val name: String, val photo: YearsCandidate)

/** Large enough and sharpest first, a face the owner confirmed before one that was added, then the largest, then the earliest. */
private val bestOfPerson: Comparator<YearsCandidate> = compareBy<YearsCandidate> { it.belowSizeFloor }
    .thenByDescending { it.confirmed }
    .thenByDescending { it.quality ?: -1f }
    .thenByDescending { photo -> photo.face?.let { (it.right - it.left) * (it.bottom - it.top) } ?: 0f }
    .thenBy { it.takenAtMillis }
    .thenBy { it.uri }

/**
 * The photos on screen that [faces] are in and that say when they were taken. A table has no videos,
 * and its small pictures are not turned (#2344): they go by the face alone.
 */
internal fun tablePhotos(person: PersonKey, name: String, faces: PersonYearsFaces, records: RecordsByUri,
                         nowMillis: Long): List<TablePhotoOf> =
    yearsCandidates(faces, records)
        .filter { !it.isVideo && it.face != null && it.takenAtMillis in 1..nowMillis && it.uri.startsWith("content://") }
        .map { TablePhotoOf(person.value, name, it.copy(face = it.face?.copy(eyes = null))) }

internal fun planTables(photos: List<TablePhotoOf>, zone: ZoneId, checkpoint: () -> Unit = {}): TableYearsPlan {
    // The planner takes the photo with the highest number, so each photo gets its place among the person's own.
    val rank = HashMap<TablePhotoOf, Float>()
    photos.groupBy { it.person }.values.forEach { own ->
        checkpoint()
        own.sortedWith(compareBy(bestOfPerson) { it.photo }).forEachIndexed { at, one -> rank[one] = (own.size - at).toFloat() }
    }
    return TableYearsPlanner.plan(photos.groupBy { it.photo.uri }.map { (uri, faces) ->
        TableCandidate(uri, faces.first().photo.takenAtMillis,
            faces.map { TableFace(it.person, it.name, it.photo.face!!, rank.getValue(it)) },
            isHidden = faces.any { it.photo.isHidden }, isTrashed = faces.any { it.photo.isTrashed })
    }, zone, checkpoint)
}

/** One card for each gathering, that of the most years first. */
internal fun tableCards(plan: TableYearsPlan, photos: List<TablePhotoOf>, records: RecordsByUri): List<StoryCard> {
    val byUri = photos.associate { it.photo.uri to it.photo }
    val keys = HashMap<String, Int>()
    return plan.gatherings.map { found ->
        val table = TableYears(found.titleDate, found.people, found.rows.map { row ->
            TableYear(row.year, row.cells.map { shot -> shot?.let {
                val photo = byUri.getValue(it.key)
                TableCell(it.key, photo.takenAtMillis, it.face, photo.aspect)
            } })
        })
        val day = String.format(Locale.ROOT, "table:%02d-%02d", found.titleDate.monthValue, found.titleDate.dayOfMonth)
        val nth = keys.merge(day, 1, Int::plus)!!
        tableCard(if (nth == 1) day else "$day/$nth", table, records)
    }
}

private fun tableCard(key: String, table: TableYears, records: RecordsByUri) = StoryCard(key, table.title, table.span,
    StoryKind.TABLE_YEARS, storyMediaFromAuthorized(table.cells.map { it.uri }.distinct().map { checkNotNull(records.find(it)) }),
    table = table)

/** Which of [uris] are in [records] now: one pass, without a URI string for each of 150,000 photos. */
internal fun presentIn(records: List<MediaRecord>, uris: Set<String>): Set<String> {
    val hashes = uris.mapTo(HashSet()) { it.hashCode() }
    return records.asSequence().filter { it.uriHashCodeWithoutAllocation() in hashes }.map { it.uri }.filterTo(HashSet()) { it in uris }
}

/** For the export of diagnostics: how many gatherings the last look found, and left out for which reason. */
internal object TableYearsCounts {
    class Last(val found: Int, val fewYears: Int, val fewPeople: Int, val people: Int)
    @Volatile var last: Last? = null
    fun line(last: Last?): String = last?.let {
        "found=${it.found} too_few_years=${it.fewYears} too_few_people=${it.fewPeople} named_people=${it.people}"
    } ?: "not looked for this session"
}

/** The gatherings in Stories, and what of an open one may be seen. */
@Stable
internal class TableYearsStories {
    private class Held(
        val tokens: StoryPlanTokens, val generation: String, /** The photos it was made of ([StoriesNow.key]). */ val of: Any?, val cards: List<StoryCard>,
        /** Places of the page that was open meanwhile whose face is no longer this person's: person and photo. */
        val gone: Set<Pair<String, String>>
    )

    private var held by mutableStateOf<Held?>(null, referentialEqualityPolicy())
    /** What the open page showed last: it stays for the moment that a changed library is being read. */
    private var before: Pair<StoryCard, StoryCard>? = null

    private suspend fun plan(host: PeopleDiscoveryHost, galleryGrant: String?, people: PeopleHomeSummary,
                             tokens: StoryPlanTokens, of: Any?, records: RecordsByUri, open: () -> TableYears?): Held? {
        val now = System.currentTimeMillis()
        val photos = ArrayList<TablePhotoOf>()
        for ((person, summary) in people.people) {
            val faces = host.readWhenPeopleFollows(keepWaiting = true) { host.personYears(galleryGrant, person) } ?: return null
            photos += withContext(Dispatchers.Default) { tablePhotos(person, summary.name, faces, records, now) }
        }
        val opened = open()
        return withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val plan = planTables(photos, ZoneId.systemDefault()) { worker.ensureActive() }
            TableYearsCounts.last = TableYearsCounts.Last(plan.found, plan.tooFewYears, plan.tooFewPeople, people.people.size)
            val gone = HashSet<Pair<String, String>>()
            if (opened != null) {
                for (row in opened.years) row.cells.forEachIndexed { at, cell ->
                    if (cell != null) gone += opened.people[at].key to cell.uri
                }
                photos.forEach { gone -= it.person to it.photo.uri }
            }
            Held(tokens, people.sourceGeneration, of, tableCards(plan, photos, records), gone)
        }
    }

    /**
     * [base] with the gatherings in the order of [arrangeStories], and with the open page as it may be seen
     * now ([StoryDeck.table]). They are looked for only while Stories is [shown], again when the photo list or
     * People changed, and leaving Stories stops it.
     */
    @Composable
    fun deck(base: StoryDeck?, host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>,
             tokens: StoryPlanTokens?, people: PeopleHomeSummary?, shown: Boolean, playback: StoryPlaybackState?,
             left: StoriesNow = StoriesNow.everything(source, base),
             recordsOf: suspend (List<MediaRecord>) -> RecordsByUri): StoryDeck? {
        val page = playback?.table
        val generation = people?.sourceGeneration
        LaunchedEffect(tokens, generation, shown, left.key) {
            if (!shown || tokens == null || people == null || left.key == null) return@LaunchedEffect
            if (held?.let { it.tokens == tokens && it.generation == generation && it.of == left.key } == true) return@LaunchedEffect
            plan(host, galleryGrant, people, tokens, left.key, recordsOf(left.source)) { playback?.table?.card?.table }?.let { held = it }
        }
        val held = held?.takeIf { it.tokens == tokens }
        val off = people == null && !host.discoveryOptedIn()
        val card = page?.card
        val seen = remember(card, tokens, galleryGrant != null, people, held, off) {
            if (card == null || galleryGrant == null || off) null
            // The library is being read again: its photos cannot be asked for one moment.
            else if (tokens == null) before?.takeIf { it.first === card }?.second
            else card.seenNow(source, people, held?.gone.orEmpty())
        }
        SideEffect { if (card != null && seen != null) before = card to seen }
        LaunchedEffect(page, card, seen, held, off, tokens) {
            if (page == null || tokens == null) return@LaunchedEffect
            when {
                off -> playback.table = null
                card != null -> if (seen?.table?.cells.isNullOrEmpty()) playback.table = null
                held != null -> held.cards.firstOrNull { it.key == page.key }.let { if (it == null) playback.table = null else page.card = it }
            }
        }
        return remember(base, tokens, held, people, off, seen, left) {
            val live = tokens != null && !storyDeckNeedsPlan(base, tokens)
            val cards = if (off || !live) emptyList() else held?.cards.orEmpty().filter { one ->
                left.shows(one, one.table!!.people.mapTo(HashSet()) { it.key })
            }.mapNotNull { one ->
                val table = one.table!!.visible({ people.nameOf(it, one) }) { _, _ -> true }
                if (table == one.table) one else one.copy(table = table).takeIf { table.enough }
            }
            if (cards.isEmpty() && seen == null) return@remember base
            val all = base?.takeIf { live }?.cards.orEmpty()
            val zone = ZoneId.systemDefault()
            StoryDeck(tokens?.grantEpoch.orEmpty(), tokens?.catalogRevision.orEmpty(),
                arrangeStories(all + cards, Instant.now().atZone(zone).toLocalDate(), zone), table = seen)
        }
    }

    /** The name People has now, or null for somebody who is not in it; the one of [card] while People cannot say. */
    private fun PeopleHomeSummary?.nameOf(person: String, card: StoryCard): String? =
        if (this == null) card.table!!.people.first { it.key == person }.name
        else people[PersonKey(person)]?.name?.takeIf { it.isNotBlank() }

    private fun StoryCard.seenNow(source: List<MediaRecord>, people: PeopleHomeSummary?, gone: Set<Pair<String, String>>): StoryCard {
        val there = presentIn(source, table!!.cells.mapTo(HashSet()) { it.uri })
        val table = table.visible({ people.nameOf(it, this) }) { person, uri -> uri in there && (person to uri) !in gone }
        return copy(table = table, items = items.filter { it.uri in there })
    }
}
