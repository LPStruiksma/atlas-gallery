package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuregrid.RatioLayout
import nl.atlas.gallery.featuregrid.RatioLayoutOptions
import nl.atlas.gallery.featuregrid.RatioRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The way back to a photo of the original-proportion rows, while only the rows of the first screens are there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerReturnRowsTest {
    @get:Rule val compose = createComposeRule()

    private var rows by mutableStateOf<RatioLayout?>(null)
    private val answers = mutableMapOf<Int, Boolean>()

    private fun rowsOf(photos: Int) = RatioLayout(
        List(photos) { RatioRow(it, 1, it * 103L, 100, listOf(300), spansFullWidth = true) },
        RatioLayoutOptions(viewportWidthPx = 306, viewportHeightPx = 400), photos, photos * 103L)

    private fun ask(vararg photos: Int) = compose.setContent {
        val state = rememberLazyListState()
        LazyColumn(Modifier.height(200.dp), state) {
            items(rows?.rows?.size ?: 0) { Box(Modifier.fillMaxWidth().height(50.dp)) }
        }
        for (photo in photos) LaunchedEffect(photo) {
            answers[photo] = state.showsMediaOnceLaidOut(photo, opened = false) { rows }
        }
    }

    @Test fun aPhotoPastTheFirstRowsWaitsForItsOwnRow() {
        rows = rowsOf(FIRST)
        ask(0, FIRST, ALL - 1)
        compose.waitForIdle()
        assertEquals("only the photo that has a row", mapOf(0 to true), answers)
        rows = rowsOf(ALL)
        compose.waitForIdle()
        assertEquals(mapOf(0 to true, FIRST to false, ALL - 1 to false), answers)
    }

    @Test fun aPhotoThatNeverGetsARowIsNotOnScreen() {
        rows = rowsOf(FIRST)
        ask(FIRST)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(5_100L)
        compose.waitForIdle()
        assertEquals(mapOf(FIRST to false), answers)
    }

    private companion object {
        const val FIRST = 12
        const val ALL = 300
    }
}
