package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** A minimal, authorized, read-only projection. Never persist this as a second media catalogue. */
data class StoryMedia(
    val uri: String,
    val takenAtMillis: Long,
    val isVideo: Boolean = false,
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val isTrashed: Boolean = false,
    /** TRIP-ROUTE (#1786): where it was taken, read on this phone; null when unknown. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Width / height when the provider reported both, for real-shape rows. */
    val aspect: Float? = null,
    /** What the time says: only a story about the hour needs more than the day. */
    val date: StoryDate = StoryDate.TIME,
    val isScreenshot: Boolean = false
)

/** The moment it was taken, only the day, or no more than when the file was written. */
enum class StoryDate { TIME, DAY, FILE }

/** Both strings must change when MediaStore or the current selected-media grant changes. */
data class StoryCatalog(
    val grantEpoch: String,
    val catalogRevision: String,
    val media: List<StoryMedia>
)

/** Optional preference projection: applies to automatic suggestions, not deliberate manual stories. */
data class StorySuggestionPolicy(
    val enabled: Boolean = true,
    val excludedDates: Set<LocalDate> = emptySet(),
    val excludedUris: Set<String> = emptySet(),
    /** Photos of one moment give a story one photo. */
    val onePerMoment: Boolean = true
)

data class ManualStory(
    val id: String,
    val title: String,
    val orderedUris: List<String>
)

enum class StoryKind {
    ON_THIS_DAY, LAST_MONTH, FAVORITES, MANUAL, TRIP, PERSON_YEARS, TABLE_YEARS,
    THIS_WEEK, SEASON, YEAR, BIG_DAY, PLACE, TIME_OF_DAY, VIDEOS,
    PAIR, TOGETHER, SOMEBODY_NEW, BIRTHDAY, THEME, GROUP
}

data class StoryCard(
    val key: String,
    val title: String,
    val caption: String,
    val kind: StoryKind,
    val items: List<StoryMedia>,
    val missingCount: Int = 0,
    /**
     * TRIP-ROUTE (#1786): set only for a trip with at least two distinct GPS
     * day stops. Such a story opens on its route page; any other story,
     * including a trip with fewer stops, opens the player directly.
     */
    val route: TripRoute? = null,
    /** YEARS-1 (#586): set only for a person through the years; [items] are then its photos in order. */
    val years: PersonYears? = null,
    /** TABLE-1 (#2413): set only for a gathering that comes back; [items] are then its photos, each once, by year. */
    val table: TableYears? = null,
    /** What the source says for its place on the page; null for the first kinds, which [arrangeStories] knows. */
    val rank: StoryRank? = null,
    /** Set when another story on the page already shows the usual cover. */
    val otherCover: StoryMedia? = null
) {
    /** A person's years, and a gathering's, show how it is now. */
    val cover: StoryMedia get() = years?.let { items[it.story.frames.indexOf(it.story.stops.last().best)] }
        ?: table?.let { items.last() }
        ?: otherCover ?: items.firstOrNull { it.isFavorite } ?: items.first()
}

/** A computed view, NOT an authorization token or a durable story database. */
data class StoryDeck(
    val grantEpoch: String,
    val catalogRevision: String,
    val cards: List<StoryCard>,
    /** TABLE-1 (#2413): the open gathering as it may be seen now, also when it is no longer among [cards]. */
    val table: StoryCard? = null,
    /** STORY-4 (#2555): what can be left out, and what is; null where a story is not part of the page. */
    val choices: StoryChoicesOnPage? = null
)

/** A UI holding a stale projection must render nothing, never stale thumbnails. */
fun currentStoryCardsOrEmpty(
    deck: StoryDeck?, currentGrantEpoch: String?, currentCatalogRevision: String?
): List<StoryCard> = if (
    deck != null && !currentGrantEpoch.isNullOrBlank() &&
    !currentCatalogRevision.isNullOrBlank() &&
    deck.grantEpoch == currentGrantEpoch && deck.catalogRevision == currentCatalogRevision
) deck.cards else emptyList()

private const val MAX_SLIDES = 24
private const val MAX_PER_DAY = 3
private const val MAX_MANUAL_STORIES = 24
private const val MAX_MANUAL_URIS = 64

/** A deck, and everything a suggested story may use: what the other sources go on with. */
internal class StoryPlan(val deck: StoryDeck, val pool: List<StoryMedia>)

/** Original, bounded offline recap selection; never implies machine-rated "best" memories. */
fun planStories(
    catalog: StoryCatalog,
    currentGrantEpoch: String?,
    nowMillis: Long,
    zone: ZoneId,
    manualStories: List<ManualStory> = emptyList(),
    cancellationCheckpoint: (() -> Unit)? = null,
    suggestionPolicy: StorySuggestionPolicy = StorySuggestionPolicy()
): StoryDeck = planStoriesWithPool(catalog, currentGrantEpoch, nowMillis, zone, manualStories, cancellationCheckpoint,
    suggestionPolicy).deck

internal fun planStoriesWithPool(
    catalog: StoryCatalog,
    currentGrantEpoch: String?,
    nowMillis: Long,
    zone: ZoneId,
    manualStories: List<ManualStory> = emptyList(),
    cancellationCheckpoint: (() -> Unit)? = null,
    suggestionPolicy: StorySuggestionPolicy = StorySuggestionPolicy()
): StoryPlan {
    if (catalog.grantEpoch.isBlank() || catalog.catalogRevision.isBlank() ||
        catalog.grantEpoch != currentGrantEpoch || nowMillis <= 0L
    ) return StoryPlan(StoryDeck(catalog.grantEpoch, catalog.catalogRevision, emptyList()), emptyList())

    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val lastMonth = YearMonth.from(today).minusMonths(1)
    val recentStart = today.minusDays(119)
    val matchingDay = mutableMapOf<LocalDate, MutableList<StoryMedia>>()
    val lastMonthDays = mutableMapOf<LocalDate, MutableList<StoryMedia>>()
    val favoriteDays = mutableMapOf<LocalDate, MutableList<StoryMedia>>()
    // Duplicate catalogue rows can disagree on visibility after a provider refresh.
    // A hidden/trashed row for a URI vetoes *every* copy, regardless of input order.
    val blockedUris = HashSet<String>()
    catalog.media.forEachIndexed { index, item ->
        if ((index and 1023) == 0) cancellationCheckpoint?.invoke()
        if ((item.isHidden || item.isTrashed) && safeContentUri(item.uri)) {
            blockedUris.add(item.uri)
        }
    }
    val seen = HashSet<String>()
    val manualUris = manualStories.take(MAX_MANUAL_STORIES).flatMap {
        it.orderedUris.take(MAX_MANUAL_URIS)
    }.filter(::safeContentUri).toSet()
    val availableManual = HashMap<String, StoryMedia>()
    // TRIP-ROUTE (#1786): everything that may be suggested, for the trip finder and the other sources.
    val pool = ArrayList<StoryMedia>()
    fun add(days: MutableMap<LocalDate, MutableList<StoryMedia>>, date: LocalDate, item: StoryMedia) {
        if (suggestionPolicy.onePerMoment) days.getOrPut(date) { ArrayList() } += item else addBounded(days, date, item)
    }

    catalog.media.forEachIndexed { index, item ->
        if ((index and 1023) == 0) cancellationCheckpoint?.invoke()
        if (!safeContentUri(item.uri) || item.uri in blockedUris || !seen.add(item.uri)) {
            return@forEachIndexed
        }
        // A future or unknown timestamp never becomes a suggested memory.
        if (item.takenAtMillis <= 0L || item.takenAtMillis > nowMillis) {
            if (item.uri in manualUris) availableManual[item.uri] = item
            return@forEachIndexed
        }
        // Avoid calendar conversions for rows that can contribute to neither
        // suggestions nor a deliberate manual story.
        val requestedManually = item.uri in manualUris
        val eligibleForSuggestion = suggestionPolicy.enabled && !item.isScreenshot &&
            item.uri !in suggestionPolicy.excludedUris
        if (!eligibleForSuggestion && !requestedManually) return@forEachIndexed
        val date = runCatching {
            Instant.ofEpochMilli(item.takenAtMillis).atZone(zone).toLocalDate()
        }.getOrNull() ?: return@forEachIndexed
        if (requestedManually) availableManual[item.uri] = item
        if (eligibleForSuggestion && date !in suggestionPolicy.excludedDates) {
            pool += item
            if (date.isBefore(today) && date.month == today.month && date.dayOfMonth == today.dayOfMonth) {
                add(matchingDay, date, item)
            }
            // Compare scalar fields instead of allocating a YearMonth per row.
            if (date.year == lastMonth.year && date.monthValue == lastMonth.monthValue) {
                add(lastMonthDays, date, item)
            }
            if (item.isFavorite && !date.isBefore(recentStart) && !date.isAfter(today)) {
                add(favoriteDays, date, item)
            }
        }
    }
    cancellationCheckpoint?.invoke()

    if (suggestionPolicy.onePerMoment) for (days in listOf(matchingDay, lastMonthDays, favoriteDays)) {
        cancellationCheckpoint?.invoke()
        days.replaceAll { _, items -> bestMomentsOf(items, MAX_PER_DAY) }
    }

    val cards = mutableListOf<StoryCard>()
    val thisDay = balanced(matchingDay, 18)
    if (thisDay.size >= 3) cards += StoryCard(
        key = "suggested:on-this-day", title = "On this day",
        caption = "Moments from this date in past years", kind = StoryKind.ON_THIS_DAY,
        items = thisDay
    )
    val monthItems = balanced(lastMonthDays, MAX_SLIDES)
    if (monthItems.size >= 4) cards += StoryCard(
        key = "suggested:last-month", title = lastMonth.month.name.lowercase(Locale.ROOT)
            .replaceFirstChar { it.titlecase(Locale.ROOT) } + " recap",
        caption = "A look back at last month", kind = StoryKind.LAST_MONTH,
        items = monthItems
    )
    val favorites = balanced(favoriteDays, MAX_SLIDES)
    if (favorites.size >= 4) cards += StoryCard(
        key = "suggested:favorites", title = "Favorite moments",
        caption = "Favorites captured in the last 120 days", kind = StoryKind.FAVORITES,
        items = favorites
    )
    // Without one known position there can be no trip; skip the finder (and its checkpoints).
    val trips = if (pool.none { it.latitude != null }) emptyList()
        else TripFinder.find(pool, zone) { cancellationCheckpoint?.invoke() }
    for (trip in trips) {
        val route = buildTripRoute(trip, zone) ?: continue
        cards += StoryCard(
            key = "trip:" + route.firstDate + ":" + route.lastDate,
            title = tripDateTitle(route.firstDate, route.lastDate),
            caption = tripMetaLine(route), kind = StoryKind.TRIP,
            items = tripPlayItems(route), route = route.takeIf { it.hasRoute }
        )
    }
    val manualIds = HashSet<String>()
    for (definition in manualStories.take(MAX_MANUAL_STORIES)) {
        val id = definition.id.trim()
        if (id.isBlank() || id.length > 80 || !manualIds.add(id)) continue
        val cleanTitle = definition.title.trim().replace(Regex("\\s+"), " ").take(80)
        if (cleanTitle.isBlank()) continue
        val requested = definition.orderedUris.take(MAX_MANUAL_URIS).distinct()
        val resolved = requested.mapNotNull(availableManual::get)
        if (resolved.isEmpty()) continue
        cards += StoryCard(
            key = "manual:" + id, title = cleanTitle,
            caption = "Your collection", kind = StoryKind.MANUAL,
            items = resolved, missingCount = requested.size - resolved.size
        )
    }
    cancellationCheckpoint?.invoke()
    return StoryPlan(StoryDeck(catalog.grantEpoch, catalog.catalogRevision, cards), pool)
}

internal fun safeContentUri(value: String): Boolean = value.startsWith("content://") &&
    value.length in 11..2048 && value.none { it == '\n' || it == '\r' || it == '\u0000' }

/** Same total ordering as favorite-descending, time-descending, URI-ascending. */
private fun compareStoryCandidates(a: StoryMedia, b: StoryMedia): Int {
    if (a.isFavorite != b.isFavorite) return if (a.isFavorite) -1 else 1
    val byTime = b.takenAtMillis.compareTo(a.takenAtMillis)
    return if (byTime != 0) byTime else a.uri.compareTo(b.uri)
}

/** Keep only three candidates per day, without rebuilding a comparator chain or
 * re-sorting the whole bounded list on every catalogue item. */
private fun addBounded(
    buckets: MutableMap<LocalDate, MutableList<StoryMedia>>, date: LocalDate, item: StoryMedia
) {
    val slot = buckets.getOrPut(date) { ArrayList(MAX_PER_DAY) }
    var position = 0
    while (position < slot.size && compareStoryCandidates(slot[position], item) <= 0) {
        position++
    }
    if (position >= MAX_PER_DAY) return
    slot.add(position, item)
    if (slot.size > MAX_PER_DAY) slot.removeAt(MAX_PER_DAY)
}

/** Round-robin calendar days avoids one camera burst monopolizing the recap. */
private fun balanced(buckets: Map<LocalDate, List<StoryMedia>>, limit: Int): List<StoryMedia> {
    val dates = buckets.keys.sorted()
    val out = ArrayList<StoryMedia>(limit)
    for (round in 0 until MAX_PER_DAY) {
        for (date in dates) {
            buckets.getValue(date).getOrNull(round)?.let(out::add)
            if (out.size == limit) return out.sortedWith(
                compareBy<StoryMedia> { it.takenAtMillis }.thenBy { it.uri })
        }
    }
    return out.sortedWith(compareBy<StoryMedia> { it.takenAtMillis }.thenBy { it.uri })
}
