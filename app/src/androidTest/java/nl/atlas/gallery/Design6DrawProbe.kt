package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * Disposable #1415 instrumentation, not an acceptance helper. No invalidate,
 * wait, clock advancement or retry is added to the original evidence call.
 * OnDraw is a traversal observation; frame-commit is a hardware renderer
 * submission observation, not proof of compositor presentation.
 */
internal class Design6DrawProbe(private val route: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var composeView: View? = null // main thread only
    private var phase = "unassigned"
    private var drawCount = 0
    private var commitCount = 0
    private var softwareDraw = false

    private fun record(message: String) {
        Log.i("ATLAS_DRAW_1415", "route=$route uptimeMs=${SystemClock.uptimeMillis()} $message")
    }

    private fun diagnostic(label: String, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            Log.e("ATLAS_DRAW_1415", "route=$route uptimeMs=${SystemClock.uptimeMillis()} $label", failure)
        }
    }

    @Composable
    fun Observe(state: String) {
        val view = LocalView.current
        DisposableEffect(view) {
            composeView = view
            val observer = view.rootView.viewTreeObserver
            val listener = ViewTreeObserver.OnDrawListener {
                if (softwareDraw) {
                    record("phase=$phase software-draw-listener (not traversal)")
                } else {
                    drawCount++
                    record("phase=$phase onDraw count=$drawCount")
                }
            }
            observer.addOnDrawListener(listener)
            onDispose {
                if (observer.isAlive) observer.removeOnDrawListener(listener)
                else view.viewTreeObserver.removeOnDrawListener(listener)
                composeView = null
            }
        }
        SideEffect {
            if (phase != state) {
                record("phase=$phase end draws=$drawCount commits=$commitCount")
                phase = state
                drawCount = 0
                commitCount = 0
                val root = view.rootView
                record("phase=$state begin hardware=${root.isHardwareAccelerated} attached=${root.isAttachedToWindow}")
                diagnostic("phase=$state registerFrameCommitCallback") {
                    if (root.isHardwareAccelerated && root.viewTreeObserver.isAlive) {
                        root.viewTreeObserver.registerFrameCommitCallback {
                            if (phase == state) commitCount++
                            record("phase=$state frameCommit callback currentPhase=$phase")
                        }
                    } else {
                        record("phase=$state frameCommit unavailable (hardware or live observer absent)")
                    }
                }
            }
        }
    }

    private fun bounds(view: View): Rect {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }

    private fun describe(view: View): String =
        "${view.javaClass.name}@${System.identityHashCode(view)} bounds=${bounds(view)} " +
            "attached=${view.isAttachedToWindow} shown=${view.isShown} " +
            "windowFocus=${view.hasWindowFocus()} focus=${view.hasFocus()} " +
            "windowVisibility=${view.windowVisibility} hardware=${view.isHardwareAccelerated} " +
            "displayId=${view.display?.displayId} token=${view.windowToken}"

    /**
     * Capture actual screen before acceptance, then a fresh screen and a
     * software-rendered Compose viewport immediately after acceptance/failure.
     * Do not substitute any of these samples for the original screenshot.
     */
    fun capture(stage: String, rule: ComposeTestRule, acceptance: () -> Unit) {
        var before: Bitmap? = null
        diagnostic("$stage before compositor") {
            record("stage=$stage before-original compositor begin")
            before = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            record("stage=$stage before-original compositor end")
        }
        try {
            acceptance()
            record("stage=$stage original acceptance passed")
        } catch (failure: Throwable) {
            Log.e("ATLAS_DRAW_1415", "route=$route stage=$stage original acceptance failed", failure)
            throw failure
        } finally {
            // Screenshot before View.draw, which may affect view display lists.
            // These are sequential, not an atomic frame pair; retain timestamps.
            diagnostic("$stage paired captures") { paired(stage) }
            diagnostic("$stage before-original image") {
                before?.let { retain("$stage-before-original-screen", it) }
            }
            before?.recycle()
            diagnostic("$stage semantics") {
                val nodes = rule.onAllNodes(SemanticsMatcher("all synthetic semantics") { true },
                    useUnmergedTree = true).fetchSemanticsNodes()
                record("stage=$stage semantics count=${nodes.size}")
                nodes.forEach { node ->
                    record("stage=$stage semantics id=${node.id} boundsInRoot=${node.boundsInRoot} config=${node.config}")
                }
            }
        }
    }

    private fun paired(stage: String) {
        var screen: Bitmap? = null
        var local: Bitmap? = null
        var viewport: Rect? = null
        try {
            diagnostic("$stage after-original compositor") {
                record("stage=$stage after-original compositor begin")
                screen = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                record("stage=$stage after-original compositor end")
            }
            diagnostic("$stage local software draw") {
                instrumentation.runOnMainSync {
                    val view = checkNotNull(composeView) { "Compose view unavailable" }
                    val root = view.rootView
                    viewport = bounds(view)
                    record("stage=$stage phase=$phase observedDraws=$drawCount observedCommits=$commitCount " +
                        "compose=${describe(view)} decor=${describe(root)}")
                    val insets = view.rootWindowInsets
                    record("stage=$stage insets=$insets")
                    softwareDraw = true
                    try {
                        record("stage=$stage software View.draw begin")
                        local = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                        view.draw(Canvas(checkNotNull(local)))
                        record("stage=$stage software View.draw end")
                    } catch (failure: Exception) {
                        local?.recycle()
                        local = null
                        Log.e("ATLAS_DRAW_1415", "route=$route stage=$stage software draw failed", failure)
                    } finally {
                        softwareDraw = false
                    }
                }
            }
            screen?.let { shot ->
                diagnostic("$stage full compositor image") {
                    record("stage=$stage original-validator=${uiEvidenceProblem(shot) ?: "nonblank, expected size"}")
                    retain("$stage-after-original-screen", shot)
                }
                diagnostic("$stage crop compositor to Compose viewport") {
                    val rect = checkNotNull(viewport) { "Compose viewport unavailable" }
                    check(rect.left >= 0 && rect.top >= 0 && rect.right <= shot.width &&
                        rect.bottom <= shot.height && rect.width() > 0 && rect.height() > 0) {
                        "Viewport $rect is outside compositor ${shot.width}x${shot.height}"
                    }
                    val crop = Bitmap.createBitmap(shot, rect.left, rect.top, rect.width(), rect.height())
                    try {
                        retain("$stage-after-original-viewport", crop)
                    } finally {
                        if (crop !== shot) crop.recycle()
                    }
                }
            }
            local?.let { diagnostic("$stage local image") { retain("$stage-software-viewport", it) } }
        } finally {
            screen?.recycle()
            local?.recycle()
        }
    }

    /**
     * Keep every diagnostic PNG in the per-test logcat artifact rather than
     * the parity screenshot directory (whose exact filename set is checked).
     * Chunk below the Android log-entry size limit, with a SHA-256 and count
     * for reconstruction. No private media: the two tests use invented state.
     */
    private fun retain(name: String, bitmap: Bitmap) {
        val readable = if (bitmap.config == Bitmap.Config.HARDWARE)
            bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        try {
            // Match the existing validator's sampling for full-screen captures;
            // the two viewport samples use the same local coordinate convention.
            val margin = readable.height * 8 / 100
            val counts = HashMap<Int, Int>()
            var samples = 0
            for (y in margin until readable.height - margin step 6) {
                for (x in 0 until readable.width step 6) {
                    val key = readable.getPixel(x, y) shr 4 and 0x0F0F0F
                    counts[key] = (counts[key] ?: 0) + 1
                    samples++
                }
            }
            val (dominant, count) = counts.maxBy { it.value }
            val png = ByteArrayOutputStream().also {
                check(readable.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG encoding failed: $name" }
            }.toByteArray()
            val sha = MessageDigest.getInstance("SHA-256").digest(png)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val chunks = Base64.encodeToString(png, Base64.NO_WRAP).chunked(2800)
            record("image=$name size=${readable.width}x${readable.height} dominant=#%06X count=$count samples=$samples others=${samples-count} bytes=${png.size} sha256=$sha chunks=${chunks.size}".format(dominant shl 4))
            chunks.forEachIndexed { index, chunk ->
                record("PNG image=$name part=${index + 1}/${chunks.size} base64=$chunk")
            }
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
    }
}
