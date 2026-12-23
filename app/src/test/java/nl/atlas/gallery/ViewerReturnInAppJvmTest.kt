package nl.atlas.gallery

import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.yield
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * VIEW-R3 (#2301): the library changes under an open photo and Back comes in the same moment, in
 * the real MainActivity. Pictures must show the photo the user ended on, not the place it had when
 * the first photo was opened.
 *
 * "The same moment" is a handful of steps on the main thread: the new library is there, the screen
 * hears of it, draws it, and its effects run. A finger cannot aim at one of them and neither can a
 * device test, so Back is pressed at each of them in turn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ViewerReturnInAppJvmTest {
    private val library = ChangingMediaLibrary(List(PICTURES) { step ->
        ChangingPicture(step + 1L, "IMG_2301_${step + 1}.png", FOLDER, NEWEST - step * 1_000L)
    })
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    /** The reported case: a heart in the viewer, with animations off. */
    @Test fun backInTheMomentAHeartLandsShowsThePhotoWithoutAnimations() {
        animations(0f)
        everyMoment { ended -> library.pictures = library.pictures.map {
            if (it.id == ended) it.copy(favourite = !it.favourite) else it } }
    }

    /** A photo from the camera moves every other photo one place on. */
    @Test fun backInTheMomentAPhotoArrivesShowsThePhotoWithAnimations() {
        animations(1f)
        everyMoment { _ ->
            val number = library.pictures.size + 1L
            library.pictures = listOf(ChangingPicture(number, "IMG_2301_$number.png", FOLDER,
                NEWEST + number * 1_000L)) + library.pictures
        }
    }

    private fun everyMoment(change: (ended: Long) -> Unit) {
        val lost = mutableListOf<String>()
        val silent = mutableListOf<String>()
        for (frame in 0..2) for (turn in (if (frame == 0) -1 else 0)..3) {
            ShadowLog.clear()
            val (ended, shown) = journey(frame, turn, change)
            val returns = ShadowLog.getLogsForTag("ATLAS_RETURN").orEmpty().map { it.msg }
            if (ended !in shown) lost += "frame $frame turn $turn: photo $ended, on screen $shown, $returns"
            else if (returns.none { "outcome=scrolled" in it || "outcome=on_screen" in it })
                silent += "frame $frame turn $turn: $returns"
        }
        assertEquals("Back lost the photo", emptyList<String>(), lost)
        assertEquals("the log says how the return ended", emptyList<String>(), silent)
    }

    /**
     * Opens the first photo, scrubs past the first screen, publishes the changed library and presses
     * Back [frame] frames and [turn] main-thread turns later (-1: before the screen has heard of it).
     * Returns the photo the user ended on and the photos on screen afterwards.
     */
    private fun journey(frame: Int, turn: Int, change: (Long) -> Unit): Pair<Long, List<Long>> {
        waitFor("Pictures") { !exists("atlas-viewer") && exists(GRID) }
        compose.onNodeWithTag(GRID).fetchSemanticsNode().config[SemanticsActions.ScrollToIndex].action!!(0)
        val newest = library.pictures.first().id
        waitFor("the top") { newest in shown() }
        val before = shown()
        compose.onNodeWithTag(TILE_TAG + newest, useUnmergedTree = true).performTouchInput { click() }
        waitFor("the photo") { exists("atlas-photo-counter") }
        repeat(12) {
            if (focused() in before) {
                compose.onNodeWithTag("atlas-filmstrip").performTouchInput {
                    swipeLeft(startX = width * .82f, endX = width * .22f, durationMillis = 220)
                }
                compose.waitForIdle()
            }
        }
        val ended = focused()
        assertTrue("scrubbed past the first screen: $ended in $before", ended !in before)

        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val epoch = vm.publishedInventory.value.epoch
        val back = { compose.activity.onBackPressedDispatcher.onBackPressed() }
        var pressed = false
        val watch = CoroutineScope(Dispatchers.Main.immediate + Job())
        watch.launch {
            vm.publishedInventory.first { it.epoch > epoch }
            if (turn < 0) back().also { pressed = true }
            else CoroutineScope(StandardTestDispatcher(compose.mainClock.scheduler)).launch {
                delay(FRAME_MS * frame)
                repeat(turn) { yield() }
                back(); pressed = true
            }
        }
        change(ended)
        compose.runOnUiThread { vm.refresh() }
        val until = System.nanoTime() + 30_000_000_000L
        while (vm.publishedInventory.value.epoch == epoch) {
            check(System.nanoTime() < until) { "the changed library was not published" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        waitFor("Pictures after Back") { pressed && !exists("atlas-viewer") && shown().isNotEmpty() }
        watch.cancel()
        frames(60)
        return ended to shown()
    }

    /** The sharp photo's own row id, from its place in the list the viewer pages through. */
    private fun focused(): Long = library.pictures[compose.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString("") { it.text }.substringBefore(" of ").toInt() - 1].id

    private fun animations(scale: Float) = compose.activity.contentResolver.let { resolver ->
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        Settings.Global.putFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, scale)
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Row ids of the photos on screen, not only composed. */
    private fun shown(): List<Long> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0f && it.boundsInRoot.width > 0f }
        .map { it.config[SemanticsProperties.TestTag].removePrefix(TILE_TAG).toLong() }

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
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${shown()}")
            frames(5)
        }
    }

    private companion object {
        const val PICTURES = 80
        const val FOLDER = "Pictures/ATLAS-Return-2301/"
        const val NEWEST = 1_790_000_000_000L
        const val FRAME_MS = 16L
        const val GRID = "atlas-timeline-grid"
        const val TILE_TAG = "atlas-timeline-media-"
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(TILE_TAG)
        }
    }
}
