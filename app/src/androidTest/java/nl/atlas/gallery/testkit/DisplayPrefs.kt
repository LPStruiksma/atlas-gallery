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
 *
 * Android also writes the scale it applied back into the setting, a moment later
 * (`ActivityTaskManagerService.sendPutConfigurationForUserMsg`). A value written in between is lost:
 * the reset to 1.0 of one test undid the 2.0 of the next (jobs 156671439186 and 157890290603). So
 * when the setting no longer holds the wanted value, it is written again, and logged.
 */
internal fun setSystemFontScale(scale: Float?) {
    fun write() {
        if (scale == null) testShell("settings delete system font_scale")
        else testShell("settings put system font_scale $scale")
    }
    fun held() = testShell("settings get system font_scale").toFloatOrNull() ?: 1f
    fun now() = Resources.getSystem().configuration.fontScale
    val wanted = scale ?: 1f
    val start = SystemClock.uptimeMillis()
    fun waited() = SystemClock.uptimeMillis() - start
    write()
    var checkAt = FONT_SCALE_CHECK_MS
    while (now() != wanted || held() != wanted) {
        if (waited() > FONT_SCALE_WAIT_MS) {
            Log.w(TEST_KIT_LOG_TAG, "font scale $wanted not applied after ${waited()} ms, " +
                "still ${now()} (setting ${held()}); the test goes on")
            return
        }
        if (waited() > checkAt) {
            checkAt += FONT_SCALE_CHECK_MS
            val held = held()
            if (held != wanted) {
                Log.w(TEST_KIT_LOG_TAG, "font scale $wanted was overwritten with $held after ${waited()} ms; writing it again")
                write()
            }
        }
        SystemClock.sleep(20L)
    }
    Log.i(TEST_KIT_LOG_TAG, "font scale $wanted applied after ${waited()} ms")
}

private const val FONT_SCALE_WAIT_MS = 5_000L
private const val FONT_SCALE_CHECK_MS = 500L
