package nl.atlas.gallery

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.job
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * #1020: every way into a person page or Search starts its timer, because all of
 * them write the same page flags. Each case below repeats the writes of one
 * MainActivity callback, in its order, on the real ViewModel. Invented people.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PageEntryTimerTest {
    private lateinit var vm: GalleryViewModel
    private lateinit var nav: NavFlags
    private val entries get() = vm.pageEntries
    private fun someone(name: String = "Fictional Ann") = NativePersonAlbumRequest(PersonKey("native-$name"), name)

    @Before fun setUp() {
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
        vm = GalleryViewModel(RuntimeEnvironment.getApplication())
        nav = NavFlags(vm)
    }

    /**
     * A new model reads settings on another thread. A test here is over sooner than that, and Robolectric
     * then takes the settings away under it: a later test class in this process had to answer for it (#2654).
     */
    @After fun tearDown() {
        val work = vm.viewModelScope.coroutineContext.job
        work.cancel()
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!work.isCompleted && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        assertTrue("the model still works after ten seconds", work.isCompleted)
    }

    /** One tap's writes, then the stack settles as it does after the frame. */
    private fun event(writes: () -> Unit) { writes(); vm.settleNav() }
    private fun slab(tab: Int) = event {
        vm.resetNav()
        nav.settingsOpen.value = false; nav.tab.value = tab; nav.album.value = null
        nav.personFilter.value = null; nav.nativePersonAlbum.value = null
    }
    /** What the page's first frame does. */
    private fun shown() { entries.personStartNs = null; entries.searchStartNs = null }

    @Test fun everyWayIntoAPersonPageStartsTheTimer() {
        val ways = linkedMapOf<String, () -> Unit>(
            "People home, Hidden people, a Needs splitting row" to { nav.nativePersonAlbum.value = someone() },
            "a Collections row" to { vm.jumpNav(); nav.nativePersonAlbum.value = someone(); nav.tab.value = 2 },
            "face search results" to {
                nav.faceStep.value = null; nav.tab.value = 2; nav.personFilter.value = null
                nav.nativePersonAlbum.value = someone()
            },
            "an imported profile or a Search shortcut" to { nav.personFilter.value = 7L })
        ways.forEach { (way, writes) ->
            slab(0); shown()
            event(writes)
            assertNotNull(way, entries.personStartNs)
            assertNull("$way is not a Search entry", entries.searchStartNs)
        }
    }

    @Test fun everyWayIntoSearchStartsTheTimer() {
        slab(3)
        assertNotNull("the Search tab", entries.searchStartNs)
        val origins = linkedMapOf<String, () -> Unit>(
            "an album" to { nav.tab.value = 0; nav.album.value = "Pictures/Invented/" },
            "Albums home" to { nav.tab.value = 1 },
            "People home" to { nav.tab.value = 2 },
            "a person's page" to { nav.tab.value = 2; nav.nativePersonAlbum.value = someone() },
            "Hidden people" to { nav.tab.value = 2; nav.hiddenPeopleOpen.value = true })
        origins.forEach { (origin, open) ->
            slab(0); event(open); shown()
            // "Whole library" in that page's search field.
            event { vm.jumpNav(); nav.nativePersonAlbum.value = null; nav.hiddenPeopleOpen.value = false; nav.tab.value = 3 }
            assertNotNull(origin, entries.searchStartNs)
            assertNull("$origin: Search is not a person page", entries.personStartNs)
        }
    }

    /** Results and an imported person keep the Search tab, so the tab alone says nothing. */
    @Test fun wholeLibraryOnAPageOpenedFromSearchIsAnEntryAndClosingThatPageIsNot() {
        val pages = linkedMapOf<String, Pair<() -> Unit, () -> Unit>>(
            "search by face" to ({ nav.faceStep.value = FaceSearchStep.Results } to { nav.faceStep.value = null }),
            "Find similar" to ({ nav.similarStep.value = FindSimilarStep.Results } to { nav.similarStep.value = null }),
            "an imported person" to ({ nav.personFilter.value = 7L } to { nav.personFilter.value = null }),
            "Settings" to ({ nav.settingsOpen.value = true } to { nav.settingsOpen.value = false }))
        pages.forEach { (page, writes) ->
            val (open, close) = writes
            slab(3); shown()
            event(open)
            assertNull("$page covers Search", entries.searchStartNs)
            shown()
            event(close)
            assertNull("closing $page only uncovers Search", entries.searchStartNs)
            if (page == "Settings") return@forEach // It has no search field.
            event(open); shown()
            event { vm.jumpNav(); close(); nav.tab.value = 3 }
            assertNotNull("Whole library on $page", entries.searchStartNs)
            shown()
            vm.popNav()
            assertNull("Back to $page", entries.searchStartNs)
            event(close)
        }
    }

    @Test fun wholeLibraryOnAPersonFromTheNeedsSplittingListIsAnEntry() {
        slab(2)
        event { nav.needsSplittingOpen.value = true }
        event { nav.nativePersonAlbum.value = someone() }
        shown()
        // MainActivity leaves the list's flag set: Search does not show it.
        event { vm.jumpNav(); nav.nativePersonAlbum.value = null; nav.tab.value = 3 }
        assertNotNull(entries.searchStartNs)
        assertEquals(true, vm.navView.value.state.showsSearch)
    }

    @Test fun backARenameAndLeavingStartNothing() {
        slab(3); shown()
        event { nav.personFilter.value = 7L }
        shown()
        vm.popNav()
        assertNull("Back to Search is not an entry", entries.searchStartNs)

        slab(2)
        event { nav.nativePersonAlbum.value = someone() }
        shown()
        event { nav.nativePersonAlbum.value = nav.nativePersonAlbum.value!!.copy(name = "Fictional Bea") }
        assertNull("a rename keeps the same opening", entries.personStartNs)
        event { nav.nativePersonAlbum.value = someone("Fictional Cem") }
        assertNotNull("another person is a new one", entries.personStartNs)
        event { nav.nativePersonAlbum.value = null }
        assertNull("left before its first frame", entries.personStartNs)
    }

    @Test fun theSearchTabFromAPersonOpenedInSearchIsAnEntry() {
        slab(3)
        event { nav.personFilter.value = 7L }
        shown()
        slab(3)
        assertNotNull(entries.searchStartNs)
        shown()
        slab(3)
        assertNull("tapping the shown tab opens nothing", entries.searchStartNs)
        assertEquals(3, nav.tab.value)
    }
}
