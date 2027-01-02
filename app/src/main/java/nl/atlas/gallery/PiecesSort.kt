package nl.atlas.gallery

import java.util.Arrays
import java.util.concurrent.RecursiveAction

/** Shorter lists are sorted by the thread that asks. */
private const val SHORTEST_PIECE = 8_192

/**
 * #603: sorts [items] in place, in pieces on all cores. Equal items keep their order, as with
 * [java.util.Arrays.sort]. What a comparison throws (a sort nobody waits for any more) is thrown
 * here. That is why it is not [java.util.Arrays.parallelSort]: when one of that one's helper
 * threads meets an exception, whoever asked for the sort waits for ever.
 */
internal fun <T> sortInPieces(items: Array<T>, order: Comparator<in T>) {
    if (items.size <= SHORTEST_PIECE) Arrays.sort(items, order)
    else SortPieces(items, items.copyOf(), 0, items.size,
        maxOf(SHORTEST_PIECE, items.size / (2 * Runtime.getRuntime().availableProcessors())), order).invoke()
}

private class SortPieces<T>(
    private val items: Array<T>, private val copy: Array<T>, private val from: Int, private val to: Int,
    private val piece: Int, private val order: Comparator<in T>
) : RecursiveAction() {
    override fun compute() {
        if (to - from <= piece) return Arrays.sort(items, from, to, order)
        val middle = (from + to) ushr 1
        invokeAll(SortPieces(items, copy, from, middle, piece, order), SortPieces(items, copy, middle, to, piece, order))
        if (order.compare(items[middle - 1], items[middle]) <= 0) return
        System.arraycopy(items, from, copy, from, to - from)
        invokeAll(JoinPieces(items, copy, from, middle, to, true, order), JoinPieces(items, copy, from, middle, to, false, order))
    }
}

/** Joins two sorted pieces of [copy]: one thread fills [items] from the [front] to half way, another from the back. */
private class JoinPieces<T>(
    private val items: Array<T>, private val copy: Array<T>, private val from: Int, private val middle: Int,
    private val to: Int, private val front: Boolean, private val order: Comparator<in T>
) : RecursiveAction() {
    override fun compute() {
        val half = (from + to) ushr 1
        if (front) {
            var left = from
            var right = middle
            for (at in from until half) items[at] =
                if (right >= to || left < middle && order.compare(copy[left], copy[right]) <= 0) copy[left++]
                else copy[right++]
        } else {
            var left = middle - 1
            var right = to - 1
            for (at in to - 1 downTo half) items[at] =
                if (left < from || right >= middle && order.compare(copy[left], copy[right]) <= 0) copy[right--]
                else copy[left--]
        }
    }
}
