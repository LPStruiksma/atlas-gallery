package nl.atlas.gallery.featurecollections

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ORG-0 (#1565): the fingerprint is bounded, deterministic and refuses a short read. */
class MediaFingerprinterTest {
    private fun bytes(size: Int, seed: Int = 0) = ByteArray(size) { ((it * 7 + seed) % 251).toByte() }

    private fun reader(data: ByteArray, onRead: (Int) -> Unit = {}) =
        MediaFingerprinter.PositionalReader { offset, buffer, length ->
            val available = (data.size - offset).coerceAtLeast(0L).toInt()
            val read = minOf(length, available)
            System.arraycopy(data, offset.toInt(), buffer, 0, read)
            onRead(read)
            read
        }

    @Test
    fun smallFileIsReadWhole() {
        val data = bytes(1000)
        var total = 0
        val a = MediaFingerprinter.fingerprint(1000, MediaByteView.REDACTED, reader(data) { total += it })!!
        assertEquals(1000, total)
        val changed = data.copyOf().also { it[500] = (it[500] + 1).toByte() }
        assertNotEquals(a.sha256Hex, MediaFingerprinter.fingerprint(1000, MediaByteView.REDACTED, reader(changed))!!.sha256Hex)
    }

    @Test
    fun largeFileReadsThreeBoundedSamples() {
        val size = 5 * 1024 * 1024
        val data = bytes(size)
        var total = 0
        val a = MediaFingerprinter.fingerprint(size.toLong(), MediaByteView.REDACTED, reader(data) { total += it })!!
        assertEquals(MediaFingerprinter.MAX_READ_BYTES, total)
        val ranges = MediaFingerprinter.sampleRanges(size.toLong())
        assertEquals(3, ranges.size)
        assertEquals(0L, ranges[0].first)
        assertEquals(size - 1L, ranges[2].last)
        // A change inside each sample changes the fingerprint.
        for (range in ranges) {
            val changed = data.copyOf().also { it[range.first.toInt() + 5] = (it[range.first.toInt() + 5] + 1).toByte() }
            assertNotEquals(a.sha256Hex,
                MediaFingerprinter.fingerprint(size.toLong(), MediaByteView.REDACTED, reader(changed))!!.sha256Hex)
        }
    }

    @Test
    fun sizeIsPartOfTheFingerprint() {
        val data = bytes(2000)
        val a = MediaFingerprinter.fingerprint(1000, MediaByteView.REDACTED, reader(data))!!
        val b = MediaFingerprinter.fingerprint(1001, MediaByteView.REDACTED, reader(data))!!
        assertNotEquals(a.sha256Hex, b.sha256Hex)
    }

    @Test
    fun shortOrFailedReadGivesNoFingerprint() {
        assertNull(MediaFingerprinter.fingerprint(2000, MediaByteView.REDACTED, reader(bytes(1500))))
        assertNull(MediaFingerprinter.fingerprint(2000, MediaByteView.REDACTED, { _, _, _ -> -1 }))
        assertNull(MediaFingerprinter.fingerprint(0, MediaByteView.REDACTED, reader(bytes(10))))
    }

    @Test
    fun differentViewsAreIncomparable() {
        val data = bytes(1000)
        val redacted = MediaFingerprinter.fingerprint(1000, MediaByteView.REDACTED, reader(data))!!
        val original = MediaFingerprinter.fingerprint(1000, MediaByteView.ORIGINAL, reader(data))!!
        assertNull(redacted.sameContentAs(original))
        assertTrue(redacted.sameContentAs(redacted.copy())!!)
    }
}
