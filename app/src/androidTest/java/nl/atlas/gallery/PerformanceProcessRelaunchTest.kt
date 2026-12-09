package nl.atlas.gallery

import android.content.Context
import android.os.Process
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** #1021: two instrumentation invocations with host adb force-stop between them. */
@RunWith(AndroidJUnit4::class)
class PerformanceProcessRelaunchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val version get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    private val marker get() = context.getSharedPreferences("perf_1021_fixture", Context.MODE_PRIVATE)
    private val metric = "grid_frame_ms"
    private val expected = listOf(20.0, 21.0, 22.0)

    private fun phase(name: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("atlasPerfPersistencePhase") == name)
        assertTrue("Process phases require an isolated emulator",
            android.os.Build.HARDWARE in setOf("ranchu", "goldfish") ||
                android.os.Build.FINGERPRINT.contains("generic") ||
                android.os.Build.FINGERPRINT.contains("emulator"))
    }

    private fun awaitRestore() {
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
        while (!PerformanceSession.aggregate.hasRestored() &&
            android.os.SystemClock.elapsedRealtime() < deadline) {
            // Poll worker completion without guessing a startup delay.
            Thread.yield()
        }
        assertTrue("performance restoration must complete", PerformanceSession.aggregate.hasRestored())
    }

    @Test fun seedBeforeForceStop() {
        phase("seed")
        assertFalse("seed must start without a prior fixture", marker.contains("start"))
        assertTrue(marker.edit().putLong("start", Process.getStartElapsedRealtime()).commit())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitRestore()
            assertEquals(0, PerformanceSession.aggregate.snapshot(metric).count)
            scenario.onActivity {
                expected.forEach { PerformanceSession.recordGridFrame(it, 16.0, usageA2 = false) }
            }
            assertEquals(expected.size, PerformanceSession.aggregate.snapshot(metric).count)
            assertFalse("fewer than SAVE_EVERY samples must remain unwritten",
                PerformancePrefsStore(context, version).load().containsKey(metric))
            // The real onActivityPaused callback must complete its worker-side commit.
            scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(expected, PerformancePrefsStore(context, version).load()[metric])
        }
    }

    @Test fun verifyAfterForceStop() {
        phase("verify")
        val previousStart = marker.getLong("start", -1L)
        assertTrue("seed phase must have executed", previousStart >= 0L)
        assertTrue("must run in a new OS process",
            Process.getStartElapsedRealtime() > previousStart)
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitRestore()
            val restored = PerformanceSession.aggregate.snapshot(metric)
            assertEquals(3, restored.count)
            assertEquals(21.0, restored.p50!!, 0.0)
            assertEquals(22.0, restored.max!!, 0.0)
            assertEquals(expected, PerformancePrefsStore(context, version).load()[metric])
            val alternate = PerformancePrefsStore(context, version + 1)
            val another = PerformanceAggregates(store = alternate)
            another.restore(alternate.load())
            assertEquals(0, another.snapshot(metric).count)
        }
    }
}
