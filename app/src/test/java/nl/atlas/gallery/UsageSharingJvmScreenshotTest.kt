package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.usageupload.UsageSharing
import nl.atlas.gallery.usageupload.UsageUploadState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** USAGE-2 (#2160): quick renders of the upload and trace rows, light and dark, 100 and 200 % text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class UsageSharingJvmScreenshotTest {
    @Composable private fun Rows(upload: UsageUploadState, trace: OwnTraceState, font: Float) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
            Column(Modifier.padding(16.dp)) {
                UsageSharingRows(UsageSharing(MutableStateFlow(upload), MutableStateFlow(trace),
                    {}, { null }, { null }, {}, {}, { _, _ -> null }), onTurnedOn = {})
            }
        }
    }

    private fun shot(name: String, upload: UsageUploadState, trace: OwnTraceState, font: Float = 1f) {
        jvmScreenshot("usage-2-$name") { Rows(upload, trace, font) }
    }

    @Test fun offAndIdle() = shot("off", UsageUploadState(), OwnTraceState.Idle)
    @Test fun failedAndReady() = shot("failed-ready",
        UsageUploadState(on = true, keySet = true, lastFailure = "HTTP 401 Bad credentials"),
        OwnTraceState.Ready(File("trace-031204.perfetto-trace.gz")))
    @Test fun largeText() = shot("font200",
        UsageUploadState(on = true, keySet = true, lastFailure = "HTTP 401 Bad credentials"),
        OwnTraceState.Failed("Android profiling error 2 (rate limit, this app)"), font = 2f)
}
