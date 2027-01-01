package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PathStage
import nl.atlas.gallery.StartupPhaseTrace
import nl.atlas.gallery.featureperf.LocalPerfA1DebugWitness
import nl.atlas.gallery.featureperf.LocalStartupPath

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class StartupEffectProbeGridTest {
    private fun setTrace(t: StartupPhaseTrace?) = Class.forName("nl.atlas.gallery.StartupPhaseTraceKt").getDeclaredField("startupTrace").apply { isAccessible = true }.set(null, t)
    @get:Rule val compose = createComposeRule()
    @After fun off() { setTrace(null) }

    @Test fun settledIsRecorded() {
        val items = (0 until 6).map { i -> MediaRecord(i.toLong(), "content://atlas.test/s/$i", "Day $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i * 86_400_000L, isVideo = false, providerVersion = "synthetic", generationModified = 1L,
            widthPixels = 1500, heightPixels = 1000) }
        val records = java.util.Collections.synchronizedList(mutableListOf<String>())
        val trace = StartupPhaseTrace(42, 0, { System.nanoTime() }) { records.add(it) }
        setTrace(trace)
        val day = trace.path(PathStage.DAY, 7, 7, 6)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 7L, LocalStartupPath provides day, LocalPerfA1DebugWitness provides true) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { 1.5f }, onOpen = {}, modifier = Modifier.fillMaxSize(),
                        state = rememberLazyListState(), catalogueEpoch = 7L, onCompactGridRequested = {}, dayStop = GalleryZoomStop.LARGE,
                        onDayStopChange = {}, dateMillisOf = { it.takenAtMillis }, allowFirstViewportPrefix = true)
                }
            }
        }
        compose.waitForIdle()
        // Background work of the grid may still add a line: a list can only be walked while nobody adds to it.
        val recorded = synchronized(records) { records.toList() }
        assertTrue("settled: $recorded", recorded.any { "stage=settled " in it })
    }
}
