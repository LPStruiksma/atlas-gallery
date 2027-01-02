package nl.atlas.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featuremedia.MotionVideoRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** MOTION-1 (#583): the clip as Media3 really loads it, from a made-up provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerMotionSourceTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun photos() {
        opens.set(0)
        Robolectric.buildContentProvider(Photos::class.java).create("atlas.synthetic.photos")
    }

    /** Media3 asks again after 0, 1 and 2 seconds unless told otherwise; all that time the viewer says nothing. */
    private fun assertItGivesUpAtOnce(uri: String): Throwable {
        val source = ViewerMotionSource().apply { set(uri, MotionVideoRange(100L, 5_000L)) }.take(app, uri)!!
        source.prepareSource(object : MediaSource.MediaSourceCaller {
            override fun onSourceInfoRefreshed(source: MediaSource, timeline: Timeline) = Unit
        }, null, PlayerId.UNSET)
        val period = source.createPeriod(MediaSource.MediaPeriodId(Any()), DefaultAllocator(true, 65_536), 0L)
        period.prepare(object : MediaPeriod.Callback {
            override fun onPrepared(mediaPeriod: MediaPeriod) = Unit
            override fun onContinueLoadingRequested(source: MediaPeriod) = Unit
        }, 0L)
        // As the player does while it waits: every 10 ms.
        repeat(3_000) {
            Thread.sleep(1)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            try {
                period.maybeThrowPrepareError()
            } catch (error: IOException) {
                assertTrue("asked ${opens.get()} times: the third is after a second", opens.get() in 1..2)
                source.releasePeriod(period)
                return error
            }
        }
        throw AssertionError("no error after ${opens.get()} opens")
    }

    @Test fun aClipThatIsCutShortSaysSoAtOnce() {
        val error = assertItGivesUpAtOnce("content://atlas.synthetic.photos/short")
        assertTrue("$error", generateSequence(error) { it.cause }.any { it is EOFException })
        assertEquals("The clip in this photo is cut short.", viewerMotionFailure(error, null).reason)
    }

    @Test fun aPhotoThatMayNoLongerBeReadSaysSoAtOnce() {
        val error = assertItGivesUpAtOnce("content://atlas.synthetic.photos/denied")
        assertEquals(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, (error as DataSourceException).reason)
    }

    class Photos : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            opens.incrementAndGet()
            if (uri.lastPathSegment == "denied") throw SecurityException("photo grant revoked")
            val file = File.createTempFile("motion-", ".jpg", context!!.cacheDir).apply { writeBytes(ByteArray(2_000)) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor? = null
        override fun getType(uri: Uri): String = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    }

    private companion object { val opens = AtomicInteger() }
}
