package nl.atlas.gallery.featuremedia.video

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import nl.atlas.gallery.featuremedia.MotionVideoRange

/** Presents the embedded MP4 as a seekable resource starting at byte zero. */
class MotionClipDataSource internal constructor(
    private val upstream: DataSource,
    private val photo: Uri,
    private val range: MotionVideoRange,
) : DataSource by upstream {
    class Factory(context: Context, private val uri: Uri, private val range: MotionVideoRange) :
        DataSource.Factory {
        private val context = context.applicationContext

        override fun createDataSource(): DataSource =
            MotionClipDataSource(ContentDataSource(context), uri, range)
    }

    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        val position = dataSpec.position
        if (range.offset < 0 || range.length <= 0 || range.offset > Long.MAX_VALUE - range.length ||
            position !in 0L..range.length) {
            throw DataSourceException(
                "Cannot open $photo at clip position $position in $range",
                PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            )
        }

        val available = range.length - position
        val unbounded = dataSpec.length == C.LENGTH_UNSET.toLong()
        val count = if (unbounded) available else minOf(available, dataSpec.length)
        val mapped = dataSpec.buildUpon().setUri(photo).setPosition(range.offset + position)
        // ContentDataSource only reports the actual file length for unbounded opens.
        // DataSpec also forbids zero-length requests at EOF.
        mapped.setLength(if (unbounded || count == 0L) C.LENGTH_UNSET.toLong() else count)
        val resolved = try {
            upstream.open(mapped.build())
        } catch (denied: SecurityException) {
            throw DataSourceException(denied, PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
        }
        if (resolved != C.LENGTH_UNSET.toLong() && resolved < count) {
            throw EOFException("$photo at clip position $position in $range has $resolved bytes, expected $count")
        }
        remaining = count
        return if (unbounded) count else dataSpec.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val read = upstream.read(buffer, offset, minOf(remaining, length.toLong()).toInt())
        if (read == C.RESULT_END_OF_INPUT) {
            throw EOFException("$photo ended with $remaining bytes still requested in $range")
        }
        remaining -= read
        return read
    }

    override fun close() {
        remaining = 0L
        upstream.close()
    }
}
