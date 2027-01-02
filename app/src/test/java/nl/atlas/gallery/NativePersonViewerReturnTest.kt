package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Review on #1840: Back from a viewer opened in a native person album. */
class NativePersonViewerReturnTest {
    private fun media(id: Long) = MediaRecord(id, "content://media/$id",
        "fiction-$id.jpg", "DCIM/", 123L, 1000L, false)

    private val paged = (1L..10L).map(::media)

    @Test fun endedOnPhotoIsFoundAtItsNewPositionInTheAlbum() {
        val shown = listOf(media(99)) + paged
        assertEquals(7, nativePersonReturnIndex(NativePersonViewerReturn(media(7).uri, paged), shown))
    }

    @Test fun goneEndedOnPhotoFallsBackToTheNearestNeighbourItPagedPast() {
        val shown = paged.filter { it.id != 6L }
        val index = nativePersonReturnIndex(NativePersonViewerReturn(media(6).uri, paged), shown)
        assertEquals(7L, shown[index!!].id)
        val lastGone = paged.filter { it.id !in 9L..10L }
        val before = nativePersonReturnIndex(NativePersonViewerReturn(media(10).uri, paged), lastGone)
        assertEquals(8L, lastGone[before!!].id)
    }

    @Test fun nothingInCommonKeepsTheGridWhereItIs() {
        assertNull(nativePersonReturnIndex(NativePersonViewerReturn(media(3).uri, paged), listOf(media(50))))
        assertNull(nativePersonReturnIndex(NativePersonViewerReturn("content://media/404", paged), paged.drop(1)))
    }
}
