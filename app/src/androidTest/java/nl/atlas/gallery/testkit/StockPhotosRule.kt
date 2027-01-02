package nl.atlas.gallery.testkit

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import org.junit.rules.ExternalResource

/** Shows a stock photo for every item of an invented library, always the same one for the same id. */
class StockPhotosRule : ExternalResource() {
    private lateinit var own: ImageLoader

    @OptIn(DelicateCoilApi::class)
    override fun before() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val names = requireNotNull(assets.list("trip-route")).filter { it.endsWith(".jpg") }.sorted()
        own = SingletonImageLoader.get(instrumentation.targetContext)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(instrumentation.targetContext).components {
            add(Interceptor { chain ->
                val id = chain.request.data.toString().substringAfterLast('/').toInt()
                val photo = assets.open("trip-route/" + names[id % names.size]).use(BitmapFactory::decodeStream)
                SuccessResult(photo.asImage(), chain.request, DataSource.MEMORY)
            })
        }.build())
    }

    @OptIn(DelicateCoilApi::class)
    override fun after() {
        // Not reset(): the app makes its loader once, and every later test in this process would get Coil's plain one.
        if (::own.isInitialized) SingletonImageLoader.setUnsafe(own)
    }
}
