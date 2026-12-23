package nl.atlas.gallery.testkit

import android.app.Activity
import android.content.res.Resources
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A page opened under [DisplayPrefsRule] must keep its first Activity. The font scale used to land
 * about half a second after the rule had written it, and recreated the page under the running test
 * (job 158196487126, #1738: "No compose hierarchies found in the app"). And a scale written right
 * after another one must arrive: Android's own late write of the first one used to undo it.
 */
@RunWith(AndroidJUnit4::class)
class FontScaleSettleTest {
    @get:Rule val display = DisplayPrefsRule(dark = false, fontScale = 2f)

    @Test fun thePageOpenedAfterTheRuleIsNotRecreated() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            fun page(): Activity {
                var page: Activity? = null
                scenario.onActivity { page = it }
                return checkNotNull(page)
            }
            val first = page()
            assertEquals("the page's own font scale", 2f, first.resources.configuration.fontScale)
            // The late change came 0.46 s after the launch.
            SystemClock.sleep(1_500L)
            assertSame("Android recreated the page", first, page())
        }
    }

    @Test fun aScaleWrittenRightAfterAnotherOneArrives() {
        repeat(4) { round ->
            setSystemFontScale(1f)
            setSystemFontScale(2f)
            SystemClock.sleep(300L)
            assertEquals("font scale in round $round", 2f, Resources.getSystem().configuration.fontScale)
        }
    }
}
