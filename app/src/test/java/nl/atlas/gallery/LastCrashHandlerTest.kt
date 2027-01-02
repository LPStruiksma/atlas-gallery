package nl.atlas.gallery

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The crash recorder's place in the process: one step in front of the handler that was there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LastCrashHandlerTest {
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @After fun putBack() = Thread.setDefaultUncaughtExceptionHandler(before)

    @Test fun aCrashIsWrittenAndThenHandedToTheHandlerThatWasThere() {
        val app = RuntimeEnvironment.getApplication()
        val handedOn = mutableListOf<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> handedOn += failure }
        LastCrashRecorder.install(app)

        val failure = IllegalStateException("content://media/private/1")
        requireNotNull(Thread.getDefaultUncaughtExceptionHandler())
            .uncaughtException(Thread.currentThread(), failure)

        assertEquals(listOf<Throwable>(failure), handedOn)
        val report = requireNotNull(LastCrashRecorder.read(app))
        assertTrue(report, report.contains("java.lang.IllegalStateException"))
    }

    @Test fun aFinishedApplicationLeavesNoHandlerBehind() {
        val android = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(android)

        LastCrashRecorder.install(RuntimeEnvironment.getApplication())
        assertNotSame(android, Thread.getDefaultUncaughtExceptionHandler())
        LastCrashRecorder.uninstall()
        assertSame(android, Thread.getDefaultUncaughtExceptionHandler())

        // Nothing of Atlas's is there any more: another handler stays.
        LastCrashRecorder.uninstall()
        assertSame(android, Thread.getDefaultUncaughtExceptionHandler())
    }

    @Test fun theApplicationTakesItsRecorderAwayWhenItEnds() {
        val android = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(android)
        val app = AtlasApplication()

        LastCrashRecorder.install(RuntimeEnvironment.getApplication())
        app.onTerminate()

        assertSame(android, Thread.getDefaultUncaughtExceptionHandler())
    }
}
