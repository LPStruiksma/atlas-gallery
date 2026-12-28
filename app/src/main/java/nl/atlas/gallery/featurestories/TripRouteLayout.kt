package nl.atlas.gallery.featurestories

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * TRIP-ROUTE (#1786): where the route and its day covers go on the map.
 * Pure geometry in dp, so the placement rules are JVM-tested.
 */

/**
 * Equirectangular projection at the stops' mean latitude, fitted to the
 * stops with room around them (build note N1: enough margin that a piece of
 * coast is recognisable). Longitudes are unwrapped around the first stop, so
 * a trip across the antimeridian is drawn as one short route.
 */
class TripProjection(
    stops: List<TripCoordinate>,
    val width: Float,
    val height: Float,
    padX: Float,
    padY: Float
) {
    private val lon0 = stops.first().longitude
    private val k: Double
    private val scale: Double
    private val cx: Double
    private val cy: Double

    init {
        require(stops.isNotEmpty())
        val lats = stops.map { it.latitude }
        val lons = stops.map { unwrap(it.longitude) }
        k = cos(Math.toRadians(lats.average())).coerceAtLeast(0.05)
        var minX = lons.min() * k; var maxX = lons.max() * k
        var minY = -lats.max(); var maxY = -lats.min()
        // Grow the box by a quarter of its span, and to at least ~0.5°, so the
        // coast around a short trip is still shown.
        val growX = max((maxX - minX) * 0.25, (MIN_SPAN_DEG - (maxX - minX)).coerceAtLeast(0.0) / 2)
        val growY = max((maxY - minY) * 0.25, (MIN_SPAN_DEG - (maxY - minY)).coerceAtLeast(0.0) / 2)
        minX -= growX; maxX += growX; minY -= growY; maxY += growY
        val availX = (width - 2 * padX).coerceAtLeast(1f)
        val availY = (height - 2 * padY).coerceAtLeast(1f)
        scale = min(availX / (maxX - minX), availY / (maxY - minY))
        cx = (minX + maxX) / 2
        cy = (minY + maxY) / 2
    }

    /** Longitude moved by whole turns to lie within 180° of the first stop. */
    fun unwrap(lon: Double): Double {
        var l = lon
        while (l - lon0 > 180) l -= 360
        while (l - lon0 < -180) l += 360
        return l
    }

    fun x(lon: Double): Float = (width / 2 + (unwrap(lon) * k - cx) * scale).toFloat()
    fun y(lat: Double): Float = (height / 2 + (-lat - cy) * scale).toFloat()

    /** Raw projection without unwrapping, for coastline rings drawn at a fixed turn. */
    fun xRaw(lon: Double): Float = (width / 2 + (lon * k - cx) * scale).toFloat()

    /** Visible longitude range (unwrapped), for culling coastline rings. */
    val minLon: Double get() = (cx - width / 2 / scale) / k
    val maxLon: Double get() = (cx + width / 2 / scale) / k
    val maxLat: Double get() = -(cy - height / 2 / scale)
    val minLat: Double get() = -(cy + height / 2 / scale)

    companion object {
        const val MIN_SPAN_DEG = 0.5
    }
}

/** A stop on the map: its exact point, and where its cover and day label go. */
data class PlacedStop(
    val dayNumber: Int,
    val pointX: Float,
    val pointY: Float,
    val coverX: Float,
    val coverY: Float,
    /** True when the label sits above the cover, false when below. */
    val labelAbove: Boolean
)

/**
 * Deterministic greedy placement: each stop in day order tries positions
 * around its point (alternating above and below, then the diagonals and
 * sides, at three leader lengths) and takes the first where its cover and
 * label stay inside the map and clear of every cover and label already placed
 * and of every stop point. If none is clear it takes the least-overlapping one.
 */
fun placeTripStops(
    points: List<Pair<Int, Pair<Float, Float>>>,
    width: Float,
    height: Float,
    coverRadius: Float,
    labelHeight: Float,
    labelWidth: Float,
    gap: Float = 6f
): List<PlacedStop> {
    val placed = ArrayList<PlacedStop>()
    val covers = ArrayList<Pair<Float, Float>>()
    val labels = ArrayList<FloatArray>()
    var preferUp = true
    for ((day, p) in points) {
        val (px, py) = p
        val angles = if (preferUp) UP_FIRST else DOWN_FIRST
        var best: PlacedStop? = null
        var bestCost = Float.MAX_VALUE
        search@ for (distance in LEADERS) for (deg in angles) {
            val r = Math.toRadians(deg.toDouble())
            val cx = px + (cos(r) * distance).toFloat()
            val cy = py + (sin(r) * distance).toFloat()
            val above = cy < py
            val label = labelRect(cx, cy, above, coverRadius, labelHeight, labelWidth)
            val cost = overlapCost(cx, cy, label, coverRadius, gap, width, height, covers, labels, points)
            if (cost < bestCost) {
                bestCost = cost
                best = PlacedStop(day, px, py, cx, cy, above)
                if (cost == 0f) break@search
            }
        }
        val chosen = best!!
        placed += chosen
        covers += chosen.coverX to chosen.coverY
        labels += labelRect(chosen.coverX, chosen.coverY, chosen.labelAbove, coverRadius, labelHeight, labelWidth)
        preferUp = !chosen.labelAbove
    }
    return placed
}

private val LEADERS = floatArrayOf(58f, 74f, 46f, 92f)
private val UP_FIRST = intArrayOf(-90, 90, -60, -120, 60, 120, -30, -150, 30, 150, 0, 180)
private val DOWN_FIRST = intArrayOf(90, -90, 60, 120, -60, -120, 30, 150, -30, -150, 0, 180)

internal fun labelRect(cx: Float, cy: Float, above: Boolean, r: Float, h: Float, w: Float): FloatArray {
    val top = if (above) cy - r - 4 - h else cy + r + 4
    return floatArrayOf(cx - w / 2, top, cx + w / 2, top + h)
}

private fun overlapCost(
    cx: Float, cy: Float, label: FloatArray, r: Float, gap: Float, width: Float, height: Float,
    covers: List<Pair<Float, Float>>, labels: List<FloatArray>, points: List<Pair<Int, Pair<Float, Float>>>
): Float {
    var cost = 0f
    // Inside the map, label included.
    cost += outside(cx - r, 0f) + outside(width, cx + r) + outside(cy - r, 0f) + outside(height, cy + r)
    cost += outside(label[0], 0f) + outside(width, label[2]) + outside(label[1], 0f) + outside(height, label[3])
    for ((ox, oy) in covers) {
        val d = hypot(cx - ox, cy - oy)
        if (d < 2 * r + gap) cost += 2 * r + gap - d
        cost += rectCircle(label, ox, oy, r + gap / 2)
    }
    for (l in labels) {
        cost += rectRect(label, l, gap / 2)
        cost += rectCircle(l, cx, cy, r + gap / 2)
    }
    for ((_, q) in points) {
        val d = hypot(cx - q.first, cy - q.second)
        if (d < r + 4) cost += r + 4 - d
        cost += rectCircle(label, q.first, q.second, 4f)
    }
    return cost
}

private fun outside(a: Float, b: Float) = (b - a).coerceAtLeast(0f) * 4

private fun rectRect(a: FloatArray, b: FloatArray, gap: Float): Float {
    val w = min(a[2], b[2]) - max(a[0], b[0]) + gap
    val h = min(a[3], b[3]) - max(a[1], b[1]) + gap
    return if (w > 0 && h > 0) min(w, h) else 0f
}

private fun rectCircle(rect: FloatArray, cx: Float, cy: Float, r: Float): Float {
    val nx = cx.coerceIn(rect[0], rect[2])
    val ny = cy.coerceIn(rect[1], rect[3])
    val d = hypot(cx - nx, cy - ny)
    return if (d < r) r - d else 0f
}

/** True when two placed covers overlap (for tests and debug overlays). */
fun coversOverlap(a: PlacedStop, b: PlacedStop, radius: Float): Boolean =
    hypot(a.coverX - b.coverX, a.coverY - b.coverY) < 2 * radius - 0.01f
