package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Opt-in proof: external Settings survives ActivityFinisher (#1166/#1168).
 * The listener must name a_ as the prior test, hide the keyboard before
 * restoring the display, and restore the original top app. Independent
 * input-method observations bracket the test boundary; the exact-head proof
 * must also corroborate the actual callback witness and its log.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AtlasRunListenerSelfTest {
    @Before fun onlyInTheProofRun() {
        assumeTrue("listener self-test runs only with $SELF_TEST_ARGUMENT=true",
            InstrumentationRegistry.getArguments().getString(SELF_TEST_ARGUMENT) == "true")
    }

    private fun fixture(focus: String = "Window{abc u0 nl.atlas.gallery/.MainActivity}",
                        sources: String = "InsetsSource id=9 type=ime visible=true"): String =
        "WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)\n" +
            "  Display: mDisplayId=0 (organized)\n  mCurrentFocus=$focus\n$sources\n"

    private fun parserFixtures() {
        val shown = fixture()
        val hidden = fixture(sources = "InsetsSource id=9 type=ime visible=false")
        val missing = fixture(sources = "")
        val unknown = ImeState.UNKNOWN
        assertEquals(ImeState.SHOWN, parseWindowSnapshot(shown).state)
        assertEquals(ImeState.HIDDEN, parseWindowSnapshot(hidden).state)
        assertEquals(ImeState.SHOWN, parseWindowSnapshot(shown +
            "mSource=InsetsSource id=9 type=ime visible=true\n").state)
        assertEquals(ImeState.SHOWN, parseWindowSnapshot(shown +
            "Display: mDisplayId=2\nmCurrentFocus=null\nInsetsSource id=1 type=ime visible=false").state)
        for (raw in listOf("", "Can't find service: window", missing,
            fixture(focus = "null"), fixture(focus = "malformed"),
            shown + "mSource=InsetsSource id=9 type=ime visible=false",
            fixture(sources = "InsetsSource id=9 type=ime visible=?"),
            fixture(sources = "InsetsSource id=9 type=ime frame=[0,0][0,0]"),
            shown + "Display: mDisplayId=2\nmCurrentFocus=Window{def u0 other/.Activity}")) {
            assertEquals(raw, unknown, parseWindowSnapshot(raw).state)
        }
        val before = parseWindowSnapshot(missing)
        val input = "mCurTokenDisplayId=0\nmFocusedWindowClient=ClientState{abc mSelfReportedDisplayId=0}\nmInputShown=false"
        assertTrue(before.fallbackEligible)
        assertFalse(parseWindowSnapshot(fixture(sources = "InsetsSource id=9 type=ime visible=?")).fallbackEligible)
        assertEquals(ImeState.HIDDEN, contextualFallback(before, input, before))
        assertEquals(unknown, contextualFallback(before, input.replace("DisplayId=0", "DisplayId=2"), before))
        assertEquals(unknown, contextualFallback(before, input.replace("false", "?"), before))
        assertEquals(unknown, contextualFallback(before, input + "\nmInputShown=true", before))
        assertEquals(unknown, contextualFallback(before, input, parseWindowSnapshot(shown)))
        assertEquals(unknown, contextualFallback(before, input,
            parseWindowSnapshot(fixture(focus = "Window{xyz u0 nl.atlas.gallery/.MainActivity}", sources = ""))))
        val baseline = DeviceBaseline.baseline()
        assertTrue(baseline.compare(baseline.copy(keyboard = unknown)).none { it.kind == DriftKind.Keyboard })
        assertTrue(baseline.compare(baseline.copy(keyboard = ImeState.SHOWN)).any { it.kind == DriftKind.Keyboard })
        // #2187: a crashed baseline app gives way to the home screen, any other app does not.
        assertTrue("home package must be known", baseline.homePackage != null)
        val onSettings = baseline.copy(topPackage = "com.android.settings", homePackage = "home.app")
        fun after(top: String) = onSettings.withHomeIfTopAppIsGone(onSettings.compare(onSettings.copy(topPackage = top)))
        assertEquals("home.app", after("home.app").topPackage)
        assertEquals(onSettings, after("other.app"))
        assertEquals(onSettings, after("com.android.settings"))
    }

    private fun independentIme(): ImeState {
        val lines = testShell("dumpsys input_method").lines().map { it.trim() }
        return when (lines.filter { it.startsWith("mInputShown=") }.singleOrNull()) {
            "mInputShown=true" -> ImeState.SHOWN
            "mInputShown=false" -> ImeState.HIDDEN
            else -> ImeState.UNKNOWN
        }
    }

    private fun externalSearch() {
        testShell("am start -W -a android.settings.SETTINGS")
        SystemClock.sleep(600)
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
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
        if (!search(root, 0)) testShell("input keyevent KEYCODE_SEARCH")
    }

    @Test fun a_leavesTheKeyboardUpAndADisplayOverride() {
        parserFixtures()
        originalTop = DeviceBaseline.focus().topPackage
        assertTrue("baseline top must be known", originalTop != null)
        assertEquals("display change requires independently hidden keyboard", ImeState.HIDDEN, independentIme())
        testShell("wm size $LEAKED_SIZE")
        val leakedUntil = SystemClock.uptimeMillis() + 5_000L
        while (DeviceBaseline.display()?.height != 2340 && SystemClock.uptimeMillis() < leakedUntil) {
            SystemClock.sleep(100L)
        }
        assertEquals("display override did not apply", 2340, DeviceBaseline.display()?.height)
        externalSearch()
        val until = SystemClock.uptimeMillis() + 15_000L
        while (independentIme() != ImeState.SHOWN && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(200L)
        }
        assertTrue("external Settings focus required", DeviceBaseline.focus().topPackage?.startsWith("com.android.settings") == true)
        assertEquals("external keyboard not independently shown", ImeState.SHOWN, independentIme())
        assertEquals("candidate must agree", ImeState.SHOWN, DeviceBaseline.keyboardState())
        Log.i(BASELINE_LOG_TAG, "self-test prior a_ external keyboard independently SHOWN; returning without hide")
    }

    @Test fun b_startsWithTheBaseline() {
        try {
            assertEquals("independent IME must be hidden", ImeState.HIDDEN, independentIme())
            assertEquals("candidate must prove hidden, not unknown", ImeState.HIDDEN, DeviceBaseline.keyboardState())
            assertEquals("original top app restored", originalTop, DeviceBaseline.focus().topPackage)
            assertTrue("display override restored",
                testShell("wm size").lines().none { it.trim().startsWith("Override size:") })
            assertFalse("display should be back at baseline", DeviceBaseline.display()?.height == 2340)
            Log.i(BASELINE_LOG_TAG, "self-test b_ independent keyboard HIDDEN and baseline top/display restored")
        } finally {
            // Cleanup a failed proof without resetting display with a shown/unknown IME.
            if (independentIme() == ImeState.SHOWN) testShell("input keyevent KEYCODE_BACK")
            if (independentIme() == ImeState.HIDDEN && testShell("wm size").contains("Override size:"))
                testShell("wm size reset")
        }
    }

    @Test fun c_failsOnPurpose() {
        fail("deliberate failure: the log must show one ATLAS_DIAG line for this test")
    }

    companion object {
        const val SELF_TEST_ARGUMENT = "atlas_listener_selftest"
        private const val LEAKED_SIZE = "1080x2340"
        private var originalTop: String? = null
    }
}
