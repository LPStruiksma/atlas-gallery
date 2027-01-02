package nl.atlas.gallery

import android.os.Looper
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** #2688: which moves count, against a clock and frames of its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MovesInAHoldTest {
    private var clock = 1_000L
    private val waiting = ArrayDeque<() -> Unit>()
    private val moves = MovesInAHold({ clock }, { waiting += it })
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val done = mutableListOf<String>()

    /** What lies open, the last one on top; each Back closes one. */
    private val open = listOf("albums", "folder", "photo").map { name ->
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                isEnabled = false
                done += name
                if (name == "photo") moves.screenChanges()
            }
        }
    }

    @Before fun attach() {
        moves.attach(activity)
        open.forEach(moves.owner.onBackPressedDispatcher::addCallback)
    }

    private fun frame(millis: Long = 16) {
        clock += millis
        val now = waiting.toList()
        waiting.clear()
        now.forEach { it() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun touch(action: Int, at: Long) = MotionEvent.obtain(at, at, action, 5f, 5f, 0).let { event ->
        moves.keeps(event).also { event.recycle() }
    }

    private fun back() = activity.onBackPressedDispatcher.onBackPressed()

    /** The finger came down at [at]; Android took it away 60 ms later. */
    private fun edge(at: Long) { touch(MotionEvent.ACTION_DOWN, at); touch(MotionEvent.ACTION_CANCEL, at + 60) }

    private fun swipe(at: Long): Boolean {
        val kept = touch(MotionEvent.ACTION_DOWN, at)
        assertEquals("a gesture is kept or left out as a whole", kept, touch(MotionEvent.ACTION_MOVE, at + 20))
        assertEquals(kept, touch(MotionEvent.ACTION_UP, at + 60))
        return kept
    }

    @Test fun ofThreeSwipesBackInAHoldOneCounts() {
        val from = clock
        clock += 1_200
        for (at in listOf(100L, 500L, 900L)) { edge(from + at); back() }
        assertEquals(listOf("photo"), done)
        assertEquals(2, moves.leftOut)
    }

    /** All touches come in before the first Back does. */
    @Test fun alsoWhenTheTouchesComeFirst() {
        val from = clock
        clock += 1_200
        for (at in listOf(100L, 500L, 900L)) edge(from + at)
        // Also when a frame comes between the Backs.
        repeat(3) { back(); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals(listOf("photo"), done)
    }

    /** A swipe back that was taken back, or a swipe home, is no Back: the next one counts for itself. */
    @Test fun aTouchThatNoBackCameOfIsForgotten() {
        edge(clock - 60)
        edge(clock)
        clock += 60
        back()
        frame(900)
        repeat(2) { frame() }
        edge(clock); clock += 60; back()
        assertEquals(listOf("photo", "folder"), done)
    }

    /** The first Back was in time; what it does holds the main thread, and the next two are made meanwhile. */
    @Test fun aBackMadeWhileTheOneBeforeItIsStillBusyIsLeftOut() {
        edge(clock - 60)
        back()
        val from = clock
        frame(900)
        edge(from + 300); back()
        edge(from + 860); back()
        assertEquals(listOf("photo"), done)
        frame()
        // Now the page under the photo has been seen.
        clock += 40
        edge(clock); clock += 60; back()
        assertEquals(listOf("photo", "folder"), done)
    }

    @Test fun everyBackCountsOnAScreenThatKeepsUp() {
        repeat(3) {
            edge(clock)
            clock += 60
            back()
            repeat(3) { frame() }
        }
        assertEquals(listOf("photo", "folder", "albums"), done)
        assertEquals(0, moves.leftOut)
    }

    /** A hold long ago says nothing about now. */
    @Test fun aHoldIsOverOnceItsAnswerWasSeen() {
        val from = clock
        clock += 1_200
        edge(from + 100); back()
        repeat(3) { frame() }
        repeat(2) { edge(clock); clock += 60; back(); repeat(3) { frame() } }
        assertEquals(listOf("photo", "folder", "albums"), done)
    }

    /** The button has no touch: of those the ones that waited in the same queue are known. */
    @Test fun ofThreeBackButtonsInOneGoOneCounts() {
        repeat(3) { back() }
        assertEquals(listOf("photo"), done)
        shadowOf(Looper.getMainLooper()).idle()
        back()
        assertEquals(listOf("photo", "folder"), done)
    }

    @Test fun withNothingOpenBackLeavesTheApp() {
        open.forEach { it.isEnabled = false }
        assertFalse(activity.isFinishing)
        back()
        assertTrue(activity.isFinishing)
    }

    /** The last page closes in a hold: the Backs that waited behind it do not leave the app. */
    @Test fun aBackThatWaitedDoesNotLeaveTheApp() {
        open.dropLast(1).forEach { it.isEnabled = false }
        val from = clock
        clock += 1_200
        for (at in listOf(100L, 500L)) { edge(from + at); back() }
        frame()
        edge(from + 900); back()
        assertEquals(listOf("photo"), done)
        assertFalse(activity.isFinishing)
    }

    @Test fun ofThreeSwipesThroughPhotosInAHoldOneCounts() {
        moves.paging(true)
        val from = clock
        clock += 1_200
        assertEquals(listOf(true, false, false), listOf(100L, 500L, 900L).map { swipe(from + it) })
        repeat(3) { frame() }
        assertTrue("the next one sees the photo", swipe(clock))
    }

    @Test fun threeQuickSwipesAreThreePhotos() {
        moves.paging(true)
        assertEquals(listOf(true, true, true), List(3) { swipe(clock - 60).also { frame() } })
    }

    /** Five photos tapped in a hold are five photos selected. */
    @Test fun touchesElsewhereAllCount() {
        val from = clock
        clock += 1_200
        assertEquals(List(5) { true }, List(5) { swipe(from + it * 200) })
    }

    /** The tap on a photo seemed to do nothing, so it was tapped again: that is no tap on the open photo. */
    @Test fun aTouchForTheScreenBeforeIsLeftOut() {
        val from = clock
        clock += 900
        assertTrue(swipe(from + 100))
        moves.screenChanges()
        assertFalse(swipe(from + 600))
        repeat(3) { frame() }
        assertTrue(swipe(clock))
    }
}
