package nl.atlas.gallery.featuredesign

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #660: the search bar rides on the keyboard itself, so the system must not push the window up for
 * the same keyboard. On the emulator that left a band of 130 dp between the slab and the keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-450dpi")
class AtlasWindowStaysPutJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun adjust() = compose.runOnIdle {
        compose.activity.window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
    }

    @Test fun theWindowStaysPutFromBeforeTheFieldTakesFocusUntilTheBarHasGone() {
        val before = adjust()
        var open by mutableStateOf(false)
        var whenFocused = -1
        compose.setContent {
            AtlasSearchBarOverSlab(open, bar = {
                if (open) {
                    val focus = remember { FocusRequester() }
                    BasicTextField(rememberTextFieldState(), Modifier.fillMaxWidth().height(48.dp).focusRequester(focus))
                    LaunchedEffect(Unit) {
                        whenFocused = compose.activity.window.attributes.softInputMode and
                            WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
                        focus.requestFocus()
                    }
                }
            }, slab = { Box(Modifier.size(300.dp, 56.dp)) })
        }
        assertEquals("closed: the window's own mode", before, adjust())
        compose.runOnIdle { open = true }
        assertEquals("open", WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, adjust())
        assertEquals("already when the field asks for the keyboard",
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, whenFocused)
        compose.runOnIdle { open = false }
        compose.mainClock.advanceTimeBy(1_000L)
        assertEquals("closed again", before, adjust())
    }
}
