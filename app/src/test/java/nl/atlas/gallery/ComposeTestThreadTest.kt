package nl.atlas.gallery

import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The fact behind the picker's "onActivityResult never be called after 45000 ms" (#1933, #1679);
 * docs/testing/EMULATOR_TESTS.md, "Two clocks". The button does what the picker's Done does: look
 * something up on [Dispatchers.IO] from a coroutine of the composition, then answer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposeTestThreadTest {
    @get:Rule val compose = createComposeRule()

    @Test fun whatATapStartedOnlyGoesOnWhileTheTestIsInAComposeWait() {
        val lookup = CountDownLatch(1)
        val lookedUp = CountDownLatch(1)
        val answered = CountDownLatch(1)
        compose.setContent {
            val scope = rememberCoroutineScope()
            BasicText("Done", Modifier.testTag("done").clickable {
                scope.launch {
                    withContext(Dispatchers.IO) { lookup.await(); lookedUp.countDown() }
                    answered.countDown()
                }
            })
        }
        compose.onNodeWithTag("done").performClick()
        compose.waitForIdle()

        // The lookup returns only after the tap's own Compose wait: the slow provider.
        lookup.countDown()
        assertTrue("the lookup never ran", lookedUp.await(10, TimeUnit.SECONDS))
        // A plain wait, with the main looper still running as it is on a device: no answer.
        repeat(20) {
            assertFalse("answered outside a Compose wait", answered.await(25, TimeUnit.MILLISECONDS))
            shadowOf(Looper.getMainLooper()).idle()
        }
        // The same moment, waited for through Compose.
        compose.waitUntil(10_000L) { answered.count == 0L }
    }
}
