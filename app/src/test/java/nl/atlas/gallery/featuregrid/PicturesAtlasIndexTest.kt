package nl.atlas.gallery.featuregrid

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.CancellationException

class PicturesAtlasIndexTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = YearMonth.of(2026, 8)
    private fun photo(id: Long, date: String? = null, video: Boolean = false) =
        MediaRecord(id, "content://media/external/images/media/$id", "fixture.jpg",
            "Synthetic/", 1, date?.let { Instant.parse(it).toEpochMilli() } ?: 0L, video)

    @Test fun twelveMonthsLocalYearAndFirstInActiveOrder() {
        val records = listOf(
            photo(1, "2026-07-12T10:00:00Z"),
            photo(2, "2026-06-30T22:30:00Z"),
            photo(3, "2025-12-31T23:30:00Z"),
            photo(4, "2026-07-12T10:00:00Z", video = true),
            photo(5),
            photo(6, "2026-12-31T23:30:00Z")
        )
        val result = buildAtlasMonths(records, 7L, now, zone)
        assertTrue(result.isCurrent(records, 7L, true))
        assertFalse(result.isCurrent(records.toList(), 7L, true))
        assertFalse(result.isCurrent(records, 8L, true))
        assertFalse(result.isCurrent(records, 7L, false))
        assertEquals(2026, result.year)
        assertEquals(8, result.currentMonth)
        assertEquals((1..12).toList(), result.months.map { it.month })
        assertEquals(1, result.months[0].photoCount)
        assertEquals(2, result.months[6].photoCount)
        assertEquals(3, result.months.sumOf { it.photoCount })
        assertNull(result.months[1].target)
        val july = requireNotNull(result.months[6].target)
        assertEquals(0, july.resolve(records, 7L, true))
        assertNull(july.resolve(records, 8L, true))
        assertNull(july.resolve(records, 7L, false))
        assertNull(july.resolve(records.toList(), 7L, true))
        val reversed = records.reversed()
        val reordered = buildAtlasMonths(reversed, 7L, now, zone)
        assertEquals(4, reordered.months[6].target?.resolve(reversed, 7L, true))
    }

    @Test fun placesOnlyCountValidCoordinatesAndNeverGuessMissing() {
        val records = List(8) { photo(it.toLong(), video = it == 7) }
        val coords = listOf(
            AtlasCoordinate(10.01, 20.01), AtlasCoordinate(10.02, 20.02),
            AtlasCoordinate(10.11, 20.01), null,
            AtlasCoordinate(Double.NaN, 20.0), AtlasCoordinate(91.0, 0.0),
            AtlasCoordinate(0.0, 0.0), AtlasCoordinate(10.01, 20.01)
        )
        val result = buildAtlasPlaces(records, 12L, { coords[it.id.toInt()] })
        assertTrue(result.isCurrent(records, 12L, true))
        assertFalse(result.isCurrent(records, 13L, true))
        assertFalse(result.isCurrent(records.toList(), 12L, true))
        assertFalse(result.isCurrent(records, 12L, false))
        assertEquals(7, result.photoCount)
        assertEquals(3, result.unlocatedPhotoCount)
        assertEquals(listOf(2, 1, 1), result.places.map { it.photoCount })
        val first = result.places.first()
        assertEquals(0, first.target.resolve(records, 12L, true))
        assertNull(first.target.resolve(records, 12L, false))
        assertTrue(first.cell.mapX in 0.0..1.0)
        assertTrue(first.cell.mapY in 0.0..1.0)
        assertEquals(4, result.places.sumOf { it.photoCount })
    }

    @Test fun longitudeSeamAndPolesStayInsideMap() {
        val east = requireNotNull(AtlasPlaceCell.from(AtlasCoordinate(90.0, 180.0)))
        val west = requireNotNull(AtlasPlaceCell.from(AtlasCoordinate(90.0, -180.0)))
        assertEquals(west, east)
        assertTrue(east.mapX in 0.0..1.0)
        assertTrue(east.mapY in 0.0..1.0)
        val south = requireNotNull(AtlasPlaceCell.from(AtlasCoordinate(-90.0, 179.99)))
        assertTrue(south.mapY in 0.0..1.0)
        assertNull(AtlasPlaceCell.from(AtlasCoordinate(0.0, Double.POSITIVE_INFINITY)))
        assertNull(AtlasPlaceCell.from(AtlasCoordinate(0.0, 180.01)))
    }

    @Test fun noLocationDoesNotCreateFakeDotsAndCancellationPropagates() {
        val records = List(20) { photo(it.toLong()) }
        val empty = buildAtlasPlaces(records, 1L, { null })
        assertTrue(empty.places.isEmpty())
        assertEquals(20, empty.unlocatedPhotoCount)
        var reads = 0
        try {
            buildAtlasPlaces(records, 1L, { reads++; null }, {
                if (reads == 3) throw CancellationException("fixture cancel")
            })
            fail("cancelled scan must not publish")
        } catch (_: CancellationException) {
            assertEquals(3, reads)
        }
    }

    @Test fun changedRecordAtSameIndexRejectsOldTarget() {
        val source = mutableListOf(photo(1, "2026-08-01T10:00:00Z"))
        val target = requireNotNull(buildAtlasMonths(source, 1L, now, zone).months[7].target)
        source[0] = photo(2, "2026-08-01T10:00:00Z")
        assertNull(target.resolve(source, 1L, true))
    }

    @Test fun sourceIdentityDoesNotTraverseOrCompareLargeCatalogue() {
        val first = photo(1, "2026-08-01T10:00:00Z")
        val source = object : AbstractList<MediaRecord>() {
            override val size = 150_000
            override fun get(index: Int): MediaRecord = first
            override fun equals(other: Any?): Boolean = error("structural equality")
            override fun hashCode(): Int = error("structural hash")
        }
        val result = buildAtlasMonths(source, 1L, now, zone)
        assertEquals(150_000, result.months[7].photoCount)
        assertEquals(0, result.months[7].target?.resolve(source, 1L, true))
    }
}
