package nl.atlas.gallery

import android.app.ActivityManager
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.IOException
import java.io.InputStream

/** DIAG-ANR-1 (#2324): what is read from Android's own record of an ended process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ProcessExitCaptureTest {
    private fun read(reason: Int, trace: InputStream?): AtlasProcessExitDiagnostic {
        val manager = RuntimeEnvironment.getApplication().getSystemService(ActivityManager::class.java)
        val info = ApplicationExitInfoBuilder.newBuilder().setReason(reason).setTimestamp(5).setImportance(100)
            .setDescription("no answer").setProcessStateSummary("0.41.0".toByteArray())
            .apply { if (trace != null) setTraceInputStream(trace) }.build()
        shadowOf(manager).addApplicationExitInfo(info)
        return processExitDiagnostic(
            manager.getHistoricalProcessExitReasons(RuntimeEnvironment.getApplication().packageName, 0, 0).first())
    }

    @Test fun anAnrBringsItsVersionTimeWordsAndDump() {
        val exit = read(ANR_EXIT, "\"main\" prio=5".byteInputStream())
        assertEquals(listOf("0.41.0", 5L, 100, "no answer", "\"main\" prio=5"),
            listOf(exit.version, exit.timestampMillis, exit.importance, exit.description, exit.trace))
    }

    @Test fun aMissingOrUnreadableDumpKeepsItsReason() {
        assertEquals("Android kept no dump for this exit", read(ANR_EXIT, null).traceMissing)
        val broken = object : InputStream() { override fun read(): Int = throw IOException("pipe closed") }
        assertEquals("not readable: java.io.IOException: pipe closed", read(ANR_EXIT, broken).traceMissing)
    }

    @Test fun anotherExitKeepsNoWordsOfAndroid() {
        val exit = read(16, "\"main\"".byteInputStream())
        assertNull(exit.description)
        assertNull(exit.trace)
    }
}
