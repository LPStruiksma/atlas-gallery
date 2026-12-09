package nl.atlas.gallery

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumCard
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SYS-1 synthetic UI seam: exercises the actual album-card context menu.
 * It does not claim launcher approval, installed shortcut or cold-start proof;
 * those require a separate device/launcher integration journey.
 */
@RunWith(AndroidJUnit4::class)
class Sys1AlbumPinJourneyTest {
    @get:Rule val rule = createComposeRule()

    @Test fun longPressOffersPinAndDispatchesExactAlbumWithoutOpening() {
        val album = AlbumSummary(
            "Pictures/Synthetic/", "Synthetic", 1, 1, 0,
            null, false, 10L, volumeName = "external_primary"
        )
        val pinRequests = mutableListOf<AlbumSummary>()
        var opens = 0

        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                AtlasAlbumCard(
                    album = album,
                    onOpen = { opens++ },
                    mediaFilter = AlbumMediaFilter.VIDEOS,
                    onPinAlbum = { pinRequests += it }
                )
            }
        }

        rule.onNodeWithTag("atlas-album-card").performTouchInput { longClick() }
        rule.onNodeWithTag("atlas-album-pin-shortcut").assertExists().performClick()
        rule.runOnIdle {
            assertEquals(listOf(album), pinRequests)
            assertEquals(0, opens)
        }
    }
}
