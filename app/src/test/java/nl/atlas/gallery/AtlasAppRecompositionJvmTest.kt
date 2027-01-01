package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import nl.atlas.gallery.featureplaces.SameSpotService
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PERF-APP-2 (#119): a People scan step redraws only what shows scan progress. Any composable that
 * gives a value back has no restart scope: one read of the scan status in it recomposes the whole
 * app body on every step. This runs the real MainActivity, so it finds such a read wherever it is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AtlasAppRecompositionJvmTest {
    private val library = ChangingMediaLibrary(List(20) { step ->
        ChangingPicture(step + 1L, "IMG_${step + 1}.png", "DCIM/Camera/", 1_760_000_000_000L - step * 1_000L)
    })
    private val people = FakePeople()
    private val app = AtomicInteger()
    private val grid = AtomicInteger()
    private val read = AtomicReference<String?>()

    /** On before the Activity starts, so the first composition of Pictures is counted too. */
    private val probes = object : ExternalResource() {
        override fun before() {
            AtlasRecompositionProbe.onAppBody = { app.incrementAndGet() }
            AtlasRecompositionProbe.onPicturesGrid = { grid.incrementAndGet() }
            AtlasRecompositionProbe.onProgressRead = { read.set(it?.manualForegroundError) }
        }
        override fun after() {
            AtlasRecompositionProbe.onAppBody = null
            AtlasRecompositionProbe.onPicturesGrid = null
            AtlasRecompositionProbe.onProgressRead = null
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library)
        .around(people).around(probes).around(compose)

    private fun awaitThat(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(30_000) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
            condition()
        }
    } catch (failed: Throwable) {
        throw AssertionError("waiting for: $what; read=${read.get()} app=${app.get()} grid=${grid.get()}", failed)
    }

    /** Nothing recomposed for 1.6 s of real time: startup work is over, or a late step has landed. */
    private fun awaitCountsAtRest() {
        var last = app.get() to grid.get()
        var since = System.nanoTime()
        awaitThat("the app stops recomposing") {
            val now = app.get() to grid.get()
            if (now != last) { last = now; since = System.nanoTime() }
            System.nanoTime() - since >= 1_600_000_000L
        }
    }

    @Test fun twentyScanStepsRecomposeNeitherTheAppBodyNorThePicturesGrid() {
        people.host.setManualForegroundDiagnostic(true, "ready")
        awaitThat("Pictures is on screen and People follows the library") {
            grid.get() > 0 && read.get() == "ready"
        }
        awaitCountsAtRest()
        val before = app.get() to grid.get()
        repeat(20) { step ->
            people.host.setManualForegroundDiagnostic(true, "step $step")
            awaitThat("step $step reaches a reader of scan progress") { read.get() == "step $step" }
            compose.waitForIdle()
        }
        awaitCountsAtRest()
        assertEquals("app body and Pictures grid after 20 scan steps", before, app.get() to grid.get())
    }

    /**
     * Stories waits until the positions of the photos are read (#1786). They arrive in batches while the app is
     * open, and nothing but Stories shows them. In a run of several classes one of these came from the class before.
     */
    @Test fun morePositionsOfPhotosRecomposeNeitherTheAppBodyNorThePicturesGrid() {
        shadowOf(compose.activity.application).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        awaitThat("Pictures is on screen") { grid.get() > 0 }
        compose.mainClock.advanceTimeBy(10_000)
        awaitCountsAtRest()
        val before = app.get() to grid.get()
        val places = SameSpotService.create(compose.activity)
        val known = places.revision.value
        places.prepare(ArrayList())
        awaitThat("the positions are read") { places.revision.value > known }
        compose.mainClock.advanceTimeBy(10_000)
        awaitCountsAtRest()
        assertEquals("app body and Pictures grid after more positions", before, app.get() to grid.get())
    }
}
