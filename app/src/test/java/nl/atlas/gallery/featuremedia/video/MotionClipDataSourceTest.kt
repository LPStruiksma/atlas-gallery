package nl.atlas.gallery.featuremedia.video

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.io.IOException
import nl.atlas.gallery.featuremedia.MotionVideoRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MotionClipDataSourceTest {
    private val photo = Uri.parse("content://photos/42")
    private val upstream = FakeSource()
    private val source = MotionClipDataSource(upstream, photo, MotionVideoRange(3, 4))
    private val buffer = ByteArray(9)

    private fun request(position: Long, length: Long = C.LENGTH_UNSET.toLong()) =
        DataSpec.Builder().setUri("content://player/clip").setPosition(position).setLength(length).build()

    @Test fun exposesOnlyClipEvenWhenProviderLengthIsUnknown() {
        assertEquals(4L, source.open(request(0)))
        assertEquals(photo, upstream.spec.uri)
        assertEquals(photo, source.uri)
        assertEquals(3L, upstream.spec.position)
        assertEquals(4, source.read(buffer, 1, 8))
        assertArrayEquals(byteArrayOf(0, 3, 4, 5, 6, 0, 0, 0, 0), buffer)
        assertEquals(0, source.read(buffer, 0, 0))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
        assertEquals(7, upstream.cursor)
        source.close()
        assertNull(source.uri)
    }

    @Test fun mapsSeekAndHonoursBothRequestAndClipEnd() {
        assertEquals(2L, source.open(request(1, 2)))
        assertEquals(4L, upstream.spec.position)
        assertEquals(2L, upstream.spec.length)
        assertEquals(1, source.read(buffer, 0, 1))
        assertEquals(1, source.read(buffer, 1, 8))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
        assertEquals(6, upstream.cursor)
        source.close()

        // Media3 reports the requested length for bounded opens, even across EOF.
        assertEquals(10L, source.open(request(3, 10)))
        assertEquals(1, source.read(buffer, 0, 9))
        assertEquals(7, upstream.cursor)
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
        source.close()
    }

    @Test fun endIsReadableButPastEndAndOverflowAreInvalid() {
        assertEquals(0L, source.open(request(4)))
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
        source.close()
        val failure = assertThrows(IOException::class.java) { source.open(request(5)) }
        assertTrue(DataSourceException.isCausedByPositionOutOfRange(failure))
        source.close()
        val invalid = MotionClipDataSource(upstream, photo, MotionVideoRange(Long.MAX_VALUE, 2))
        assertThrows(IOException::class.java) { invalid.open(request(0)) }
    }

    @Test fun revokedPermissionKeepsTheProviderCause() {
        val denied = SecurityException("photo grant revoked")
        upstream.denied = denied
        val failure = assertThrows(IOException::class.java) { source.open(request(0)) }
        assertSame(denied, failure.cause)
        source.close()
    }

    @Test fun knownShortFileFailsBeforeTheExtractorCanSkipTheMissingTail() {
        upstream.size = 6
        upstream.knownLength = true
        assertThrows(EOFException::class.java) { source.open(request(1)) }
        source.close()
    }

    @Test fun shortFileFailsAndProviderExceptionSurvivesIntact() {
        upstream.size = 5
        source.open(request(0))
        assertEquals(2, source.read(buffer, 0, 9))
        assertThrows(EOFException::class.java) { source.read(buffer, 0, 9) }
        source.close()

        val cause = EOFException("provider lost the last two bytes")
        val failure = IOException("provider read failed", cause)
        upstream.failure = failure
        source.open(request(2))
        val thrown = assertThrows(IOException::class.java) { source.read(buffer, 0, 1) }
        assertSame(failure, thrown)
        assertSame(cause, thrown.cause)
        source.close()
    }

    // Deliberately ignores spec.length so an oversized read would expose the trailer.
    private class FakeSource : DataSource {
        lateinit var spec: DataSpec
        var cursor = 0
        var size = 10
        var knownLength = false
        var denied: SecurityException? = null
        var failure: IOException? = null
        private var currentUri: Uri? = null

        override fun open(dataSpec: DataSpec): Long {
            denied?.let { throw it }
            spec = dataSpec
            cursor = spec.position.toInt()
            currentUri = spec.uri
            return if (knownLength) (size - cursor).toLong() else C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (cursor >= size) {
                failure?.let { throw it }
                return C.RESULT_END_OF_INPUT
            }
            val count = minOf(length, size - cursor)
            repeat(count) { buffer[offset + it] = (cursor++).toByte() }
            return count
        }

        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun getUri(): Uri? = currentUri
        override fun close() { currentUri = null }
    }
}
