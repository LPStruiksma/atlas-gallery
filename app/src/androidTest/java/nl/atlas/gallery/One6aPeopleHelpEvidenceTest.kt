package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeopleui.PeopleHelpQueues
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ONE-6A (#1806, ONE_ATLAS §6): rendered proof of the People page with its
 * actions-only More menu, the "Help Atlas get people right" card and the one
 * short scan line, and of New faces to name while it loads. Synthetic names
 * and painted stills only; never a real photo or People record.
 * Manifest: scripts/ui-evidence.d/1806-people-help.txt.
 */
@RunWith(AndroidJUnit4::class)
class One6aPeopleHelpEvidenceTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Ada Verbeek", "Ben de Wit", "Chloé Maas", "Daan Smit", "Eva Bos")

    private val profiles = names.mapIndexed { i, name ->
        PeopleProfileUi(i + 1L, name, accessiblePhotos = 1240 - i * 211,
            confirmedPhotoReferences = 1240 - i * 211)
    }

    /** Three painted stills per person at real shapes (landscape, portrait, square). */
    private fun stills(person: Long): List<MediaRecord> = listOf(4 to 3, 3 to 4, 1 to 1)
        .mapIndexed { i, (w, h) ->
            MediaRecord(person * 10 + i, "content://synthetic/${person * 10 + i}",
                "Synthetic still", "DCIM/ATLAS-SYNTHETIC/", 1L, 0L, false,
                widthPixels = w * 400, heightPixels = h * 400)
        }

    private enum class Scene { SCANNING_ALL_QUEUES, UP_TO_DATE_NO_QUEUES, GROUPING_OFF, PAUSED_UNTIL_CHARGING }

    @Test fun peoplePageStatesLightDarkAndLargeText() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var scene by mutableStateOf(Scene.SCANNING_ALL_QUEUES)
        var loadingStrips by mutableStateOf(false)
        var opened = ""
        var turnedOn = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = { AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {}) }
                    ) { padding ->
                        val discovery = when (scene) {
                            Scene.SCANNING_ALL_QUEUES -> FaceDiscoveryUiState(
                                FaceDiscoveryPhase.SCANNING, processed = 7140, eligible = 12305,
                                unknownObservations = 38, observedPermissionEpoch = "synthetic-grant")
                            Scene.UP_TO_DATE_NO_QUEUES -> FaceDiscoveryUiState(
                                FaceDiscoveryPhase.FINISHED, processed = 12305, eligible = 12305,
                                observedPermissionEpoch = "synthetic-grant")
                            Scene.GROUPING_OFF -> FaceDiscoveryUiState(
                                FaceDiscoveryPhase.READY, observedPermissionEpoch = "synthetic-grant")
                            Scene.PAUSED_UNTIL_CHARGING -> FaceDiscoveryUiState(
                                FaceDiscoveryPhase.SCANNING, processed = 7140, eligible = 12305,
                                unknownObservations = 38, observedPermissionEpoch = "synthetic-grant",
                                statusNote = PEOPLE_SCAN_WAITING_FOR_CHARGER)
                        }
                        val queues = scene == Scene.SCANNING_ALL_QUEUES ||
                            scene == Scene.PAUSED_UNTIL_CHARGING
                        PeopleHomeScreen(
                            state = PeopleHomeUiState(discovery = discovery, profiles = profiles),
                            actions = PeopleActionAvailability(mayStartScan = true,
                                mayOpenReview = queues),
                            onOpenProfile = {},
                            currentPermissionEpoch = "synthetic-grant",
                            onStartDiscovery = { turnedOn++ },
                            onScanNow = {},
                            onOpenReview = { opened = "new-faces" },
                            menuItems = listOf(AtlasHeaderMenuItem("Hidden",
                                "atlas-people-hidden-open", onClick = {})),
                            onOpenLibraryStatus = {},
                            helpQueues = if (queues) PeopleHelpQueues(
                                samePersonCount = 6, onSamePerson = { opened = "same" },
                                newFaces = 38, mixedUpGroups = 2,
                                onMixedUpGroups = { opened = "mixed" })
                            else PeopleHelpQueues(),
                            importedPhotoRows = if (loadingStrips) emptyMap()
                                else profiles.associate { it.personId to stills(it.personId) },
                            photoPreview = { photo, modifier -> PaintedStill(photo.id, modifier) },
                            modifier = Modifier.fillMaxSize().padding(padding)
                        )
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            for (scale in listOf(1f, 2f)) {
                val suffix = "${if (theme) "dark" else "light"}-${(scale * 100).toInt()}"
                compose.runOnIdle {
                    dark = theme; fontScale = scale
                    scene = Scene.SCANNING_ALL_QUEUES; loadingStrips = false
                }
                compose.onNodeWithText("Finding faces, 7,140 of 12,305").assertIsDisplayed()
                compose.onNodeWithText("Help Atlas get people right").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-same-open").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-review").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-needs-splitting-open").assertExists()
                compose.waitForIdle()
                saveUiEvidence("people-1806-scanning-queues-$suffix.png")

                compose.onNodeWithTag("atlas-header-more").performClick()
                compose.onNodeWithTag("atlas-people-hidden-open").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-scan-now").assertIsDisplayed()
                // More holds actions only: the queues stay on the card (one node each).
                listOf("Show skipped", "Review unknown faces", "Discover faces").forEach {
                    assertEquals("$it left More", 0, compose.onAllNodesWithText(it)
                        .fetchSemanticsNodes().size)
                }
                assertEquals(1, compose.onAllNodesWithText("Same person?").fetchSemanticsNodes().size)
                compose.waitForIdle()
                saveUiEvidence("people-1806-more-menu-$suffix.png")
                compose.onNodeWithTag("atlas-header-more").performClick()

                compose.runOnIdle { scene = Scene.UP_TO_DATE_NO_QUEUES }
                compose.onNodeWithText("Up to date").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-help").assertDoesNotExist()
                compose.waitForIdle()
                saveUiEvidence("people-1806-up-to-date-$suffix.png")

                compose.runOnIdle { scene = Scene.GROUPING_OFF }
                compose.onNodeWithText("Grouping is off").assertIsDisplayed()
                compose.onNodeWithTag("atlas-people-start").assertIsDisplayed()
                compose.waitForIdle()
                saveUiEvidence("people-1806-grouping-off-$suffix.png")

                compose.runOnIdle { scene = Scene.PAUSED_UNTIL_CHARGING; loadingStrips = true }
                compose.onNodeWithText("Paused until charging").assertIsDisplayed()
                compose.onNodeWithText("No photo previews").assertDoesNotExist()
                compose.waitForIdle()
                saveUiEvidence("people-1806-charging-loading-$suffix.png")
            }
        }
        compose.runOnIdle { dark = false; fontScale = 1f; scene = Scene.GROUPING_OFF; loadingStrips = false }
        compose.onNodeWithTag("atlas-people-start").performClick()
        compose.runOnIdle { scene = Scene.SCANNING_ALL_QUEUES }
        compose.onNodeWithTag("atlas-people-same-open").performClick()
        compose.runOnIdle { assertEquals(1, turnedOn); assertEquals("same", opened) }
        compose.onNodeWithTag("atlas-people-review").performClick()
        compose.runOnIdle { assertEquals("new-faces", opened) }
    }

    @Test fun newFacesToNameLoadsWithTheSharedStateAndNoExplainer() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var closed = false
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = { AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {}) }
                    ) { padding ->
                        UnknownFacesReviewScreen(
                            queue = null,
                            currentPermissionEpoch = "synthetic-grant",
                            currentSourceGeneration = null,
                            liveReviewStateAtAction = { null },
                            reviewBackendReady = false,
                            onDecide = {},
                            onClose = { closed = true },
                            modifier = Modifier.padding(padding),
                            scanState = FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING,
                                processed = 7140, eligible = 12305,
                                observedPermissionEpoch = "synthetic-grant")
                        )
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { dark = theme; fontScale = scale }
                compose.onNodeWithText("New faces").assertIsDisplayed()
                compose.onNodeWithText("Finding faces, 7,140 of 12,305").assertIsDisplayed()
                compose.onNodeWithText("Back to People").assertDoesNotExist()
                compose.onNodeWithText("Detection finds faces", substring = true).assertDoesNotExist()
                compose.waitForIdle()
                saveUiEvidence("people-1806-new-faces-loading-" +
                    "${if (theme) "dark" else "light"}-${(scale * 100).toInt()}.png")
            }
        }
        compose.onNodeWithContentDescription("Back to People").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }
}

/**
 * A painted still that reads as a photo at strip size: sky, hills and a sun,
 * coloured by [seed]. Invented; never a real photo.
 */
@Composable
private fun PaintedStill(seed: Long, modifier: Modifier) {
    val skies = listOf(0xFF9CC3E6 to 0xFFF4D9B0, 0xFF6F8FB8 to 0xFFE9B58E,
        0xFFB8D4E8 to 0xFFF0EEE6, 0xFF3D5A80 to 0xFFE08E6D)
    val hills = listOf(0xFF4E7D5B, 0xFF6B8F4E, 0xFF5D6E7E, 0xFF8A6D4B)
    val (top, horizon) = skies[(seed % skies.size).toInt()]
    val hill = Color(hills[((seed / 3) % hills.size).toInt()])
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(top), Color(horizon))))
        drawCircle(Color(0xFFFFF3D6), size.minDimension * 0.09f,
            Offset(size.width * (0.25f + (seed % 5) * 0.12f), size.height * 0.32f))
        drawOval(hill.copy(alpha = 0.85f), Offset(-size.width * 0.2f, size.height * 0.58f),
            Size(size.width * 0.9f, size.height * 0.7f))
        drawOval(hill, Offset(size.width * 0.35f, size.height * 0.66f),
            Size(size.width * 0.95f, size.height * 0.6f))
    }
}
