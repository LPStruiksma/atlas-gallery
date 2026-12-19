package nl.atlas.gallery.featureevents

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Android-free, deterministic first-pass grouping. It neither reads nor stores library data. */
object EventSegmenter {
    private const val EVENT_GAP_MS = 6L * 60 * 60 * 1000
    private const val MAX_CONTINUITY_GAP_MS = 72L * 60 * 60 * 1000
    private const val LOCATION_BREAK_KM = 120.0

    data class Point(val latitude: Double, val longitude: Double) {
        init {
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        }
    }

    data class Anchors(val home: Point? = null, val work: Point? = null)

    data class Item(
        val id: String,
        val capturedAtMillis: Long,
        val location: Point? = null,
        val confirmedPeople: Set<String> = emptySet(),
        val visualLabels: Set<String> = emptySet(),
        val sourcePath: String? = null,
        val hidden: Boolean = false,
        val trashed: Boolean = false,
    )

    enum class Kind { EVENT, TRIP, COMMUTE }

    data class Segment(
        val itemIds: List<String>,
        val startMillis: Long,
        val endMillis: Long,
        val kind: Kind,
        val confidence: Double,
        val explanation: String,
        val uncertainty: String,
    )

    fun segment(items: List<Item>, anchors: Anchors = Anchors()): List<Segment> {
        val candidates = items.asSequence().filterNot(::isNegative)
            .sortedWith(compareBy<Item> { it.capturedAtMillis }.thenBy { it.id }).toList()
        if (candidates.isEmpty()) return emptyList()
        val groups = ArrayList<MutableList<Item>>()
        for (item in candidates) {
            val current = groups.lastOrNull()
            val previous = current?.lastOrNull()
            val gap = if (previous == null) 0L else item.capturedAtMillis - previous.capturedAtMillis
            val split = previous == null || gap > MAX_CONTINUITY_GAP_MS ||
                (gap > EVENT_GAP_MS && distanceKm(previous.location, item.location)?.let { it > LOCATION_BREAK_KM } == true)
            if (split) groups += mutableListOf(item) else current!!.add(item)
        }
        return groups.map { classify(it, anchors) }
    }

    private fun isNegative(item: Item): Boolean {
        if (item.hidden || item.trashed) return true
        val path = item.sourcePath?.lowercase(Locale.ROOT).orEmpty()
        return path.contains("screenshot") || path.contains("download")
    }

    private fun classify(group: List<Item>, anchors: Anchors): Segment {
        val first = group.first()
        val last = group.last()
        val duration = last.capturedAtMillis - first.capturedAtMillis
        val located = group.mapNotNull { it.location }
        val homeDistances = anchors.home?.let { home -> located.map { distanceKm(home, it)!! } }.orEmpty()
        val farFromHome = homeDistances.size >= 2 && homeDistances.count { it >= 80.0 } * 4 >= homeDistances.size * 3
        val travelLabels = group.flatMap { it.visualLabels }.any {
            it.lowercase(Locale.ROOT) in setOf("airport", "hotel", "train", "landmark", "flight")
        }
        val nearHome = anchors.home?.let { a -> located.any { distanceKm(a, it)!! <= 1.5 } } == true
        val nearWork = anchors.work?.let { a -> located.any { distanceKm(a, it)!! <= 1.5 } } == true
        val kind = when {
            nearHome && nearWork && duration <= 6L * 60 * 60 * 1000 && located.size >= 2 -> Kind.COMMUTE
            duration >= 36L * 60 * 60 * 1000 && farFromHome && (travelLabels || located.size >= 3) -> Kind.TRIP
            else -> Kind.EVENT
        }
        val evidence = listOfNotNull(
            "${group.size} captures over ${duration / 60_000} minutes",
            if (located.isNotEmpty()) "${located.size} caller-supplied locations" else null,
            if (group.any { it.confirmedPeople.isNotEmpty() }) "confirmed people overlap" else null,
            if (travelLabels) "travel visual labels" else null,
            if (nearHome && nearWork) "caller-supplied home/work anchors" else null,
        ).joinToString(", ")
        val confidence = when (kind) {
            Kind.TRIP -> if (travelLabels && located.size >= 3) 0.86 else 0.72
            Kind.COMMUTE -> 0.78
            Kind.EVENT -> if (group.size >= 3 && (located.isNotEmpty() || group.any { it.confirmedPeople.isNotEmpty() })) 0.70 else 0.45
        }
        val missing = buildList {
            if (located.isEmpty()) add("location")
            if (group.none { it.confirmedPeople.isNotEmpty() }) add("confirmed people")
            if (group.none { it.visualLabels.isNotEmpty() }) add("visual labels")
        }
        return Segment(group.map { it.id }, first.capturedAtMillis, last.capturedAtMillis, kind,
            confidence, "Inferred $kind from $evidence.",
            if (missing.isEmpty()) "Inference; review may still be needed."
            else "Inference is limited by missing ${missing.joinToString()}.")
    }

    private fun distanceKm(a: Point?, b: Point?): Double? {
        if (a == null || b == null) return null
        val lat1 = Math.toRadians(a.latitude); val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1; val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 6371.0 * 2.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
