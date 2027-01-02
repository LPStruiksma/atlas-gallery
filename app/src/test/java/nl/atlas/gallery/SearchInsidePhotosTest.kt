package nl.atlas.gallery

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.testkit.FakePeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FIND-2 (#181): when a search inside a screen reads that screen's photos again, and what it shows until then. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class SearchInsidePhotosTest {
    private val compose = createComposeRule()
    private val people = FakePeople()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(people).around(compose)

    private val nobody = ScopedNamedPeople(emptyList(), { null })
    private val photos = (1L..5L).map {
        MediaRecord(it, "content://media/external/images/media/$it", "p$it.jpg", "Pictures/", 42L,
            1_700_000_000_000L - it * 1_000L, false)
    }
    private val noPeople = emptyList<PersonEntry>()

    private fun sources(library: List<MediaRecord>? = photos, roster: String? = "1") =
        SearchInsideSources(library, library, noPeople, nobody, roster, "g", people.host, null)

    /** What the app has now; People exists only once the test runs. */
    private val given by lazy { mutableStateOf(sources()) }
    private var from: SearchInsideSources
        get() = given.value
        set(value) { given.value = value }
    /** The version of People that may be answered for now; a reading of a newer one waits. */
    private val answered = MutableStateFlow(1)
    private val readings = AtomicInteger()
    private var answers = mapOf(1 to photos.take(3), 2 to photos.take(2))

    private fun hers(atFirst: List<MediaRecord>? = null) = SearchInside(SearchInsidePlace("Ada’s photos", "Page order"),
        atFirst = atFirst, again = { asked ->
            readings.incrementAndGet()
            val version = checkNotNull(asked.roster).toInt()
            answered.first { it >= version }
            answers[version]
        })

    private lateinit var now: SearchInsideNow
    /** Everything the page has shown: the number of its photos, or -1 while it was reading. */
    private val seen = ArrayList<Int>()

    private fun show(inside: SearchInside) = compose.setContent {
        val here = rememberSearchInsidePhotos(inside, from, "route", null)
        SideEffect {
            now = here
            val count = (here.photos as? SearchInsidePhotos.Here)?.items?.size ?: -1
            if (seen.lastOrNull() != count) seen += count
        }
    }

    private fun waitFor(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!reached()) {
            assertTrue("not reached: $what; seen $seen", System.nanoTime() < until)
            compose.waitForIdle()
            Thread.sleep(2)
        }
    }

    private fun settle() = repeat(20) {
        compose.waitForIdle()
        Thread.sleep(2)
    }

    private fun items() = (now.photos as SearchInsidePhotos.Here).items

    @Test fun aPhotoThatLeavesAPersonLeavesTheListAndTheOldOneStaysUntilTheNewIsReady() {
        show(hers())
        waitFor("her photos") { now.current }
        assertEquals(photos.take(3), items())
        from = sources(roster = "2")
        waitFor("read again, though the library and the names are the same") { readings.get() == 2 }
        settle()
        assertEquals("the old list stays", photos.take(3), items())
        answered.value = 2
        waitFor("without the photo") { items().size == 2 }
        assertEquals("never an empty or a reading page in between", listOf(-1, 3, 2), seen)
    }

    /** People follows a new library some time after the page: until then its list is only something to look at. */
    @Test fun whatThePageShowedIsNotTheAnswerForTheLibraryOfNow() {
        answered.value = 0
        show(hers(atFirst = photos.take(2)))
        waitFor("the page's own photos") { now.photos is SearchInsidePhotos.Here }
        settle()
        assertEquals(photos.take(2), items())
        assertFalse("no search starts on them", now.current)
        answered.value = 1
        waitFor("People's answer") { now.current }
        assertEquals(photos.take(3), items())

        from = sources(library = null)
        compose.waitForIdle()
        assertFalse("another library is on its way", now.current)
        assertEquals("the photos stay on screen", photos.take(3), items())
        from = sources(library = photos.toList(), roster = "2")
        answered.value = 2
        waitFor("those of the new library") { now.current }
        assertEquals(photos.take(2), items())
        assertEquals(listOf(-1, 2, 3, 2), seen)
    }

    @Test fun aScanThatKeepsChangingPeopleDoesNotStarveTheReading() {
        answers = (1..9).associateWith { photos.take(3) }
        answered.value = 0
        show(hers())
        waitFor("the first reading") { readings.get() == 1 }
        for (version in 2..9) {
            from = sources(roster = "$version")
            settle()
        }
        assertEquals("the running one is not started again", 1, readings.get())
        answered.value = 1
        waitFor("its answer") { now.current }
        val first = now.photos
        answered.value = 9
        waitFor("one more, for the last version") { readings.get() == 2 }
        settle()
        assertEquals(2, readings.get())
        assertSame("the same photos are the same object, so results stay", first, now.photos)
    }

    @Test fun aRotationShowsThePhotosAtOnce() {
        val inside = hers()
        inside.known = SearchInsidePhotos.Here(photos.take(3), photos.take(3))
        from = sources(library = null)
        show(inside)
        settle()
        assertEquals("never a reading or an empty page", listOf(3), seen)
        assertFalse(now.current)
        from = sources()
        waitFor("read again") { now.current }
        assertSame(inside.known, now.photos)
        assertEquals(listOf(3), seen)
    }

    /** A list that counts how many of its items somebody looks at. */
    private class Counted(private val of: List<MediaRecord>, val reads: AtomicInteger) : AbstractList<MediaRecord>() {
        override val size get() = of.size
        override fun get(index: Int): MediaRecord {
            reads.incrementAndGet()
            return of[index]
        }
    }

    /** The viewer keeps its own shorter list after a photo is deleted; the boxes over it cost one look. */
    @Test fun faceBoxesLookThroughAShorterListOnceAndNotOnEveryFrame() {
        val box = IndexedFaceBox(0.1f, 0.1f, 0.5f, 0.5f)
        val many = (1L..2_000L).map { photos[0].copy(id = it, uri = "content://media/external/images/media/$it") }
        val results = FaceSearchState.Results("e", many.map {
            FaceSearchHit(it, FaceMatchTier.SAME_PERSON, 0.9f, if (it.id == 7L) emptyList() else listOf(box))
        }, null, null, false)
        val reads = AtomicInteger()
        var items by mutableStateOf<List<MediaRecord>>(Counted(many.drop(1), reads))
        var frame by mutableStateOf(0)
        lateinit var boxes: Map<String, List<IndexedFaceBox>>
        compose.setContent {
            frame
            boxes = rememberFaceHighlights(results, items, emptyList())
        }
        repeat(10) {
            frame++
            compose.waitForIdle()
        }
        assertSame("also with a result that has no box to draw", results.boxesByUri, boxes)
        assertEquals("each item once, in ten frames", many.size - 1, reads.get())
        items = photos + many.last().copy(uri = "content://media/external/images/media/99999")
        compose.waitForIdle()
        assertEquals("no boxes over another list", emptyMap<String, List<IndexedFaceBox>>(), boxes)
    }
}
