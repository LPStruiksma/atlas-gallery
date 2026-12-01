package nl.atlas.gallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UiEvidenceHarnessTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test
    fun viewDrawnAfterDelayPassesBlankCheck() {
        compose.setContent {
            AtlasEvidenceHarness(dark = false) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context -> DelayedContentView(context, drawAfterMs = 500L) }
                )
            }
        }
        compose.waitForIdle()
        val bitmap = captureNonBlankUiEvidence("harness-delayed-draw.png")
        try {
            assertNull(uiEvidenceProblem(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun viewThatNeverDrawsFailsBlankCheckWithinFiveSeconds() {
        compose.setContent {
            AtlasEvidenceHarness(dark = false) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context -> DelayedContentView(context, drawAfterMs = null) }
                )
            }
        }
        compose.waitForIdle()
        val startedAt = SystemClock.uptimeMillis()
        val result = runCatching { captureNonBlankUiEvidence("harness-never-draws.png") }
        val elapsedMs = SystemClock.uptimeMillis() - startedAt
        val failure = result.exceptionOrNull()
        assertNotNull("Expected a screen that never draws to fail", failure)
        val message = failure?.message.orEmpty()
        assertTrue("Expected blank-frame counts in failure: $message", message.contains("is blank:"))
        assertTrue("Expected first blank frame counts in failure: $message",
            message.contains("first blank:"))
        assertTrue("Expected failure within about 5 s, took ${elapsedMs}ms",
            elapsedMs in 4_500L..10_000L)
    }
}

private class DelayedContentView(
    context: Context,
    private val drawAfterMs: Long?
) : View(context) {
    private var drawn = false
    private val backgroundPaint = Paint().apply { color = Color.rgb(0xF0, 0xF0, 0xF0) }
    private val contentPaint = Paint().apply { color = Color.rgb(0x1E, 0x4E, 0x8C) }

    init {
        if (drawAfterMs != null) {
            postDelayed({
                drawn = true
                invalidate()
            }, drawAfterMs)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)
        if (drawn) {
            canvas.drawRect(
                width * 0.2f,
                height * 0.35f,
                width * 0.8f,
                height * 0.65f,
                contentPaint
            )
        }
    }
}
