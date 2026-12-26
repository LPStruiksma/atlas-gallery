package nl.atlas.gallery

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.robolectric.Shadows
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TIPS-1 (#1650): the first touch dismisses a cue without swallowing the touch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class GestureTipTouchTest {
    private fun down() = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)

    @Test fun downIsObservedAndStillDelivered() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val original = activity.window.callback
        var observed = 0
        val stop = observeTouchDown(activity.window) { observed++ }
        assertNotSame(original, activity.window.callback)
        val event = down()
        // The wrapped callback is the activity: delivery must reach it, not be consumed here.
        activity.window.callback.dispatchTouchEvent(event)
        assertEquals(1, observed)
        // Moves and ups are not "first touch".
        val move = MotionEvent.obtain(0L, 5L, MotionEvent.ACTION_MOVE, 12f, 12f, 0)
        activity.window.callback.dispatchTouchEvent(move)
        assertEquals(1, observed)
        stop()
        assertSame(original, activity.window.callback)
        activity.window.callback.dispatchTouchEvent(down())
        assertEquals(1, observed)
    }

    @Test fun undoLeavesAForeignCallbackAlone() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stop = observeTouchDown(activity.window) {}
        val foreign = object : android.view.Window.Callback by activity.window.callback {}
        activity.window.callback = foreign
        stop()
        assertSame(foreign, activity.window.callback)
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class Prefs : android.content.SharedPreferences {
        val data = mutableMapOf<String, Any>()
        override fun getAll(): MutableMap<String, *> = data
        override fun getString(key: String?, defValue: String?) = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = data[key] as? Boolean ?: defValue
        override fun contains(key: String?) = data.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = apply { data[key!!] = value!! }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { data[key!!] = values!! }
            override fun putInt(key: String?, value: Int) = apply { data[key!!] = value }
            override fun putLong(key: String?, value: Long) = apply { data[key!!] = value }
            override fun putFloat(key: String?, value: Float) = apply { data[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { data[key!!] = value }
            override fun remove(key: String?) = apply { data.remove(key) }
            override fun clear() = apply { data.clear() }
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    /**
     * #1650 item 1: with TalkBack (touch exploration) on, the host no longer treats the
     * screen reader as an obstruction. After navigation settles it offers one polite hint,
     * worded for the control a TalkBack user can use, without taking focus.
     */
    @Test fun touchExplorationGetsOnePoliteAccessibleHint() {
        val manager = compose.activity.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE)
            as android.view.accessibility.AccessibilityManager
        Shadows.shadowOf(manager).setTouchExplorationEnabled(true)
        val prefs = Prefs()
        val session = GestureTipSession(GestureTips(prefs))
        session.tips.foreground(SystemClock.elapsedRealtime() - 61_000L)
        session.startMs = session.tips.sessionStartedAt
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                GestureTipHost(session, candidates = { listOf(GestureTips.Kind.GRID_SIZE) },
                    blocked = { false }, messages = remember { SelectionResultMessages() })
            }
        }
        compose.mainClock.advanceTimeBy(1_000L)
        // Still waiting for TalkBack to finish the screen's own announcement.
        compose.onAllNodesWithTag("atlas-gesture-tip").assertCountEquals(0)
        compose.mainClock.advanceTimeBy(SCREEN_READER_SETTLE_MS)
        compose.onNodeWithTag("atlas-gesture-tip-text", useUnmergedTree = true)
            .assertTextEquals(gestureTipAccessibleCopy(GestureTips.Kind.GRID_SIZE)!!)
        compose.onNodeWithTag("atlas-gesture-tip")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertIsNotFocused()
        // Painting it marks it shown once; the session then offers nothing else.
        compose.runOnUiThread {
            val root = compose.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(root.width.coerceAtLeast(1),
                root.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
        }
        compose.mainClock.advanceTimeBy(100L)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(true, prefs.data["shown_GRID_SIZE"])
        assertEquals(null, session.tips.choose(listOf(GestureTips.Kind.VIEWER_CLOSE),
            SystemClock.elapsedRealtime(), true))
    }

    /** A real obstruction (a dialog or sheet) still defers the cue for everyone. */
    @Test fun aBlockedScreenOffersNoHintAndConsumesNothing() {
        val prefs = Prefs()
        val session = GestureTipSession(GestureTips(prefs))
        session.tips.foreground(SystemClock.elapsedRealtime() - 61_000L)
        session.startMs = session.tips.sessionStartedAt
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                GestureTipHost(session, candidates = { listOf(GestureTips.Kind.GRID_SIZE) },
                    blocked = { true }, messages = remember { SelectionResultMessages() })
            }
        }
        compose.mainClock.advanceTimeBy(5_000L)
        compose.onAllNodesWithTag("atlas-gesture-tip").assertCountEquals(0)
        assertEquals(null, prefs.data["shown_GRID_SIZE"])
    }
}
