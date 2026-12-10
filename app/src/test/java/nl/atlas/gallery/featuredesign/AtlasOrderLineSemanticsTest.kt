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
import androidx.compose.ui.test.junit4.createComposeRule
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
