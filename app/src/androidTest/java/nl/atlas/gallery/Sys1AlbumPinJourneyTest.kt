package nl.atlas.gallery

import android.content.res.Configuration
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumCard
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SYS-1 synthetic UI seam: exercises the real album-card context menu.
 * It does not claim launcher approval, installed shortcut or cold-start proof;
 * those require a separate device/launcher integration journey.
 */
@RunWith(AndroidJUnit4::class)
class Sys1AlbumPinJourneyTest {
    @get:Rule val rule = createComposeRule()

    private fun album() = AlbumSummary(
        "Pictures/Synthetic/", "Synthetic", 1, 1, 0,
        null, false, 10L, volumeName = "external_primary"
    )

    @Test fun longPressOffersPinAndDispatchesExactAlbumWithoutOpening() {
        val album = album()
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

    /**
     * Theme and font-scale semantics for the menu at the genuine Compose callback.
     * The suite checks interaction/accessibility, not a platform screenshot or
     * ShortcutManager's launcher approval dialog.
     */
    @Test fun pinActionRemainsAccessibleAtTwoHundredPercentFontInBothThemes() {
        val album = album()
        for (dark in listOf(false, true)) {
            val requests = mutableListOf<AlbumSummary>()
            var opens = 0
            rule.setContent {
                val density = LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides Density(density.density, 2f)
                ) {
                    AtlasGalleryTheme(dark = dark) {
                        AtlasAlbumCard(
                            album = album,
                            onOpen = { opens++ },
                            mediaFilter = AlbumMediaFilter.VIDEOS,
                            onPinAlbum = { requests += it }
                        )
                    }
                }
            }
            rule.onNodeWithTag("atlas-album-card").assertExists()
                .performTouchInput { longClick() }
            rule.onNodeWithTag("atlas-album-pin-shortcut").assertExists().performClick()
            rule.runOnIdle {
                assertEquals("dark=$dark", listOf(album), requests)
                assertEquals("dark=$dark", 0, opens)
            }
        }
    }
}
