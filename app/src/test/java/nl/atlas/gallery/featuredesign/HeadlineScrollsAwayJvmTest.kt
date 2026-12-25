package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #2353: under the bar of a page there is always either the headline, partly in view, or a photo.
 * The headline goes exactly as far as the photos do, and the small title comes when it has passed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xxhdpi")
class HeadlineScrollsAwayJvmTest {
    @get:Rule val compose = createComposeRule()

    private val grid = LazyGridState()
    private var shown by mutableStateOf(true)
    private var pinned by mutableStateOf(false)
    private var ordered = 0
    private var opened = 0
    private var headerDrawn = 0
    private var density = 1f

    private fun page(textScale: Float = 1f) {
        compose.setContent {
            density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, textScale)) {
                AtlasGalleryTheme(dark = false) {
                    if (shown) AtlasScrollAwayHeader(grid, Modifier.fillMaxSize(), pinned, header = {
                        headerDrawn++
                        AtlasGalleryHeader("Summer", Modifier.background(MaterialTheme.colorScheme.background),
                            subtitle = "120 photos", headline = AtlasHeadline.Page, onBack = {},
                            orderLine = {
                                Text("Date", Modifier.fillMaxWidth().height(40.dp).testTag("order")
                                    .clickable { ordered++ })
                            })
                    }) { top ->
                        LazyVerticalGrid(GridCells.Fixed(3), Modifier.testTag("grid"), grid, PaddingValues(top = top)) {
                            items(120) { Box(Modifier.height(120.dp).testTag("photo-$it").clickable { opened++ }) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun all(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)

    /** Where [tag] lies, also the part of it that is behind the bar; null when it is not on the page. */
    private fun place(tag: String): Rect? = all(tag).singleOrNull()?.let {
        Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
    }

    private fun scrollTo(dp: Float) {
        compose.runOnIdle { grid.dispatchRawDelta(dp * density - GridScroll(grid).scrolledPx()) }
        compose.waitForIdle()
    }

    private fun atEveryDistance(textScale: Float) {
        page(textScale)
        val rest = place("photo-0")!!.top
        val bar = place("atlas-header")!!
        val rule = place("atlas-header-rule")!!
        val headline = place("atlas-header-headline")!!
        val name = place("atlas-header-title")!!
        val open = place("atlas-scrolling-header")!!.bottom
        assertEquals("the photos start under the header", open, rest, 1f)
        val wrong = ArrayList<String>()
        for (dp in listOf(0f, 1f, 60f, 110f, 200f, 60f, 1f, 0f)) {
            scrollTo(dp)
            val moved = dp * density
            fun expect(what: String, wanted: Float, seen: Float?) {
                if (seen == null || kotlin.math.abs(wanted - seen) > 1.5f) wrong += "$dp dp: $what at $seen, not $wanted"
            }
            // The photo above the first row may be gone from the grid by then.
            place("photo-0")?.let { expect("first photo", rest - moved, it.top) }
            expect("bar", bar.top, place("atlas-header")?.top)
            val passed = moved >= open - bar.bottom
            if (passed) {
                if (all("atlas-header-headline").isNotEmpty()) wrong += "$dp dp: the passed headline is still there"
                if (all("order").isNotEmpty()) wrong += "$dp dp: the passed order line is still there"
                val under = all("photo-0") + all("photo-3") + all("photo-6")
                if (under.none { it.positionInRoot.y <= bar.bottom && it.positionInRoot.y + it.size.height > bar.bottom })
                    wrong += "$dp dp: no photo under the bar"
            } else {
                expect("headline", headline.top - moved, place("atlas-header-headline")?.top)
                expect("rule", rule.top - moved, place("atlas-header-rule")?.top)
            }
            val title = place("atlas-header-title")
            val small = title != null && title.top >= bar.top && title.bottom <= bar.bottom + 1f
            val headlineLeft = moved < name.bottom - bar.bottom - 1f
            if (small == headlineLeft) wrong += "$dp dp: small title $small, headline still in view $headlineLeft"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        assertEquals("the room of the photos never changed", rest, place("photo-0")!!.top, 1f)
    }

    @Test fun noEmptyStripAtNormalText() = atEveryDistance(1f)

    @Test fun noEmptyStripAtLargeText() = atEveryDistance(2f)

    /** The letters end well above the lower edge of their line: a page at rest there must say its name too. */
    private fun theNameIsNeverGone(textScale: Float) {
        page(textScale)
        val bar = place("atlas-header")!!.bottom
        val name = place("atlas-header-title")!!
        val text = ArrayList<TextLayoutResult>()
        compose.onNodeWithTag("atlas-header-title", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(text) }
        val letters = name.top + text.single().lastBaseline - bar
        assertTrue("letters end at $letters, the line at ${name.bottom - bar}", letters < name.bottom - bar - 4f)
        fun inTheBar() = place("atlas-header-title")!!.bottom <= bar + 1f
        scrollTo((letters - 3f) / density)
        assertFalse("the foot of the letters is still under the bar", inTheBar())
        scrollTo((letters + 1f) / density)
        assertTrue("the letters are gone, so the bar says the name", inTheBar())
    }

    @Test fun theNameIsNeverGoneAtNormalText() = theNameIsNeverGone(1f)

    @Test fun theNameIsNeverGoneAtLargeText() = theNameIsNeverGone(2f)

    @Test fun aScrollDoesNotComposeTheHeaderAgain() {
        page()
        headerDrawn = 0
        val passes = place("atlas-scrolling-header")!!.bottom - place("atlas-header")!!.bottom
        val step = 4f
        repeat((passes / step).toInt() - 1) {
            compose.runOnIdle { grid.dispatchRawDelta(step) }
            compose.waitForIdle()
        }
        assertEquals("while the headline leaves", 0, headerDrawn)
        assertEquals("order", 1, all("order").size)
        repeat(60) {
            compose.runOnIdle { grid.dispatchRawDelta(step) }
            compose.waitForIdle()
        }
        assertEquals("the order line has passed", 0, all("order").size)
        assertEquals("the page's own header is not composed for it", 0, headerDrawn)
    }

    @Test fun theOrderLineWorksWhileItIsWhole() {
        page()
        scrollTo(30f)
        val order = place("order")!!
        assertTrue("whole: $order", order.top >= place("atlas-header")!!.bottom)
        compose.onRoot().performTouchInput { click(order.center) }
        compose.waitForIdle()
        assertEquals(1, ordered)
        assertEquals(0, opened)
    }

    @Test fun aTapOnTheBarDoesNotReachTheOrderLineBehindIt() {
        page()
        val bar = place("atlas-header")!!
        val order = place("order")!!
        scrollTo((order.center.y - bar.bottom + 8f) / density)
        val behind = place("order")!!
        assertTrue("half behind the bar: $behind, bar $bar", behind.top < bar.bottom && behind.bottom > bar.bottom)
        compose.onRoot().performTouchInput { click(Offset(bar.width * .6f, behind.top + 6f)) }
        compose.waitForIdle()
        assertEquals("behind the bar", 0, ordered)
        compose.onRoot().performTouchInput { click(Offset(bar.width * .6f, behind.bottom - 6f)) }
        compose.waitForIdle()
        assertEquals("still in view", 1, ordered)
        assertEquals(0, opened)
    }

    @Test fun aDragOnTheBarScrollsThePhotos() {
        page()
        scrollTo(900f)
        val bar = place("atlas-header")!!
        val before = compose.runOnIdle { grid.firstVisibleItemIndex }
        compose.onRoot().performTouchInput {
            down(Offset(bar.width * .6f, bar.center.y))
            repeat(12) { moveBy(Offset(0f, 60f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue("dragged back from $before to ${grid.firstVisibleItemIndex}", grid.firstVisibleItemIndex < before)
    }

    @Test fun aPageThatComesBackPartlyScrolledIsAsItWasLeft() {
        page()
        scrollTo(60f)
        val left = listOf("photo-0", "atlas-header", "atlas-header-headline", "order").map { place(it) }
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
        assertEquals(left, listOf("photo-0", "atlas-header", "atlas-header-headline", "order").map { place(it) })
    }

    @Test fun aPinnedHeaderStaysWhereItIsAndThePhotosDoToo() {
        page()
        val headline = place("atlas-header-headline")
        scrollTo(60f)
        val photo = place("photo-0")
        compose.runOnIdle { pinned = true }
        compose.waitForIdle()
        assertEquals(headline, place("atlas-header-headline"))
        assertEquals(photo, place("photo-0"))
    }
}
