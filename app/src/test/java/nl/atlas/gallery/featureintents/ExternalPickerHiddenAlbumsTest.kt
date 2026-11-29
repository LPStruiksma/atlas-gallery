package nl.atlas.gallery.featureintents

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalPickerHiddenAlbumsTest {
    private fun record(id: Long, path: String, volume: String = "external_primary") =
        MediaRecord(id, "content://media/$volume/images/media/$id", "$id.jpg", path, 1L, id, false,
            volumeName = volume)

    @Test fun bothTabsAndSelectionExcludeOnlyTheHiddenVolumeAndFolder() {
        val secret = record(3, "Pictures/Hidden/")
        val otherVolume = record(2, "Pictures/Hidden/", "1234-abcd")
        val public = record(1, "Pictures/Public/")
        val hidden = setOf(AlbumBucketKey(secret.volumeName, secret.relativePath))
        val filter = PickMediaFilter.fromMimeTypes(listOf("image/*"))
        val offered = pickerOfferedMedia(listOf(public, secret, otherVolume), filter, hidden)
        assertEquals(listOf(otherVolume.uri, public.uri), offered.map { it.uri })
        val albums = buildAlbumSummaries(offered, AlbumSort.RECENT, volumeOf = { it.volumeName })
        assertEquals(setOf(
            AlbumBucketKey(otherVolume.volumeName, otherVolume.relativePath),
            AlbumBucketKey(public.volumeName, public.relativePath)
        ), albums.map { AlbumBucketKey(it.volumeName, it.relativePath) }.toSet())
        assertEquals(listOf(public.uri), PickSelection.stillOffered(
            listOf(secret.uri, public.uri), offered.mapTo(HashSet()) { it.uri }))
    }
}
