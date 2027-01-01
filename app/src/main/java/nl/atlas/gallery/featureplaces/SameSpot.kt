package nl.atlas.gallery.featureplaces

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SAME-SPOT (#1774): "You stood here before". Pure, offline logic: which
 * earlier days have a photo taken within [SameSpotFinder.RADIUS_METERS] of
 * the current photo. Nothing here reads files, networks or permissions, and
 * nothing here keeps a coordinate after it returns.
 */

/** A photo GPS position that is plausible: finite, in range, and not the 0,0 placeholder. */
data class SameSpotCoordinate private constructor(val latitude: Double, val longitude: Double) {
    companion object {
        /**
         * Null for missing, malformed or redacted positions. Android hands
         * an app without ACCESS_MEDIA_LOCATION zeroed GPS, and some cameras
         * write 0,0 for "no fix", so exactly 0,0 is never a place.
         */
        fun of(latitude: Double?, longitude: Double?): SameSpotCoordinate? {
            if (latitude == null || longitude == null) return null
            if (!latitude.isFinite() || !longitude.isFinite()) return null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            if (latitude == 0.0 && longitude == 0.0) return null
            return SameSpotCoordinate(latitude, longitude)
        }
    }
}

/**
 * One photo the finder may consider. [identity] collapses copies of the same
 * source file (same name, size and capture time under two ids). [similarity]
 * is an optional on-device visual score against the current photo; it only
 * chooses which photo stands for a day and never creates a match.
 */
data class SameSpotCandidate(
    val id: Long,
    val takenAtMillis: Long,
    val coordinate: SameSpotCoordinate?,
    val identity: String? = null,
    val similarity: Float? = null
)

/** The photo that stands for one earlier visit day. */
data class SameSpotVisit(val id: Long, val takenAtMillis: Long, val day: LocalDate)

/**
 * Every earlier visit day ([all], oldest first) and the at most three the
 * viewer shows ([shown], oldest first). [all] is never empty.
 */
data class SameSpotVisits(val all: List<SameSpotVisit>, val shown: List<SameSpotVisit>) {
    init {
        require(all.isNotEmpty()) { "A same-spot answer needs at least one visit" }
    }
    val count: Int get() = all.size
}

object SameSpotFinder {
    /** Distance that still counts as "here" (design brief: GPS within ~150 m). */
    const val RADIUS_METERS = 150.0
    const val MAX_SHOWN = 3
    private const val EARTH_RADIUS_METERS = 6_371_008.8
    // A cheap box test before the exact distance: 150 m is ~0.00135° of latitude.
    private const val LATITUDE_BOX_DEGREES = RADIUS_METERS / 111_000.0 * 1.05

    fun distanceMeters(a: SameSpotCoordinate, b: SameSpotCoordinate): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).let { it * it } +
            cos(lat1) * cos(lat2) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_METERS * asin(min(1.0, sqrt(h)))
    }

    /** The first, cheap part of [near]: false when two latitudes alone are further apart, or one is no number. */
    fun sameLatitude(a: Double, b: Double, radiusMeters: Double = RADIUS_METERS): Boolean =
        abs(a - b) <= LATITUDE_BOX_DEGREES * (radiusMeters / RADIUS_METERS)

    /** True when [b] is within [radiusMeters] of [a], including the edge. */
    fun near(a: SameSpotCoordinate, b: SameSpotCoordinate, radiusMeters: Double = RADIUS_METERS): Boolean {
        if (!sameLatitude(a.latitude, b.latitude, radiusMeters)) return false
        return distanceMeters(a, b) <= radiusMeters
    }

    /**
     * Earlier visits to the spot of the current photo, or null when there are none.
     *
     * - No usable GPS on the current photo, or no capture time: null.
     * - Candidates without usable GPS or capture time, the current photo itself
     *   and copies of it are skipped.
     * - Only calendar days (in [zone]) BEFORE the current photo's day count:
     *   the same day is the same visit, and a later day is not "before".
     * - Per day, the stand-in photo is the most visually similar one when a
     *   score exists, then the closest, then the earliest.
     */
    fun find(
        currentId: Long,
        currentTakenAtMillis: Long,
        currentCoordinate: SameSpotCoordinate?,
        candidates: Iterable<SameSpotCandidate>,
        zone: ZoneId,
        currentIdentity: String? = null,
        radiusMeters: Double = RADIUS_METERS,
        checkpoint: () -> Unit = {}
    ): SameSpotVisits? {
        val here = currentCoordinate ?: return null
        if (currentTakenAtMillis <= 0L) return null
        val today = dayOf(currentTakenAtMillis, zone)
        val seen = HashSet<String>()
        currentIdentity?.let { seen += it }
        val best = HashMap<LocalDate, Pick>()
        var counter = 0
        for (candidate in candidates) {
            if ((counter++ and 511) == 0) checkpoint()
            if (candidate.id == currentId) continue
            val where = candidate.coordinate ?: continue
            if (candidate.takenAtMillis <= 0L) continue
            if (!near(here, where, radiusMeters)) continue
            val day = dayOf(candidate.takenAtMillis, zone)
            if (!day.isBefore(today)) continue
            if (candidate.identity != null && !seen.add(candidate.identity)) continue
            val pick = Pick(candidate, distanceMeters(here, where))
            val previous = best[day]
            if (previous == null || pick.betterThan(previous)) best[day] = pick
        }
        checkpoint()
        if (best.isEmpty()) return null
        val all = best.entries.sortedBy { it.key }
            .map { (day, pick) -> SameSpotVisit(pick.candidate.id, pick.candidate.takenAtMillis, day) }
        return SameSpotVisits(all, shownVisits(all))
    }

    /**
     * Up to [MAX_SHOWN] visits, oldest first. With more days than that: the
     * earliest, the latest and the one nearest the middle.
     */
    fun shownVisits(all: List<SameSpotVisit>): List<SameSpotVisit> =
        if (all.size <= MAX_SHOWN) all else listOf(all.first(), all[all.size / 2], all.last())

    fun dayOf(takenAtMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(takenAtMillis).atZone(zone).toLocalDate()

    private class Pick(val candidate: SameSpotCandidate, val distance: Double) {
        fun betterThan(other: Pick): Boolean {
            val mine = candidate.similarity
            val theirs = other.candidate.similarity
            if (mine != null && theirs != null && mine != theirs) return mine > theirs
            if (mine != null && theirs == null) return true
            if (mine == null && theirs != null) return false
            if (distance != other.distance) return distance < other.distance
            if (candidate.takenAtMillis != other.candidate.takenAtMillis)
                return candidate.takenAtMillis < other.candidate.takenAtMillis
            return candidate.id < other.candidate.id
        }
    }
}
