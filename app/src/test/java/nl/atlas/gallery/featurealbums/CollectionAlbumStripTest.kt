package nl.atlas.gallery.featurealbums

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test

class CollectionAlbumStripTest {
    private fun photo(id: Long, date: Long, path: String = "Pictures/Trip/") =
        MediaRecord(id = id, uri = "content://atlas/image/$id", name = "synthetic-$id",
            relativePath = path, sizeBytes = 1024, takenAtMillis = date, isVideo = false,
            widthPixels = 800, heightPixels = 1200)

    @Test fun latestFourDistinctPhotosRegardlessOfCoverOrEnumeration() {
        val records = (1L..8L).map { photo(it, it) }
        val olderRevision = records.last().copy(generationModified = 1L)
        val current = olderRevision.copy(generationModified = 2L, widthPixels = 1600)
        val video = photo(99, 99).copy(isVideo = true, uri = "content://atlas/video/99")
        val source = records.dropLast(1) + listOf(olderRevision, current, video)
        for (items in listOf(source, source.reversed())) {
            val album = buildAlbumSummaries(items,
                preferredCoverByPath = mapOf("Pictures/Trip/" to records.first().uri)).single()
            assertEquals(listOf(8L, 7L, 6L, 5L), album.recentPhotos.map { it.id })
            assertSame(current, album.recentPhotos.first())
            assertSame(records.first(), album.coverMedia)
            assertEquals(99L, album.latestAtMillis)
        }
    }

    @Test fun equalDatesHaveStableTieBreakAndPartialStripDoesNotPad() {
        val a = photo(1, 10)
        val b = photo(2, 10)
        val c = photo(3, 10)
        for (source in listOf(listOf(a, c, b), listOf(b, a, c))) {
            assertEquals(listOf(c, b, a), buildAlbumSummaries(source).single().recentPhotos)
        }
        assertEquals(listOf(a), buildAlbumSummaries(listOf(a)).single().recentPhotos)
    }

    @Test fun volumeAndPathBoundariesRemainExactAndVideoOnlyHasNoPhotos() {
        val a = photo(1, 10)
        val b = photo(2, 20)
        val c = photo(3, 30, "DCIM/Trip/")
        val video = photo(4, 40).copy(isVideo = true, uri = "content://atlas/video/4")
        val source = listOf(a, b, c, video)
        val volume: (MediaRecord) -> String = { if (it.id == 2L) "sd" else "primary" }
        val albums = buildAlbumSummaries(source, volumeOf = volume)
        assertEquals(listOf(a), albums.single {
            it.relativePath == a.relativePath && it.volumeName == "primary"
        }.recentPhotos)
        assertEquals(listOf(b), albums.single { it.volumeName == "sd" }.recentPhotos)
        assertEquals(listOf(c), albums.single { it.relativePath == c.relativePath }.recentPhotos)
        assertTrue(buildAlbumSummaries(source, mediaFilter = AlbumMediaFilter.VIDEOS,
            volumeOf = volume).single().recentPhotos.isEmpty())
    }

    @Test fun revokedSourceCannotReuseAnOlderStripPublication() {
        val a = photo(1, 10)
        val b = photo(2, 20)
        val old = listOf(a, b)
        val now = listOf(a)
        val snapshot = AlbumProjectionSnapshot(old, AlbumSort.RECENT, AlbumMediaFilter.ALL,
            0L, buildAlbumSummaries(old), accessEpoch = 1L)
        assertNull(currentAlbumProjectionOrNull(snapshot, now, AlbumSort.RECENT,
            AlbumMediaFilter.ALL, 0L, accessEpoch = 2L))
        assertEquals(listOf(a), buildAlbumSummaries(now).single().recentPhotos)
    }
}
