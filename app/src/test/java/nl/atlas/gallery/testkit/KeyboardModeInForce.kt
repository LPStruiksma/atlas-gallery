package nl.atlas.gallery.testkit

import android.app.Activity
import android.view.WindowManager.LayoutParams

/**
 * What a keyboard does to this window now: resize or pan. Android decides on its own copy of the window's
 * setting, in ViewRootImpl. `window.attributes` only says what the app asked for last, and Android does
 * not follow a return to 0 there (#2303). On the main thread.
 */
fun Activity.keyboardModeInForce(): Int {
    val attributes = Class.forName("android.view.ViewRootImpl").getDeclaredField("mWindowAttributes")
    attributes.isAccessible = true
    return (attributes.get(window.decorView.rootView.parent) as LayoutParams).softInputMode and
        LayoutParams.SOFT_INPUT_MASK_ADJUST
}
