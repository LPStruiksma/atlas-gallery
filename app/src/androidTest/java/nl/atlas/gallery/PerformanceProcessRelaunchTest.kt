package nl.atlas.gallery

import android.content.Context
import android.os.Process
import androidx.activity.ComponentActivity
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
    private val frames = listOf(20.0, 21.0)
    private val independent = mapOf(
        "viewer_ms" to listOf(30.0, 31.0),
        "action_a3_ms" to listOf(32.0, 33.0),
        "action_a4_ms" to listOf(40.0, 41.0),
        "action_a6_ms" to listOf(60.0, 61.0),
        "action_a7_ms" to listOf(70.0, 71.0),
        "action_a11_ms" to listOf(110.0, 111.0)
    )
    private val expected = independent + mapOf(
        "grid_frame_ms" to frames,
        "action_a2_ms" to frames,
        "action_a10_ms" to listOf(10.0, frames.last())
    )

    private fun assertSamples() {
        expected.forEach { (metric, values) ->
            // With two ordered samples, nearest-rank p50 and max check both values.
            val row = PerformanceSession.aggregate.snapshot(metric)
            assertEquals(metric, values.size, row.count)
            assertEquals(metric, values.first(), row.p50!!, 0.0)
            assertEquals(metric, values.last(), row.max!!, 0.0)
        }
    }

    private fun assertStored(store: PerformancePrefsStore) {
        val saved = store.load()
        expected.forEach { (metric, values) -> assertEquals(metric, values, saved[metric]) }
    }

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
        // AtlasApplication observes every activity. An empty host avoids a live A6 publication.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitRestore()
            val store = PerformancePrefsStore(context, version)
            val initial = store.load()
            expected.forEach { (metric, values) ->
                assertTrue(metric, values.size < PerformanceAggregates.SAVE_EVERY)
                assertEquals(metric, 0, PerformanceSession.aggregate.snapshot(metric).count)
                assertFalse(metric, initial.containsKey(metric))
            }
            scenario.onActivity {
                independent.forEach { (metric, values) ->
                    values.forEach { assertTrue(metric, PerformanceSession.aggregate.record(metric, it)) }
                }
                // A10 combines person entry and person frames. Both frames also feed A2.
                assertTrue(PerformanceSession.recordActionMs(10, 10.0, usage = false))
                PerformanceSession.recordGridFrame(frames.first(), 16.0, usageA2 = false)
                PerformanceSession.recordGridFrame(frames.last(), 16.0, usageA2 = false, person = true)
            }
            assertSamples()
            val beforePause = store.load()
            expected.keys.forEach { assertFalse("$it written before pause", beforePause.containsKey(it)) }
            // The real onActivityPaused callback must complete its worker-side commit.
            scenario.moveToState(Lifecycle.State.STARTED)
            assertStored(store)
        }
    }

    @Test fun verifyAfterForceStop() {
        phase("verify")
        val previousStart = marker.getLong("start", -1L)
        assertTrue("seed phase must have executed", previousStart >= 0L)
        assertTrue("must run in a new OS process",
            Process.getStartElapsedRealtime() > previousStart)
        ActivityScenario.launch(ComponentActivity::class.java).use {
            awaitRestore()
            assertSamples()
            assertStored(PerformancePrefsStore(context, version))
            val alternate = PerformancePrefsStore(context, version + 1)
            val saved = alternate.load()
            val another = PerformanceAggregates(store = alternate)
            another.restore(saved)
            expected.keys.forEach { metric ->
                assertFalse(metric, saved.containsKey(metric))
                assertEquals(metric, 0, another.snapshot(metric).count)
            }
        }
    }
}
