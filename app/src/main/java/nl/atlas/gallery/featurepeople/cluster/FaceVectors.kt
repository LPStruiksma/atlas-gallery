package nl.atlas.gallery.featurepeople.cluster

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * #599: where the rounded unit vectors of faces are kept. A [FaceEmbedding] says which one is its own.
 *
 * Both ways of keeping them give the same numbers to the last bit, so a face is grouped the same in each.
 */
internal sealed class FaceVectors(val dimension: Int) {
    /** The steps of vector [at], not to be written to. */
    abstract fun steps(at: Int): ByteArray

    /** Vector [at] times [scale] into [out], without allocating. */
    abstract fun unitInto(at: Int, scale: Float, out: FloatArray)

    /** [dot] of the steps of vector [at]. */
    abstract fun dot(at: Int, vector: FloatArray, from: Int): Float
}

/** The vector of one face by itself, in the Java heap: a face that was just found or is looked for. */
internal class LoneVector(private val steps: ByteArray) : FaceVectors(steps.size) {
    override fun steps(at: Int): ByteArray = steps

    override fun unitInto(at: Int, scale: Float, out: FloatArray) {
        for (i in steps.indices) out[i] = steps[i] * scale
    }

    override fun dot(at: Int, vector: FloatArray, from: Int): Float = dot(steps, vector, from)
}

/**
 * The vectors of [size] faces behind each other in [memory]. That is outside the Java heap in the app: there
 * the vectors were more than half of what a face costs, 49 MB at 339,000 faces.
 *
 * A shelf is filled once, before a face on it is given to anybody, and never written to again. Its memory goes
 * back when the last face on it is gone. So a shelf that an erased face was on is not used any more: the faces
 * that stay are moved to a new one (see LibraryRead).
 */
internal class VectorShelf(val size: Int, dimension: Int, memory: ByteBuffer) : FaceVectors(dimension) {
    private val memory = memory.order(ByteOrder.LITTLE_ENDIAN)

    init {
        require(dimension % Long.SIZE_BYTES == 0) { "A shelf is read in steps of 8 numbers, not $dimension" }
        require(memory.capacity() >= size * dimension) { "${memory.capacity()} bytes for $size faces of $dimension" }
    }

    /** Puts the vector that starts at [from] in [steps] in place [at]. Several threads may each fill their own places. */
    fun put(at: Int, steps: ByteArray, from: Int = 0) {
        require(at in 0 until size) { "Place $at on a shelf of $size" }
        val place = memory.duplicate()
        place.position(at * dimension)
        place.put(steps, from, dimension)
    }

    override fun steps(at: Int): ByteArray = ByteArray(dimension).also { out ->
        val place = memory.duplicate()
        place.position(at * dimension)
        place.get(out)
    }

    override fun unitInto(at: Int, scale: Float, out: FloatArray) {
        val start = at * dimension
        var i = 0
        while (i < dimension) {
            val eight = memory.getLong(start + i)
            out[i] = eight.toByte() * scale
            out[i + 1] = (eight shr 8).toByte() * scale
            out[i + 2] = (eight shr 16).toByte() * scale
            out[i + 3] = (eight shr 24).toByte() * scale
            out[i + 4] = (eight shr 32).toByte() * scale
            out[i + 5] = (eight shr 40).toByte() * scale
            out[i + 6] = (eight shr 48).toByte() * scale
            out[i + 7] = (eight shr 56).toByte() * scale
            i += 8
        }
    }

    /** The same four sums in the same order as the other [dot] has, or the answer is another one in its last bits. */
    override fun dot(at: Int, vector: FloatArray, from: Int): Float {
        val start = at * dimension
        var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f
        var i = 0
        while (i < dimension) {
            val eight = memory.getLong(start + i)
            val v = from + i
            a0 += eight.toByte() * vector[v]
            a1 += (eight shr 8).toByte() * vector[v + 1]
            a2 += (eight shr 16).toByte() * vector[v + 2]
            a3 += (eight shr 24).toByte() * vector[v + 3]
            a0 += (eight shr 32).toByte() * vector[v + 4]
            a1 += (eight shr 40).toByte() * vector[v + 5]
            a2 += (eight shr 48).toByte() * vector[v + 6]
            a3 += (eight shr 56).toByte() * vector[v + 7]
            i += 8
        }
        return (a0 + a1) + (a2 + a3)
    }
}
