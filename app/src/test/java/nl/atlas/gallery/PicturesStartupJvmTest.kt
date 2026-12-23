package nl.atlas.gallery

import android.content.Context
import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.featuregrid.SQUARE_GRID_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * #1439: Pictures opens in real-shape day rows, or on the zoom stop chosen last, in the real
 * MainActivity. An album keeps its own squares, and neither changes the other's stop.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesStartupJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The method name says what an earlier session left behind: `…saved<STOP>` or `…legacy<columns>`. */
    private val saved = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val name = description.methodName
                prefs.edit().clear().apply {
                    Regex("saved([A-Z]+)").find(name)?.let { putString(KEY, it.groupValues[1]) }
                    Regex("legacy(\\d+)").find(name)?.let { putInt("photos", it.groupValues[1].toInt()) }
                }.commit()
                if ("Dark" in name) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in name) RuntimeEnvironment.setFontScale(2f)
                base.evaluate()
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(saved).around(FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_1439_${step + 1}.png", "Pictures/$FOLDER/", 1_790_000_000_000L - step * 7_200_000L,
            COLORS[step % COLORS.size])
    })).around(compose)

    private val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)

    @Test fun firstStartShowsDayRowsUnderTheHeader() = firstStart("light")
    @Test fun firstStartDark() = firstStart("dark")
    @Test fun firstStartLargeText() = firstStart("font200")

    private fun firstStart(name: String) {
        waitFor("the day rows") { tiles().size >= 8 }
        assertEquals("the stop is now Pictures' own", "MEDIUM", prefs.getString(KEY, null))
        assertTrue("no squares", !exists(hasTestTag(SQUARES)))
        assertTrue("a day heading", exists(hasTestTag("atlas-day-heading")))
        val header = bounds(HEADER)
        val heading = compose.onAllNodes(hasTestTag("atlas-day-heading")).onFirst().fetchSemanticsNode().boundsInRoot
        assertTrue("the first heading $heading starts under the header $header", heading.top >= header.bottom - 1f)
        val first = compose.onNodeWithTag(tiles().first(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("the 4:3 photo is not cropped", 4f / 3f, first.width / first.height, .05f)
        screenshot("pictures-startup-$name")
    }

    @Test fun oldThreeColumnsBecomeLargeRows_legacy3() {
        waitFor("the large rows") { tiles().size >= 2 && stateDescribed("Large rows, real shape") }
        assertEquals("LARGE", prefs.getString(KEY, null))
        assertEquals("the old value stays for albums", 3, prefs.getInt("photos", -1))
    }

    @Test fun theChosenSquaresComeBack_savedMONTH() {
        waitFor("the month squares") { stateDescribed("12 columns") }
        assertTrue("no rows", !exists(hasTestTag(ROWS)))
    }

    /** The action a rescan once silently switched off (the rows kept the old scan's number). */
    @Test fun rowsStillStepToSquaresAfterAnUnchangedRescan() {
        waitFor("the day rows") { tiles().size >= 8 }
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        waitFor("the first scan") { !vm.busy.value && !vm.publishedInventory.value.fromCache }
        val before = vm.publishedInventory.value.epoch
        compose.runOnUiThread { vm.refresh() }
        waitFor("the second scan") { vm.publishedInventory.value.epoch > before && !vm.busy.value }
        waitFor("the rows again") { tiles().size >= 8 }
        val action = compose.onNodeWithTag(ROWS).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == SQUARE_GRID_ACTION }
        compose.runOnUiThread { assertTrue("the action is accepted", action.action()) }
        waitFor("the 7-column squares") { stateDescribed("7 columns") }
        assertEquals("SMALL", prefs.getString(KEY, null))
    }

    @Test fun theViewSheetSavesTheStopAndAnAlbumKeepsItsOwn() {
        waitFor("the day rows") { tiles().size >= 8 }
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag("atlas-view-small")) }
        compose.onNodeWithTag("atlas-view-small").performClick()
        waitFor("the 7-column squares") { stateDescribed("7 columns") }
        assertEquals("SMALL", prefs.getString(KEY, null))

        openFolder()
        waitFor("the folder in its own squares") { stateDescribed("4 columns") }
        assertEquals("the folder does not touch Pictures' stop", "SMALL", prefs.getString(KEY, null))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures as it was left") { stateDescribed("7 columns") && !exists(hasTestTag("atlas-header-back")) }
    }

    @Test fun scrollingHidesTheHeaderWithoutMovingThePhotos() {
        waitFor("the day rows") { tiles().size >= 8 }
        val height = bounds(HEADER).height
        drag(-height * .5f)
        val tag = tiles()[4]
        val before = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        drag(-height * 1.5f)
        val after = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        // The drag moves the photos by the drag only (touch slop aside); folding the header adds nothing.
        assertEquals("photo $tag", before - height * 1.5f, after, 30f)
        screenshot("pictures-startup-scrolled")
    }

    private fun openFolder() {
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val category = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        compose.onNode(category).performClick()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        waitFor("the folder's card") { exists(card) }
        compose.onNode(card).performClick()
        waitFor("the open folder") { exists(hasTestTag("atlas-header-back")) }
    }

    /**
     * The grid's frame counter re-arms itself on every vsync while the grid scrolls. Robolectric's
     * Choreographer answers at once, so "idle" would never come: here a vsync waits for the clock.
     */
    private fun drag(byPx: Float) {
        ShadowChoreographer.setPaused(true)
        try {
            compose.onNodeWithTag(ROWS).performTouchInput {
                val from = center.copy(y = height * .75f)
                swipe(from, from.copy(y = from.y + byPx), 1_000L)
            }
            repeat(40) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                frames(1)
            }
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun screenshot(name: String) {
        frames(60)
        compose.onAllNodes(isRoot()).onFirst().captureRoboImage(JVM_SCREENSHOT_DIR.resolve("$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${tiles()}; " +
                "states ${compose.onAllNodes(STATED).fetchSemanticsNodes().map { it.config[SemanticsProperties.StateDescription] }}")
            frames(5)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun stateDescribed(text: String) = exists(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private companion object {
        const val KEY = "photos.zoom.v1"
        const val PICTURES = 60
        const val FOLDER = "ATLAS-Start-1439"
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        const val HEADER = "atlas-scrolling-header"
        val COLORS = intArrayOf(0xFF2F7F86.toInt(), 0xFFB5653A.toInt(), 0xFF6A8F3C.toInt(), 0xFF7A5C9E.toInt(),
            0xFFC9A23B.toInt())
        val STATED = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                .let { it.startsWith("atlas-timeline-media-") || it.startsWith("atlas-ratio-media-") }
        }
    }
}
