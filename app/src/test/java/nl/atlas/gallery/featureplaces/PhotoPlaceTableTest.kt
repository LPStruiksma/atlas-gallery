package nl.atlas.gallery.featureplaces

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random

/** PERF-MEM-1 (#2580): the places of photos in number tables say what the map of objects said. */
class PhotoPlaceTableTest {
    private class Place(val revision: Long, val latitude: Double, val longitude: Double)

    private fun assertSame(expected: Map<Long, Place>, table: PhotoPlaceTable) {
        assertEquals(expected.size, table.count)
        val seen = HashSet<Long>()
        table.forEachSlot { assertTrue("${table.id(it)} once", seen.add(table.id(it))) }
        assertEquals(expected.keys, seen)
        for ((id, place) in expected) {
            val slot = table.find(id)
            assertTrue("$id is there", slot >= 0)
            assertEquals(place.revision, table.revision(slot))
            assertEquals(place.latitude, table.latitude(slot), 5.1e-8)
            assertEquals(place.longitude, table.longitude(slot), 5.1e-8)
        }
    }

    @Test fun putAndFindAnswerAsAMapDoes() {
        val random = Random(2580)
        for (ids in listOf<(Int) -> Long>({ 1_000_000L - it }, { it * 64L }, { random.nextInt(3_000).toLong() },
            { random.nextLong() and Long.MAX_VALUE }, { it * 0x1_0000_0000L })) {
            val expected = HashMap<Long, Place>()
            val table = PhotoPlaceTable()
            repeat(5_000) { step ->
                val id = ids(step)
                val place = if (random.nextInt(3) == 0) Place(random.nextLong(), Double.NaN, Double.NaN)
                    else Place(random.nextLong(), random.nextDouble() * 180 - 90, random.nextDouble() * 360 - 180)
                expected[id] = place
                table.put(id, place.revision, place.latitude, place.longitude)
                if (step % 977 == 0) assertSame(expected, table)
            }
            assertSame(expected, table)
            for (absent in listOf(-1L, 7_000_001L, Long.MAX_VALUE))
                if (absent !in expected) assertTrue("$absent is not there", table.find(absent) < 0)
            table.clear()
            assertEquals(0, table.count)
            assertTrue(table.find(ids(0)) < 0)
        }
    }

    /** What a photo or video can say comes back: seven decimals exactly, a photo's own number within 6 mm. */
    @Test fun aPlaceComesBack() {
        val table = PhotoPlaceTable()
        val places = listOf(52.3702 to 4.8952, -33.8567844 to 151.2152967, 90.0 to 180.0, -90.0 to -180.0, 0.0 to -0.0000001)
        places.forEachIndexed { id, (latitude, longitude) -> table.put(id.toLong(), 1L, latitude, longitude) }
        places.forEachIndexed { id, (latitude, longitude) ->
            assertEquals(latitude, table.latitude(table.find(id.toLong())), 0.0)
            assertEquals(longitude, table.longitude(table.find(id.toLong())), 0.0)
        }
        table.put(9L, 1L, 36.461803f.toDouble(), 25.375301f.toDouble())
        assertEquals(36.461803f.toDouble(), table.latitude(table.find(9L)), 5.1e-8)
    }

    private fun record(id: Long) = MediaRecord(id = id, uri = "content://media/external/images/media/$id",
        name = "IMG_$id.jpg", relativePath = "DCIM/Camera/", sizeBytes = 100L + id, takenAtMillis = id,
        isVideo = false, modifiedAtSeconds = 1L, generationModified = 1L)

    private fun file(): File = Files.createTempDirectory("places").toFile().resolve("locations.bin")

    /** The file of the version before: format, count, then id, revision and two doubles per photo. */
    private fun write(file: File, count: Int, photos: List<Long>, latitude: Double, longitude: Double) =
        DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0x53530001)
            out.writeInt(count)
            for (id in photos) {
                out.writeLong(id); out.writeLong(PhotoLocationIndex.revisionOf(record(id)))
                out.writeDouble(latitude); out.writeDouble(longitude)
            }
        }

    @Test fun theFileOfTheVersionBeforeIsReadAndKeepsItsShape() {
        val file = file()
        write(file, 300, (1L..300L).toList(), 52.3702, 4.8952)
        val index = PhotoLocationIndex(file).apply { load() }
        for (id in 1L..300L)
            assertEquals(PhotoLocationRead.Located(SameSpotCoordinate.of(52.3702, 4.8952)!!), index.lookup(record(id)))
        assertNull(index.lookup(record(301)))
        index.store(record(301), PhotoLocationRead.NoLocation)
        index.save()
        assertEquals(8L + 301 * 32, file.length())
        DataInputStream(file.inputStream()).use { input ->
            assertEquals(0x53530001, input.readInt())
            assertEquals(301, input.readInt())
        }
        val again = PhotoLocationIndex(file).apply { load() }
        assertEquals(PhotoLocationRead.NoLocation, again.lookup(record(301)))
        assertEquals(index.lookup(record(7)), again.lookup(record(7)))
    }

    @Test fun aFileThatPromisesMoreThanItHoldsStartsAgain() {
        for (count in listOf(-1, 4, Int.MAX_VALUE)) {
            val file = file()
            write(file, count, listOf(1L, 2L, 3L), 52.0, 4.0)
            val index = PhotoLocationIndex(file).apply { load() }
            assertNull("count $count", index.lookup(record(1)))
            index.store(record(1), PhotoLocationRead.NoLocation)
            assertEquals(PhotoLocationRead.NoLocation, index.lookup(record(1)))
        }
    }

    @Test fun aLargeLibrarysPlacesAreSmall() {
        val table = PhotoPlaceTable()
        for (id in 1L..272_000L) table.put(id * 3, id, 52.0, 4.0)
        val perPhoto = table.capacity * 24.0 / table.count
        println("PERF-MEM-1 places of ${table.count} photos: %.1f bytes per photo".format(perPhoto))
        assertTrue("$perPhoto bytes per photo", perPhoto <= 36.5)
        val read = PhotoPlaceTable().apply { expect(272_000) }
        assertTrue(read.capacity * 24.0 / 272_000 <= 36.5)
    }
}
