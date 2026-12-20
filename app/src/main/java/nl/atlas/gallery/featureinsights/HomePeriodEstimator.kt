package nl.atlas.gallery.featureinsights

data class EveningSample(
    val takenAtMillis: Long,
    val city: String,
    val localHour: Int
)

data class HomePeriod(
    val city: String,
    val startMillis: Long,
    val endMillis: Long,
    val photoCount: Int
)

/**
 * CHAPTERS-CORE (#1977): pure, Android-free, coordinate-free estimation of home periods
 * from reverse-geocoded evening photo timestamps.
 */
object HomePeriodEstimator {
    private const val MIN_PHOTOS = 20
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val MIN_SPAN_MILLIS = 60L * DAY_MILLIS
    private const val SPLIT_GAP_MILLIS = 45L * DAY_MILLIS
    private const val YEAR_MILLIS = 365L * DAY_MILLIS

    fun estimate(samples: List<EveningSample>): List<HomePeriod> {
        if (samples.isEmpty()) return emptyList()

        var dataStart = Long.MAX_VALUE
        var dataEnd = Long.MIN_VALUE
        val byCity = HashMap<String, LongList>()
        for (sample in samples) {
            val timestamp = sample.takenAtMillis
            if (timestamp < dataStart) dataStart = timestamp
            if (timestamp > dataEnd) dataEnd = timestamp
            if (isEveningHour(sample.localHour) && sample.city.isNotBlank()) {
                byCity.getOrPut(sample.city) { LongList() }.add(timestamp)
            }
        }
        if (byCity.isEmpty()) return emptyList()

        val qualifying = ArrayList<Cluster>()
        for ((city, list) in byCity) {
            val timestamps = list.sortedArray()
            var start = 0
            for (i in 1 until timestamps.size) {
                if (timestamps[i] - timestamps[i - 1] >= SPLIT_GAP_MILLIS) {
                    val cluster = Cluster(city, timestamps, start, i)
                    if (cluster.qualifies()) qualifying += cluster
                    start = i
                }
            }
            val tail = Cluster(city, timestamps, start, timestamps.size)
            if (tail.qualifies()) qualifying += tail
        }
        if (qualifying.isEmpty()) return emptyList()

        if (dataEnd - dataStart < YEAR_MILLIS) {
            val best = qualifying.maxWith(
                compareBy<Cluster> { byCity[it.city]!!.size }
                    .thenBy { it.size }
                    .thenBy { it.spanMillis }
                    .thenByDescending { it.startMillis }
                    .thenByDescending { it.city }
            )
            return listOf(
                HomePeriod(
                    city = best.city,
                    startMillis = dataStart,
                    endMillis = dataEnd,
                    photoCount = byCity[best.city]!!.size
                )
            )
        }

        qualifying.sortWith(
            compareByDescending<Cluster> { it.size }
                .thenByDescending { it.spanMillis }
                .thenBy { it.startMillis }
                .thenBy { it.city }
        )

        val accepted = ArrayList<Cluster>()
        for (candidate in qualifying) {
            insertResolved(accepted, candidate)
        }

        return accepted.map { cluster ->
            HomePeriod(
                city = cluster.city,
                startMillis = cluster.startMillis,
                endMillis = cluster.endMillis,
                photoCount = cluster.size
            )
        }
    }

    private fun isEveningHour(localHour: Int): Boolean =
        localHour in 18..23 || localHour in 0..6

    private fun insertResolved(accepted: MutableList<Cluster>, candidate: Cluster) {
        val firstOverlap = firstEndingAtOrAfter(accepted, candidate.startMillis)
        var lastOverlap = firstOverlap
        while (lastOverlap < accepted.size && accepted[lastOverlap].startMillis <= candidate.endMillis) {
            lastOverlap++
        }
        if (firstOverlap == lastOverlap) {
            accepted.add(firstOverlap, candidate)
            return
        }

        val winners = ArrayList<Cluster>()
        val losers = ArrayList<Cluster>()
        for (i in firstOverlap until lastOverlap) {
            val existing = accepted[i]
            if (candidateBeats(candidate, existing)) {
                losers += existing
            } else {
                winners += existing
            }
        }

        val candidatePieces = subtract(candidate, winners)
        if (candidatePieces.isEmpty()) return

        val replacement = ArrayList<Cluster>(winners.size + candidatePieces.size + losers.size * 2)
        replacement += winners
        replacement += candidatePieces
        for (loser in losers) {
            replacement += subtract(loser, candidatePieces)
        }
        replacement.sortBy { it.startMillis }

        accepted.subList(firstOverlap, lastOverlap).clear()
        accepted.addAll(firstOverlap, replacement)
    }

    private fun candidateBeats(candidate: Cluster, existing: Cluster): Boolean {
        val overlapStart = maxOf(candidate.startMillis, existing.startMillis)
        val overlapEnd = minOf(candidate.endMillis, existing.endMillis)
        val candidateCount = candidate.countInRange(overlapStart, overlapEnd)
        val existingCount = existing.countInRange(overlapStart, overlapEnd)
        return when {
            candidateCount > existingCount -> true
            candidateCount < existingCount -> false
            else -> candidate.startMillis > existing.startMillis &&
                (existing.before(candidate.startMillis).qualifies() ||
                    existing.after(candidate.endMillis).qualifies())
        }
    }

    private fun subtract(target: Cluster, blockers: List<Cluster>): List<Cluster> {
        if (blockers.isEmpty()) return if (target.qualifies()) listOf(target) else emptyList()
        val pieces = ArrayList<Cluster>(2)
        var remaining = target
        for (blocker in blockers) {
            if (blocker.endMillis < remaining.startMillis) continue
            if (blocker.startMillis > remaining.endMillis) break
            val before = remaining.before(blocker.startMillis)
            if (before.qualifies()) pieces += before
            remaining = remaining.after(blocker.endMillis)
            if (remaining.isEmpty()) return pieces
        }
        if (remaining.qualifies()) pieces += remaining
        return pieces
    }

    private fun firstEndingAtOrAfter(accepted: List<Cluster>, targetStartMillis: Long): Int {
        var lo = 0
        var hi = accepted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (accepted[mid].endMillis < targetStartMillis) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun lowerBound(arr: LongArray, from: Int, to: Int, target: Long): Int {
        var lo = from
        var hi = to
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBound(arr: LongArray, from: Int, to: Int, target: Long): Int {
        var lo = from
        var hi = to
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] <= target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private class Cluster(
        val city: String,
        private val timestamps: LongArray,
        private val from: Int,
        private val to: Int
    ) {
        val size: Int get() = to - from
        val startMillis: Long get() = timestamps[from]
        val endMillis: Long get() = timestamps[to - 1]
        val spanMillis: Long get() = endMillis - startMillis

        fun isEmpty(): Boolean = from >= to

        fun qualifies(): Boolean = size >= MIN_PHOTOS && spanMillis >= MIN_SPAN_MILLIS

        fun before(exclusiveEndMillis: Long): Cluster {
            val cut = lowerBound(timestamps, from, to, exclusiveEndMillis)
            return Cluster(city, timestamps, from, cut)
        }

        fun after(exclusiveStartMillis: Long): Cluster {
            val cut = upperBound(timestamps, from, to, exclusiveStartMillis)
            return Cluster(city, timestamps, cut, to)
        }

        fun countInRange(startInclusive: Long, endInclusive: Long): Int {
            if (startInclusive > endInclusive || isEmpty()) return 0
            val lo = lowerBound(timestamps, from, to, startInclusive)
            val hi = upperBound(timestamps, from, to, endInclusive)
            return hi - lo
        }
    }

    private class LongList {
        private var data = LongArray(32)
        var size: Int = 0
            private set

        fun add(value: Long) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun sortedArray(): LongArray {
            val copy = data.copyOf(size)
            copy.sort()
            return copy
        }
    }
}
