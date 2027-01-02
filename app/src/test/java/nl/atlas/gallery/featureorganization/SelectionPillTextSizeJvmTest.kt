package nl.atlas.gallery.featureorganization

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuregrid.AtlasFeatureGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SELECT-PILL-TEXT (#2287): the action pill of a selection keeps its whole labels at large text. Before
 * it, the pill had one fixed height and one line per label: from 130% on "Add to album" was shortened,
 * and at 200% the labels also lost their edges ("Add t…"). Rendered over the real grid, in a Scaffold
 * wired as MainActivity's.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
@OptIn(ExperimentalRoborazziApi::class)
class SelectionPillTextSizeJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * Which actions a page binds, in the order of the shared policy. The app's pages show [ADD], or
     * [REMOVE] in one of the user's own albums. What has no room for its words is in More (ONE-9 #1226).
     */
    private enum class Actions(val direct: List<String>, val more: List<SelectionMoreAction>) {
        ADD(listOf("Share", "Add to album", "Delete", "Favourite"),
            listOf(SelectionMoreAction("Add to album", SELECTION_ADD_TO_ALBUM_TAG) {}, CREATE)),
        REMOVE(listOf("Share", "Remove", "Delete", "Favourite"),
            listOf(SelectionMoreAction("Remove from album", SELECTION_REMOVE_FROM_ALBUM_TAG) {}, CREATE)),
        COPY_FOLDER(listOf("Share", "Delete", "Favourite", "Copy"), listOf(COPY)),
        FAVOURITE(listOf("Share", "Delete", "Favourite"),
            listOf(SelectionMoreAction("Edit with AI", "atlas-selection-ai-edit") {})),
        UNFAVOURITE(listOf("Share", "Delete", "Unfavourite"), emptyList())
    }

    private var fontScale by mutableStateOf(1f)
    private var dark by mutableStateOf(false)
    private var actions by mutableStateOf(Actions.ADD)
    /** #1196: more is selected than can be shared at once. */
    private var limit by mutableStateOf(BatchShareLimit.NONE)
    private var opened: Long? = null
    private var favourites = 0
    private val photos = List(60) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/2287/$i", "Still $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - i, isVideo = false, widthPixels = 100, heightPixels = 100)
    }

    private fun show() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(bottomBar = {
                        SamsungSelectionBottomBar(3, enabled = true, allFavourite = actions == Actions.UNFAVOURITE,
                            onShare = {}, onTrash = {}, onFavourite = { favourites++ }, moreActions = actions.more,
                            shareLimit = batchShareLimitText(limit))
                    }) { insets ->
                        CompositionLocalProvider(LocalAtlasBottomChrome provides insets.calculateBottomPadding(),
                            LocalGalleryPublicationEpoch provides 2287L) {
                            Box(Modifier.fillMaxSize()) {
                                AtlasFeatureGrid(photos, rememberLazyGridState(), busy = false,
                                    onOpen = { opened = it.id }, modifier = Modifier.fillMaxSize(),
                                    catalogueEpoch = 2287L, showViewAs = false)
                            }
                        }
                    }
                }
            }
        }
        compose.waitUntil(20_000L) { compose.onAllNodesWithTag(GRID).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private val density get() = compose.activity.resources.displayMetrics.density

    /** The labels in the pill, from left to right, as they were laid out. */
    private fun labels(): List<Pair<Rect, TextLayoutResult>> =
        compose.onAllNodes(hasAnyAncestor(hasTestTag("atlas-selection-pill")) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true).fetchSemanticsNodes().map { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(results)
            node.boundsInRoot to results.single()
        }.sortedBy { it.first.left }

    private fun lineWidth(text: TextLayoutResult, line: Int) = text.getLineRight(line) - text.getLineLeft(line)

    private fun assertWholeLabels(at: String) {
        val pill = bounds("atlas-selection-pill")
        val found = labels()
        val shown = found.map { it.second.layoutInput.text.text }
        assertEquals("$at: in the order of the policy", actions.direct.filter { it in shown }, shown - "More")
        assertTrue("$at: Share and Delete are always there: $shown", "Share" in shown && "Delete" in shown)
        if (fontScale <= 1f) assertEquals("$at: all of them", actions.direct, shown - "More")
        // What the bar leaves out is in More, never gone.
        if (shown.size < actions.direct.size || actions == Actions.ADD) assertTrue("$at: $shown", "More" in shown)
        for ((box, text) in found) {
            val words = text.layoutInput.text.text
            val label = "$at: \"$words\""
            // Not hasVisualOverflow: Compose reports that for any label narrower than its paragraph.
            assertFalse("$label is cut off", text.didOverflowHeight ||
                (0 until text.lineCount).any { text.isLineEllipsized(it) || lineWidth(text, it) > box.width + 1f } ||
                text.getLineEnd(text.lineCount - 1, visibleEnd = true) != words.length)
            assertTrue("$label has ${text.lineCount} lines", text.lineCount <= 2)
            // A line ends with its text or between two words, never inside one.
            for (line in 0 until text.lineCount - 1) assertTrue("$label breaks a word",
                words[text.getLineEnd(line) - 1] == ' ' || words[text.getLineEnd(line)] == ' ')
            assertTrue("$label $box stands in the pill $pill", box.top >= pill.top && box.bottom <= pill.bottom &&
                box.left >= pill.left && box.right <= pill.right)
            assertTrue("$label is laid out as high as it is drawn", text.size.height <= box.height + 1f)
        }
        for ((left, right) in found.zipWithNext())
            assertTrue("$at: labels keep apart", left.first.right <= right.first.left)
        for (tag in listOf("atlas-selection-share", "atlas-selection-trash", "atlas-selection-more",
            "atlas-selection-transfer", "atlas-selection-favourite")) {
            val button = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.boundsInRoot ?: continue
            assertTrue("$at: $tag $button is a target of 48 dp",
                button.width >= 48 * density - 1 && button.height >= 48 * density - 1)
        }
    }

    private fun everyTextSize(at: String, sets: List<Actions> = Actions.entries) {
        for (scale in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) for (choice in sets) {
            compose.runOnIdle { fontScale = scale; actions = choice }
            compose.waitForIdle()
            assertWholeLabels("$at, text $scale, $choice")
        }
    }

    @Test fun everyLabelIsWholeOnAPhone() { show(); everyTextSize("portrait") }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi")
    fun everyLabelIsWholeOnASmallPhone() {
        show()
        everyTextSize("320 dp")
    }

    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun everyLabelIsWholeInLandscape() { show(); everyTextSize("landscape") }

    /** At normal text every name is on one line, and the bar as high as the tab bar it takes the place of. */
    @Test fun atNormalTextTheBarIsAsHighAsTheTabBar() {
        show()
        for (choice in Actions.entries) {
            compose.runOnIdle { actions = choice }
            compose.waitForIdle()
            val pill = bounds("atlas-selection-pill")
            assertEquals("$choice", 60 * density, pill.height, 1f)
            assertEquals("$choice", 76 * density, bounds("atlas-selection-bottom-bar").height, 2f)
            assertTrue("$choice", labels().all { it.second.lineCount == 1 })
        }
    }

    /** More says what the bar had no room for, and that does the same thing. */
    @Test fun whatTheBarLeavesOutIsInMore() {
        show()
        compose.runOnIdle { fontScale = 2f }
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-selection-favourite").assertDoesNotExist()
        compose.onNodeWithTag("atlas-selection-more").performClick()
        compose.onNodeWithTag("atlas-selection-more-menu").assertExists()
        compose.onNodeWithTag("atlas-selection-create").assertExists()
        compose.onNodeWithTag("atlas-selection-more-favourite").performClick()
        compose.waitForIdle()
        assertEquals(1, favourites)
        compose.onNodeWithTag("atlas-selection-more-menu").assertDoesNotExist()
    }

    /** Delete stays where it is known however little room there is; the others go from the end. */
    @Test fun theLastActionsGoToMoreAndNeverDelete() {
        val all = listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM, MediaAction.DELETE, MediaAction.FAVOURITE)
        fun fits(room: Int, more: Boolean = true) = actionsThatFit(all, room, more) { 50 }
        assertEquals(all, fits(250))
        assertEquals(all, fits(200, more = false))
        assertEquals(all.take(3), fits(249))
        assertEquals(listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM, MediaAction.DELETE), fits(200, more = true))
        assertEquals(listOf(MediaAction.SHARE, MediaAction.DELETE), fits(199))
        assertEquals(listOf(MediaAction.DELETE), fits(0))
    }

    /** The page's last photo, scrolled to the end, lies above the pill and takes a tap. */
    private fun assertLastRowClears(at: String) {
        compose.onNodeWithTag(GRID).performScrollToIndex(photos.lastIndex)
        repeat(3) { compose.onNodeWithTag(GRID).performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val last = bounds(LAST)
        val pill = bounds(if (limit == BatchShareLimit.NONE) "atlas-selection-pill" else SHARE_LIMIT)
        assertTrue("$at: the last photo $last clears the pill $pill", last.bottom <= pill.top + 0.5f)
        opened = null
        compose.onNodeWithTag(LAST).performTouchInput { down(Offset(width / 2f, height - 4f)); up() }
        compose.waitForIdle()
        assertEquals("$at: a tap on its lower edge", 59L, opened)
    }

    @Test fun theLastRowScrollsClearOfATallerPill() {
        show()
        for (scale in listOf(1f, 1.3f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            compose.waitForIdle()
            assertLastRowClears("portrait, text $scale")
        }
    }

    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun theLastRowScrollsClearInLandscape() {
        show()
        for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            compose.waitForIdle()
            assertLastRowClears("landscape, text $scale")
        }
    }

    /** #1196: the line that says why Share is off stands whole above the pill, whose labels stay whole too. */
    private fun shareLimitStandsAboveThePill(at: String) {
        show()
        for (scale in listOf(1f, 1.3f, 2f)) for (reached in listOf(BatchShareLimit.COUNT, BatchShareLimit.SIZE)) {
            compose.runOnIdle { fontScale = scale; limit = reached }
            compose.waitForIdle()
            val now = "$at, text $scale, $reached"
            assertWholeLabels(now)
            val line = bounds(SHARE_LIMIT)
            val laidOut = mutableListOf<TextLayoutResult>()
            compose.onNodeWithTag(SHARE_LIMIT).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!(laidOut)
            assertFalse("$now: the line is cut off", laidOut.single().didOverflowHeight ||
                laidOut.single().size.height > line.height + 1f)
            assertTrue("$now: the line $line is above the pill", line.bottom < bounds("atlas-selection-pill").top)
            assertTrue("$now: the line $line is on the screen", line.top >= 0f && line.left >= 0f &&
                line.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
            compose.onNodeWithTag("atlas-selection-share").assertIsNotEnabled()
            compose.onNodeWithTag("atlas-selection-trash").assertIsEnabled()
            assertLastRowClears(now)
        }
    }

    @Test fun theShareLimitAndEveryLabelAreWhole() = shareLimitStandsAboveThePill("portrait")

    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun theShareLimitAndEveryLabelAreWholeInLandscape() = shareLimitStandsAboveThePill("landscape")

    @Test fun theRoomIsSharedEvenlyUntilAWordNeedsMore() {
        assertEquals(listOf(82, 82, 82, 82), pillActionWidths(328, listOf(60, 48, 82, 48)))
        assertEquals("the long word gets its room", listOf(66, 72, 121, 69), pillActionWidths(328, listOf(55, 61, 110, 58)))
        assertEquals("never more than there is", 200, pillActionWidths(200, listOf(100, 100, 100)).sum())
        assertEquals(listOf(34, 33, 33), pillActionWidths(100, listOf(10, 10, 10)).sortedDescending())
        assertEquals(emptyList<Int>(), pillActionWidths(100, emptyList()))
    }

    // Frames

    private fun frame(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        compose.onRoot().captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    @Test fun frames() {
        show()
        frame("pill-2287-light")
        compose.runOnIdle { fontScale = 1.3f }
        frame("pill-2287-font130")
        compose.runOnIdle { fontScale = 2f }
        frame("pill-2287-font200")
        compose.runOnIdle { actions = Actions.FAVOURITE }
        frame("pill-2287-favourite-font200")
        compose.runOnIdle { actions = Actions.ADD; dark = true }
        frame("pill-2287-dark-font200")
        compose.runOnIdle { fontScale = 1f }
        frame("pill-2287-dark")
        compose.runOnIdle { dark = false; fontScale = 2f }
        compose.waitForIdle()
        assertLastRowClears("the frame")
        frame("pill-2287-last-row-font200")
        compose.runOnIdle { limit = BatchShareLimit.COUNT }
        frame("pill-2287-share-limit-font200")
        compose.runOnIdle { dark = true }
        frame("pill-2287-share-limit-dark-font200")
    }

    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun framesInLandscape() {
        show()
        frame("pill-2287-landscape")
        compose.runOnIdle { fontScale = 2f }
        frame("pill-2287-landscape-font200")
        compose.runOnIdle { limit = BatchShareLimit.COUNT }
        frame("pill-2287-share-limit-landscape-font200")
    }

    private companion object {
        const val GRID = "atlas-feature-grid"
        const val LAST = "atlas-grid-media-59-photo"
        const val SHARE_LIMIT = "atlas-selection-share-limit"
        const val LANDSCAPE = "w780dp-h360dp-land-480dpi"
        val COPY = SelectionMoreAction("Copy to folder", "atlas-selection-copy-to-album") {}
        val CREATE = SelectionMoreAction("Create", "atlas-selection-create") {}
    }
}
