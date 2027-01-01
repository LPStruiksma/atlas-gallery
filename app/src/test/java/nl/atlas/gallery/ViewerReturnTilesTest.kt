package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2592: one tile is the way back: it alone is measured and not drawn, and no tile composes for it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ViewerReturnTilesTest {
    @get:Rule val compose = createComposeRule()

    private val photos = List(3) { MediaRecord(it + 1L, "content://synthetic/$it", "$it.png", "Pictures/", 1_000L, 1_000L, false) }
    private val grant = GalleryMediaGrant(images = true, videos = true, selected = false)
    private var target by mutableStateOf<MeasuredViewerReturn?>(null)
    private var epoch by mutableStateOf(7L)
    private val shown = mutableStateOf(photos)
    private var tileRuns = 0
    private lateinit var page: View

    private fun back(photo: MediaRecord, epoch: Long = 7L) =
        MeasuredViewerReturn(PendingViewerReturn(photos, photo.uri, 0, grant, "photos", epoch))

    private fun show() = compose.setContent {
        MeasuresViewerReturn({ target }) {
            page = LocalView.current
            Column {
                for (slot in 0 until shown.value.size) Tile(slot)
            }
        }
    }

    @Composable private fun Tile(slot: Int) {
        SideEffect { tileRuns++ }
        Box(Modifier.size(TILE.dp).background(Color.White).measureViewerReturn(shown.value[slot], epoch)) {
            Box(Modifier.size(TILE.dp).background(Color.Red))
        }
    }

    /** Which tiles show their photo, from the pixels. */
    private fun drawn(): List<Boolean> {
        compose.waitForIdle()
        val picture = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { page.draw(Canvas(picture)) }
        val half = with(compose.density) { TILE.dp.toPx() }.toInt() / 2
        return shown.value.indices.map { picture.getPixel(half, half * (2 * it + 1)) == android.graphics.Color.RED }
    }

    private fun place(slot: Int): Rect {
        val side = with(compose.density) { TILE.dp.toPx() }
        return Rect(0f, side * slot, side, side * (slot + 1))
    }

    private fun tilesRun(change: () -> Unit): Int {
        compose.waitForIdle()
        val before = tileRuns
        compose.runOnIdle(change)
        compose.waitForIdle()
        return tileRuns - before
    }

    @Test fun theWayBackMovesFromTileToTileWithoutComposingAny() {
        show()
        assertEquals(listOf(true, true, true), drawn())
        val second = back(photos[1])
        assertEquals(0, tilesRun { target = second })
        assertEquals(listOf(true, false, true), drawn())
        assertEquals(place(1), second.measured?.bounds)
        assertEquals(photos[1].uri, second.measured?.media?.uri)

        val third = back(photos[2])
        assertEquals(0, tilesRun { target = third })
        assertEquals(listOf(true, true, false), drawn())
        assertEquals(place(2), third.measured?.bounds)
        assertNull("the way back that was left", second.measured)

        assertEquals(0, tilesRun { target = null })
        assertEquals(listOf(true, true, true), drawn())
        assertNull(third.measured)
    }

    @Test fun aTileThatComesLaterOrHoldsAnotherPhotoIsFound() {
        val second = back(photos[1])
        target = second
        shown.value = photos.take(1)
        show()
        assertEquals(listOf(true), drawn())
        assertNull("no tile yet", second.measured)
        compose.runOnIdle { shown.value = photos }
        assertEquals(listOf(true, false, true), drawn())
        assertEquals(place(1), second.measured?.bounds)
        // The same places, other photos in them.
        compose.runOnIdle { shown.value = listOf(photos[1], photos[0], photos[2]) }
        assertEquals(listOf(false, true, true), drawn())
        assertEquals(place(0), second.measured?.bounds)
        compose.runOnIdle { shown.value = listOf(photos[0]) }
        assertEquals(listOf(true), drawn())
        assertNull("its tile has left", second.measured)
    }

    /** The library is read again: the same photo, another object. The way back is never lost in between. */
    @Test fun theSamePhotoOfANewerListKeepsItsPlace() {
        val second = back(photos[1])
        target = second
        show()
        assertEquals(listOf(true, false, true), drawn())
        val seen = mutableListOf<SharedPhotoOrigin?>()
        val watch = Snapshot.registerApplyObserver { _, _ -> seen += second.measured }
        val newer = photos[1].copy(isFavorite = true)
        compose.runOnIdle { shown.value = listOf(photos[0], newer, photos[2]) }
        assertEquals(listOf(true, false, true), drawn())
        watch.dispose()
        assertEquals(place(1), second.measured?.bounds)
        assertSame(newer, second.measured?.media)
        assertEquals(emptyList<Any?>(), seen.filter { it?.bounds != place(1) })
    }

    @Test fun anotherPublicationOrAVideoIsNoWayBack() {
        val second = back(photos[1])
        target = second
        show()
        assertEquals(listOf(true, false, true), drawn())
        compose.runOnIdle { epoch = 8L }
        assertEquals(listOf(true, true, true), drawn())
        assertNull(second.measured)
        val newer = back(photos[1], epoch = 8L)
        compose.runOnIdle { target = newer }
        assertEquals(listOf(true, false, true), drawn())
        compose.runOnIdle { shown.value = photos.map { it.copy(isVideo = true) } }
        assertEquals(listOf(true, true, true), drawn())
        assertNull(newer.measured)
    }

    private companion object {
        const val TILE = 40
    }
}
