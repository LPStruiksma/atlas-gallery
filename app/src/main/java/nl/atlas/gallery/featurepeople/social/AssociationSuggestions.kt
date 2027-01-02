package nl.atlas.gallery.featurepeople.social

import java.time.Instant
import java.time.ZoneId
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonRoleWords
import nl.atlas.gallery.featurepeople.groups.groupLabelKey

/** A photo or video with at least two [people] on it; for a video also when they are in different frames. */
class SharedMedia(val mediaKey: String, /** When it was taken; null when nobody knows. */ val takenMs: Long?, val people: Set<String>)

/** Per person the days on which they are in a photo or video with somebody: who that was on each of them. */
class CompanyDays(val of: Map<String, List<Set<String>>>) {
    companion object {
        private const val DAY_BEGINS_AT = 5L
        private const val NO_DATE = Long.MIN_VALUE

        /**
         * A party of fifty photos is one day. A night out belongs to the day it began; media without a date is
         * one day together, as nobody can say how many it was.
         */
        fun of(shared: List<SharedMedia>, zone: ZoneId): CompanyDays {
            val days = HashMap<String, HashMap<Long, MutableSet<String>>>()
            for (media in shared) {
                val day = media.takenMs?.let {
                    Instant.ofEpochMilli(it).atZone(zone).minusHours(DAY_BEGINS_AT).toLocalDate().toEpochDay()
                } ?: NO_DATE
                for (person in media.people) days.getOrPut(person) { HashMap() }.getOrPut(day) { LinkedHashSet() }
                    .addAll(media.people - person)
            }
            return CompanyDays(days.mapValues { it.value.values.toList() })
        }
    }
}

/**
 * [label] may fit a person: on [days] of their [ofDays] days in company they were with somebody who
 * has it, namely [with] (person keys, the most seen first).
 */
data class AssociationSuggestion(val label: String, val days: Int, val ofDays: Int, val with: List<String>)

/**
 * PEOPLE-GROUPS-2 (#2548): which association somebody may have, going by the people they are photographed
 * with. It only ever offers; the owner decides. What counts is what the owner wrote down about the
 * others, never another suggestion, so that one mistake cannot grow into a circle.
 *
 * Somebody who is always there (a partner, a small child, the owner) would hand their own
 * associations to everybody. So a member who is as much with people the owner placed elsewhere says
 * nothing, it has to hold without the one member who is there most, and it has to stand out against
 * those other people.
 */
object AssociationSuggestions {
    private const val MIN_DAYS = 3
    private const val MIN_SHARE = 0.6
    /** While nobody is placed elsewhere yet there is nothing to compare with. */
    private const val MIN_SHARE_ALONE = 0.75
    private const val MIN_SHARE_WITHOUT_BEST = 0.3
    /** One day with somebody is chance. */
    private const val MIN_DAYS_WITH_MEMBER = 2
    private const val MIN_MEMBERS = 2
    private const val MIN_OTHERS = 2
    private const val STANDS_OUT = 2.0
    /** A member who is there on more than this share of the days of the others is there for everybody. */
    private const val EVERYWHERE = 0.2
    const val MAX = 2

    /** Whether [state] holds anything to go by; without it nobody has to read who is with whom. */
    fun possible(state: PersonGroupState): Boolean = membersOf(state).values.any { it.people.size >= MIN_MEMBERS }

    fun of(person: String, state: PersonGroupState, company: CompanyDays, declined: Set<String> = emptySet()): List<AssociationSuggestion> {
        val days = company.of[person].orEmpty()
        if (days.size < MIN_DAYS) return emptyList()
        val own = state.members[person]?.labels().orEmpty().mapTo(HashSet(), ::groupLabelKey)
        return membersOf(state).entries.filter { it.key !in own && it.key !in declined }.mapNotNull { (_, group) ->
            val others = elsewhere(person, group, state, company)
            val members = (group.people - person).filterTo(LinkedHashSet()) { member ->
                others.isEmpty() || others.map { days -> days.count { member in it }.toDouble() / days.size }.middle() <= EVERYWHERE
            }
            val met = members.associateWith { member -> days.count { member in it } }
                .filterValues { it >= MIN_DAYS_WITH_MEMBER }.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
            if (met.size < MIN_MEMBERS) return@mapNotNull null
            // Only the days of those who are named as the reason.
            val hits = days.count { day -> day.any(met::contains) }
            val share = hits.toDouble() / days.size
            if (hits < MIN_DAYS || share < MIN_SHARE) return@mapNotNull null
            val withoutBest = met.drop(1)
            if (days.count { day -> day.any(withoutBest::contains) } < maxOf(2.0, MIN_SHARE_WITHOUT_BEST * days.size))
                return@mapNotNull null
            val odds = (hits + 0.5) / (days.size - hits + 0.5)
            val strength = if (others.isEmpty()) { if (share < MIN_SHARE_ALONE) return@mapNotNull null else odds }
                else {
                    val usual = others.map { theirs -> (theirs.count { day -> day.any(members::contains) } + 0.5) / (theirs.size + 1) }.average()
                    (odds / (usual / (1 - usual))).also { if (it < STANDS_OUT) return@mapNotNull null }
                }
            strength to AssociationSuggestion(group.label, hits, days.size, met)
        }.sortedWith(compareByDescending<Pair<Double, AssociationSuggestion>> { it.first }.thenBy { groupLabelKey(it.second.label) })
            .map { it.second }.take(MAX)
    }

    /** The days of the people whom the owner placed elsewhere, and not in [group]; none while they are too few to compare with. */
    private fun elsewhere(person: String, group: Group, state: PersonGroupState, company: CompanyDays): List<List<Set<String>>> =
        state.members.filter { (key, labels) ->
            key != person && key !in group.people && (labels.groups.isNotEmpty() || PersonRoleWords.isFamily(labels.relationship))
        }.keys.mapNotNull { other -> company.of[other]?.takeIf { it.size >= MIN_DAYS } }
            .takeIf { it.size >= MIN_OTHERS }.orEmpty()

    /** Of these people the one in the middle: a partner among them, who sees everybody, does not move it. */
    private fun List<Double>.middle(): Double = sorted()[(size - 1) / 2]

    private class Group(val label: String, val people: Set<String>)

    /** By the folded word; written as most of its people have it. Roles say who somebody is, not whom they belong to. */
    private fun membersOf(state: PersonGroupState): Map<String, Group> =
        state.members.entries.flatMap { (person, labels) -> labels.groups.map { it to person } }
            .groupBy { groupLabelKey(it.first) }.mapValues { (_, given) ->
                Group(given.groupingBy { it.first }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first().key,
                    given.mapTo(LinkedHashSet()) { it.second })
            }
}
