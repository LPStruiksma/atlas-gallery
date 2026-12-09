package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import org.junit.Assert.*
import org.junit.Test

class NativePeopleCollectionProjectionTest {
    private fun photo(id: Long) = MediaRecord(id,
        "content://media/external/images/media/$id", "fixture_$id.jpg",
        "DCIM/", 200, id * 1000, false).copy(takenAtMillis = id * 1000)

    @Test fun onlyVisibleNamedMembershipSuppliesDistinctFullPhotos() {
        val named = PersonKey("synthetic-named")
        val hidden = PersonKey("synthetic-hidden")
        val records = (1L..8L).map(::photo)
        val blocked = records[6].copy(relativePath = "Private/")
        val video = records[7].copy(isVideo = true)
        val source = records.take(6) + listOf(records[0], blocked, video)
        val roster = PeopleHomeSummary("face-grant", "generation",
            mapOf(named to PeopleHomePerson("Synthetic", 8, "cover")))
        val hiddenAlbums = setOf(AlbumBucketKey(blocked.volumeName, blocked.relativePath))
        val snapshot = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            hiddenAlbums, authorizedUris = { key ->
                assertEquals(named, key)
                source.map { it.uri }.toSet() + "content://media/external/images/media/999"
            })!!
        val row = currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "gallery-grant", hiddenAlbums)!!.single()
        assertEquals(named, row.person)
        assertNotEquals(hidden, row.person)
        assertEquals(6, row.accessiblePhotos)
        assertEquals(6000L, row.latestAtMillis)
        assertEquals(listOf(6L, 5L, 4L, 3L), row.photos.map { it.id })
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source.toList(), roster,
            "gallery-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, roster.copy(),
            "gallery-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "new-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "gallery-grant", emptySet()))
        assertNull(buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            hiddenAlbums, authorizedUris = { null }))
    }

    @Test fun fiveHundredPeopleShareOneInventoryLookupAndCancellation() {
        val source = (1L..1000L).map(::photo)
        val roster = PeopleHomeSummary("face-grant", "generation",
            (1..500).associate { PersonKey("synthetic-$it") to
                PeopleHomePerson("Synthetic $it", 1, "cover") })
        var reads = 0
        var checks = 0
        val rows = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            emptySet(), authorizedUris = { reads++; setOf(source.last().uri) },
            cancellationCheckpoint = { checks++ })!!.rows
        assertEquals(500, reads)
        assertEquals(500, rows.size)
        assertTrue(rows.all { it.photos == listOf(source.last()) })
        assertTrue(checks > 2)
    }
}
