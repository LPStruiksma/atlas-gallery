package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

/** #599: a face reads the same to the last bit, wherever its vector is, or it could come in another group. */
class FaceVectorsTest {
    private val random = Random(599)

    private fun face(n: Int, dimension: Int = 128) = FaceEmbedding(NativeFaceObservationId("%032x".format(n)), "synthetic",
        FloatArray(dimension) { random.nextGaussian().toFloat() }, crowd = n / 100f, frame = n.toLong())

    private fun assertSameFace(expected: FaceEmbedding, face: FaceEmbedding) {
        assertEquals(expected.observation, face.observation)
        assertEquals(expected.modelVersion, face.modelVersion)
        assertEquals(expected.frame, face.frame)
        assertEquals(expected.crowd.toRawBits(), face.crowd.toRawBits())
        assertEquals(expected.scale.toRawBits(), face.scale.toRawBits())
        assertEquals(expected.dimension, face.dimension)
        assertArrayEquals(expected.quantized, face.quantized)
        assertArrayEquals(expected.unit.bits(), face.unit.bits())
        repeat(5) {
            val from = random.nextInt(40)
            val other = FloatArray(expected.dimension + 40) { random.nextGaussian().toFloat() * 30 }
            assertEquals(dot(expected.quantized, other, from).toRawBits(), expected.dot(other, from).toRawBits())
            assertEquals(expected.dot(other, from).toRawBits(), face.dot(other, from).toRawBits())
        }
    }

    private fun FloatArray.bits() = IntArray(size) { this[it].toRawBits() }

    @Test fun aFaceOnAShelfIsTheSameFace() {
        for (dimension in listOf(8, 128)) {
            val faces = List(50) { face(it, dimension) }
            // Every step there is, the lowest and the highest one too.
            val edge = FaceEmbedding(NativeFaceObservationId("f".repeat(32)), "synthetic",
                ByteArray(dimension) { (it * 2 - 128).toByte() }, 0.007f, 0f, 7)
            val shelf = VectorShelf(51, dimension, ByteBuffer.allocateDirect(51 * dimension))
            val placed = (faces + edge).mapIndexed { at, face -> face.on(shelf, 50 - at) }
            for ((i, face) in (faces + edge).withIndex()) {
                assertSameFace(face, placed[i])
                assertSame(face, face.alone())
                assertSame(LoneVector::class.java, placed[i].alone().vectors.javaClass)
                assertSameFace(face, placed[i].alone())
            }
        }
    }

    @Test fun aShelfTakesNoFaceItHasNoPlaceFor() {
        val shelf = VectorShelf(2, 128, ByteBuffer.allocateDirect(256))
        for (at in listOf(-1, 2)) assertThrows(IllegalArgumentException::class.java) { face(1).on(shelf, at) }
        assertThrows(IllegalArgumentException::class.java) { VectorShelf(3, 128, ByteBuffer.allocateDirect(256)) }
        assertThrows(IllegalArgumentException::class.java) { VectorShelf(3, 7, ByteBuffer.allocateDirect(256)) }
    }
}
