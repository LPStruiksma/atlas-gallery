package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import java.util.stream.IntStream

/**
 * #2349: the open-addressing tables grouping keeps one entry per face in. A java.util.HashMap spends a 32-byte
 * node, a boxed key and often a boxed value on every face; at 338,624 faces each such map cost about 16 MB and a
 * publication held five of them at once. These cost 6 to 24 bytes per face. Not thread-safe while they are
 * filled; safe to read from any thread once published.
 */
private const val MIN_SLOTS = 16

/** The power of two that keeps [size] entries at most two thirds full. */
internal fun slotsFor(size: Int): Int {
    var slots = MIN_SLOTS
    while (slots / 3 * 2 < size) slots = Math.multiplyExact(slots, 2)
    return slots
}

internal fun spread(hash: Int): Int = hash xor (hash ushr 16)

/**
 * Every face by its observation. The face carries its own key, so an entry is one reference, and the hash of
 * that key: a face is only looked at when it is the one asked for (#2389).
 */
internal class FaceTable private constructor(
    private var slots: Array<FaceEmbedding?>, private var hashes: IntArray, private var count: Int
) : AbstractMap<NativeFaceObservationId, FaceEmbedding>() {
    constructor(expected: Int) : this(arrayOfNulls(slotsFor(expected)), IntArray(slotsFor(expected)), 0)

    override val size: Int get() = count

    /** The slot of [hex], or the free one where it belongs. */
    private fun slotOf(hex: String): Int {
        val mask = slots.size - 1
        val hash = spread(hex.hashCode())
        var i = hash and mask
        while (true) {
            val face = slots[i] ?: return i
            if (hashes[i] == hash && face.observation.localHex == hex) return i
            i = (i + 1) and mask
        }
    }

    override fun get(key: NativeFaceObservationId): FaceEmbedding? = slots[slotOf(key.localHex)]
    override fun containsKey(key: NativeFaceObservationId): Boolean = get(key) != null

    /** Adds [face]; false, and nothing changes, when its observation is already here. */
    fun add(face: FaceEmbedding): Boolean {
        if (slotsFor(count + 1) > slots.size) resize(slotsFor(count + 1))
        val at = slotOf(face.observation.localHex)
        if (slots[at] != null) return false
        slots[at] = face
        hashes[at] = spread(face.observation.localHex.hashCode())
        count++
        return true
    }

    fun remove(key: NativeFaceObservationId) {
        val mask = slots.size - 1
        var hole = slotOf(key.localHex)
        if (slots[hole] == null) return
        count--
        // Close the gap: a later face that had to step past it moves back.
        var i = hole
        while (true) {
            slots[hole] = null
            while (true) {
                i = (i + 1) and mask
                if (slots[i] == null) return
                val home = hashes[i] and mask
                if (((i - home) and mask) >= ((i - hole) and mask)) break
            }
            slots[hole] = slots[i]
            hashes[hole] = hashes[i]
            hole = i
        }
    }

    private fun resize(size: Int) {
        val before = slots
        val hash = hashes
        slots = arrayOfNulls(size)
        hashes = IntArray(size)
        for (at in before.indices) {
            val face = before[at] ?: continue
            var i = hash[at] and (size - 1)
            while (slots[i] != null) i = (i + 1) and (size - 1)
            slots[i] = face
            hashes[i] = hash[at]
        }
    }

    private inner class Faces<T>(private val of: (FaceEmbedding) -> T) : Iterator<T> {
        private var at = -1
        init { step() }
        private fun step() { do at++ while (at < slots.size && slots[at] == null) }
        override fun hasNext(): Boolean = at < slots.size
        override fun next(): T {
            if (!hasNext()) throw NoSuchElementException()
            return of(slots[at]!!).also { step() }
        }
    }

    override val keys: Set<NativeFaceObservationId> = object : AbstractSet<NativeFaceObservationId>() {
        override val size: Int get() = count
        override fun contains(element: NativeFaceObservationId): Boolean = containsKey(element)
        override fun iterator(): Iterator<NativeFaceObservationId> = Faces { it.observation }
    }

    override val values: Collection<FaceEmbedding> = object : AbstractCollection<FaceEmbedding>() {
        override val size: Int get() = count
        override fun iterator(): Iterator<FaceEmbedding> = Faces { it }
    }

    override val entries: Set<Map.Entry<NativeFaceObservationId, FaceEmbedding>> =
        object : AbstractSet<Map.Entry<NativeFaceObservationId, FaceEmbedding>>() {
            override val size: Int get() = count
            override fun iterator(): Iterator<Map.Entry<NativeFaceObservationId, FaceEmbedding>> =
                Faces { java.util.AbstractMap.SimpleImmutableEntry(it.observation, it) }
        }

    /** The observations of the faces that [test] says yes to; it is asked from several threads at once (#2392). */
    fun observations(test: (FaceEmbedding) -> Boolean): List<NativeFaceObservationId> {
        val parts = (slots.size / PART).coerceAtLeast(1)
        val size = slots.size / parts // Both are powers of two.
        val found = arrayOfNulls<List<NativeFaceObservationId>>(parts)
        IntStream.range(0, parts).parallel().forEach { part ->
            val some = ArrayList<NativeFaceObservationId>()
            for (at in part * size until (part + 1) * size) slots[at]?.let { if (test(it)) some += it.observation }
            found[part] = some
        }
        return found.flatMap { it!! }
    }

    companion object {
        /** Slots one thread goes through before it takes more. */
        private const val PART = 8_192

        fun observations(
            faces: Map<NativeFaceObservationId, FaceEmbedding>, test: (FaceEmbedding) -> Boolean
        ): List<NativeFaceObservationId> =
            if (faces is FaceTable) faces.observations(test)
            else faces.values.filter(test).map { it.observation }

        /** A table of its own with the faces of [faces] and room for [more]. */
        fun copyOf(faces: Map<NativeFaceObservationId, FaceEmbedding>, more: Int): FaceTable {
            if (faces is FaceTable && slotsFor(faces.count + more) <= faces.slots.size)
                return FaceTable(faces.slots.copyOf(), faces.hashes.copyOf(), faces.count)
            return FaceTable(faces.size + more).also { for (face in faces.values) it.add(face) }
        }
    }
}

/** A number of zero or more per face; [NONE] for a face without one. */
internal class FaceNumbers(expected: Int = 0) {
    private var keys = arrayOfNulls<String>(slotsFor(expected))
    private var numbers = IntArray(keys.size)
    private var count = 0

    private fun slotOf(hex: String): Int {
        val mask = keys.size - 1
        var i = spread(hex.hashCode()) and mask
        while (true) {
            val key = keys[i] ?: return i
            if (key == hex) return i
            i = (i + 1) and mask
        }
    }

    operator fun get(face: NativeFaceObservationId): Int {
        val at = slotOf(face.localHex)
        return if (keys[at] == null) NONE else numbers[at]
    }

    operator fun contains(face: NativeFaceObservationId): Boolean = get(face) != NONE

    operator fun set(face: NativeFaceObservationId, number: Int) {
        require(number >= 0)
        if (slotsFor(count + 1) > keys.size) {
            val beforeKeys = keys
            val before = numbers
            keys = arrayOfNulls(slotsFor(count + 1))
            numbers = IntArray(keys.size)
            for (i in beforeKeys.indices) beforeKeys[i]?.let { hex ->
                val at = slotOf(hex)
                keys[at] = hex
                numbers[at] = before[i]
            }
        }
        val at = slotOf(face.localHex)
        if (keys[at] == null) { keys[at] = face.localHex; count++ }
        numbers[at] = number
    }

    companion object { const val NONE = -1 }
}

/** The pictures the faces of one group were found in ([FaceEmbedding.frame]); 0, an unknown picture, is never kept. */
internal class FrameKeys(expected: Int) {
    private var slots = LongArray(tight(expected))
    private var count = 0
    internal val capacity: Int get() = slots.size

    /** Most groups are small, so a set starts at two slots, not sixteen. */
    private fun tight(size: Int): Int {
        var n = 2
        while (n - n / 4 <= size) n = Math.multiplyExact(n, 2)
        return n
    }

    private fun slotOf(key: Long): Int {
        val mask = slots.size - 1
        var i = spread((key xor (key ushr 32)).toInt()) and mask
        while (slots[i] != 0L && slots[i] != key) i = (i + 1) and mask
        return i
    }

    operator fun contains(key: Long): Boolean = key != 0L && slots[slotOf(key)] == key

    fun add(key: Long) {
        if (key == 0L) return
        val at = slotOf(key)
        if (slots[at] == key) return
        slots[at] = key
        count++
        if (slots.size >= tight(count)) return
        val before = slots
        slots = LongArray(tight(count))
        for (k in before) if (k != 0L) slots[slotOf(k)] = k
    }

    fun addAll(other: FrameKeys) { for (k in other.slots) add(k) }

    inline fun any(test: (Long) -> Boolean): Boolean = all().any { it != 0L && test(it) }

    @PublishedApi internal fun all(): LongArray = slots
}
