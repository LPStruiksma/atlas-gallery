package nl.atlas.gallery.testkit

import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import org.junit.rules.ExternalResource

/**
 * Around a test that shows pictures with a loader of its own, such as [StockPhotosRule]: afterwards the
 * app has its own image loader back. `SingletonImageLoader.reset()` alone leaves every later test in the
 * same process with Coil's plain loader, which knows nothing of Atlas's sharp copies or video frames.
 */
class OwnImageLoaderRule : ExternalResource() {
    private lateinit var own: ImageLoader

    override fun before() {
        own = SingletonImageLoader.get(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @OptIn(DelicateCoilApi::class)
    override fun after() = SingletonImageLoader.setUnsafe(own)
}
