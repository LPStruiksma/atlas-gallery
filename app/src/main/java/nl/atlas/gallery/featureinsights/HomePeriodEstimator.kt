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

/** Pure, location-free inference of the cities in which evening photos were taken. */
object HomePeriodEstimator {
    private const val MIN_PHOTOS = 20
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val MIN_SPAN_MILLIS = 60L * DAY_MILLIS
    private const val SPLIT_GAP_MILLIS = 45L * DAY_MILLIS
    private const val YEAR_MILLIS = 365L * DAY_MILLIS

    fun estimate(samples: List<EveningSample>): List<HomePeriod> {
        if (samples.isEmpty()) return emptyList()

        val dataStart = samples.minOf { it.takenAtMillis }
        val dataEnd = samples.maxOf { it.takenAtMillis }
        val evening = samples.asSequence()
            .filter { it.localHour in 18..23 || it.localHour in 0..6 }
            .sortedBy { it.takenAtMillis }
            .toList()
        if (evening.isEmpty()) return emptyList()

        val clusters = HashMap<String, MutableList<MutableList<EveningSample>>>()
        for (sample in evening) {
            val cityClusters = clusters.getOrPut(sample.city) { ArrayList() }
            val current = cityClusters.lastOrNull()
            if (current == null || sample.takenAtMillis - current.last().takenAtMillis >= SPLIT_GAP_MILLIS) {
                cityClusters += arrayListOf(sample)
            } else {
                current += sample
            }
        }

        val qualifying = clusters.values.asSequence()
            .flatten()
            .filter { cluster ->
                cluster.size >= MIN_PHOTOS &&
                    cluster.last().takenAtMillis - cluster.first().takenAtMillis >= MIN_SPAN_MILLIS
            }
            .map { cluster ->
                HomePeriod(
                    city = cluster.first().city,
                    startMillis = cluster.first().takenAtMillis,
                    endMillis = cluster.last().takenAtMillis,
                    photoCount = cluster.size
                )
            }
            .sortedWith(compareBy<HomePeriod> { it.startMillis }.thenBy { it.endMillis }.thenBy { it.city })
            .toList()
        if (qualifying.isEmpty()) return emptyList()

        if (dataEnd - dataStart < YEAR_MILLIS) {
            val best = qualifying.maxWithOrNull(
                compareBy<HomePeriod> { it.photoCount }
                    .thenBy { it.endMillis - it.startMillis }
                    .thenByDescending { it.startMillis }
                    .thenByDescending { it.city }
            )!!
            return listOf(best.copy(startMillis = dataStart, endMillis = dataEnd))
        }

        // Normally qualified city clusters are disjoint. If sparse photos make two clusters
        // overlap, end the older one immediately before the newer evidence begins.
        return qualifying.mapIndexedNotNull { index, period ->
            val nextStart = qualifying.getOrNull(index + 1)?.startMillis
            val end = if (nextStart != null && period.endMillis >= nextStart) nextStart - 1L else period.endMillis
            period.copy(endMillis = end).takeIf { it.endMillis >= it.startMillis }
        }
    }
}
