package nl.atlas.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.testkit.FakePeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** STORY-2 (#2532): when Stories reads the library for the people in it, and when it stops. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class PeopleStoriesHostTest {
    private val people = FakePeople()
    @get:Rule(order = 0) val setup get() = people
    @get:Rule(order = 1) val compose = createComposeRule()

    /** A large library that counts how far it was read, a little slowly. */
    private class Library(override val size: Int = 400_000) : AbstractList<MediaRecord>() {
        val read = AtomicInteger()
        private val photo = MediaRecord(id = 1, uri = "content://media/external_primary/images/media/1", name = "IMG_1.jpg",
            relativePath = "DCIM/Camera/", sizeBytes = 1_000L, takenAtMillis = 0L, isVideo = false)
        override fun get(index: Int): MediaRecord {
            if (read.incrementAndGet() % 1024 == 0) Thread.sleep(2)
            return photo
        }
    }

    private var open by mutableStateOf(false)
    private var generation by mutableStateOf("1")

    private fun show(library: Library) = YearsStories().let { stories ->
        compose.setContent {
            stories.deck(null, people.host, "grant", library, StoryPlanTokens("grant", "1"),
                PeopleHomeSummary("grant", generation, emptyMap()), navigation(open), overview = true)
        }
        compose.waitForIdle()
    }

    private fun navigation(open: Boolean) = navRootOf(NavPageState(tab = 1, storiesOpen = open))

    /** How far it was read once nothing was read for a second: what was found still has to be put down. */
    private fun Library.stopsAt(): Int {
        var last = -1
        var still = 0
        compose.waitUntil(30_000) {
            Thread.sleep(50)
            if (read.get() == last) still++ else { last = read.get(); still = 0 }
            still == 20
        }
        return last
    }

    @Test fun nothingIsReadWhileStoriesIsClosedAndClosingItStopsTheReading() {
        val library = Library()
        show(library)
        Thread.sleep(200)
        assertEquals("not while Stories is closed", 0, library.read.get())
        open = true
        compose.waitForIdle()
        compose.waitUntil(5_000) { library.read.get() > 10_000 }
        open = false
        compose.waitForIdle()
        assertTrue("stopped on the way", library.stopsAt() < library.size)
    }

    @Test fun itIsReadAgainOnlyWhenPeopleChanged() {
        val library = Library(5_000)
        show(library)
        fun openOnce(): Int {
            open = true
            compose.waitForIdle()
            val read = library.stopsAt()
            open = false
            compose.waitForIdle()
            return read
        }
        val once = openOnce()
        assertTrue("read", once >= library.size)
        assertEquals("nothing changed", once, openOnce())
        generation = "2"
        compose.waitForIdle()
        assertEquals("closed", once, library.stopsAt())
        assertTrue("People changed", openOnce() >= once + library.size)
    }
}
