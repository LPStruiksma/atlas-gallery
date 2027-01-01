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
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featureplaces.SameSpotService
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryChoice
import nl.atlas.gallery.featurestories.StoryChoiceRow
import nl.atlas.gallery.featurestories.StoryChoices
import nl.atlas.gallery.featurestories.StoryChoicesOnPage
import nl.atlas.gallery.featurestories.StoryChoicesRead
import nl.atlas.gallery.featurestories.StoryDate
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.label
import nl.atlas.gallery.featurestories.storyChoicesFor

/*
 * STORY-4 (#2555): Stories without what the owner left out. The photos with somebody who is left out, and
 * those of a day that is, are taken out of the list before anything is planned, so no story has them and
 * none has them as its cover.
 */

/** Everything Stories is made of now. */
internal class StoriesNow(
    /** Null while the choices are not read yet. */
    val choices: StoryChoices?,
    /** The photos stories may have. */
    val source: List<MediaRecord>,
    /** Null while it is not known which photos those are: nothing is shown then. */
    val base: StoryDeck?,
    /** Another one for another [source]; the stories about people are planned again for it. */
    val key: Any?,
    /** The photos that were taken out because of a person. */
    private val gone: Set<String> = emptySet(),
    /** False for the moment in which a new choice is being worked out. */
    val settled: Boolean = true
) {
    private val zone = ZoneId.systemDefault()

    /** Whether [card], planned a moment ago perhaps, may be on the page. */
    fun shows(card: StoryCard, about: Set<String>): Boolean {
        val choices = choices ?: return false
        return choices.allows(card, about) && (card.kind == StoryKind.MANUAL || gone.isEmpty() && choices.days.isEmpty() ||
            card.items.none { it.uri in gone || choices.days.isNotEmpty() && it.dayIn(zone) in choices.days })
    }

    companion object {
        /** Stories with every photo there is. */
        fun everything(source: List<MediaRecord>, base: StoryDeck?, choices: StoryChoices = StoryChoices(), settled: Boolean = true) =
            StoriesNow(choices, source, base, "all", settled = settled)
    }
}

private fun StoryMedia.dayIn(zone: ZoneId): LocalDate = Instant.ofEpochMilli(takenAtMillis).atZone(zone).toLocalDate()

/** [source] without [gone] and without what was taken on one of [days]. */
internal fun storySource(source: List<MediaRecord>, gone: Collection<MediaRecord>, days: Set<LocalDate>, zone: ZoneId,
                         checkpoint: () -> Unit = {}): List<MediaRecord> {
    val out = Collections.newSetFromMap(IdentityHashMap<MediaRecord, Boolean>()).apply { addAll(gone) }
    val times = days.map { day ->
        day.atStartOfDay(zone).toInstant().toEpochMilli() until day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    return source.filterIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        record !in out && times.none { record.takenAtMillis in it }
    }
}

@Stable
internal class StoriesLeftOut {
    private class Held(val tokens: StoryPlanTokens, val choices: StoryChoices, val source: List<MediaRecord>,
                       val base: StoryDeck, val gone: Set<String>)

    private var held by mutableStateOf<Held?>(null, referentialEqualityPolicy())
    /** What the page last stood for: a new choice may start from it, a new photo list may not. */
    private var stoodFor: StoryChoices? = null

    private val StoryChoices.takesPhotos get() = people.isNotEmpty() || days.isNotEmpty()

    @Composable
    fun now(base: StoryDeck?, host: PeopleDiscoveryHost, galleryGrant: String?, source: List<MediaRecord>, tokens: StoryPlanTokens?,
            people: PeopleHomeSummary?, overview: Boolean, recordsOf: suspend (List<MediaRecord>) -> RecordsByUri): StoriesNow {
        LaunchedEffect(host, overview) { if (overview) withContext(Dispatchers.IO) { host.storyChoices.load() } }
        val read by host.storyChoices.state.collectAsState()
        val choices = when (val now = read) {
            StoryChoicesRead.NotYet -> null
            // Its holder says why; the file is kept, and nothing can be left out or brought back meanwhile.
            is StoryChoicesRead.Unreadable -> StoryChoices()
            is StoryChoicesRead.Ready -> now.choices
        }
        val context = LocalContext.current
        val places = remember(context) { SameSpotService.create(context) }
        val off = people == null && !host.discoveryOptedIn()
        LaunchedEffect(tokens, base, choices, people?.sourceGeneration, off, overview) {
            if (choices?.takesPhotos != true) { held = null; return@LaunchedEffect }
            if (tokens == null || base == null || storyDeckNeedsPlan(base, tokens) || !overview) return@LaunchedEffect
            // Until People answers it is not known which photos somebody is on.
            if (choices.people.isNotEmpty() && people == null && !off) return@LaunchedEffect
            val gone = HashSet<String>()
            if (!off) for (key in choices.people) PersonKey(key).let { person ->
                host.readWhenPeopleFollows(keepWaiting = people?.people?.containsKey(person) == true) {
                    host.personYears(galleryGrant, person)
                }?.uris?.filterNotNullTo(gone)
            }
            val index = recordsOf(source)
            val zone = ZoneId.systemDefault()
            held = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                val left = storySource(source, gone.mapNotNull(index::find), choices.days, zone) { worker.ensureActive() }
                val planned = planStoryDeck(left, tokens, System.currentTimeMillis(), zone, location = { record ->
                    places.knownLocation(record)?.let { it.latitude to it.longitude }
                }) { worker.ensureActive() }
                Held(tokens, choices, left, planned.copy(cards = planned.cards.filter { it.kind != StoryKind.MANUAL } +
                    base.cards.filter { it.kind == StoryKind.MANUAL }), gone)
            }
        }
        val held = held?.takeIf { it.tokens == tokens }
        val now = remember(base, source, tokens, choices, held) {
            when {
                choices == null -> StoriesNow(null, source, null, null, settled = false)
                !choices.takesPhotos -> StoriesNow.everything(source, base, choices)
                held != null -> StoriesNow(choices, held.source, held.base, held, held.gone, settled = held.choices == choices)
                stoodFor?.takesPhotos == false && stoodFor != choices -> StoriesNow.everything(source, base, choices, settled = false)
                else -> StoriesNow(choices, source, null, null, settled = false)
            }
        }
        SideEffect { if (now.settled) stoodFor = choices }
        return now
    }
}

/** What the page offers for its stories; [about] says who each of them is about. */
internal class StoryChoicesOfHost(
    private val host: PeopleDiscoveryHost, private val choices: StoryChoices?, private val people: PeopleHomeSummary?,
    private val about: (StoryCard) -> Set<String>
) : StoryChoicesOnPage {
    private fun row(choice: StoryChoice) =
        choice.label { people?.people?.get(PersonKey(it))?.name?.takeIf(String::isNotBlank) }?.let { StoryChoiceRow(choice, it) }

    override val leftOut: List<StoryChoiceRow>? = choices?.all?.asReversed()?.mapNotNull(::row)

    override fun offered(card: StoryCard, shown: StoryMedia?): List<StoryChoiceRow> {
        val zone = ZoneId.systemDefault()
        val day = (if (shown != null) listOf(shown) else card.items).takeIf { all -> all.none { it.date == StoryDate.FILE } }
            ?.mapTo(HashSet()) { it.dayIn(zone) }?.singleOrNull()
        return storyChoicesFor(card, about(card), day).mapNotNull(::row)
    }

    override suspend fun leaveOut(choice: StoryChoice) = withContext(Dispatchers.IO) { host.storyChoices.change { it + choice } }
    override suspend fun bringBack(choice: StoryChoice) = withContext(Dispatchers.IO) { host.storyChoices.change { it - choice } }
}
