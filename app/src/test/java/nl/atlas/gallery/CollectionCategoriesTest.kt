package nl.atlas.gallery

import java.util.Locale
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featuredesign.AtlasCollectionsSection
import nl.atlas.gallery.featurepeopleui.ReviewedPersonCollectionRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ONE-5 (#1219): what the rows Albums and People and pets say. */
class CollectionCategoriesTest {
    private val was = Locale.getDefault()
    @Before fun english() = Locale.setDefault(Locale.UK)
    @After fun back() = Locale.setDefault(was)

    private fun photo(id: Long) = MediaRecord(id, "content://media/external/images/media/$id", "Synthetic_$id",
        "DCIM/Camera/", 1L, id, false)
    private fun folder(name: String, latest: Long, vararg photos: Long) = AlbumSummary("Pictures/$name", name,
        photos.size, photos.size, 0, null, false, latest, recentPhotos = photos.map(::photo))
    private fun person(id: Long, latest: Long?, vararg photos: Long) =
        ReviewedPersonCollectionRow(id, "Synthetic $id", photos.size, latest, photos.map(::photo))

    @Test fun aListThatIsNotThereGivesNoNumber() =
        assertTrue(collectionCategories(GRANT, emptyList(), 0, null, null).isEmpty())

    @Test fun nothingIsSaidWhileTheAccessIsReadAgain() =
        assertTrue(collectionCategories(null, listOf(folder("Former", 1, 1)), 2, null, listOf(person(1, 9, 9))).isEmpty())

    @Test fun ownAlbumsCountTooAndTheNewestThreeFoldersShowTheirNewestPhoto() {
        val facts = collectionCategories(GRANT, listOf(folder("Old", 1, 1), folder("New", 9, 9, 8),
            folder("Newer", 10, 10), folder("Middle", 5, 5)), 1_200, null, null)
            .getValue(AtlasCollectionsSection.ALBUMS)
        assertEquals("1,204 albums", facts.countLabel)
        assertEquals(listOf(10L, 9L, 5L), facts.photos.map { it.id })
    }

    @Test fun oneAlbumIsNotPlural() = assertEquals("1 album",
        collectionCategories(GRANT, listOf(folder("Only", 1, 1)), 0, null, null)
            .getValue(AtlasCollectionsSection.ALBUMS).countLabel)

    @Test fun twoPeopleOnTheSameLastPhotoShowTwoPhotos() {
        val facts = collectionCategories(GRANT, emptyList(), 0, null,
            listOf(person(1, 9, 9, 4), person(2, 9, 9, 3), person(3, null)))
            .getValue(AtlasCollectionsSection.PEOPLE)
        assertEquals("3 people", facts.countLabel)
        assertEquals(setOf(9L), facts.photos.take(1).map { it.id }.toSet())
        assertEquals("no photo twice", facts.photos.size, facts.photos.map { it.uri }.toSet().size)
        assertEquals(2, facts.photos.size)
    }

    private companion object { const val GRANT = "1" }
}
