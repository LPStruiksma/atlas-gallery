package nl.atlas.gallery

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.featuresearch.UtilityType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** COLLECT-1 (#576): Collections with its types and their pages in the real app, as JVM frames. Record only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesFramesJvmTest : TypePagesDriver() {
    @Test fun light() = pages("light")
    @Test fun dark() = pages("dark", night = true)
    @Test fun lightAt200Percent() = pages("light-font200", font = 2f)
    @Test fun landscape() = pages("landscape", landscape = true)
    @Test fun landscapeAt200Percent() = pages("landscape-font200", font = 2f, landscape = true)

    private fun pages(look: String, night: Boolean = false, font: Float = 1f, landscape: Boolean = false) {
        look(night, font, landscape)
        waitFor("Pictures") { ids().isNotEmpty() }
        openCollections()
        compose.onNodeWithTag(LANDING).performScrollToIndex(0)
        frame("collections-$look")
        compose.onNodeWithTag(LANDING).performScrollToNode(hasTestTag("atlas-collections-trash-row"))
        frame("collections-end-$look")
        openType(UtilityType.SELFIE)
        frame("selfies-$look")
        back()
        openType(UtilityType.LARGE_FILE)
        frame("large-$look")
        back()
        openType(UtilityType.RECENTLY_ADDED)
        frame("recent-$look")
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        waitFor("the order menu") { exists(hasTestTag("atlas-photos-sort-menu")) }
        frame("recent-menu-$look")
        compose.onNodeWithTag("atlas-media-sort-file_name").performClick()
        waitFor("the menu to close") { !exists(hasTestTag("atlas-photos-sort-menu")) }
        frame("recent-name-$look")
        back()
        openType(UtilityType.SCREENSHOT)
        searchHere("zz")
        waitFor("no match") { ids().isEmpty() }
        compose.onNodeWithTag(PAGE_FIELD).performImeAction()
        waitFor("it says so") { exists(hasText("zz", substring = true)) }
        frame("no-match-$look")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        frames(40) // the thumbnails
        val file = File(JVM_SCREENSHOT_DIR, "types-576-app-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }
}
