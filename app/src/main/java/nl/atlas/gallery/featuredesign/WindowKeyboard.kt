package nl.atlas.gallery.featuredesign

import android.view.Window

/**
 * Gives the window the keyboard setting it had before a screen changed it. Not
 * [Window.setSoftInputMode]: that one skips 0, "not set", which is what the app's window has (#2303).
 */
fun Window.restoreSoftInputMode(previous: Int) {
    attributes = attributes.apply { softInputMode = previous }
}
