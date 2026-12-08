package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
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
 * FLOW-EV (#1593). Read-only motion samples of the *running* Atlas
 * Activity, using deleted-after-test synthetic MediaStore pictures. Each
 * contact sheet has six full-resolution 1080x2340 screenshots at 0/40/80/120/160/240 ms.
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

    @Test fun contactSheets() = withAnimatorScale("1") {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        // Navigation operates on the real Activity, not a component mock.
        // Every sample resets its entry state before the next named journey.
        // Prepare real-Activity navigation with auto advance enabled; freeze
        // only for the user gesture that the sheet is intended to show.
        journey("grid-viewer", prepare = {
            goPictures()
            compose.waitForNode(mediaTile())
        }) {
            compose.onAllNodes(mediaTile())[0].performClick()
        }
        journey("viewer-swipe", prepare = {
            openFirstPhoto()
        }) {
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                swipeLeft(durationMillis = 160L)
            }
        }
        journey("viewer-details", prepare = {
            openFirstPhoto()
        }) {
            compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        }
        journey("album-back", prepare = {
            compose.openAlbumsSection()
            val album = hasTestTag("atlas-album-card") and
                hasText("ATLAS-Motion-Tour-1593", substring = true)
            compose.waitForNode(album)
            compose.onNode(album).performClick()
        }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        journey("pictures-collections") {
            compose.onNodeWithTag("atlas-nav-albums").performClick()
        }
        journey("open-search") {
            compose.onNodeWithTag("atlas-nav-search").performClick()
        }
        journey("selection", prepare = {
            goPictures()
            compose.waitForNode(mediaTile())
        }) {
            compose.onNode(mediaTile()).performTouchInput { longClick() }
        }
        journey("open-sort", prepare = {
            goPictures()
        }) {
            compose.onNodeWithTag("atlas-photos-sort").performClick()
        }
        journey("settings-back", prepare = {
            goPictures()
            compose.onNodeWithTag("atlas-header-more").performClick()
            compose.waitForNode(hasTestTag("atlas-library-status"))
            compose.onNodeWithTag("atlas-library-status").performClick()
            compose.waitForNode(hasTestTag("atlas-settings-screen"))
        }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        // The video seek is captured by the same real-Activity journey once a
        // synthetic MediaStore video fixture is available; until then this
        // evidence unit remains draft rather than publishing a false frame.
        journey("story-start", prepare = {
            compose.openAlbumsSection()
            compose.onNodeWithTag("atlas-header-more").performClick()
            compose.waitForNode(hasTestTag("atlas-albums-menu-stories"))
            compose.onNodeWithTag("atlas-albums-menu-stories").performClick()
            compose.waitForNode(hasTestTag("atlas-stories-grid"))
        }) {
            compose.onNodeWithTag("atlas-story-on_this_day").performClick()
        }
    }

    private fun journey(name: String, prepare: () -> Unit = {}, trigger: () -> Unit) {
        resetToPictures()
        val frames = mutableListOf<Bitmap>()
        try {
            // Complete navigation and layout before time-zero. A trigger is
            // deliberately isolated from setup so its transition is sampled.
            prepare()
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            // Compose's test interactions may synchronize and advance the
            // clock themselves; see the exact-head emulator sheets before
            // treating these offsets as verified motion timing.
            trigger()
            val times = listOf(0L, 40L, 80L, 120L, 160L, 240L)
            var previous = 0L
            for (at in times) {
                val delta = at - previous
                if (delta > 0) compose.mainClock.advanceTimeBy(delta)
                // No waitForIdle(): it can settle the animation and turn the
                // contact sheet into six final-state screenshots.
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
        compose.waitForNode(mediaTile())
        compose.onAllNodes(mediaTile())[0].performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
    }

    private fun goPictures() {
        if (compose.onAllNodes(hasTestTag("atlas-nav-photos"))
            .fetchSemanticsNodes().isEmpty()) systemBack()
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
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

}
