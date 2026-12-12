package nl.atlas.gallery

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurestories.DefaultTripPhoto
import nl.atlas.gallery.featurestories.TripPhoto
import nl.atlas.gallery.featurestories.TripRoutePage
import nl.atlas.gallery.featurestories.rememberCoastline
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** THROWAWAY PROBE for #1918: which part of the landscape route page takes the emulator down. Never merged. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class Trip1918ProbeTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape = true)).around(compose)
    private val trip = TripFixture()
    private val plain: TripPhoto = { _, modifier -> Box(modifier.background(Color.Gray)) }

    @Before fun publish() = trip.publish()
    @After fun remove() = trip.remove()

    @Test fun a1_landscapeNoLandNoPhotos() = probe("a1", land = false, photos = false)
    @Test fun a2_landscapePhotosNoLand() = probe("a2", land = false, photos = true)
    @Test fun a3_landscapeLandNoPhotos() = probe("a3", land = true, photos = false)
    @Test fun a4_landscapeLandAndPhotos() = probe("a4", land = true, photos = true)

    private fun probe(step: String, land: Boolean, photos: Boolean) {
        Log.i("Trip1918", "probe $step start land=$land photos=$photos")
        compose.setContent {
            AtlasEvidenceHarness(dark = true) {
                TripRoutePage(card = trip.card, route = trip.route, selectedDay = null, onBack = {},
                    onOpenDay = {}, onPlay = {},
                    coastline = if (land) rememberCoastline() else null,
                    photo = if (photos) DefaultTripPhoto else plain)
            }
        }
        Log.i("Trip1918", "probe $step content set")
        compose.awaitThat("route page $step", 15_000L) {
            compose.onAllNodes(hasTestTag("atlas-trip-route")).fetchSemanticsNodes().isNotEmpty()
        }
        Log.i("Trip1918", "probe $step route page composed")
        compose.awaitScreenStill("trip probe $step")
        Log.i("Trip1918", "probe $step still")
        saveUiEvidence("trip-1918-probe-$step.png")
        Log.i("Trip1918", "probe $step done")
    }
}
