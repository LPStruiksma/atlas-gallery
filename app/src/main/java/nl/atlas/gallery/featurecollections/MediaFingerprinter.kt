package nl.atlas.gallery.featurecollections

import java.security.MessageDigest

/**
 * ORG-0 (#1565): a bounded content fingerprint.
 *
 * Reads at most [MAX_READ_BYTES] of a file however large it is: the first, the
 * middle and the last [SAMPLE_BYTES]. A file no larger than that is read
 * whole. The size is part of the digest. This costs milliseconds per file, so
 * references can be fingerprinted in the background without hashing a whole
 * library, and a multi-gigabyte video costs the same as a photo.
 *
 * It answers "are these the same bytes" for telling a photo from a look-alike.
 * It is not a cryptographic proof against a deliberately crafted file and is
 * never used to authorize Trash: Photo DNA keeps its full SHA-256 for that.
 *
 * Pure Kotlin. The caller supplies the reads, so the JVM tests need no files
 * and the Android side keeps its own grant checks.
 */
object MediaFingerprinter {
    const val ALGORITHM = "atlas-fp-v1"
    const val SAMPLE_BYTES = 64 * 1024
    const val MAX_READ_BYTES = 3 * SAMPLE_BYTES

    /**
     * Positional read: fill [buffer] from [offset], return the bytes read
     * (fewer than asked only at the end of the file), or a negative number
     * when the file cannot be read.
     */
    fun interface PositionalReader {
        fun read(offset: Long, buffer: ByteArray, length: Int): Int
    }

    /** The byte ranges sampled for a file of [sizeBytes], in digest order. */
    fun sampleRanges(sizeBytes: Long): List<LongRange> {
        require(sizeBytes > 0L) { "Size must be positive" }
        if (sizeBytes <= MAX_READ_BYTES) return listOf(0L until sizeBytes)
        val middle = (sizeBytes - SAMPLE_BYTES) / 2
        return listOf(
            0L until SAMPLE_BYTES,
            middle until middle + SAMPLE_BYTES,
            sizeBytes - SAMPLE_BYTES until sizeBytes
        )
    }

    /**
     * Null when the size is unknown or any sample comes back short: a file
     * that changed or lost access mid-read gets no fingerprint rather than a
     * wrong one.
     */
    fun fingerprint(
        sizeBytes: Long,
        view: MediaByteView,
        reader: PositionalReader,
        checkActive: () -> Unit = {}
    ): MediaFingerprint? {
        if (sizeBytes <= 0L) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ALGORITHM.toByteArray(Charsets.US_ASCII))
        digest.update(0)
        digest.update(longBytes(sizeBytes))
        val buffer = ByteArray(SAMPLE_BYTES)
        for (range in sampleRanges(sizeBytes)) {
            var offset = range.first
            while (offset <= range.last) {
                checkActive()
                val wanted = minOf(buffer.size.toLong(), range.last - offset + 1).toInt()
                val read = reader.read(offset, buffer, wanted)
                if (read != wanted) return null
                digest.update(buffer, 0, read)
                offset += read
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return MediaFingerprint(ALGORITHM, view, sizeBytes, hex)
    }

    /** The same fingerprint from bytes already in memory. */
    fun of(bytes: ByteArray, view: MediaByteView): MediaFingerprint? =
        fingerprint(bytes.size.toLong(), view, { offset, buffer, length ->
            bytes.copyInto(buffer, 0, offset.toInt(), offset.toInt() + length)
            length
        })

    private fun longBytes(value: Long): ByteArray =
        ByteArray(8) { index -> (value ushr (56 - 8 * index)).toByte() }
}
