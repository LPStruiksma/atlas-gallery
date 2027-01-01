package nl.atlas.gallery.featurevisual

import nl.atlas.gallery.featurevisual.store.VisualMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.TreeMap

/** #2608: the order of the scene index, over a store that keeps its queue by digest. */
class VisualQueueTest {
    /** Queued items by key, as the store reads them; the keys are in no order of the library's. */
    private class Store(items: Int, private val isVideo: (Int) -> Boolean) {
        private val placeOf = HashMap<String, Int>()
        val queued = TreeMap<String, Int>()
        var pages = 0

        init {
            val random = Random(7)
            for (place in 0 until items) {
                val key = "%016x-%d".format(random.nextLong(), place)
                placeOf[key] = place
                queued[key] = place
            }
        }

        fun page(after: VisualMedia?): List<VisualMedia> {
            pages++
            val rest = if (after == null) queued else queued.tailMap(after.key, false)
            return rest.keys.take(64).map { VisualMedia(it, "g1") }
        }

        fun place(media: VisualMedia) = placeOf[media.key] ?: -1
        fun done(places: Collection<Int>) { queued.values.removeAll(places.toSet()) }
        fun video(place: Int) = isVideo(place)
    }

    private fun VisualQueue.read(store: Store, canContinue: () -> Boolean = { true }) =
        read(canContinue, store::page, store::place)

    @Test fun waitingVideosNeverShrinkAStep() {
        // One in ten: 64 waiting videos after 640 items, as a whole window used to be.
        val store = Store(4_000) { it % 10 == 3 }
        val queue = VisualQueue()
        val steps = ArrayList<List<Int>>()
        while (true) {
            assertEquals(VisualQueue.Read.READY, queue.read(store))
            val step = queue.next(64, store::video).take(8)
            if (step.isEmpty()) break
            steps += step
            store.done(step)
            queue.remove(step)
        }
        val (videos, photos) = (0 until 4_000).partition(store::video)
        // Eight photos in every step, the newest first; then the videos, one a step.
        assertEquals(photos.chunked(8) + videos.map { listOf(it) }, steps)
        assertEquals("one pass over the queue, and one that found it empty", 4_000 / 64 + 3, store.pages)
    }

    @Test fun whatHeldAStepComesBackAfterAllTheOthers() {
        val store = Store(20) { it == 1 }
        val queue = VisualQueue()
        val order = ArrayList<Int>()
        // Photo 0 is refused for ever; everything else succeeds.
        while (store.queued.size > 1) {
            queue.read(store)
            val first = queue.next(64, store::video).first()
            order += first
            if (first != 0) store.done(listOf(first))
            queue.remove(listOf(first))
        }
        assertEquals("refused once, and then out of the way", listOf(0) + (2 until 20) + 1, order)
        queue.read(store)
        assertEquals("its next turn", listOf(0), queue.next(64, store::video))
    }

    @Test fun aStoppedReadGoesOnWhereItWas() {
        val store = Store(300) { false }
        val queue = VisualQueue()
        var allowed = 2
        assertEquals(VisualQueue.Read.STOPPED, queue.read(store) { allowed-- > 0 })
        assertEquals(2, store.pages)
        assertEquals(VisualQueue.Read.READY, queue.read(store))
        assertEquals("no page twice: five with items and the empty one", 6, store.pages)
        assertEquals((0 until 64).toList(), queue.next(64, store::video))
        assertEquals("nothing is read while something waits", VisualQueue.Read.READY, queue.read(store))
        assertEquals(6, store.pages)
    }

    @Test fun whatTheLibraryDoesNotHaveIsLeftOut() {
        val store = Store(130) { false }
        val queue = VisualQueue()
        assertEquals(VisualQueue.Read.READY, queue.read({ true }, store::page) { -1 })
        assertTrue(queue.next(64, store::video).isEmpty())
        assertEquals(VisualQueue.Read.READY, queue.read(store))
        assertEquals("the next step looks again", 64, queue.next(64, store::video).size)
        assertEquals(VisualQueue.Read.GONE, VisualQueue().read({ true }, { null }, store::place))
    }
}
