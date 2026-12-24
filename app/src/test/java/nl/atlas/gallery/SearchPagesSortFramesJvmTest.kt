package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** SORT-1S (#177): the sorted search, album, folder, day and person pages as JVM frames. Record only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class SearchPagesSortFramesJvmTest : SortedPagesDriver() {
    @Test fun light() = pages("light")
    @Test fun dark() = pages("dark", night = true)
    @Test fun lightAt200Percent() = pages("light-font200", font = 2f)
    @Test fun darkAt200Percent() = pages("dark-font200", night = true, font = 2f)
    @Test fun landscape() = pages("landscape", landscape = true)
    @Test fun landscapeAt200Percent() = pages("landscape-font200", font = 2f, landscape = true)

    private fun pages(look: String, night: Boolean = false, font: Float = 1f, landscape: Boolean = false) {
        look(night, font, landscape)
        waitFor("Pictures") { ids().isNotEmpty() }

        makeAlbum("Summer", (20..45).toList())
        // An album, a search inside it, and its page from a photo's Details.
        openAlbum(HARBOUR)
        pick("size")
        awaitFirst(45)
        frame("album-size-$look")
        searchHere("beach")
        awaitFirst(45, 43)
        compose.onNodeWithTag(PAGE_FIELD).performImeAction()
        frame("album-search-size-$look")
        openPhoto(45)
        openFromDetails("atlas-details-open-folder", "atlas-details-folder-album")
        awaitFirst(45, 44, page = FOLDER_PAGE)
        frame("folder-size-$look")
        back()
        openFromDetails("atlas-details-open-day", "atlas-details-layer-day", opened = true)
        waitFor("the day") { ids(DAY).isNotEmpty() }
        frame("day-newest-$look")
        back()
        openFromDetails("atlas-details-in-album-name", "atlas-details-list-album", opened = true)
        waitFor("the album") { ids(LIST).isNotEmpty() }
        frame("list-newest-$look")
        back(); back(); back() // the album, the photo with its details, the search

        // The whole library.
        openSearch()
        type("beach")
        awaitFirst(newest(BEACHES)[0], newest(BEACHES)[1])
        frame("search-relevance-$look")
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        waitFor("the order menu") { exists(hasTestTag("atlas-photos-sort-menu")) }
        frame("search-menu-$look")
        compose.onNodeWithTag("atlas-media-sort-size").performClick()
        awaitFirst(59, 57)
        frame("search-size-$look")
        type("zz")
        waitFor("no results") { exists(hasText("No results", substring = true)) }
        frame("search-none-$look")
        compose.onNodeWithTag(FIELD).performTextClearance()
        type("Vera")
        waitFor("Vera is offered") { exists(hasTestTag("atlas-search-person-77")) }
        frame("search-person-$look")
        compose.onNodeWithTag("atlas-search-person-77").performSemanticsAction(SemanticsActions.OnClick)
        awaitFirst(newest(VERA)[0], newest(VERA)[1], newest(VERA)[2])
        frame("person-newest-$look")
    }

    private fun awaitFirst(vararg first: Int, page: SemanticsMatcher? = null) =
        waitFor("${first.toList()} first", { "shown ${ids(page)}" }) {
            ids(page).take(first.size) == first.toList()
        }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        frames(40) // the thumbnails
        val file = File(JVM_SCREENSHOT_DIR, "sort-177-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }
}
