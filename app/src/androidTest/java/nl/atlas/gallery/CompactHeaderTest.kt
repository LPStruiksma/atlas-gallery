package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** #492: the Photos header in isolation, on a narrow 360dp phone width. */
@RunWith(AndroidJUnit4::class)
class CompactHeaderTest {
    @get:Rule val rule = createComposeRule()

    @Test fun photosHeaderFitsOneSlimRowAndEveryActionCallsItsHandler() {
        val calls = mutableListOf<String>()
        rule.setContent {
            AtlasGalleryTheme(dark = true) {
                Column(Modifier.width(360.dp)) {
                    AtlasGalleryHeader(
                        // A long album name must ellipsize, not wrap the bar taller.
                        title = "A very long camera folder name that would otherwise wrap",
                        modifier = Modifier.fillMaxWidth(),
                        subtitle = photosHeaderStatus(false, false, 123_456),
                        onBack = { calls += "back" },
                        backDescription = "All albums",
                        onOpenLibraryStatus = { calls += "status" },
                        menuItems = menuOfAFolder { calls += "declutter" },
                        // SORT-UI #1797: the order line sits under the slim row.
                        orderLine = {
                            PhotosOrderLine(MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING),
                                onSort = { calls += "sort:" + it.key.name + ":" + it.direction.name },
                                onShuffle = { calls += "shuffle" })
                        }
                    )
                }
            }
        }
        val height = rule.onNodeWithTag("atlas-header").getUnclippedBoundsInRoot().height
        assertTrue("Header is $height tall", height <= 64.dp)

        rule.onNodeWithTag("atlas-header-back").performClick()
        rule.onNodeWithTag("atlas-photos-sort").performClick()
        rule.onNodeWithTag("atlas-media-sort-random").assertIsSelected()
        rule.onNodeWithTag("atlas-media-sort-size").performClick()
        rule.onNodeWithTag("atlas-photos-sort-direction").performClick()
        listOf("atlas-open-declutter", "atlas-library-status").forEach { tag ->
            rule.onNodeWithTag("atlas-header-more").performClick()
            rule.onNodeWithTag(tag).performClick()
        }
        rule.runOnIdle {
            assertEquals(listOf("back", "sort:SIZE:DESCENDING", "shuffle",
                "declutter", "status"), calls)
        }
    }

    @Test fun declutterOnlyAppearsWhenItCanRun() {
        // ONE-2 (#1210): view choices live in the View sheet; the menu holds actions only.
        assertEquals(listOf("atlas-cover-picker-open", "atlas-folder-hide", "atlas-album-pin-shortcut"),
            menuOfAFolder(onDeclutter = null).map { it.testTag })
        assertEquals("Ordering library…", photosHeaderStatus(true, false, 3))
    }

    private fun menuOfAFolder(onDeclutter: (() -> Unit)?) = folderMenu(
        AlbumRoute("DCIM/ATLAS-TEST/", AlbumMediaFilter.ALL), null, FolderOffers.None,
        FolderDeeds(null, {}, {}, {}, {}, {}, {}), onDeclutter = onDeclutter)
}
