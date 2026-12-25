package nl.atlas.gallery.testkit

import android.content.Context
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.Description
import org.junit.runner.Result
import org.junit.runner.notification.RunListener

/**
 * #1439: Pictures opens on the zoom stop the user chose last (real-shape MEDIUM
 * rows on a first start). Every test therefore starts from the same saved stop,
 * the seven-column squares most journeys were written on, and never from the
 * stop an earlier test pinched to. A test about the start itself or the day rows
 * says so with `PicturesTestStopRule("MEDIUM")` or `(null)`, which runs after this.
 * The size of the plain squares is kept beside it and starts at its default too: a journey that
 * left seven columns made the folder of a later test fit on one screen, with nothing to scroll.
 *
 * Registered in the androidTest manifest, so it also runs in the shard script's
 * single-class and retry runs, which pass no listener argument. The host-driven
 * PERF-A1A phases seed and check this very preference between two processes and
 * keep it to themselves.
 */
class PicturesStopListener : RunListener() {
    private val args get() = InstrumentationRegistry.getArguments()
    private val prefs get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)
    private var before: String? = null
    private var seeded = false

    override fun testStarted(description: Description) = guarded {
        if (args.containsKey("atlasPerfA1Phase")) return@guarded
        val now = prefs.all[KEY] as? String
        if (!seeded) { before = now; seeded = true }
        if (now != STOP || prefs.contains(SQUARES)) {
            check(prefs.edit().putString(KEY, STOP).remove(SQUARES).commit()) { "Cannot save $KEY=$STOP" }
        }
    }

    override fun testRunFinished(result: Result) = guarded {
        if (seeded) prefs.edit().apply { before?.let { putString(KEY, it) } ?: remove(KEY) }.commit()
    }

    private fun guarded(block: () -> Unit) {
        runCatching(block).onFailure { Log.e(BASELINE_LOG_TAG, "Pictures stop not seeded", it) }
    }

    private companion object {
        const val KEY = "photos.zoom.v1"
        const val STOP = "SMALL"
        const val SQUARES = "photos"
    }
}
