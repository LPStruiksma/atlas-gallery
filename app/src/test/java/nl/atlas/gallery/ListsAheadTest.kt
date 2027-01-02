package nl.atlas.gallery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurecollections.CollectionsSnapshot
import nl.atlas.gallery.featurecollections.LedgerCounts
import nl.atlas.gallery.featurecollections.heldFor
import nl.atlas.gallery.featurepersistence.HiddenMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #2312: the lists on screen are made again from the next library, each from the one it works on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListsAheadTest {
    private val now = library(1L..4L)
    private val next = library(1L..6L)
    private var nanos = 1L
    private val lists = ListsAhead(Dispatchers.Default) { nanos }
    /** What every list on screen works on: the library itself, nothing hidden. */
    private val page = ListAhead().also { it.keep(now) { ListsAhead.Outcome(nextLibrary) }; lists.enter(it) }

    private fun library(ids: LongRange) = ids.map { id ->
        MediaRecord(id = id, uri = "content://media/$id", name = "$id.jpg", relativePath = "DCIM/Camera/",
            sizeBytes = id, takenAtMillis = id * 1_000L, isVideo = false)
    }

    private fun List<*>.ids() = map { (it as MediaRecord).id }

    /** A step that made [made] from [from], and makes it again with [how]. */
    private fun step(from: List<MediaRecord>, made: List<MediaRecord>?,
        how: (List<MediaRecord>) -> List<MediaRecord>) = ListAhead().also { step ->
        step.keep(made) { nextOf(from)?.let { ListsAhead.Outcome(how(it)) } }
        lists.enter(step)
    }

    @Test fun aStepWorksOnWhatTheStepBeforeItMadeInAnyOrderOfArrival() = runBlocking {
        val sorted = now.reversed()
        val even = step(from = sorted, made = null) { list -> list.filter { it.id % 2 == 0L } }
        val order = step(from = now, made = sorted) { it.reversed() }
        lists.prepare(now, next)
        assertEquals(listOf(6L, 5L, 4L, 3L, 2L, 1L), (order.ready() as List<*>).ids())
        assertEquals(listOf(6L, 4L, 2L), (even.ready() as List<*>).ids())
    }

    @Test fun aStepOnAListNobodyFollowsIsLeftToTheScreen() = runBlocking {
        val other = step(from = library(1L..2L), made = null) { it }
        val behind = step(from = now, made = null) { it }
        lists.prepare(now, next)
        assertNull(other.ready())
        assertSame(next, behind.ready())
    }

    @Test fun aSecondChangeBeforeTheNextFrameIsFollowedToo() = runBlocking {
        val order = step(from = now, made = now.reversed()) { it.reversed() }
        val third = library(1L..7L)
        lists.prepare(now, next)
        lists.prepare(next, third)
        assertSame(third, page.ready())
        assertEquals(listOf(7L, 6L, 5L, 4L, 3L, 2L, 1L), (order.ready() as List<*>).ids())
    }

    @Test fun theSameLibraryAgainLeavesTheScreenAlone() = runBlocking {
        lists.prepare(now, now)
        assertNull(page.ready())
        lists.prepare(now, next)
        lists.prepare(next, next)
        assertSame("still on its way to the screen", next, page.ready())
    }

    @Test fun aLibraryThatGoesOnChangingIsHeldUpForTwoSecondsAtMost() = runBlocking {
        lists.prepare(now, next)
        nanos += 1_900_000_000L
        val third = library(1L..7L)
        lists.prepare(now, third)
        assertSame(third, page.ready())
        nanos += 200_000_000L
        lists.prepare(now, library(1L..8L))
        assertNull("published at once, and nothing older is kept", page.ready())
        nanos += 60_000_000_000L
        lists.prepare(next, third)
        assertSame("another library is on screen since", third, page.ready())
    }

    @Test fun anEmptyPageAndAStepThatLeftAreNotWaitedFor() = runBlocking {
        val step = step(from = now, made = now) { it }
        lists.prepare(emptyList(), next)
        lists.prepare(now, emptyList())
        assertNull(step.ready())
        lists.leave(step)
        lists.prepare(now, next)
        assertNull(step.ready())
    }

    @Test fun aListIsLetGoOnceTheScreenShowsAnother() = runBlocking {
        val step = step(from = now, made = now) { it.reversed() }
        lists.prepare(now, next)
        val ready = step.ready()
        step.keep(now, null)
        assertSame("the screen has not come to it yet", ready, step.ready())
        step.keep(ready, null)
        assertSame(ready, step.ready())
        step.keep(emptyList<MediaRecord>(), null)
        assertNull("access taken back", step.ready())
    }

    @Test fun aFailureLeavesEveryStepAsItWas() = runBlocking {
        val good = step(from = now, made = now) { it }
        step(from = now, made = null) { error("broken row") }
        lists.prepare(now, next)
        assertNull("half of the lists would be shown with the other half missing", good.ready())
    }

    @Test fun aSupersededLibraryStopsTheWork() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val step = ListAhead().also {
            it.keep(null) { started.complete(Unit); while (true) { checkActive(); Thread.sleep(1) }; null }
            lists.enter(it)
        }
        val work = async { lists.prepare(now, next) }
        started.await()
        work.cancel()
        assertTrue(runCatching { work.await() }.exceptionOrNull() is CancellationException)
        assertNull(step.ready())
    }

    @Test fun aPhotoHiddenMeanwhileIsNotTakenFromTheListMadeBefore() = runBlocking {
        val hidden = setOf(HiddenMedia.keyOf(next[5]))
        val step = ListAhead().also {
            it.keep(now, visibleRemake(hidden))
            lists.enter(it)
        }
        lists.prepare(now, next)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), step.visibleOrNull(CatalogSourceKey(next), hidden)?.ids())
        assertNull("another photo is hidden now", step.visibleOrNull(CatalogSourceKey(next), hidden + HiddenMedia.keyOf(next[0])))
        assertNull("another library with the same photos", step.visibleOrNull(CatalogSourceKey(next.toList()), hidden))
    }

    @Test fun albumsOfTheLibraryBeforeHoldOnlyWithinTheSameFullAccess() {
        val full = GalleryMediaGrant(images = true, videos = true, selected = false)
        val picked = GalleryMediaGrant(images = false, videos = false, selected = true)
        fun of(source: Any) = CollectionsSnapshot(source, 1L, emptyList(), emptyMap(), LedgerCounts(0, 0, 0, 0), 0L, 0)
        val before = GalleryPublishedInventory(1L, now, full)
        assertTrue(of(before).heldFor(GalleryPublishedInventory(2L, next, full)))
        assertFalse("less access", of(before).heldFor(GalleryPublishedInventory(2L, next, picked)))
        assertFalse("the picked photos can change without a flag",
            of(GalleryPublishedInventory(1L, now, picked)).heldFor(GalleryPublishedInventory(2L, next, picked)))
        assertFalse("no access", of(before).heldFor(GalleryPublishedInventory(2L, emptyList())))
        assertFalse("not scanned yet", of(before).heldFor(GalleryPublishedInventory(2L, next, full, fromCache = true)))
        assertFalse(null.heldFor(before))
    }

    private fun opened(hidden: Set<String> = emptySet(), sort: MediaSort = MediaSort.default) =
        openingLists(now, hidden, sort, seed = 1L) {}

    @Test fun theFirstListsGoToTheirOwnStepsAndToNoOther() {
        val photos = ListAhead { it.visible }.also(lists::enter)
        val pictures = ListAhead { it.pictures }.also(lists::enter)
        val first = requireNotNull(opened(hidden = setOf(HiddenMedia.keyOf(now[1]))))
        lists.open(first)
        val visible = photos.visibleOrNull(CatalogSourceKey(now), setOf(HiddenMedia.keyOf(now[1])))
        assertEquals(listOf(1L, 3L, 4L), visible?.ids())
        val sorted = pictures.ready() as MediaSortSnapshot
        assertSame("sorted from the very list that is shown", visible, sorted.source)
        assertEquals(listOf(4L, 3L, 1L), sorted.sorted.ids())
        assertNull("a step that did not ask for one", page.ready())
    }

    @Test fun aStepThatComesOnScreenAfterTheFirstListsStillFindsItsOwn() {
        lists.open(requireNotNull(opened()))
        val late = ListAhead { it.pictures }.also(lists::open)
        assertSame(now, (late.ready() as MediaSortSnapshot).source)
    }

    @Test fun theFirstListsAreGoneOnceTheNextLibraryComes() = runBlocking {
        lists.open(requireNotNull(opened()))
        lists.prepare(now, next)
        assertNull(ListAhead { it.pictures }.also(lists::open).ready())
    }

    @Test fun namesTakeLongToOrderSoTheLibraryDoesNotWaitForThem() =
        assertNull(opened(sort = MediaSort(MediaSortKey.FILE_NAME, SortDirection.ASCENDING)))
}
