package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Why a story may stand high today: [today] is how well it fits the date, [matters] how much it is about people and days that count. Both 0 to 1. */
data class StoryRank(val today: Float, val matters: Float)

/** The kinds that make way when they mostly repeat another story. */
private val GIVES_WAY = setOf(StoryKind.THIS_WEEK, StoryKind.SEASON, StoryKind.YEAR, StoryKind.BIG_DAY, StoryKind.PLACE,
    StoryKind.TIME_OF_DAY, StoryKind.VIDEOS, StoryKind.PAIR, StoryKind.THEME)
private const val REPEATS = 0.6

/** Whether [kind] is left out when it mostly repeats a story of kind [other]. */
private fun givesWay(kind: StoryKind, other: StoryKind): Boolean = other != StoryKind.PERSON_YEARS &&
    // Everybody together is less than the same people under the owner's own word.
    (kind in GIVES_WAY || kind == StoryKind.TOGETHER && other == StoryKind.GROUP)

/** Whether most of these photos are in [others] already. */
internal fun Set<String>.repeats(others: Set<String>): Boolean = count { it in others } >= REPEATS * size

/** A number from 0 to 1 that belongs to [key] for one week, Monday to Sunday: how stories take turns. */
internal fun weeklyTurn(key: String, today: LocalDate): Float {
    var x = key.hashCode().toLong() * 1_000_003L + Math.floorDiv(today.toEpochDay() + 3, 7L)
    x = (x xor (x ushr 33)) * -0xae502812aa7333L
    x = (x xor (x ushr 33)) * -0x3b314601e57a13adL
    x = x xor (x ushr 33)
    return (x ushr 40) / (1L shl 24).toFloat()
}

/** How far [today] is from the nearest anniversary of [date], in days. */
internal fun daysFromAnniversary(date: LocalDate, today: LocalDate): Int =
    (-1..1).map { date.plusYears((today.year - date.year + it).toLong()) }
        .filter { it > date }
        .minOf { abs(ChronoUnit.DAYS.between(it, today)).toInt() }

private fun rankOf(card: StoryCard, today: LocalDate, zone: ZoneId): StoryRank = card.rank ?: when (card.kind) {
    StoryKind.ON_THIS_DAY -> StoryRank(1f, 0.7f)
    StoryKind.LAST_MONTH -> StoryRank(if (today.dayOfMonth <= 7) 0.8f else 0.3f, 0.5f)
    StoryKind.FAVORITES -> StoryRank(0.3f, 0.7f)
    StoryKind.PERSON_YEARS -> StoryRank(0.3f, 0.8f)
    // A dinner that comes back matters most around its own date.
    StoryKind.TABLE_YEARS -> {
        val days = daysFromAnniversary(card.table!!.date.atYear(today.year - 2), today)
        StoryRank(if (days <= 14) 1f else if (days <= 30) 0.6f else 0.3f, 0.9f)
    }
    StoryKind.TRIP -> {
        fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val sinceEnd = ChronoUnit.DAYS.between(day(card.items.maxOf { it.takenAtMillis }), today)
        val anniversary = daysFromAnniversary(day(card.items.minOf { it.takenAtMillis }), today)
        StoryRank(if (sinceEnd <= 21) 0.9f else if (anniversary <= 5) 0.8f else 0.2f, 0.6f)
    }
    else -> StoryRank(0.2f, 0.5f)
}

/**
 * The order of "Suggested". The best story of today stands first; after it kinds alternate, a kind
 * that already has cards waits longer, and the rest take turns by the week. A new kind of story
 * that mostly repeats another one is left out; one person's years are the exception, as everything
 * with people is part of somebody's years. The user's own stories close the page, in their
 * order. The same cards on the same day always give the same page.
 */
fun arrangeStories(cards: List<StoryCard>, today: LocalDate, zone: ZoneId): List<StoryCard> {
    class Candidate(val card: StoryCard, val score: Float, val uris: Set<String>)
    val (own, suggested) = cards.partition { it.kind == StoryKind.MANUAL }
    val left = suggested.map { card ->
        val rank = rankOf(card, today, zone)
        Candidate(card, 0.5f * rank.today + 0.35f * rank.matters + 0.15f * weeklyTurn(card.key, today),
            card.items.mapTo(HashSet()) { it.uri })
    }.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.card.key }).toMutableList()
    val stays = left.filter { it.card.kind !in GIVES_WAY && it.card.kind != StoryKind.PERSON_YEARS }
    val placed = ArrayList<Candidate>()
    val perKind = HashMap<StoryKind, Int>()
    while (left.isNotEmpty()) {
        val last = placed.lastOrNull()?.card?.kind
        val next = left.maxBy {
            it.score - 0.12f * (perKind[it.card.kind] ?: 0) - if (it.card.kind == last) 0.25f else 0f
        }
        left -= next
        val repeats = (stays + placed).any { other -> givesWay(next.card.kind, other.card.kind) && next.uris.repeats(other.uris) }
        if (repeats) continue
        placed += next
        perKind.merge(next.card.kind, 1, Int::plus)
    }
    val covers = HashSet<String>()
    return (placed.map { it.card } + own).map { card -> card.withCoverNotIn(covers).also { covers += it.cover.uri } }
}

/** Two stories of one day would show the same photo twice; the later one takes another of its own. */
private fun StoryCard.withCoverNotIn(taken: Set<String>): StoryCard {
    if (years != null || table != null || cover.uri !in taken) return this
    val free = items.filter { it.uri !in taken }
    val photos = free.filter { !it.isVideo }.ifEmpty { free }
    return copy(otherCover = photos.firstOrNull { it.isFavorite } ?: photos.getOrNull(photos.size / 2) ?: return this)
}
