package nl.atlas.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasViewSheetContent
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.HiddenUndoSnackbarHost
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-2 (#1210) Phase B: JVM renders (1080 x 2340, light and dark) of Pictures'
 * View sheet body in each legal layout, at 100 % and 200 % text, and of the one
 * message lane's two lines in the same look. The emulator journey
 * (CompactHeaderJourneyTest) is the Android proof; these let any seat see them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class One2PicturesJvmScreenshotTest {
    private val timelineSmall = PicturesViewState(ratioRows = false, ratioFromTimeline = true,
        ratioDayStop = GalleryZoomStop.ORIGINAL, timelineEnabled = true,
        squareDensity = GridDensity.SMALL, dateSort = true)

    @Composable
    private fun Sheet(state: PicturesViewState, fontScale: Float = 1f) {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                AtlasViewSheetContent(picturesViewSections(state, {}, {}), {},
                    Modifier.padding(top = 24.dp))
            }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        val pair = jvmScreenshot(name, content)
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Test fun timelineSquareSmall() = shot("one2-pictures-view-timeline-small") { Sheet(timelineSmall) }

    @Test fun legacySquareMediumOffersRealShapes() = shot("one2-pictures-view-timeline-medium-square") {
        Sheet(timelineSmall.copy(squareDensity = GridDensity.MEDIUM))
    }

    @Test fun dayRowsLarge() = shot("one2-pictures-view-day-large") {
        Sheet(timelineSmall.copy(ratioRows = true, ratioDayStop = GalleryZoomStop.LARGE))
    }

    @Test fun plainGridNameSort() = shot("one2-pictures-view-plain-name-sort") {
        Sheet(timelineSmall.copy(timelineEnabled = false, squareDensity = GridDensity.LARGE, dateSort = false))
    }

    @Test fun timelineAt200Percent() = shot("one2-pictures-view-timeline-font200") {
        Sheet(timelineSmall.copy(squareDensity = GridDensity.YEAR), fontScale = 2f)
    }

    @Test fun messageLaneLines() = shot("one2-pictures-messages") {
        val selection = SelectionResultMessages().apply {
            show("Moved 3 photos to Android Trash")
        }
        val undo = SelectionResultMessages().apply {
            show("Added 12 photos to “Summer on Texel with the whole family”",
                action = SelectionResultAction("Undo", "undo") {})
        }
        val hidden = HiddenUndoMessages().apply { show("Hid 2 photos") {} }
        Column(Modifier.fillMaxWidth().padding(top = 120.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            SelectionResultSnackbarHost(selection)
            SelectionResultSnackbarHost(undo)
            HiddenUndoSnackbarHost(hidden)
        }
    }
}
