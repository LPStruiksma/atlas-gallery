package nl.atlas.gallery.featurewidget

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random

data class WidgetCandidate(
    val key: String,
    val takenAtMillis: Long,
    val isFavourite: Boolean,
    val bestShot: Boolean
)

object WidgetPhotoPolicy {
    private const val CHARGING_REFRESH_MILLIS = 3L * 60L * 60L * 1_000L
    private const val BATTERY_REFRESH_MILLIS = 6L * 60L * 60L * 1_000L

    fun pick(
        candidates: List<WidgetCandidate>,
        hiddenKeys: Set<String>,
        lastShownKey: String?,
        seed: Long
    ): String? {
        val hasAlternative = candidates.any { it.key !in hiddenKeys && it.key != lastShownKey }
        val random = Random(seed)
        var selected: String? = null
        var eligibleCount = 0

        candidates.forEach { candidate ->
            if (candidate.key !in hiddenKeys && (!hasAlternative || candidate.key != lastShownKey)) {
                eligibleCount++
                if (random.nextInt(eligibleCount) == 0) selected = candidate.key
            }
        }
        return selected
    }

    fun nextRefreshAtMillis(
        nowMillis: Long,
        lastRefreshMillis: Long,
        onBattery: Boolean,
        lowBattery: Boolean
    ): Long {
        if (lowBattery) return Long.MAX_VALUE
        val interval = if (onBattery) BATTERY_REFRESH_MILLIS else CHARGING_REFRESH_MILLIS
        val earliestRefresh = if (lastRefreshMillis > Long.MAX_VALUE - interval) {
            Long.MAX_VALUE
        } else {
            lastRefreshMillis + interval
        }
        return maxOf(nowMillis, earliestRefresh)
    }

    fun onThisDay(
        candidates: List<WidgetCandidate>,
        todayMonth: Int,
        todayDay: Int,
        zone: ZoneId
    ): List<WidgetCandidate> {
        val currentYear = LocalDate.now(zone).year
        return candidates.mapNotNull { candidate ->
            val date = runCatching {
                Instant.ofEpochMilli(candidate.takenAtMillis).atZone(zone).toLocalDate()
            }.getOrNull() ?: return@mapNotNull null
            if (date.year < currentYear && date.monthValue == todayMonth && date.dayOfMonth == todayDay) {
                candidate to date.year
            } else {
                null
            }
        }.sortedWith(
            compareByDescending<Pair<WidgetCandidate, Int>> { it.second }
                .thenByDescending { it.first.takenAtMillis }
        ).map { it.first }
    }
}
