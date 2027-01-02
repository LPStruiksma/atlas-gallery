package nl.atlas.gallery.featureorganization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaActionSetTest {
    private val all = MediaAction.entries.toSet()

    @Test fun viewerPhotoAndVideoLeadWithDifferentSecondAction() {
        assertEquals(listOf(MediaAction.SHARE, MediaAction.EDIT, MediaAction.ADD_TO_ALBUM,
            MediaAction.DELETE), mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER,
            MediaActionKind.PHOTO), all).visible)
        assertEquals(listOf(MediaAction.SHARE, MediaAction.SAVE_FRAME,
            MediaAction.ADD_TO_ALBUM, MediaAction.DELETE),
            mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER,
                MediaActionKind.VIDEO), all).visible)
    }

    @Test fun everySelectionPlaceHasItsOwnUsefulOrder() {
        val expected = mapOf(
            MediaActionPlace.PICTURES to listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
                MediaAction.DELETE, MediaAction.FAVOURITE),
            MediaActionPlace.ALBUM to listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
                MediaAction.REMOVE_FROM_ALBUM, MediaAction.DELETE),
            MediaActionPlace.PERSON to listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
                MediaAction.NOT_THIS_PERSON, MediaAction.DELETE),
            MediaActionPlace.SEARCH to listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
                MediaAction.DELETE, MediaAction.FAVOURITE),
            MediaActionPlace.HIDDEN to listOf(MediaAction.SHARE, MediaAction.UNHIDE,
                MediaAction.DELETE, MediaAction.FAVOURITE)
        )
        expected.forEach { (place, actions) ->
            assertEquals(place.toString(), actions,
                mediaActionSet(MediaActionContext(place, MediaActionKind.MIXED,
                    selectedCount = 5, ownAlbum = true), all).visible)
        }
    }

    @Test fun trashNeverShowsNormalLibraryMutations() {
        for (place in MediaActionPlace.entries) {
            val result = mediaActionSet(MediaActionContext(place, MediaActionKind.MIXED,
                inTrash = true), all)
            assertEquals(listOf(MediaAction.RESTORE, MediaAction.DELETE_FOREVER),
                result.visible)
            assertTrue(result.more.isEmpty())
        }
    }

    @Test fun onlyRealOfferedActionsAppearAndRemainderGoesToMore() {
        val offered = setOf(MediaAction.FAVOURITE, MediaAction.COPY_TO_FOLDER,
            MediaAction.SHARE, MediaAction.DELETE)
        val result = mediaActionSet(MediaActionContext(MediaActionPlace.PICTURES,
            MediaActionKind.PHOTO), offered, visibleLimit = 2)
        assertEquals(listOf(MediaAction.SHARE, MediaAction.DELETE), result.visible)
        assertEquals(listOf(MediaAction.FAVOURITE, MediaAction.COPY_TO_FOLDER), result.more)
        assertTrue(result.hasMore)
    }

    @Test fun noSelectedMediaHasNoActionsAndAlbumSpecificActionsStayInAlbums() {
        assertEquals(MediaActionSet(emptyList(), emptyList()),
            mediaActionSet(MediaActionContext(MediaActionPlace.PICTURES,
                MediaActionKind.PHOTO, selectedCount = 0), all))
        val elsewhere = mediaActionSet(MediaActionContext(MediaActionPlace.SEARCH,
            MediaActionKind.MIXED), all)
        assertFalse(MediaAction.REMOVE_FROM_ALBUM in elsewhere.visible + elsewhere.more)
        assertFalse(MediaAction.NOT_THIS_PERSON in elsewhere.visible + elsewhere.more)
        assertFalse(MediaAction.UNHIDE in elsewhere.visible + elsewhere.more)
        assertEquals("Add to album comes first in More of Hidden", MediaAction.ADD_TO_ALBUM,
            mediaActionSet(MediaActionContext(MediaActionPlace.HIDDEN, MediaActionKind.MIXED), all).more.first())
        val foreignAlbum = mediaActionSet(MediaActionContext(MediaActionPlace.ALBUM,
            MediaActionKind.PHOTO, ownAlbum = false), all)
        assertFalse(MediaAction.REMOVE_FROM_ALBUM in foreignAlbum.visible + foreignAlbum.more)
    }

    @Test fun videoOnlyActionIsNotOfferedForPhotoOrMixedSelection() {
        for (kind in listOf(MediaActionKind.PHOTO, MediaActionKind.MIXED)) {
            val result = mediaActionSet(MediaActionContext(MediaActionPlace.VIEWER, kind), all)
            assertFalse(MediaAction.SAVE_FRAME in result.visible + result.more)
        }
    }
}
