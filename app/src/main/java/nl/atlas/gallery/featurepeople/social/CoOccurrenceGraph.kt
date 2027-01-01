package nl.atlas.gallery.featurepeople.social

import java.time.Instant
import java.time.ZoneId
import java.util.Collections

/**
 * Pure projection: direct counts refer to exact moments, contextual counts to anchored
 * sessions. No store access, authorization, identity inference, or persistent state.
 */
class CoOccurrenceGraph private constructor(
    private val token: CoOccurrenceToken,
    private val people: List<String>,
    private val personIndex: Map<String, Int>,
    private val moments: List<Moment>,
    private val postings: Array<IntArray>,
    private val neighbors: Array<List<CoOccurrencePair>>
) {
    // Sorted by absolute person ordinal (one-based); sign carries provenance.
    private class Moment(
        val key: CoOccurrenceMomentKey,
        val revision: String,
        val date: Long?,
        val members: IntArray
    )

    fun pairs(current: CoOccurrenceToken, personKey: String): CoOccurrenceResult<List<CoOccurrencePair>> {
        if (current != token) return CoOccurrenceResult.Unavailable(tokenFailure(token, current))
        return CoOccurrenceResult.Available(personIndex[personKey]?.let { neighbors[it] } ?: emptyList())
    }

    /** ALL selected stable keys at the same moment; returns only selected provenance. */
    fun exact(current: CoOccurrenceToken, selected: Set<String>): CoOccurrenceResult<List<CoOccurrenceEvidence>> {
        if (current != token) return CoOccurrenceResult.Unavailable(tokenFailure(token, current))
        if (selected.isEmpty()) return CoOccurrenceResult.Available(emptyList())
        val ids = selected.map { personIndex[it] ?: return CoOccurrenceResult.Available(emptyList()) }.sorted()
        val shortest = ids.minByOrNull { postings[it].size }!!
        val result = ArrayList<CoOccurrenceEvidence>()
        for (index in postings[shortest]) {
            if (ids.any { postings[it].binarySearch(index) < 0 }) continue
            val m = moments[index]
            val evidence = LinkedHashMap<String, CoOccurrenceProvenance>()
            var position = 0
            for (id in ids) {
                while (ordinal(m.members[position]) < id) position++
                evidence[people[id]] = if (m.members[position] > 0) CoOccurrenceProvenance.CONFIRMED
                    else CoOccurrenceProvenance.MATCHED
            }
            result.add(CoOccurrenceEvidence(m.key, m.revision, m.date, Collections.unmodifiableMap(evidence)))
        }
        return CoOccurrenceResult.Available(Collections.unmodifiableList(result))
    }

    /**
     * PEOPLE-GROUPS-2 (#2548): per person the days on which they are in one photo or one video with somebody,
     * and who that was. A party of fifty photos is one day. A night out belongs to the day it began;
     * media without a date is one day together, as nobody can say how many it was. [hidden] are the
     * media keys of hidden photos and videos: they say nothing.
     */
    fun company(current: CoOccurrenceToken, zone: ZoneId, hidden: Set<String> = emptySet()): CoOccurrenceResult<CompanyDays> {
        if (current != token) return CoOccurrenceResult.Unavailable(tokenFailure(token, current))
        val days = Array(people.size) { HashMap<Long, MutableSet<String>>() }
        var i = 0
        while (i < moments.size) {
            // The frames of one video stand next to each other: together in it is together.
            val first = moments[i]
            val members = LinkedHashSet<Int>()
            while (i < moments.size && moments[i].key.mediaKey == first.key.mediaKey) {
                for (member in moments[i].members) members.add(ordinal(member))
                i++
            }
            if (members.size < 2 || first.key.mediaKey in hidden) continue
            val day = first.date?.let {
                Instant.ofEpochMilli(it).atZone(zone).minusHours(DAY_BEGINS_AT).toLocalDate().toEpochDay()
            } ?: NO_DATE
            for (person in members) days[person].getOrPut(day) { LinkedHashSet() }
                .addAll(members.filter { it != person }.map { people[it] })
        }
        return CoOccurrenceResult.Available(CompanyDays(people.indices.filter { days[it].isNotEmpty() }
            .associate { people[it] to days[it].values.toList() }))
    }

    private class Counts {
        var photos = 0
        var frames = 0
        var sessions = 0
        var first: Long? = null
        var last: Long? = null
        var firstSession: Long? = null
        var lastSession: Long? = null

        fun direct(m: Moment) {
            if (m.key.frameMs == null) photos++ else frames++
            m.date?.let { d -> first = minOf(first ?: d, d); last = maxOf(last ?: d, d) }
        }

        fun session(anchor: Long) {
            sessions++
            if (firstSession == null) firstSession = anchor
            lastSession = anchor
        }

        fun forPerson(key: String) = CoOccurrencePair(key, photos, frames, sessions, first, last, firstSession, lastSession)
    }

    companion object {
        private const val SESSION_MS = 600000L
        private const val DAY_BEGINS_AT = 5L
        private const val NO_DATE = Long.MIN_VALUE
        private fun ordinal(encoded: Int) = kotlin.math.abs(encoded) - 1
        private fun pairKey(a: Int, b: Int): Long =
            (minOf(a, b).toLong() shl 32) or maxOf(a, b).toLong()

        private val rowOrder = compareBy<CoOccurrenceRow> { it.mediaKey }
            .thenBy { it.frameMs }.thenBy { it.personKey }

        private fun tokenFailure(expected: CoOccurrenceToken, actual: CoOccurrenceToken) = when {
            expected.authorizationEpoch != actual.authorizationEpoch ->
                CoOccurrenceFailure("AUTHORIZATION_EPOCH", "query-token",
                    "The current permission epoch does not match the graph snapshot.")
            expected.modelVersion != actual.modelVersion ->
                CoOccurrenceFailure("MODEL_VERSION", "query-token",
                    "The current embedder model version does not match the graph snapshot.")
            else -> CoOccurrenceFailure("REVIEW_GENERATION", "query-token",
                "The current People review/publication generation does not match the graph snapshot.")
        }

        private fun effectiveTime(row: CoOccurrenceRow): Long? {
            val capture = row.captureMs ?: return null
            val offset = row.frameMs ?: 0L
            return if (capture > 0 && capture <= Long.MAX_VALUE - offset) capture + offset else null
        }

        /**
         * Reject malformed or internally inconsistent projections before publishing any result.
         * Current source revisions and real authorization must be checked by the adapter.
         */
        fun build(snapshot: CoOccurrenceSnapshot): CoOccurrenceGraph {
            val token = snapshot.token
            require(listOf(token.authorizationEpoch, token.modelVersion,
                token.publicationGeneration).all {
                it.isNotBlank() && it.length <= 256 && '\u0000' !in it
            }) { "Invalid opaque co-occurrence token" }
            val rows = snapshot.rows
            val keys = HashSet<String>()
            for (row in rows) {
                require(row.token == snapshot.token) { "Mixed snapshot tokens" }
                require(row.personKey.isNotEmpty() && row.mediaKey.isNotEmpty()) { "Empty stable key" }
                require(row.revision.isNotEmpty()) { "Empty source revision" }
                require(when (row.media) {
                    CoOccurrenceMedia.PHOTO -> row.frameMs == null
                    CoOccurrenceMedia.VIDEO -> row.frameMs != null && row.frameMs >= 0
                }) { "Invalid photo/video moment identity" }
                keys.add(row.personKey)
            }
            val people = keys.sorted()
            val personIndex = people.withIndex().associate { it.value to it.index }
            val sorted = rows.sortedWith(rowOrder)
            val moments = ArrayList<Moment>()
            val scratch = IntArray(people.size)
            val postingCounts = IntArray(people.size)
            val counts = HashMap<Long, Counts>()

            var i = 0
            while (i < sorted.size) {
                val first = sorted[i]
                // One source revision and media metadata per media key, even across frames.
                if (i > 0) {
                    val previous = sorted[i - 1]
                    if (previous.mediaKey == first.mediaKey) requireSameMedia(previous, first)
                }
                var size = 0
                while (i < sorted.size) {
                    val row = sorted[i]
                    if (row.mediaKey != first.mediaKey || row.frameMs != first.frameMs) break
                    requireSameMedia(first, row)
                    val id = personIndex.getValue(row.personKey)
                    val encoded = if (row.provenance == CoOccurrenceProvenance.CONFIRMED) id + 1 else -(id + 1)
                    if (size > 0 && ordinal(scratch[size - 1]) == id) {
                        if (encoded > 0) scratch[size - 1] = encoded
                    } else {
                        scratch[size++] = encoded
                        postingCounts[id]++
                    }
                    i++
                }
                val moment = Moment(CoOccurrenceMomentKey(first.mediaKey, first.frameMs),
                    first.revision, effectiveTime(first), scratch.copyOf(size))
                moments.add(moment)
                for (a in 0 until size) for (b in a + 1 until size) {
                    counts.getOrPut(pairKey(ordinal(scratch[a]), ordinal(scratch[b]))) { Counts() }.direct(moment)
                }
            }

            // Stable moment order is already media/frame order. Stable sort preserves that on date ties.
            val dated = moments.filter { it.date != null }.sortedBy { it.date }
            val seen = BooleanArray(people.size)
            var cursor = 0
            while (cursor < dated.size) {
                val anchor = dated[cursor].date!!
                var size = 0
                // Positive dates make subtraction safe even at Long.MAX_VALUE.
                while (cursor < dated.size && dated[cursor].date!! - anchor < SESSION_MS) {
                    for (member in dated[cursor].members) {
                        val id = ordinal(member)
                        if (!seen[id]) {
                            seen[id] = true
                            scratch[size++] = id
                        }
                    }
                    cursor++
                }
                for (a in 0 until size) {
                    for (b in a + 1 until size) {
                        counts.getOrPut(pairKey(scratch[a], scratch[b])) { Counts() }.session(anchor)
                    }
                    seen[scratch[a]] = false
                }
            }

            val postings = Array(people.size) { IntArray(postingCounts[it]) }
            postingCounts.fill(0)
            for ((index, moment) in moments.withIndex()) for (member in moment.members) {
                val id = ordinal(member)
                postings[id][postingCounts[id]++] = index
            }
            val adjacent = Array(people.size) { ArrayList<CoOccurrencePair>() }
            for ((key, value) in counts) {
                val a = (key ushr 32).toInt()
                val b = key.toInt()
                adjacent[a].add(value.forPerson(people[b]))
                adjacent[b].add(value.forPerson(people[a]))
            }
            val ranking = compareByDescending<CoOccurrencePair> { it.directCount }
                .thenByDescending { it.sessionCount }.thenBy { it.personKey }
            val neighbors = Array<List<CoOccurrencePair>>(people.size) {
                adjacent[it].sortWith(ranking)
                Collections.unmodifiableList(adjacent[it])
            }
            return CoOccurrenceGraph(snapshot.token, people, personIndex, moments, postings, neighbors)
        }

        private fun requireSameMedia(first: CoOccurrenceRow, next: CoOccurrenceRow) {
            require(first.revision == next.revision && first.media == next.media &&
                first.captureMs == next.captureMs) { "Conflicting media revision or metadata" }
        }
    }
}
