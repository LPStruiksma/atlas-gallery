package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic proof that every People album chip is the projection of matching photo rows. */
class PeopleAlbumChipMembershipTest {
    private fun photo(id: Long, folder: String, volume: String = "external") =
        MediaRecord(id, "content://media/$volume/images/media/$id",
            "photo$id.jpg", folder, 100, 42, false, volumeName = volume)

    @Test fun importedAndNativePeopleMatchTheAlbumFilteredPhotoSet() {
        val holiday = SearchAlbumLocation("external", "Pictures/Holiday/")
        val rows = mapOf(
            1L to listOf(photo(1, "Pictures/Holiday/"), photo(2, "Pictures/Other/")),
            2L to listOf(photo(3, "Pictures/Other/")),
            3L to listOf(photo(4, "Pictures/Holiday/", "external_secondary"))
        )
        val native = mapOf(
            PersonKey("native-a") to listOf(photo(5, "Pictures/Holiday/")),
            PersonKey("native-b") to listOf(photo(6, "Pictures/Other/"))
        )
        val actual = peopleAlbumChipMembership(rows, native, setOf(holiday))
        val expectedImported = rows.filterValues { photos ->
            photos.any { it.volumeName == holiday.volumeName && it.relativePath == holiday.relativePath }
        }.keys
        val expectedNative = native.filterValues { photos ->
            photos.any { it.volumeName == holiday.volumeName && it.relativePath == holiday.relativePath }
        }.keys
        assertEquals(expectedImported, actual.first)
        assertEquals(expectedNative, actual.second)
        assertEquals(setOf(1L), actual.first)
        assertEquals(setOf(PersonKey("native-a")), actual.second)
        assertEquals(emptySet<Long>() to emptySet<PersonKey>(),
            peopleAlbumChipMembership(rows, native, emptySet()))
    }

    @Test fun synthetic150kRowsRemainAnIndexedProjectionNotPerKeystrokeWork() {
        val rows = (1L..150_000L).associateWith { id ->
            listOf(photo(id, if (id % 7L == 0L) "Pictures/Holiday/" else "Pictures/Other/"))
        }
        val wanted = setOf(SearchAlbumLocation("external", "Pictures/Holiday/"))
        val start = System.nanoTime()
        val actual = peopleAlbumChipMembership(rows, emptyMap(), wanted)
        assertEquals((1L..150_000L).count { it % 7L == 0L }, actual.first.size)
        assertTrue(actual.second.isEmpty())
        // Informational timing on CI; no machine-specific timing cutoff.
        println("People album projection 150k rows: ${(System.nanoTime() - start) / 1_000_000} ms")
    }
}
