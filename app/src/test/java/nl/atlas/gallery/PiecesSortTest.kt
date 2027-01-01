package nl.atlas.gallery

import java.util.Arrays
import java.util.Random
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #603: a large library is sorted on all cores. Invented numbers only. */
class PiecesSortTest {
    private class Item(val key: Int, val given: Int)
    private val byKey = Comparator<Item> { a, b -> a.key.compareTo(b.key) }

    @Test fun equalItemsKeepTheirOrder() {
        val random = Random(603)
        for (size in listOf(0, 1, 2, 8_192, 8_193, 30_001, 150_000)) for (kinds in listOf(1, 40, 1_000_000)) {
            val given = Array(size) { Item(random.nextInt(kinds), it) }
            val one = given.copyOf().also { Arrays.sort(it, byKey) }
            val all = given.copyOf().also { sortInPieces(it, byKey) }
            assertTrue("$size items of $kinds kinds", one.indices.all { one[it] === all[it] })
            sortInPieces(all, byKey.reversed())
            val back = given.copyOf().also { Arrays.sort(it, byKey.reversed()) }
            // From the other direction equal items stay as they then are: as first given.
            assertTrue("$size items of $kinds kinds, turned", back.indices.all { back[it] === all[it] })
        }
    }

    /** Arrays.parallelSort never returns from about one in three of these. */
    @Test(timeout = 60_000L) fun whatAComparisonThrowsComesOutWhereverItHappens() {
        val random = Random(605)
        val given = Array(40_000) { Item(random.nextInt(), it) }
        repeat(60) { round ->
            val asked = AtomicInteger()
            val last = 1 + random.nextInt(400_000)
            val thrown = runCatching {
                sortInPieces(given.copyOf(), Comparator<Item> { a, b ->
                    if (asked.incrementAndGet() == last) throw CancellationException("no longer wanted")
                    byKey.compare(a, b)
                })
            }.exceptionOrNull()
            assertEquals("round $round at $last of ${asked.get()}", true, thrown is CancellationException)
        }
    }
}
