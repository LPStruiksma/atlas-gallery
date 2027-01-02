package nl.atlas.gallery.featuredesign

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A long question, the phone on its side, text at 130%: both answers are there without scrolling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w832dp-h384dp-land-450dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtlasConfirmJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theAnswersStayInViewWhenTheWordsAreLong() {
        var confirmed = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                AtlasGalleryTheme(dark = false) {
                    AtlasConfirm("Before you first edit with AI",
                        "Only the photo you chose goes to the service, without its place. ".repeat(8) + "The end.",
                        "I understand", onConfirm = { confirmed++ }, onDismiss = {},
                        confirmTag = "yes", cancelTag = "no",
                        more = { androidx.compose.material3.Text("Read more") })
                }
            }
        }
        compose.onNodeWithTag("yes").assertIsDisplayed()
        compose.onNodeWithTag("no").assertIsDisplayed()
        compose.onNodeWithText("Read more").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("yes").performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }
}
