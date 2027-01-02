package nl.atlas.gallery

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.AppDriver.Look
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.startPicturesAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-9 (#1226): the one selection bar in the Editorial look, over the licensed test photos in the
 * real MainActivity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SelectionBarLookJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(File("src/test/resources/trip-route").listFiles()!!.sortedBy { it.name }
        .mapIndexed { i, photo ->
            val bytes = photo.readBytes()
            FakePicture("IMG_1226_${photo.name}", "DCIM/Camera/", 1_790_000_000_000L - i * 660_000L, file = { bytes })
        })
    private val app = AppDriver(compose)
    private val four = object : ExternalResource() { override fun before() = startPicturesAt("MEDIUM") }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(four).around(compose)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        app.frames(60)
        Thread.sleep(300)
        app.frames(60)
        val file = File(JVM_SCREENSHOT_DIR, "select-1226-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    /** Pictures opens on rows in the photos' own shape. */
    private fun photo(id: Int) = compose.onNodeWithTag("atlas-ratio-media-$id-photo", useUnmergedTree = true)

    private fun inEveryLook(name: String, ready: () -> Unit) {
        for (look in Look.entries) {
            if (look != Look.LIGHT) app.recreate(look::apply)
            ready()
            frame("$name-${look.label}")
        }
        app.recreate(Look.LIGHT::apply)
    }

    private fun awaitLibrary() = app.waitFor("the library") {
        app.exists(GRID) && compose.onAllNodesWithTag("atlas-ratio-media-7-photo", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    private fun bounds(tag: String) = app.node(tag).fetchSemanticsNode().boundsInRoot
    private fun place(id: Int) = photo(id).fetchSemanticsNode().positionInRoot

    /** The count stands where the page's name stood; choosing and leaving move no photo. */
    @Test fun theCountTakesThePlaceOfTheNameAndTheCrossLeaves() {
        awaitLibrary()
        app.awaitStill(GRID)
        val name = bounds("atlas-header-title")
        val before = (1..8).map(::place)
        app.hold(photo(4))
        app.awaitSelection("1 selected")
        app.awaitStill(GRID)
        assertEquals("no photo moved", before, (1..8).map(::place))
        assertEquals("the count is where the name was", name.topLeft, bounds("atlas-selection-count").topLeft)
        assertEquals("at the top of the page", 0f, bounds("atlas-selection-top-bar").top, 1f)
        app.node("atlas-selection-close").assertContentDescriptionEquals("Cancel selection")
        app.tap("atlas-selection-close")
        app.awaitSelection(null)
        app.awaitStill(GRID)
        assertEquals("no photo moved back", before, (1..8).map(::place))
        assertEquals(name, bounds("atlas-header-title"))
        assertTrue("still in Pictures", app.exists(GRID))
    }

    /** Further down the count is in the bar, once; the photos have the rest of the page. */
    @Test fun theCountLeavesWithThePhotosAndStandsInTheBar() {
        awaitLibrary()
        app.recreate { RuntimeEnvironment.setQualifiers("+w360dp-h600dp-port") }
        awaitLibrary()
        app.hold(photo(4))
        app.awaitSelection("1 selected")
        val high = bounds("atlas-selection-count").height
        app.node(GRID).performScrollToIndex(4)
        app.awaitStill(GRID)
        frame("scrolled")
        assertEquals("1 selected", app.selectionTitle())
        assertTrue("in the bar, smaller", bounds("atlas-selection-count").height < high * .7f)
        assertTrue("one row", bounds("atlas-selection-count").bottom <= 60 * compose.activity.resources.displayMetrics.density)
        app.tap("atlas-selection-all")
        app.awaitSelection("22 selected")
        app.tap("atlas-selection-all")
        app.awaitSelection("Select items")
        app.node("atlas-selection-share").assertIsNotEnabled()
        frame("none")
    }

    @Test fun frames() {
        awaitLibrary()
        frame("before-selecting")
        app.hold(photo(4))
        photo(2).performClick()
        photo(7).performClick()
        inEveryLook("three") { app.awaitSelection("3 selected") }
        app.awaitSelection("3 selected")
        app.tap("atlas-selection-more")
        frame("more")
    }

    private companion object { const val GRID = "atlas-ratio-gallery" }
}
