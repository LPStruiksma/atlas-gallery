package nl.atlas.gallery

import android.app.Application
import android.content.ClipboardManager
import android.os.TransactionTooLargeException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #2331: a report that Android's clipboard refuses does not stop the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReportClipboardTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun aReportIsCopiedWhole() {
        assertEquals("Diagnostics copied", copyReport(context, "Diagnostics", "line 1\nline 2"))
        val clip = requireNotNull(context.getSystemService(ClipboardManager::class.java).primaryClip)
        assertEquals("ATLAS diagnostics", clip.description.label)
        assertEquals("line 1\nline 2", clip.getItemAt(0).text)
    }

    @Test fun aReportAboveAndroidsLimitSaysWhereItStillGoes() {
        // As ClipboardManager throws it: RemoteException.rethrowFromSystemServer.
        val message = copyReport(context, "Diagnostics", "x".repeat(2_000_000), "Use Share text file.") {
            throw RuntimeException(TransactionTooLargeException("data parcel size 4000200 bytes"))
        }
        assertEquals("Too large to copy. Use Share text file.", message)
    }

    @Test fun anotherRefusalIsNotCalledTooLarge() {
        assertEquals("Android could not copy this.", copyReport(context, "Speed test", "x") {
            throw SecurityException("synthetic")
        })
    }
}
