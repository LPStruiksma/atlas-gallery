package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * FLOW-EV (#1593). Eleven read-only motion samples of the *running* Atlas
 * Activity, using deleted-after-test synthetic MediaStore pictures. Each
 * contact sheet has six 1080x2340 screenshots at 0/40/80/120/160/240 ms.
 * We deliberately assert only successful capture, never a preferred pose,
 * easing curve or animation. A cut produces six near-identical panels.
 *
 * No workflow edit or ambient animation setting leak: the CI emulator can
 * keep disable-animations=true, while this test restores animator scale.
 */
@RunWith(AndroidJUnit4::class)
class MotionTourEvidenceTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(12) { if (it % 2 == 0) 120 to 90 else 90 to 120 },
        folderOf = { "ATLAS-Motion-Tour-1593" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun elevenContactSheets() = withAnimatorScale("1") {
        waitFor(hasTestTag("atlas-nav-photos"))
        // Navigation operates on the real Activity, not a component mock.
        // Every sample resets its entry state before the next named journey.
        journey("grid-viewer") {
            openFirstPhoto()
        }
        journey("viewer-swipe") {
            openFirstPhoto()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                swipeLeft(durationMillis = 160L)
            }
        }
        journey("viewer-details") {
            openFirstPhoto()
            compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        }
        journey("album-back") {
            compose.openAlbumsSection()
            val album = hasTestTag("atlas-album-card") and
                hasText("ATLAS-Motion-Tour-1593", substring = true)
            waitFor(album)
            compose.onNode(album).performClick()
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        journey("pictures-collections") {
            compose.onNodeWithTag("atlas-nav-albums").performClick()
        }
        journey("open-search") {
            compose.onNodeWithTag("atlas-nav-search").performClick()
        }
        journey("selection") {
            goPictures()
            val tile = mediaTile()
            compose.onNode(tile).performTouchInput { longClick() }
            waitFor(hasTestTag("atlas-selection-count"))
            systemBack()
        }
        journey("open-sort") {
            goPictures()
            compose.onNodeWithTag("atlas-photos-sort").performClick()
        }
        journey("settings-back") {
            goPictures()
            compose.onNodeWithTag("atlas-header-more").performClick()
            waitFor(hasTestTag("atlas-library-status"))
            compose.onNodeWithTag("atlas-library-status").performClick()
            waitFor(hasTestTag("atlas-settings-screen"))
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        journey("video-seek") {
            // Viewer route is the same one used for photos. A video fixture is
            // needed for a genuine seek: record the requested state without
            // silently relabelling a still photo as video.
            openFirstPhoto()
            check(compose.onAllNodes(hasTestTag("atlas-video-seek"))
                .fetchSemanticsNodes().isNotEmpty()) {
                "Motion tour video-seek: synthetic fixture contains no playable video"
            }
        }
        journey("story-start") {
            compose.openAlbumsSection()
            compose.onNodeWithTag("atlas-header-more").performClick()
            waitFor(hasTestTag("atlas-albums-menu-stories"))
            compose.onNodeWithTag("atlas-albums-menu-stories").performClick()
            waitFor(hasTestTag("atlas-stories-grid"))
            compose.onNodeWithTag("atlas-story-on_this_day").performClick()
        }
    }

    private fun journey(name: String, action: () -> Unit) {
        resetToPictures()
        val frames = mutableListOf<Bitmap>()
        try {
            // The six samples are intentionally taken with the Compose clock
            // frozen between steps. No waitForIdle that would skip to the end.
            compose.mainClock.autoAdvance = false
            action()
            val times = listOf(0L, 40L, 80L, 120L, 160L, 240L)
            var previous = 0L
            for (at in times) {
                val delta = at - previous
                if (delta > 0) compose.mainClock.advanceTimeBy(delta)
                compose.waitForIdle()
                frames += requireNotNull(InstrumentationRegistry.getInstrumentation()
                    .uiAutomation.takeScreenshot()) {
                    "Motion tour $name: screenshot acquisition failed at $at ms"
                }
                previous = at
            }
            publishSheet(name, frames)
            Log.i("ATLAS_MOTION_TOUR", "$name: captured ${frames.size} frames at $times ms")
        } catch (failure: Throwable) {
            Log.e("ATLAS_MOTION_TOUR", "Capture failed for $name", failure)
            throw AssertionError("Motion tour $name capture failed: ${Log.getStackTraceString(failure)}",
                failure)
        } finally {
            compose.mainClock.autoAdvance = true
            frames.forEach { it.recycle() }
        }
    }

    private fun publishSheet(name: String, frames: List<Bitmap>) {
        check(frames.size == 6) { "$name: expected six captured frames, got ${frames.size}" }
        val tileWidth = 360
        val tileHeight = 780
        val bitmap = Bitmap.createBitmap(tileWidth * 3, tileHeight * 2,
            Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            frames.forEachIndexed { index, image ->
                check(image.width == 1080 && image.height == 2340) {
                    "$name frame $index: ${image.width}x${image.height}, expected 1080x2340"
                }
                val x = (index % 3) * tileWidth
                val y = (index / 3) * tileHeight
                canvas.drawBitmap(image, null,
                    android.graphics.Rect(x, y, x + tileWidth, y + tileHeight), paint)
            }
            val bytes = ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    "$name: PNG encoding failed"
                }
                out.toByteArray()
            }
            writeUiEvidenceFile(uiEvidenceDisplayName("motion-tour-$name.png"), bytes)
        } finally {
            bitmap.recycle()
        }
    }

    private fun mediaTile() = SemanticsMatcher("synthetic visible media tile") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
    }

    private fun openFirstPhoto() {
        goPictures()
        waitFor(mediaTile())
        compose.onAllNodes(mediaTile()).onFirst().performClick()
        waitFor(hasTestTag("atlas-photo-counter"))
    }

    private fun goPictures() {
        if (compose.onAllNodes(hasTestTag("atlas-nav-photos"))
            .fetchSemanticsNodes().isEmpty()) systemBack()
        waitFor(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
    }

    private fun resetToPictures() {
        compose.mainClock.autoAdvance = true
        repeat(5) {
            if (compose.onAllNodes(hasTestTag("atlas-nav-photos"))
                .fetchSemanticsNodes().isNotEmpty()) {
                goPictures()
                return
            }
            systemBack()
        }
        error("Cannot return to Pictures for motion tour; ${compose.screenDump("reset")}")
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitForNode(matcher)
}
