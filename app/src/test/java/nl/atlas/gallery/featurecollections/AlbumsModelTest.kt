package nl.atlas.gallery.featurecollections

import java.util.Locale
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ORG-2 (#1568): words, routes and order the album screens show. */
class AlbumsModelTest {
    private val saved = Locale.getDefault()
    @Before fun dutch() = Locale.setDefault(Locale.forLanguageTag("nl-NL"))
    @After fun restore() = Locale.setDefault(saved)

    private fun album(id: Long, title: String, updated: Long) =
        AtlasCollection(id, "uid-$id", CollectionKind.LIST, title, 1, updated)

    @Test fun routesKeepTheUidAndNeverMatchAFolder() {
        val path = collectionRoutePath("abc")
        assertEquals("abc", collectionUidOfRoute(path, COLLECTION_ROUTE_VOLUME))
        assertNull(collectionUidOfRoute(path, "external_primary"))
        assertNull(collectionUidOfRoute("DCIM/Camera/", COLLECTION_ROUTE_VOLUME))
        assertNull(collectionUidOfRoute(COLLECTION_ROUTE_PREFIX, COLLECTION_ROUTE_VOLUME))
        assertTrue(path.contains('\u0000'))
    }

    @Test fun countsAreWordsWithThousandsFromThePhoneLanguage() {
        assertEquals("No photos yet", albumCountWords(0, 0))
        assertEquals("1 photo", albumCountWords(1, 0))
        assertEquals("1 video", albumCountWords(0, 1))
        assertEquals("84 photos and 2 videos", albumCountWords(84, 2))
        assertEquals("1.204 photos and 31 videos", albumCountWords(1204, 31))
        assertEquals("100.000 photos", albumCountWords(100_000, 0))
        assertNull(albumNotHereLine(0))
        assertEquals("1 photo is not on this phone", albumNotHereLine(1))
        assertEquals("3 photos are not on this phone", albumNotHereLine(3))
        assertEquals("2 need a choice", albumNotHereLine(0, needsChoice = 2))
        assertEquals("5 are on storage that is not connected", albumNotHereLine(0, notConnected = 5))
        assertEquals("3 photos are not on this phone. 1 needs a choice. 1 is on storage that is not connected",
            albumNotHereLine(3, 1, 1))
    }

    @Test fun namesAreCheckedLikeTheSheetSays() {
        val existing = listOf(album(1, "Honeymoon", 1))
        assertEquals(AlbumNameCheck.Blank, checkAlbumName("   ", existing))
        assertEquals(AlbumNameCheck.Problem("You already have an album called Honeymoon"),
            checkAlbumName(" honeymoon ", existing))
        assertEquals(AlbumNameCheck.Ok, checkAlbumName("Honeymoon", existing, renaming = existing[0]))
        assertEquals(AlbumNameCheck.Ok, checkAlbumName("Best of 2026", existing))
        assertTrue(checkAlbumName("x".repeat(101), existing) is AlbumNameCheck.Problem)
    }

    @Test fun messagesOnlyClaimWhatChanged() {
        assertEquals("Added 3 to Honeymoon", addedMessage(3, "Honeymoon"))
        assertEquals("Already in Honeymoon", addedMessage(0, "Honeymoon"))
        assertEquals("Removed 3 from Honeymoon", removedMessage(3, "Honeymoon"))
        assertEquals("Deleted Honeymoon", deletedMessage("Honeymoon"))
    }

    @Test fun entriesAreMostRecentlyUsedFirstAndCountWhatIsNotHere() {
        val older = album(1, "Trip", 5)
        val newer = album(2, "Honeymoon", 9)
        val records = listOf(photo(1), photo(2, video = true))
        val snapshot = CollectionsSnapshot(Any(), 1, listOf(older, newer), mapOf(
            1L to CollectionView(records, listOf(10, 11), missing = 2, needsChoice = 1, inaccessible = 0),
            2L to CollectionView(emptyList(), emptyList(), 0, 0, 0)
        ), LedgerCounts(2, 2, 2, 3), 0, 2)
        val entries = albumEntries(snapshot)
        assertEquals(listOf("Honeymoon", "Trip"), entries.map { it.title })
        val trip = entries[1]
        assertEquals(1, trip.photoCount)
        assertEquals(1, trip.videoCount)
        assertEquals(2, trip.notHere)
        assertEquals(1, trip.needsChoice)
        assertEquals(0, trip.notConnected)
        assertEquals("2 photos are not on this phone. 1 needs a choice", trip.notHereLine())
        assertEquals(1L, trip.cover!!.id)
        assertEquals(listOf(11L), trip.refIdsOf(setOf(records[1].uri)))
        assertNull(entries[0].cover)
        assertTrue(albumEntries(null).isEmpty())
    }
}
