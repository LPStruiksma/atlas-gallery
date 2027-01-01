package nl.atlas.gallery.featureplaces

import kotlin.math.roundToInt

/**
 * PERF-MEM-1 (#2580): a place for every photo that was read, mostly "none", in plain number
 * tables: at most 36 bytes per photo in a large library. As objects in a map they took about 105.
 *
 * A table with free slots between the filled ones; a photo sits in the first free slot at or after
 * the one its id points to. Nothing is ever taken out but by [clear]. Not for several threads.
 */
internal class PhotoPlaceTable {
    private var ids = LongArray(0)
    private var revisions = LongArray(0)
    /** Degrees times ten million, [NONE] for a photo without a place: within 6 mm of what was read. */
    private var latitudes = IntArray(0)
    private var longitudes = IntArray(0)
    var count = 0
        private set

    /** Makes room for [total] photos at once, instead of step by step. */
    fun expect(total: Int) {
        if (total > roomIn(ids.size)) resize(total)
    }

    fun put(id: Long, revision: Long, latitude: Double, longitude: Double) {
        require(id != FREE) { "$id marks a free slot" }
        var slot = find(id)
        if (slot < 0) {
            if (count >= roomIn(ids.size)) {
                resize(count + 1)
                slot = find(id)
            }
            slot = -slot - 1
            ids[slot] = id
            count++
        }
        revisions[slot] = revision
        latitudes[slot] = packed(latitude)
        longitudes[slot] = packed(longitude)
    }

    /** The slot of photo [id], or -(the slot it would get) - 1. */
    fun find(id: Long): Int {
        if (ids.isEmpty()) return -1
        var slot = startOf(id)
        while (ids[slot] != FREE) {
            if (ids[slot] == id) return slot
            slot = if (slot + 1 == ids.size) 0 else slot + 1
        }
        return -slot - 1
    }

    fun id(slot: Int): Long = ids[slot]
    fun revision(slot: Int): Long = revisions[slot]
    fun latitude(slot: Int): Double = unpacked(latitudes[slot])
    fun longitude(slot: Int): Double = unpacked(longitudes[slot])

    inline fun forEachSlot(action: (slot: Int) -> Unit) {
        for (slot in 0 until capacity) if (id(slot) != FREE) action(slot)
    }

    val capacity: Int get() = ids.size

    fun clear() {
        ids = LongArray(0)
        revisions = LongArray(0)
        latitudes = IntArray(0)
        longitudes = IntArray(0)
        count = 0
    }

    private fun resize(total: Int) {
        val oldIds = ids
        val oldRevisions = revisions
        val oldLatitudes = latitudes
        val oldLongitudes = longitudes
        val capacity = total + total / 2 + 16
        ids = LongArray(capacity).apply { fill(FREE) }
        revisions = LongArray(capacity)
        latitudes = IntArray(capacity)
        longitudes = IntArray(capacity)
        for (old in oldIds.indices) {
            if (oldIds[old] == FREE) continue
            val slot = -find(oldIds[old]) - 1
            ids[slot] = oldIds[old]
            revisions[slot] = oldRevisions[old]
            latitudes[slot] = oldLatitudes[old]
            longitudes[slot] = oldLongitudes[old]
        }
    }

    /** Photos a table of [capacity] slots takes before it grows: four fifths, so a free slot is always near. */
    private fun roomIn(capacity: Int): Int = capacity / 5 * 4

    private fun startOf(id: Long): Int {
        val spread = (id * -0x61c8864680b583ebL) ushr 32
        return ((spread * ids.size) ushr 32).toInt()
    }

    private fun packed(degrees: Double): Int =
        if (degrees.isFinite()) (degrees * 1e7).roundToInt() else NONE

    private fun unpacked(value: Int): Double = if (value == NONE) Double.NaN else value / 1e7

    companion object {
        /** No MediaStore id is negative. */
        const val FREE = Long.MIN_VALUE
        private const val NONE = Int.MIN_VALUE
    }
}
