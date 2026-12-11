package nl.atlas.gallery.featurestories

import org.junit.Assert.*
import org.junit.Test

class TripRouteLayoutTest {
    private val iceland = listOf(64.14 to -21.94, 64.33 to -20.12, 63.42 to -19.01, 64.07 to -16.2, 65.68 to -18.09)
        .map { TripCoordinate.of(it.first, it.second)!! }

    @Test fun stopsFitInsideTheMapWithMargin() {
        val p = TripProjection(iceland, 1000f, 900f, 60f, 60f)
        for (s in iceland) {
            assertTrue(p.x(s.longitude) in 60f..940f)
            assertTrue(p.y(s.latitude) in 60f..840f)
        }
        // North is up, east is right.
        assertTrue(p.y(65.68) < p.y(63.42))
        assertTrue(p.x(-16.2) > p.x(-21.94))
    }

    @Test fun antimeridianTripIsOneShortRoute() {
        val fiji = listOf(TripCoordinate.of(-17.7, 178.4)!!, TripCoordinate.of(-16.8, -179.9)!!)
        val p = TripProjection(fiji, 1000f, 600f, 40f, 40f)
        assertTrue(p.x(-179.9) > p.x(178.4))
        assertTrue(p.x(-179.9) - p.x(178.4) < 1000f)
    }

    @Test fun shortTripStillShowsHalfADegree() {
        val p = TripProjection(listOf(TripCoordinate.of(64.14, -21.94)!!), 1000f, 1000f, 0f, 0f)
        assertTrue(p.maxLat - p.minLat >= TripProjection.MIN_SPAN_DEG - 1e-6)
    }

    @Test fun placedCoversNeverOverlapAndStayInside() {
        val w = 1080f; val h = 900f; val r = 78f
        val p = TripProjection(iceland, w, h, 150f, 150f)
        val points = iceland.mapIndexed { i, s -> (i + 1) to (p.x(s.longitude) to p.y(s.latitude)) }
        val placed = placeTripStops(points, w, h, r, 48f, 220f)
        assertEquals(5, placed.size)
        for (i in placed.indices) for (j in i + 1 until placed.size) assertFalse(coversOverlap(placed[i], placed[j], r))
        for (s in placed) {
            assertTrue(s.coverX - r >= 0 && s.coverX + r <= w)
            assertTrue(s.coverY - r >= 0 && s.coverY + r <= h)
        }
    }

    @Test fun placementIsDeterministic() {
        val pts = listOf(1 to (300f to 300f), 2 to (320f to 310f), 3 to (600f to 400f))
        assertEquals(placeTripStops(pts, 1000f, 800f, 70f, 40f, 200f), placeTripStops(pts, 1000f, 800f, 70f, 40f, 200f))
    }

    @Test fun clippingKeepsTheInsideAndCutsAtTheBox() {
        // A square from -10..10 clipped to 0..5 is the square 0..5.
        val square = floatArrayOf(-10f, -10f, 10f, -10f, 10f, 10f, -10f, 10f)
        val out = clipPolygon(square, floatArrayOf(0f, 0f, 5f, 5f))
        val xs = out.filterIndexed { i, _ -> i % 2 == 0 }; val ys = out.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(0f, xs.min()); assertEquals(5f, xs.max()); assertEquals(0f, ys.min()); assertEquals(5f, ys.max())
        assertEquals(0, clipPolygon(floatArrayOf(20f, 20f, 30f, 20f, 30f, 30f), floatArrayOf(0f, 0f, 5f, 5f)).size)
    }

    @Test fun clippedRingsStayInsideTheView() {
        val rings = java.io.File("src/main/assets/maps/ne_50m_land.bin").inputStream().use { TripCoastline.decode(it) }
        val p = TripProjection(iceland, 400f, 300f, 40f, 40f)
        val box = floatArrayOf(-8f, -8f, 408f, 308f)
        var points = 0
        for (ring in rings) {
            if (ring.maxLat < p.minLat || ring.minLat > p.maxLat || ring.maxLon < p.minLon || ring.minLon > p.maxLon) continue
            val xy = FloatArray(ring.points.size) { i -> if (i % 2 == 0) p.xRaw(ring.points[i].toDouble()) else p.y(ring.points[i].toDouble()) }
            val out = clipPolygon(xy, box)
            for (i in out.indices step 2) {
                assertTrue(out[i] in -8.01f..408.01f && out[i + 1] in -8.01f..308.01f)
            }
            points += out.size / 2
        }
        assertTrue("Iceland's view keeps a few hundred points, not Eurasia's 10k: $points", points in 100..3000)
    }
}
