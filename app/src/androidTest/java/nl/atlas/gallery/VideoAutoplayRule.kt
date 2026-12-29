package nl.atlas.gallery

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * VIDEO-AUTO (#1652): sets Settings → "Play videos automatically" for one test and
 * removes the stored value afterwards (back to the default), also when the test fails.
 * Journeys written for tap-to-play use `VideoAutoplayRule(on = false)`.
 */
internal class VideoAutoplayRule(private val on: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val prefs = context.applicationContext
                .getSharedPreferences(ViewerVideoAutoplay.PREFS, android.content.Context.MODE_PRIVATE)
            check(prefs.edit().putBoolean(ViewerVideoAutoplay.KEY, on).commit()) {
                "could not store ${ViewerVideoAutoplay.KEY}=$on"
            }
            try {
                base.evaluate()
            } finally {
                prefs.edit().remove(ViewerVideoAutoplay.KEY).commit()
            }
        }
    }
}
