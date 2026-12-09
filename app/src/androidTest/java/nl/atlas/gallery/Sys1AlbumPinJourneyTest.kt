package nl.atlas.gallery

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
    @Test fun pinActionRemainsAccessibleAtTwoHundredPercentFontLight() = pinAtTwoHundredPercentFont(dark = false)

    @Test fun pinActionRemainsAccessibleAtTwoHundredPercentFontDark() = pinAtTwoHundredPercentFont(dark = true)

    /** One theme per test: a ComposeTestRule allows a single setContent call. */
    private fun pinAtTwoHundredPercentFont(dark: Boolean) {
        val album = album()
        run {
            val requests = mutableListOf<AlbumSummary>()
            var opens = 0
            rule.setContent {
                val density = LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides Density(density.density, 2f)
                ) {
                    AtlasGalleryTheme(dark = dark) {
                        // A themed page, so the dark capture is dark end to end.
                        androidx.compose.material3.Surface(
                            modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                            color = androidx.compose.material3.MaterialTheme.colorScheme.background
                        ) {
                            AtlasAlbumCard(
                                album = album,
                                onOpen = { opens++ },
                                mediaFilter = AlbumMediaFilter.VIDEOS,
                                onPinAlbum = { requests += it }
                            )
                        }
                    }
                }
            }
            rule.onNodeWithTag("atlas-album-card").assertExists()
                .performTouchInput { longClick() }
            rule.onNodeWithTag("atlas-album-pin-shortcut").assertExists()
            saveUiEvidence("sys1-1595-pin-menu-font200-${if (dark) "dark" else "light"}.png") { rule.waitForIdle() }
            rule.onNodeWithTag("atlas-album-pin-shortcut").performClick()
            rule.runOnIdle {
                assertEquals("dark=$dark", listOf(album), requests)
                assertEquals("dark=$dark", 0, opens)
            }
        }
    }

    /** Shortcut transport round-trips the exact grant-scoped key and rejects bad launches. */
    @Test fun shortcutIntentUsesStableAlbumIdentity() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val key = nl.atlas.gallery.featurealbums.AlbumBucketKey("external_primary", "Pictures/Synthetic/")
        val intent = nl.atlas.gallery.featurealbums.AlbumShortcuts.launchIntent(context, key)
        assertEquals(nl.atlas.gallery.featurealbums.AlbumShortcuts.ACTION_OPEN_ALBUM, intent.action)
        assertEquals(key, nl.atlas.gallery.featurealbums.AlbumShortcuts.routeFrom(intent))

        val missingPath = android.content.Intent(intent).apply {
            removeExtra(nl.atlas.gallery.featurealbums.AlbumShortcuts.EXTRA_PATH)
        }
        org.junit.Assert.assertNull(nl.atlas.gallery.featurealbums.AlbumShortcuts.routeFrom(missingPath))
        val traversal = android.content.Intent(intent).apply {
            putExtra(nl.atlas.gallery.featurealbums.AlbumShortcuts.EXTRA_PATH, "../Other/")
        }
        org.junit.Assert.assertNull(nl.atlas.gallery.featurealbums.AlbumShortcuts.routeFrom(traversal))
        val wrongAction = android.content.Intent(intent).apply { action = android.content.Intent.ACTION_VIEW }
        org.junit.Assert.assertNull(nl.atlas.gallery.featurealbums.AlbumShortcuts.routeFrom(wrongAction))
    }

    /** A shortcut route must wait for the media publication requested on launch. */
    @Test fun shortcutPublicationRequiresFreshGrantBoundEpoch() {
        org.junit.Assert.assertFalse(
            nl.atlas.gallery.featurealbums.AlbumShortcuts.publicationIsFreshForShortcut(6L, 7L)
        )
        org.junit.Assert.assertTrue(
            nl.atlas.gallery.featurealbums.AlbumShortcuts.publicationIsFreshForShortcut(7L, 7L)
        )
        org.junit.Assert.assertTrue(
            nl.atlas.gallery.featurealbums.AlbumShortcuts.publicationIsFreshForShortcut(8L, 7L)
        )
    }
    /** Device-level launch delivery, not proof of launcher pin approval. */
    @Test fun shortcutIntentDeliversColdAndWarmActivityRequests() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val key = nl.atlas.gallery.featurealbums.AlbumBucketKey("external_primary", "Pictures/Synthetic/")
        val launch = nl.atlas.gallery.featurealbums.AlbumShortcuts.launchIntent(context, key)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val scenario = androidx.test.core.app.ActivityScenario.launch<MainActivity>(launch)
        try {
            scenario.onActivity { activity ->
                assertEquals(key, activity.pendingShortcut)
            }
            scenario.onActivity { activity ->
                val warm = nl.atlas.gallery.featurealbums.AlbumShortcuts.launchIntent(activity, key)
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, warm)
                assertEquals(key, activity.pendingShortcut)
                org.junit.Assert.assertTrue(activity.shortcutGeneration > 0)
            }
        } finally {
            scenario.close()
        }
    }

}
