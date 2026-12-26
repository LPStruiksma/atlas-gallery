package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.jvmScreenshot
import nl.atlas.gallery.photosHeaderStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-UI #1797: both parts of the order line keep their test tags, TalkBack
 * text and click actions. Emulator CI on #1810 c52aeb0 found the direction
 * part without its tag (a clearAndSetSemantics placed before the testTag).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasOrderLineSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun picturesLineTagsDescriptionsAndActions() {
        var sort by mutableStateOf(MediaSort.default)
        var shuffles = 0
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                PhotosOrderLine(sort, onSort = { sort = it }, onShuffle = { shuffles++ })
            }
        }
        compose.onNodeWithTag("atlas-photos-sort").assertHasClickAction()
            .assertContentDescriptionEquals("Sort: Date taken, newest first")
        compose.onNodeWithTag("atlas-photos-sort-direction").assertHasClickAction()
            .assertContentDescriptionEquals("Newest first. Change to oldest first")
            .performClick()
        compose.runOnIdle { assertEquals(MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING), sort) }
        compose.onNodeWithTag("atlas-photos-sort")
            .assertContentDescriptionEquals("Sort: Date taken, oldest first")

        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-photos-sort-menu").assertExists()
        compose.onNodeWithTag("atlas-media-sort-date_created").assertIsSelected()
        compose.onNodeWithTag("atlas-media-sort-random").performClick()
        compose.onNodeWithTag("atlas-photos-sort-menu").assertDoesNotExist()
        compose.runOnIdle { assertEquals(MediaSortKey.RANDOM, sort.key) }
        compose.onNodeWithTag("atlas-photos-sort-direction")
            .assertContentDescriptionEquals("Shuffled. Shuffle again").performClick()
        compose.runOnIdle { assertEquals(1, shuffles) }
    }

    /** Emulator CI on #1810 704d63c: dropdown labels overflowed at 200% font. */
    @Test fun menuLabelsStayWholeAtTwoHundredPercent() {
        val keys = listOf("Recent", "Name", "Count", "Custom order").mapIndexed { i, label ->
            AtlasOrderKey("k$i", label, AtlasOrderDirection.FIXED, "k-$i")
        }
        // The dropdown is its own window, which reads the font scale from
        // the configuration (a LocalDensity override does not reach it).
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                AtlasOrderLine(keys, selectedId = "k2", descending = false,
                    onSelectKey = {}, onDirection = {})
            }
        }
        compose.onNodeWithTag("atlas-order-key").performClick()
        keys.forEach { key ->
            val node = compose.onNodeWithTag(key.labelTag, useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals("${key.label} fontScale", 2f, layout.layoutInput.density.fontScale)
            org.junit.Assert.assertFalse(
                "${key.label} overflows: size=${layout.size} constraints=${layout.layoutInput.constraints} " +
                    "lines=${layout.lineCount} w=${layout.didOverflowWidth} h=${layout.didOverflowHeight} mp=${layout.multiParagraph.width} maxI=${layout.multiParagraph.intrinsics.maxIntrinsicWidth} style=${layout.layoutInput.style.fontSize} ${layout.layoutInput.overflow} ${layout.layoutInput.softWrap}",
                layout.hasVisualOverflow)
        }
    }

    @Test fun fixedOrderKeyHasNoDirectionPart() {
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                AtlasOrderLine(
                    keys = listOf(AtlasOrderKey("name", "Name", AtlasOrderDirection.FIXED, "k-name")),
                    selectedId = "name", descending = false, onSelectKey = {}, onDirection = {})
            }
        }
        compose.onNodeWithTag("atlas-order-key").assertContentDescriptionEquals("Sort: Name")
        compose.onNodeWithTag("atlas-order-direction").assertDoesNotExist()
    }

    /** A look for the Dev seat and Review; the emulator renders remain the record. */
    @Test fun recordsHeaderWithOrderLine() {
        jvmScreenshot("sort-1797-header-order-line") {
            Column(Modifier.fillMaxWidth()) {
                AtlasGalleryHeader(
                    title = "Pictures",
                    subtitle = photosHeaderStatus(false, false, 2_431),
                    orderLine = {
                        PhotosOrderLine(MediaSort.default, onSort = {}, onShuffle = {})
                    }
                )
                PhotosOrderLine(MediaSort(MediaSortKey.FILE_NAME, SortDirection.ASCENDING), {}, {})
                PhotosOrderLine(MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING), {}, {})
                PhotosOrderLine(MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING), {}, {})
            }
        }
    }
}
