package nl.atlas.gallery

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import org.robolectric.RuntimeEnvironment

/**
 * The pictures of one JVM test in place of the phone's, and afterwards Atlas's own loader again.
 *
 * Never end such a test with `SingletonImageLoader.reset()`. `@After` runs while the screen is still up, and a
 * tile that asks for its picture in that moment makes Coil's default loader. `AtlasApplication` then can't install
 * its own in any later test of the process ("The singleton image loader has already been created"): 115 tests in
 * 14 classes went red that way.
 *
 * Only for tests that run with Atlas's own application.
 */
@OptIn(DelicateCoilApi::class)
internal object TestPictures {
    private var own: ImageLoader? = null

    fun use(pictures: ImageLoader) {
        if (own == null) own = SingletonImageLoader.get(RuntimeEnvironment.getApplication())
        SingletonImageLoader.setUnsafe(pictures)
    }

    fun restore() {
        val atlas = own ?: return
        own = null
        atlas.memoryCache?.clear()
        SingletonImageLoader.setUnsafe(atlas)
    }
}
