package nl.atlas.gallery.featuredesign

import android.view.Window
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST

/**
 * Gives the window the keyboard setting it had before a screen changed it. MainActivity starts without
 * one (0). Android picked pan for it when the window opened and never picks again: a return to 0 leaves
 * the changed setting in force, so pan is asked for by name (#2303).
 */
fun Window.restoreSoftInputMode(previous: Int) {
    setSoftInputMode(if (previous and SOFT_INPUT_MASK_ADJUST == 0) previous or SOFT_INPUT_ADJUST_PAN else previous)
}
