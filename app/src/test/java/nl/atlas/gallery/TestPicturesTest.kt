package nl.atlas.gallery

import coil3.ImageLoader
import coil3.SingletonImageLoader
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TestPicturesTest {
    /** A tile that asks after the test's own clean-up gets Atlas's loader, so Coil makes none of its own. */
    @Test fun aLateTileGetsAtlassOwnLoader() {
        val app = RuntimeEnvironment.getApplication()
        val atlas = SingletonImageLoader.get(app)
        val pictures = ImageLoader.Builder(app).build()
        TestPictures.use(pictures)
        assertSame(pictures, SingletonImageLoader.get(app))
        TestPictures.restore()
        assertSame(atlas, SingletonImageLoader.get(app))
    }
}
