package nl.atlas.gallery

import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.AtlasCollection
import nl.atlas.gallery.featurecollections.CollectionKind
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featureorganization.MediaAction
import nl.atlas.gallery.featureorganization.MediaActionContext
import nl.atlas.gallery.featureorganization.MediaActionKind
import nl.atlas.gallery.featureorganization.MediaActionPlace
import nl.atlas.gallery.featureorganization.mediaActionSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ORG-2 (#1568): the viewer's "In albums" row and its Add to album entry. */
class ViewerAlbumsTest {
    private fun album(id: Long, title: String, members: List<MediaRecord>) = AlbumEntry(
        AtlasCollection(id, "uid-$id", CollectionKind.LIST, title, 1, 10L - id),
        members, members.indices.map { it.toLong() + 100 * id }, 0)

    @Test fun inAlbumsListsEveryAlbumThatHoldsThisItemInHomeOrder() {
        val a = photo(1)
        val b = photo(2)
        val video = photo(3, video = true)
        val albums = listOf(
            album(1, "Honeymoon", listOf(a, b)),
            album(2, "Best of 2026", listOf(b, video)),
            album(3, "ChatGPT Uploads", listOf(a)))
        assertEquals(listOf(ViewerAlbumLink("uid-1", "Honeymoon"), ViewerAlbumLink("uid-3", "ChatGPT Uploads")),
            viewerAlbumLinks(albums, a))
        assertEquals(listOf("Best of 2026"), viewerAlbumLinks(albums, video).map { it.title })
        assertTrue("absent when the item is in no album", viewerAlbumLinks(albums, photo(9)).isEmpty())
        assertTrue(viewerAlbumLinks(emptyList(), a).isEmpty())
    }

    @Test fun theSameIdOnAnotherVolumeIsAnotherItem() {
        val card = photo(1, volume = "1234-abcd")
        val albums = listOf(album(1, "Honeymoon", listOf(photo(1))))
        assertTrue(viewerAlbumLinks(albums, card).isEmpty())
    }

    @Test fun theSharedPolicyOffersAddToAlbumInTheViewerForPhotosAndVideos() {
        for (kind in listOf(MediaActionKind.PHOTO, MediaActionKind.VIDEO)) {
            val set = mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER, kind),
                setOf(MediaAction.ADD_TO_ALBUM))
            assertTrue(kind.name, MediaAction.ADD_TO_ALBUM in set.visible + set.more)
        }
    }

    @Test fun anAlbumLayerIsItsOwnPlaceOnTheStack() {
        val layer = DetailsLayer.ListAlbum("uid-1")
        val stack = emptyList<DetailsLayer>().pushDetailsLayer(layer).pushDetailsLayer(layer)
        assertEquals("a double tap opens it once", listOf<DetailsLayer>(layer), stack)
        assertTrue(stack.popDetailsLayer().isEmpty())
    }
}
