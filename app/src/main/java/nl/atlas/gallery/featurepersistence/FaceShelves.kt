package nl.atlas.gallery.featurepersistence

import android.os.SharedMemory
import android.util.Log
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.FaceVectors
import nl.atlas.gallery.featurepeople.cluster.LoneVector
import nl.atlas.gallery.featurepeople.cluster.VectorShelf
import java.nio.ByteBuffer

/**
 * #599: gives the faces of a library shelves for their vectors, outside the Java heap.
 *
 * [least]: fewer faces than this together are not worth the pages of memory of a shelf of their own.
 */
internal class FaceShelves(private val least: Int = LEAST, private val memory: (Int) -> ByteBuffer? = ::outsideTheHeap) {

    /** A shelf for [size] faces; null when their vectors are to stay in the heap. */
    fun shelf(size: Int, dimension: Int): VectorShelf? =
        if (size < least || size == 0 || dimension % Long.SIZE_BYTES != 0) null
        else memory(size * dimension)?.let { VectorShelf(size, dimension, it) }

    /** Puts the faces at [numbers] in [faces], all of one dimension, on a shelf of their own, when there are enough. */
    fun move(faces: Array<FaceEmbedding?>, numbers: List<Int>) {
        for (some in numbers.chunked(SHELF)) {
            val shelf = shelf(some.size, faces[some[0]]!!.dimension)
            for ((at, n) in some.withIndex()) faces[n] = faces[n]!!.let { if (shelf != null) it.on(shelf, at) else it.alone() }
        }
    }

    /**
     * Shelves of which [gone] is no longer of this library are given up, as a shelf goes as a whole: nothing of what
     * an erased face looks like stays in memory for as long as another face of its shelf does. The faces of [faces]
     * that were on one move. So do those that came one by one, once there are enough of them.
     */
    fun tidy(faces: Array<FaceEmbedding?>, size: Int, gone: Set<FaceVectors>) {
        val onesOwn = ArrayList<Int>()
        val moving = ArrayList<Int>()
        for (n in 0 until size) {
            val vectors = (faces[n] ?: continue).vectors
            if (vectors is LoneVector) onesOwn += n else if (vectors in gone) moving += n
        }
        if (onesOwn.size >= least) moving += onesOwn
        move(faces, moving)
    }

    companion object {
        private const val LEAST = 512
        /** Faces on a shelf: 1 MB. */
        private const val SHELF = 8_192

        /**
         * Memory that is not in the Java heap: a direct buffer is, on Android. It is freed when nothing refers to
         * the buffer any more, and Android counts it when it decides to collect.
         */
        fun outsideTheHeap(bytes: Int): ByteBuffer? = try {
            SharedMemory.create(null, bytes).use { it.mapReadWrite() }
        } catch (e: Exception) {
            // Whatever it is, the vectors then stay where they were before there were shelves. (Out of memory or of
            // open files says so with an ErrnoException; a JVM test has no such memory at all.)
            Log.w("AtlasPeople", "no memory of $bytes bytes for face vectors outside the heap", e)
            null
        }
    }
}
