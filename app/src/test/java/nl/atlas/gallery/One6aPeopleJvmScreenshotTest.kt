package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeopleui.PeopleHelpQueues
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-6A (#1806): JVM renders (1080 x 2340, light and dark, 100% and 200% text)
 * of the People page states and New faces to name while loading, recorded by
 * the ordinary unit-test run under app/build/outputs/roborazzi/. The emulator
 * evidence (One6aPeopleHelpEvidenceTest) is the Android proof; these let any
 * seat see the screens without KVM. Synthetic names and painted stills only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class One6aPeopleJvmScreenshotTest {
    private val profiles = listOf("Ada Verbeek", "Ben de Wit", "Chloé Maas", "Daan Smit", "Eva Bos")
        .mapIndexed { i, name ->
            PeopleProfileUi(i + 1L, name, accessiblePhotos = 1240 - i * 211,
                confirmedPhotoReferences = 1240 - i * 211)
        }

    private fun stills(person: Long): List<MediaRecord> = listOf(4 to 3, 3 to 4, 1 to 1)
        .mapIndexed { i, (w, h) ->
            MediaRecord(person * 10 + i, "content://synthetic/${person * 10 + i}",
                "Synthetic still", "DCIM/ATLAS-SYNTHETIC/", 1L, 0L, false,
                widthPixels = w * 400, heightPixels = h * 400)
        }

    private val scanning = FaceDiscoveryUiState(FaceDiscoveryPhase.SCANNING, processed = 7140,
        eligible = 12305, unknownObservations = 38, observedPermissionEpoch = "synthetic-grant")
    private val upToDate = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED, processed = 12305,
        eligible = 12305, observedPermissionEpoch = "synthetic-grant")
    private val off = FaceDiscoveryUiState(FaceDiscoveryPhase.READY,
        observedPermissionEpoch = "synthetic-grant")
    private val charging = scanning.copy(statusNote = PEOPLE_SCAN_WAITING_FOR_CHARGER)

    @Composable
    private fun Phone(fontScale: Float, content: @Composable (Modifier) -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) { content(Modifier.weight(1f)) }
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth()) {
                    AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {})
                }
            }
        }
    }

    @Composable
    private fun People(state: FaceDiscoveryUiState, queues: Boolean, loading: Boolean, modifier: Modifier) {
        PeopleHomeScreen(
            state = PeopleHomeUiState(discovery = state, profiles = profiles),
            actions = PeopleActionAvailability(mayStartScan = true, mayOpenReview = queues),
            onOpenProfile = {},
            currentPermissionEpoch = "synthetic-grant",
            onStartDiscovery = {},
            onOpenReview = {},
            helpQueues = if (queues) PeopleHelpQueues(samePersonCount = 6, onSamePerson = {},
                newFaces = 38, mixedUpGroups = 2, onMixedUpGroups = {}) else PeopleHelpQueues(),
            importedPhotoRows = if (loading) emptyMap()
                else profiles.associate { it.personId to stills(it.personId) },
            photoPreview = { photo, m -> PaintedStill(photo.id, m) },
            portrait = { PaintedStill(it.personId * 10 + 1, Modifier.fillMaxSize()) },
            tileDensity = TileDensityControl("people", listOf("Expanded", "Compact"), 0),
            onBack = {}, onSearchWholeLibrary = {},
            modifier = modifier
        )
    }

    @Test fun recordsPeopleAndNewFacesStates() {
        val shots = mutableListOf<JvmScreenshotPair>()
        for (scale in listOf(1f, 2f)) {
            val pct = (scale * 100).toInt()
            shots += jvmScreenshot("people-1806-scanning-queues-$pct") {
                Phone(scale) { People(scanning, queues = true, loading = false, modifier = it) } }
            shots += jvmScreenshot("people-1806-up-to-date-$pct") {
                Phone(scale) { People(upToDate, queues = false, loading = false, modifier = it) } }
            shots += jvmScreenshot("people-1806-grouping-off-$pct") {
                Phone(scale) { People(off, queues = false, loading = false, modifier = it) } }
            shots += jvmScreenshot("people-1806-charging-loading-$pct") {
                Phone(scale) { People(charging, queues = true, loading = true, modifier = it) } }
            shots += jvmScreenshot("people-1806-new-faces-loading-$pct") {
                Phone(scale) {
                    UnknownFacesReviewScreen(queue = null, currentPermissionEpoch = "synthetic-grant",
                        currentSourceGeneration = null, liveReviewStateAtAction = { null },
                        reviewBackendReady = false, onDecide = {}, onClose = {},
                        modifier = it, scanState = scanning)
                }
            }
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }
}

/** A painted still that reads as a photo at strip size; invented, never a real photo. */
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
