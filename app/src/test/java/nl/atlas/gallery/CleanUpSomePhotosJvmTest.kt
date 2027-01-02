package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ONE-7 (#1222) in the real MainActivity, for somebody who let Atlas see only the photos they picked. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CleanUpSomePhotosJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** One scene; [dot] makes another file of it that looks the same. */
    private fun scene(name: String, dot: Boolean) = ByteArrayOutputStream().also { out ->
        val image = Bitmap.createBitmap(90, 90, Bitmap.Config.ARGB_8888)
        for (x in 0 until 90) for (y in 0 until 90) {
            val grey = (x / 10 * 73 + y / 10 * 151) % 7 * 40
            image.setPixel(x, y, Color.rgb(grey, grey, grey))
        }
        if (dot) image.setPixel(4, 4, Color.RED)
        image.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray().let { bytes ->
        FakePicture(name, "Pictures/ATLAS-Harbour/", 1_790_000_000_000L + bytes.size, sizeBytes = bytes.size.toLong(),
            file = { held?.await(60, TimeUnit.SECONDS); bytes })
    }
    /** While this is there, no photo can be read. */
    @Volatile private var held: CountDownLatch? = null
    private val library = FakeMediaLibrary(listOf(scene("one.png", dot = false), scene("two.png", dot = true)))
    private val app = AppDriver(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private fun press(list: String, row: String) {
        app.waitFor(list) { app.exists(list) }
        app.node(list).performScrollToNode(hasTestTag(row))
        app.node(row).performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun line(name: String): String? {
        val row = hasTestTag("atlas-clean-up-$name")
        app.node("atlas-clean-up-list").performScrollToNode(row)
        return compose.onNode(row).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }.getOrNull(1)
    }

    private fun openCleanUp(images: Boolean, videos: Boolean) {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.leaveAndReturn { library.access(images, videos, selected = true) }
        app.tap("atlas-nav-albums")
        press("atlas-collections-list", "atlas-collections-clean-up")
    }

    @Test fun backInTheMiddleOfAFirstLookThatAReviewStartedGoesOnWithIt() {
        openCleanUp(images = false, videos = false)
        app.waitFor("nothing looked at yet") { app.exists("atlas-clean-up-start") }
        val reading = CountDownLatch(1).also { held = it }
        press("atlas-clean-up-list", "atlas-clean-up-similar")
        app.waitFor("the review, still looking") { app.exists("photo-dna-pairs-look") }
        app.back()
        app.waitFor("Clean up, still looking") { app.exists("atlas-clean-up") && line("similar")?.startsWith("Checking") == true }
        held = null
        reading.countDown()
        app.waitFor("their pair") { line("similar") == "1 pair" }
    }

    @Test fun accessToEverythingIsNotCalledSelected() {
        openCleanUp(images = true, videos = true)
        app.waitFor("the totals") { line("largest") != null }
        app.node("atlas-clean-up-list").performScrollToIndex(0)
        assertFalse(app.exists("atlas-clean-up-limited"))
    }

    @Test fun photosThatSomebodyPickedAreComparedToo() {
        openCleanUp(images = false, videos = false)
        app.waitFor("Clean up") { app.exists("atlas-clean-up-limited") }
        app.waitFor("the first look") { app.exists("atlas-clean-up-start") }
        app.tap("atlas-clean-up-start")
        app.waitFor("their pair") { line("similar") == "1 pair" }
        press("atlas-clean-up-list", "atlas-clean-up-similar")
        app.waitFor("the pair itself") { app.exists("photo-dna-visual-pair") }
        assertFalse(app.exists("photo-dna-pairs-look"))
        assertEquals(listOf(1L, 2L), library.ids)
        assertTrue(app.exists("atlas-photo-dna"))
    }
}
