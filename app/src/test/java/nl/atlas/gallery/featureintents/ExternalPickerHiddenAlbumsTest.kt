package nl.atlas.gallery.featureintents

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalPickerHiddenAlbumsTest {
    private fun record(id: Long, path: String, volume: String = "external_primary") =
        MediaRecord(id, "content://media/$volume/images/media/$id", "$id.jpg", path, 1L, id, false,
            volumeName = volume)

    @Test fun openRouteIsRevokedOnlyForItsExactHiddenBucket() {
        val route = AlbumRoute("Pictures/Hidden/", AlbumMediaFilter.ALL, "external_primary")
        val hidden = setOf(AlbumBucketKey(route.volumeName, route.relativePath))
        assertNull(pickerVisibleAlbumRoute(route, hidden))
        assertNull(pickerVisibleAlbumRoute(route.copy(mediaFilter = AlbumMediaFilter.PHOTOS), hidden))
        assertNull(pickerVisibleAlbumRoute(null, hidden))
        val otherVolume = route.copy(volumeName = "1234-abcd")
        val otherFolder = route.copy(relativePath = "Pictures/Public/")
        assertEquals(otherVolume, pickerVisibleAlbumRoute(otherVolume, hidden))
        assertEquals(otherFolder, pickerVisibleAlbumRoute(otherFolder, hidden))
        assertEquals(route, pickerVisibleAlbumRoute(route, emptySet()))
    }

    @Test fun bothTabsAndSelectionExcludeOnlyTheHiddenVolumeAndFolder() {
        val secret = record(3, "Pictures/Hidden/")
        val otherVolume = record(2, "Pictures/Hidden/", "1234-abcd")
        val visible = record(1, "Pictures/Public/")
        val hidden = setOf(AlbumBucketKey(secret.volumeName, secret.relativePath))
        val filter = PickMediaFilter.IMAGES
        val offered = pickerOfferedMedia(listOf(visible, secret, otherVolume), filter, hidden)
        assertEquals(listOf(otherVolume.uri, visible.uri), offered.map { it.uri })
        val albums = buildAlbumSummaries(offered, AlbumSort.RECENT, volumeOf = { it.volumeName })
        assertEquals(setOf(
            AlbumBucketKey(otherVolume.volumeName, otherVolume.relativePath),
            AlbumBucketKey(visible.volumeName, visible.relativePath)
        ), albums.map { AlbumBucketKey(it.volumeName, it.relativePath) }.toSet())
        assertEquals(listOf(visible.uri), PickSelection.stillOffered(
            listOf(secret.uri, visible.uri), offered.mapTo(HashSet()) { it.uri }))
    }
}
