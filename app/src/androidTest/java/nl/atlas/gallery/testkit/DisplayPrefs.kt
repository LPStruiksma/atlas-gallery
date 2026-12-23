package nl.atlas.gallery.testkit

import android.content.res.Resources
import android.os.SystemClock
import android.util.Log
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Sets the system night mode and font scale for one test and puts both back afterwards, also
 * when the test fails (rule 7). Make it an outer rule, around the Activity rule, so the Activity
 * starts with these values instead of being recreated mid-test:
 *
 *     @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
 *         .around(DisplayPrefsRule(dark = true, fontScale = 2f)).around(compose)
 */
class DisplayPrefsRule(private val dark: Boolean, private val fontScale: Float = 1f) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val night = testShell("cmd uimode night").substringAfter(":").trim()
            val font = testShell("settings get system font_scale")
            testShell("cmd uimode night " + if (dark) "yes" else "no")
            setSystemFontScale(fontScale)
            Log.i(TEST_KIT_LOG_TAG, "night ${if (dark) "yes" else "no"}, font scale $fontScale (was $night, $font)")
            try {
                base.evaluate()
            } finally {
                if (night in setOf("yes", "no", "auto")) testShell("cmd uimode night $night")
                setSystemFontScale(font.toFloatOrNull())
            }
        }
    }
}

/**
 * Writes the system font scale (null: Android's own default) and waits until this process has it.
 * Android applies the setting on its own time, about half a second later, and then recreates every
 * Activity that is open. A test that had already called setContent lost its page that way ("No
 * compose hierarchies found in the app"), and the reset after a test could hit the next one.
 */
internal fun setSystemFontScale(scale: Float?) {
    if (scale == null) testShell("settings delete system font_scale")
    else testShell("settings put system font_scale $scale")
    val wanted = scale ?: 1f
    val start = SystemClock.uptimeMillis()
    fun now() = Resources.getSystem().configuration.fontScale
    while (now() != wanted) {
        val waited = SystemClock.uptimeMillis() - start
        if (waited > FONT_SCALE_WAIT_MS) {
            Log.w(TEST_KIT_LOG_TAG, "font scale $wanted not applied after $waited ms, still ${now()}; the test goes on")
            return
        }
        SystemClock.sleep(20L)
    }
    Log.i(TEST_KIT_LOG_TAG, "font scale $wanted applied after ${SystemClock.uptimeMillis() - start} ms")
}

private const val FONT_SCALE_WAIT_MS = 5_000L
