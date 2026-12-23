package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * VIDEO-AUTO (#1652): opening or swiping to a video starts it once its page
 * settles; a manual Pause, closing a sheet or returning from the background
 * never restarts it; the switch OFF and the lock-screen camera review keep
 * tap-to-play. Invented, locally encoded clips only; nothing enters MediaStore.
 */
@RunWith(AndroidJUnit4::class)
class ViewerVideoAutoplayJourneyTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<File>()
    private lateinit var items: List<MediaRecord>

    private val playPause = hasTestTag("atlas-video-play-pause")
    private fun playing() = compose.exists(playPause and hasContentDescription("Pause video"))
    private fun paused() = compose.exists(playPause and hasContentDescription("Play video"))

    @Before fun createMedia() {
        val encoder = ViewerVideoChromeJourneyTest()
        fun clip(n: Int) = File.createTempFile("viewer-autoplay-$n-", ".mp4", context.cacheDir)
            .also { files += it; encoder.encodeSolidColourVideo(it) }
        val a = clip(1)
        val b = clip(2)
        val photo = File.createTempFile("viewer-autoplay-still-", ".png", context.cacheDir).also { files += it }
        Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
            try {
                bitmap.eraseColor(Color.CYAN)
                photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
        }
        items = listOf(
            MediaRecord(1652L, Uri.fromFile(a).toString(), "Invented clip A",
                "DCIM/ATLAS-SYNTHETIC/", a.length(), 0L, true),
            MediaRecord(1653L, Uri.fromFile(b).toString(), "Invented clip B",
                "DCIM/ATLAS-SYNTHETIC/", b.length(), 1L, true),
            MediaRecord(1654L, Uri.fromFile(photo).toString(), "Invented cyan still",
                "DCIM/ATLAS-SYNTHETIC/", photo.length(), 2L, false)
        )
    }

    @After fun deleteMedia() { files.forEach { it.delete() } }

    private fun awaitVideo(name: String) = compose.awaitThat("$name page with its player", timeoutMs = 30_000L) {
        compose.exists(hasContentDescription("Video viewer: $name")) &&
            compose.exists(hasTestTag("atlas-viewer-video-player")) && compose.exists(playPause)
    }

    /** The capture shows the live clip: Media3 knows its 4 s duration once it has prepared. */
    private fun awaitFirstFrameShown() = compose.awaitThat("clip prepared (duration 0:04)", timeoutMs = 10_000L) {
        compose.exists(androidx.compose.ui.test.hasText("/ 0:04", substring = true))
    }

    /** Stays paused for [ms]: nothing restarts it by itself. */
    private fun staysPaused(why: String, ms: Long = 2_000L) {
        compose.awaitThat("paused: $why") { paused() }
        // Waiting for "playing" must time out: a start within [ms] is the failure.
        val started = try {
            compose.waitUntil(ms) { playing() }
            true
        } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
            false
        }
        check(!started) { "video started by itself: $why" }
    }

    private fun swipe(left: Boolean) {
        compose.onNodeWithTag("atlas-main-pager").performTouchInput { if (left) swipeLeft() else swipeRight() }
        compose.waitForIdle()
    }

    @Test fun videosStartWhenTheirPageSettlesAndManualPauseHolds() {
        val enabled = mutableStateOf(true)
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    GalleryViewer(items, items[0].uri, videoAutoplay = { enabled.value }, onBack = {})
                }
            }
        }
        // 1. Opening a video starts it once the first frame is shown.
        awaitVideo("Invented clip A")
        compose.awaitThat("A plays without a tap", timeoutMs = 10_000L) { playing() }
        awaitFirstFrameShown()
        saveUiEvidence("viewer-video-autoplay-1652-open-playing.png")

        // Manual Pause holds through a chrome toggle (recomposition).
        compose.tap(playPause)
        staysPaused("after manual Pause")
        // The surface's semantics action is the plain chrome toggle (a finger tap
        // first folds an open seeker, #961 rev 4): hide, then show the controls.
        val surface = hasTestTag("atlas-video-surface") and hasContentDescription("Video viewer: Invented clip A")
        repeat(2) {
            compose.onNode(surface).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        compose.awaitThat("controls back after hide + show") { compose.exists(playPause) }
        staysPaused("after hiding and showing the controls")

        // Background and return: not a new activation.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.awaitWindowSettled()
        awaitVideo("Invented clip A")
        staysPaused("after returning from the background")

        // 2. Swiping to the next video starts it when the page settles.
        swipe(left = true)
        awaitVideo("Invented clip B")
        compose.awaitThat("B plays after the swipe", timeoutMs = 10_000L) { playing() }
        awaitFirstFrameShown()
        saveUiEvidence("viewer-video-autoplay-1652-swiped-playing.png")

        // 3. Back to A: a new activation, so A starts again.
        swipe(left = false)
        awaitVideo("Invented clip A")
        compose.awaitThat("A plays again after returning to it", timeoutMs = 10_000L) { playing() }

        // 4. Switch OFF: the next activation keeps tap-to-play; manual Play still works.
        compose.runOnIdle { enabled.value = false }
        swipe(left = true)
        awaitVideo("Invented clip B")
        staysPaused("switch OFF")
        saveUiEvidence("viewer-video-autoplay-1652-off-paused.png")
        compose.tap(playPause)
        compose.awaitThat("manual Play still works with the switch OFF") { playing() }
    }

    /**
     * Codex P2 on #2013: hosts without a ROT-1 holder (external and Details-layer
     * viewers) rebuild GalleryViewer on rotation. Its saved state must keep a
     * manual Pause: the restored entry page is not a new activation.
     */
    @Test fun aRestoredViewerKeepsAManualPause() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            AtlasGalleryTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    GalleryViewer(items, items[0].uri, access = ViewerAccess.EXTERNAL,
                        videoAutoplay = { true }, onBack = {})
                }
            }
        }
        awaitVideo("Invented clip A")
        compose.awaitThat("A plays without a tap", timeoutMs = 10_000L) { playing() }
        compose.tap(playPause)
        staysPaused("before the recreation", ms = 500L)
        restoration.emulateSavedInstanceStateRestore()
        awaitVideo("Invented clip A")
        staysPaused("after a saved-state restore")
        // A later swipe is a new activation again.
        swipe(left = true)
        awaitVideo("Invented clip B")
        compose.awaitThat("B plays after the swipe", timeoutMs = 10_000L) { playing() }
    }

    @Test fun lockScreenCameraReviewNeverStartsAVideo() {
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    GalleryViewer(items, items[0].uri, access = ViewerAccess.SECURE,
                        videoAutoplay = { true }, onBack = {})
                }
            }
        }
        awaitVideo("Invented clip A")
        staysPaused("lock-screen camera review", ms = 3_000L)
    }

    @Test fun aViewerWithoutTheSwitchKeepsTapToPlay() {
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                Box(Modifier.fillMaxSize()) { GalleryViewer(items, items[0].uri, onBack = {}) }
            }
        }
        awaitVideo("Invented clip A")
        staysPaused("no videoAutoplay host")
    }
}
