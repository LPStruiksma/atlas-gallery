package nl.atlas.gallery

import android.os.Looper
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * Runs what a Compose test leaves on the main thread, once its activity is closed.
 *
 * Compose has one main dispatcher for the whole test process and posts to it
 * once until that post has run. A page that is disposed may still write state
 * (an open search bar resets its height), which posts; Robolectric then drops
 * the post with the looper, and every later `jvmScreenshot` in the process
 * waits for a frame that never comes (AtlasBottomSearchFramesJvmTest: "the
 * stand-in keyboard reached Compose"). Make it the outermost rule:
 * `@get:Rule(order = -2)`, as an unordered rule already has -1.
 */
class DrainMainLooperRule : ExternalResource() {
    override fun after() = shadowOf(Looper.getMainLooper()).idle()
}
