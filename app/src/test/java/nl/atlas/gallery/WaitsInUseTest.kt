package nl.atlas.gallery

import android.view.MotionEvent
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.io.File
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import nl.atlas.gallery.featureperf.WaitLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #2689: what the record of normal use counts as waiting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WaitsInUseTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val own = Executors.newSingleThreadExecutor()
    private val log by lazy { WaitLog(File(folder.root, "waits"), "0.63.1", own) { 0L } }
    private var now = 1_000L
    private val frames = ArrayDeque<() -> Unit>()
    private val waits = WaitsInUse({ log }, { now }, frames::addLast, watch = null, startedAt = 0L)

    @After fun tearDown() { own.shutdownNow() }

    /** The screen draws for the next [millis], a frame every 8 ms. */
    private fun draws(millis: Int) = repeat(millis / 8) {
        now += 8
        repeat(frames.size) { frames.removeFirst()() }
    }

    private fun touch(action: Int, x: Float, at: Long = now) {
        val event = MotionEvent.obtain(at, at, action, x, 200f, 0)
        waits.touch(event)
        event.recycle()
    }

    private fun screens() = log.lines().drop(1).associate { (name, said) -> name.substringAfterLast(", ") to said }

    @Test fun aGestureWaitsForTheFingerThatComesAndTheFingerThatGoes() {
        waits.page = "Pictures"
        // Fluent: two frames after the finger.
        touch(MotionEvent.ACTION_DOWN, 10f); draws(80)
        touch(MotionEvent.ACTION_UP, 10f); draws(80)
        assertEquals("1 move, answered after more than 100 ms: 0, 250 ms: 0, 1 s: 0, longest 16 ms", screens()["Pictures"])

        // The finger came down 600 ms before Atlas saw it, and went while the photo moved on.
        waits.over = "a photo"
        val down = now
        now += 600
        touch(MotionEvent.ACTION_DOWN, 900f, at = down)
        draws(40)
        touch(MotionEvent.ACTION_UP, 100f); draws(80)
        assertEquals("1 move, answered after more than 100 ms: 1, 250 ms: 1, 1 s: 0, longest 616 ms", screens()["a photo"])
    }

    @Test fun aFingerThatAndroidTakesAwayIsABackAndNoMove() {
        waits.page = "an album"
        touch(MotionEvent.ACTION_DOWN, 2f); touch(MotionEvent.ACTION_CANCEL, 40f); draws(80)
        waits.back(now - 1_200)
        draws(80)
        waits.leftOut()
        assertEquals(mapOf("Back from an album" to "1 move, answered after more than 100 ms: 1, 250 ms: 1, 1 s: 1, longest 1216 ms"),
            screens())
        assertTrue(log.summary()!!, "1 move made in a hold left out" in log.summary()!!)
    }

    /** The navigation is made in the first composition: no other thread may read it before that is over. */
    @Test fun aWatchThatAsksDuringTheFirstCompositionGetsTheWordsOfBefore() {
        lateinit var open: MutableState<NavPageState>
        var during: String? = null
        compose.setContent {
            open = remember { mutableStateOf(NavPageState()) }
            SaysWhichPage(waits) { open.value }
            thread { during = waits.page }.join()
        }
        compose.waitForIdle()
        assertEquals("a page", during)
        assertEquals("Pictures", waits.page)
        compose.runOnIdle { open.value = NavPageState(tab = 2) }
        compose.waitForIdle()
        assertEquals("People", waits.page)
    }

    @Test fun everyPageHasItsWordAndNoneIsAName() {
        val pages = listOf(NavPageState(), NavPageState(tab = 1), NavPageState(tab = 1, collectionsLandingOpen = true),
            NavPageState(tab = 2), NavPageState(tab = 3), NavPageState(album = "DCIM/Harbour/"), NavPageState(settingsOpen = true),
            NavPageState(tab = 2, personFilter = 7L), NavPageState(tab = 1, storiesOpen = true), NavPageState(tab = 1, cleanUpOpen = true))
        assertEquals(listOf("Pictures", "Albums", "Collections", "People", "Search", "an album", "Settings", "a person",
            "Stories", "Clean up"), pages.map { it.inWords })
    }
}
