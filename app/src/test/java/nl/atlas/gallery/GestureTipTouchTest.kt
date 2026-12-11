package nl.atlas.gallery

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import org.junit.Assert.assertEquals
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
}
