package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment

/**
 * SORT-1R (#177): what the JVM tests of the sorted screens share. Forty invented photos whose
 * similarity, date, size and name orders all differ, licence-clean stock pictures for them
 * (docs/design/trash-1-preflight), an empty sort store, and the order line's controls.
 */
internal class SortScreensRule(private val compose: ComposeContentTestRule) : ExternalResource() {
    val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)
    var dark by mutableStateOf(false)

    @OptIn(DelicateCoilApi::class)
    override fun before() {
        // Pictures' own choice must neither leak into these screens nor change with them.
        prefs.edit().clear().putString("pictures.key", "SIZE").commit()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(Interceptor { chain ->
                    val id = chain.request.data.toString().substringAfterLast('/').toLong()
                    SuccessResult(stock(id).asImage(), chain.request, DataSource.MEMORY)
                })
            }.build())
    }

    @OptIn(DelicateCoilApi::class)
    override fun after() = SingletonImageLoader.reset()

    private val restoration = StateRestorationTester(compose)

    /** Saves the screen's state, drops the screen and builds it again, as a rotation does. */
    fun rotate() = restoration.emulateSavedInstanceStateRestore()

    private var accent = 0

    fun show(content: @Composable () -> Unit) = restoration.setContent {
        AtlasGalleryTheme(dark = dark) {
            accent = MaterialTheme.colorScheme.primary.toArgb()
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize().padding(top = 24.dp)) { content() }
            }
        }
    }

    fun openMenu() { compose.onNodeWithTag("atlas-photos-sort").performClick() }

    fun choose(key: String) { compose.onNodeWithTag("atlas-media-sort-$key").performClick() }

    fun pick(key: String) { openMenu(); choose(key) }

    fun flip() { compose.onNodeWithTag("atlas-photos-sort-direction").performClick() }

    fun assertLine(text: String) {
        compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals("Sort: $text")
    }

    fun has(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** Whether anything in the node [tag] is drawn in the theme's accent colour, as an active control is. */
    fun drawsInAccent(tag: String): Boolean {
        val file = File.createTempFile("atlas-$tag", ".png")
        compose.onNodeWithTag(tag).captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        val image = checkNotNull(BitmapFactory.decodeFile(file.path)) { "no capture of $tag" }
        file.delete()
        return (0 until image.height).any { y -> (0 until image.width).any { x -> image.getPixel(x, y) == accent } }
    }

    /** What [read] finds in each tile, in reading order: row by row, left to right. */
    fun <T : Any> tiles(property: String, read: (androidx.compose.ui.semantics.SemanticsConfiguration) -> T?): List<T> =
        compose.onAllNodes(SemanticsMatcher(property) { read(it.config) != null }, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .map { read(it.config)!! }

    fun tagged(prefix: String): List<Int> = tiles("tag $prefix*") { config ->
        config.getOrElseNullable(SemanticsProperties.TestTag) { null }
            ?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.toIntOrNull()
    }

    /** Types [text] in the screen's own search, which narrows the list on this screen. */
    fun filter(text: String) {
        if (!has(FIELD)) compose.onNodeWithTag("atlas-search-expand").performClick()
        compose.onNodeWithTag(FIELD).performTextInput(text)
    }

    /**
     * [show]s a screen whose kept order cannot get ready, as on a slow phone: every worker that
     * could sort is busy until the check is done. It must wait with the shared loading state,
     * quiet for 300 ms, and without its [grid].
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun assertLoadsQuietlyUntilSorted(
        grid: String, loading: String = "atlas-quiet-loading", content: @Composable () -> Unit
    ) {
        val workers = maxOf(2, Runtime.getRuntime().availableProcessors())
        val busy = CountDownLatch(workers)
        val sorted = CountDownLatch(1)
        repeat(workers) { GlobalScope.launch(Dispatchers.Default) { busy.countDown(); sorted.await() } }
        try {
            check(busy.await(20, TimeUnit.SECONDS)) { "${busy.count} of $workers workers were not free" }
            compose.mainClock.autoAdvance = false
            show(content)
            compose.mainClock.advanceTimeByFrame()
            assertTrue("a loading state while the order is worked out", has(loading))
            assertFalse("no grid without its order", has(grid))
            assertFalse("nothing flashes in the first moments", has("atlas-quiet-loading-line"))
            compose.mainClock.advanceTimeBy(400L)
            assertTrue("then it says that it loads", has("atlas-quiet-loading-line"))
        } finally {
            sorted.countDown()
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(10_000L) { has(grid) }
        assertFalse("the loading state makes way", has(loading))
    }

    fun <T> await(expected: T, read: () -> T) {
        try {
            compose.waitUntil(10_000L) { read() == expected }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("expected $expected, on screen ${read()}", timeout)
        }
    }

    companion object {
        const val NOW = 1_765_000_000L
        private const val FIELD = "atlas-scoped-search-field"

        /** Newest first is 1, 2, 3...; size and similarity each run their own way through the ids. */
        fun photo(n: Int, video: Boolean = false) = MediaRecord(
            id = n.toLong(), uri = uri(n, video), name = "IMG_%02d.%s".format(n, if (video) "mp4" else "jpg"),
            relativePath = "DCIM/Camera/", sizeBytes = (n * 7 % 41 + 1) * 100_000L,
            takenAtMillis = (NOW - n * 86_400L) * 1_000L, isVideo = video,
            modifiedAtSeconds = NOW - n * 13 % 41 * 86_400L, volumeName = "external_primary",
            widthPixels = if (n % 3 == 1) 3000 else 4000, heightPixels = if (n % 3 == 1) 4000 else 3000)

        fun uri(n: Int, video: Boolean = false) =
            "content://media/external_primary/${if (video) "video" else "images"}/media/$n"

        /** Best match first. */
        fun ranked(ids: Iterable<Int>) = ids.sortedBy { it * 11 % 41 }

        private val names = listOf("p42", "p63", "p77", "p82", "p95", "p103", "p106", "p160", "p225",
            "p292", "p365", "p431", "s-bay", "s-cliff", "s-coast", "s-falls", "s-hills", "s-river")
        private val pictures = HashMap<Int, Bitmap>()

        fun stock(id: Long): Bitmap = pictures.getOrPut((id % names.size).toInt()) {
            val file = File("../docs/design/trash-1-preflight/photos", names[(id % names.size).toInt()] + ".jpg")
            checkNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })) {
                "no photo ${file.absolutePath}"
            }
        }
    }
}
