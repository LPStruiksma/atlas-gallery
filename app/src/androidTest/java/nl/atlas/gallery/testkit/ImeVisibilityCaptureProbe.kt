package nl.atlas.gallery.testkit

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runner.notification.RunListener
import org.junit.runners.MethodSorters
import java.io.File

// Disposable #1166 evidence only. No visibility parser or production behavior.
private object ImeCapture {
    const val TAG = "ATLAS_IME_CAPTURE"
    val inst get() = InstrumentationRegistry.getInstrumentation()
    val enabled get() = InstrumentationRegistry.getArguments().getString("atlas_ime_capture") == "true"
    val dir get() = File(inst.targetContext.filesDir, "ime-capture").apply { mkdirs() }
    fun mark(message: String) {
        val line = "uptime_ms=${SystemClock.uptimeMillis()} wall_ms=${System.currentTimeMillis()} $message"
        Log.i(TAG, line)
        File(dir, "timeline.txt").appendText(line + "\n")
    }

    data class Ref(val inset: Int?, val visible: Boolean?, val focused: Boolean,
                   val display: Int?, val resumed: Int) {
        fun state(): String = when {
            !focused || resumed == 0 || inset == null -> "UNKNOWN"
            inset > 0 && visible == true -> "SHOWN"
            inset == 0 && visible == false -> "HIDDEN"
            else -> "UNKNOWN"
        }
    }

    fun reference(view: View?): Ref {
        var result: Ref? = null
        inst.runOnMainSync {
            val insets = view?.rootWindowInsets
            result = Ref(insets?.getInsets(WindowInsets.Type.ime())?.bottom,
                insets?.isVisible(WindowInsets.Type.ime()), view?.hasWindowFocus() == true,
                view?.display?.displayId,
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).size)
        }
        return requireNotNull(result)
    }

    fun stable(view: View, expected: String): Ref {
        val deadline = SystemClock.uptimeMillis() + 15_000
        var last = reference(view)
        var since = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(100)
            val now = reference(view)
            if (now != last) {
                last = now
                since = SystemClock.uptimeMillis()
            }
            if (now.state() == expected && SystemClock.uptimeMillis() - since >= 400) return now
        }
        mark("stable_reference_timeout expected=$expected last=$last")
        return last
    }

    // Shell exit marker is metadata, not a candidate visibility signal. Retain all output.
    fun dump(name: String, command: String) {
        val start = SystemClock.uptimeMillis()
        val raw = runCatching {
            testShell("sh -c '$command 2>&1; rc=\$?; echo __CAPTURE_EXIT__=\$rc'")
        }
        val end = SystemClock.uptimeMillis()
        val output = raw.getOrElse { "shell exception: ${it.javaClass.simpleName}: ${it.message}" }
        val exit = output.lineSequence().lastOrNull()?.takeIf { it.startsWith("__CAPTURE_EXIT__=") }
            ?.substringAfter('=') ?: "UNKNOWN"
        File(dir, "$name.txt").writeText(output + "\n")
        mark("dump=$name command=$command start=$start end=$end duration_ms=${end-start} exit=$exit")
    }

    fun screenshot(name: String) {
        val start = SystemClock.uptimeMillis()
        val bitmap = runCatching { inst.uiAutomation.takeScreenshot() }.getOrNull()
        if (bitmap == null) {
            mark("screenshot=$name unavailable")
            return
        }
        try {
            val saved = File(dir, "$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            mark("screenshot=$name saved=$saved start=$start end=${SystemClock.uptimeMillis()}")
        } finally {
            bitmap.recycle()
        }
    }

    fun paired(name: String, view: View?, expected: String? = null) {
        val before = reference(view)
        mark("sample=$name before=$before expected=${expected ?: "UNKNOWN"}")
        screenshot("$name-before")
        dump("$name-window", "dumpsys -t 5 window displays")
        dump("$name-input", "dumpsys -t 5 input_method")
        screenshot("$name-after")
        val after = reference(view)
        val state = if (expected != null && before == after && before.state() == expected)
            expected else "UNKNOWN"
        mark("sample=$name after=$after reference=$state (external/transient or changed brackets remain UNKNOWN)")
    }

    // A one-shot external synthetic Settings search attempt, never part of routine
    // listener polling. No typed data, no network or settings changes.
    fun externalSearch() {
        val launched = testShell("am start -W -a android.settings.SETTINGS")
        mark("external_launch=$launched")
        SystemClock.sleep(600)
        val root = inst.uiAutomation.rootInActiveWindow
        fun search(node: AccessibilityNodeInfo?, depth: Int): Boolean {
            if (node == null || depth > 12) return false
            val label = listOf(node.text, node.contentDescription).joinToString(" ")
            if (node.packageName?.toString() == "com.android.settings" &&
                label.contains("search settings", ignoreCase = true)) {
                var target: AccessibilityNodeInfo? = node
                repeat(4) {
                    val current = target ?: return false
                    if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        return true
                    target = current.parent
                }
            }
            for (index in 0 until node.childCount) {
                if (search(node.getChild(index), depth + 1)) return true
            }
            return false
        }
        val clicked = runCatching { search(root, 0) }.getOrDefault(false)
        if (!clicked) testShell("input keyevent KEYCODE_SEARCH")
        mark("external_search_clicked=$clicked fallback_key_search=${!clicked}; visual evidence required")
        SystemClock.sleep(1200)
    }
}

// These observers surround the real registered AtlasRunListener. They do not
// invoke it, modify it, replace its callbacks, or force any candidate verdict.
// The timeline + RC5_CALLBACK log must establish the actual order.
class ImeCaptureBeforeListener : RunListener() {
    override fun testStarted(description: Description) {
        if (ImeCapture.enabled && description.methodName == "c_observeAfterActualTeardown") {
            ImeCapture.mark("before_listener test=${description.methodName} previous=b_externalAttempt")
            ImeCapture.screenshot("callback-before")
            ImeCapture.mark("before_listener reference=${ImeCapture.reference(null)} (external UNKNOWN until visual inspection)")
        }
    }
}

class ImeCaptureAfterListener : RunListener() {
    override fun testStarted(description: Description) {
        if (ImeCapture.enabled && description.methodName == "c_observeAfterActualTeardown") {
            ImeCapture.mark("after_listener test=${description.methodName}")
            ImeCapture.screenshot("callback-after")
            ImeCapture.mark("after_listener reference=${ImeCapture.reference(null)}")
        }
    }
}

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ImeVisibilityCaptureProbe {
    @Before fun optIn() = assumeTrue(ImeCapture.enabled)

    @Test fun a_controlledField() {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            lateinit var field: EditText
            scenario.onActivity { activity ->
                activity.window.setDecorFitsSystemWindows(false)
                activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                field = EditText(activity)
                activity.setContentView(field)
                field.requestFocus()
                field.windowInsetsController?.show(WindowInsets.Type.ime())
            }
            // One explicit re-request after the window attaches.
            SystemClock.sleep(600)
            scenario.onActivity {
                field.windowInsetsController?.show(WindowInsets.Type.ime())
                it.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            ImeCapture.mark("controlled_shown_stable=${ImeCapture.stable(field, "SHOWN")}")
            ImeCapture.paired("known-shown", field, "SHOWN")
            scenario.onActivity { field.windowInsetsController?.hide(WindowInsets.Type.ime()) }
            ImeCapture.mark("controlled_hidden_stable=${ImeCapture.stable(field, "HIDDEN")}")
            ImeCapture.paired("known-hidden", field, "HIDDEN")
        } finally {
            scenario.close()
        }
        ImeCapture.paired("no-resumed-atlas", null)
        // Negative control is explicitly NOT actual candidate visibility evidence.
        ImeCapture.dump("unsupported-command", "dumpsys -t 5 atlas_nonexistent_capture_service")
        File(ImeCapture.dir, "unknown-controls.txt").writeText(
            "Synthetic negative controls only; no parser or inferred false.\n" +
            "absent field: UNKNOWN\nmalformed field mInputShown=?: UNKNOWN\n" +
            "unsupported command / missing output: UNKNOWN\n")
    }

    @Test fun b_externalAttempt() {
        // Leave the external Settings search alone at the actual test boundary.
        // ActivityFinisher may close Atlas windows; we do not bypass it.
        ImeCapture.externalSearch()
        ImeCapture.paired("external-before-teardown", null)
        ImeCapture.screenshot("external-last-before-test-return")
        ImeCapture.mark("prior_test=b_externalAttempt returning without hide; verify screenshots and callback order")
    }

    @Test fun c_observeAfterActualTeardown() {
        try {
            ImeCapture.paired("after-callback", null)
            ImeCapture.mark("persistent witness not asserted: inspect prior/callback-before/callback-after screenshots and real listener drift log; if absent or ambiguous report UNKNOWN")
        } finally {
            testShell("input keyevent KEYCODE_BACK")
            testShell("input keyevent KEYCODE_HOME")
        }
    }
}
