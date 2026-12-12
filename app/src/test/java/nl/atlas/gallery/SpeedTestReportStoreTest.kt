package nl.atlas.gallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeedTestReportStoreTest {
    @Test fun completedReportRoundTripsWithoutDroppingLines() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SpeedTestReportStore(context)
        val report = "Library: 123 ms\nPeople unavailable: exact reason\nTrace: \\n"
        store.write(report, 1790000000000L)
        val saved = requireNotNull(SpeedTestReportStore(context).read())
        assertEquals(1790000000000L, saved.completedAtMs)
        assertEquals(report, saved.report)
    }
}
