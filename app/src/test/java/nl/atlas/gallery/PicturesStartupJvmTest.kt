package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.featuregrid.SQUARE_GRID_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * #1439: Pictures opens in real-shape day rows, or on the zoom stop chosen last, in the real
 * MainActivity. An album keeps its own squares, and neither changes the other's stop.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesStartupJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The method name says what an earlier session left behind: `…saved<STOP>` or `…legacy<columns>`. */
    private val saved = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val name = description.methodName
                prefs.edit().clear().apply {
                    Regex("saved([A-Z]+)").find(name)?.let { putString(KEY, it.groupValues[1]) }
                    Regex("legacy(\\d+)").find(name)?.let { putInt("photos", it.groupValues[1].toInt()) }
                }.commit()
                if ("Dark" in name) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in name) RuntimeEnvironment.setFontScale(2f)
                base.evaluate()
            }
        }
    }

    private val pictures = FakeMediaLibrary(List(PICTURES) { step ->
        FakePicture("IMG_1439_${step + 1}.png", "Pictures/$FOLDER/", 1_790_000_000_000L - step * 7_200_000L,
            COLORS[step % COLORS.size])
    })

    @get:Rule val chain: RuleChain = RuleChain.outerRule(pictures).around(saved).around(compose)

    private val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)

    @Test fun firstStartShowsDayRowsUnderTheHeader() = firstStart("light")
    @Test fun firstStartDark() = firstStart("dark")
    @Test fun firstStartLargeText() = firstStart("font200")

    private fun firstStart(name: String) {
        waitFor("the day rows") { tiles().size >= 8 }
        assertEquals("the stop is now Pictures' own", "MEDIUM", prefs.getString(KEY, null))
        assertTrue("no squares", !exists(hasTestTag(SQUARES)))
        assertTrue("a day heading", exists(hasTestTag("atlas-day-heading")))
        val header = bounds(HEADER)
        val heading = compose.onAllNodes(hasTestTag("atlas-day-heading")).onFirst().fetchSemanticsNode().boundsInRoot
        assertTrue("the first heading $heading starts under the header $header", heading.top >= header.bottom - 1f)
        val first = compose.onNodeWithTag(tiles().first(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("the 4:3 photo is not cropped", 4f / 3f, first.width / first.height, .05f)
        screenshot("pictures-startup-$name")
    }

    @Test fun oldThreeColumnsBecomeLargeRows_legacy3() {
        waitFor("the large rows") { tiles().size >= 2 && stateDescribed("Large rows, real shape") }
        assertEquals("LARGE", prefs.getString(KEY, null))
        assertEquals("the old value stays for albums", 3, prefs.getInt("photos", -1))
    }

    @Test fun theChosenSquaresComeBack_savedMONTH() {
        waitFor("the month squares") { stateDescribed("12 columns") }
        assertTrue("no rows", !exists(hasTestTag(ROWS)))
    }

    /** The action a rescan once silently switched off (the rows kept the old scan's number). */
    @Test fun rowsStillStepToSquaresAfterAnUnchangedRescan() {
        waitFor("the day rows") { tiles().size >= 8 }
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        waitFor("the first scan") { !vm.busy.value && !vm.publishedInventory.value.fromCache }
        val before = vm.publishedInventory.value.epoch
        compose.runOnUiThread { vm.refresh() }
        waitFor("the second scan") { vm.publishedInventory.value.epoch > before && !vm.busy.value }
        waitFor("the rows again") { tiles().size >= 8 }
        val action = compose.onNodeWithTag(ROWS).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == SQUARE_GRID_ACTION }
        compose.runOnUiThread { assertTrue("the action is accepted", action.action()) }
        waitFor("the 7-column squares") { stateDescribed("7 columns") }
        assertEquals("SMALL", prefs.getString(KEY, null))
    }

    @Test fun theViewSheetSavesTheStopAndAnAlbumKeepsItsOwn() {
        waitFor("the day rows") { tiles().size >= 8 }
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag("atlas-view-small")) }
        compose.onNodeWithTag("atlas-view-small").performClick()
        waitFor("the 7-column squares") { stateDescribed("7 columns") }
        assertEquals("SMALL", prefs.getString(KEY, null))

        openFolder()
        waitFor("the folder in its own squares") { stateDescribed("4 columns") }
        assertEquals("the folder does not touch Pictures' stop", "SMALL", prefs.getString(KEY, null))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures as it was left") { stateDescribed("7 columns") && !exists(hasTestTag("atlas-header-back")) }
    }

    /** A folder steps through its own sizes; Pictures keeps the one it was left at. After a rescan too. */
    @Test fun aFolderStepsToItsRowsAndBackWithoutTouchingPictures_savedMONTH() {
        waitFor("the month squares") { stateDescribed("12 columns") }
        openFolder()
        waitFor("the folder in its own squares") { stateDescribed("4 columns") }
        act(SQUARES, LARGER_TILES_ACTION)
        waitFor("the folder's large rows") { stateDescribed("Large rows, real shape") && tiles().size >= 2 }
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val before = vm.publishedInventory.value.epoch
        compose.runOnUiThread { vm.refresh() }
        waitFor("a rescan that finds nothing new") { vm.publishedInventory.value.epoch > before && !vm.busy.value }
        frames(60)
        act(ROWS, SQUARE_GRID_ACTION)
        waitFor("the folder's squares") { stateDescribed("7 columns") && exists(hasTestTag("atlas-header-back")) }
        assertEquals("MONTH", prefs.getString(KEY, null))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures as it was left") { stateDescribed("12 columns") && !exists(hasTestTag("atlas-header-back")) }
    }

    /** The search field is in the header, which scrolls with the rows: no letter may make it anew. */
    @Test fun theSearchFieldKeepsItsFocusInTheRowsOfAFolder() {
        openFolder()
        waitFor("the folder in its own squares") { stateDescribed("4 columns") }
        act(SQUARES, LARGER_TILES_ACTION)
        waitFor("the folder's large rows") { stateDescribed("Large rows, real shape") && tiles().size >= 2 }
        searchLetterByLetter()
    }

    @Test fun theSearchFieldKeepsItsFocusInTheRowsOfPictures() {
        waitFor("the day rows") { tiles().size >= 8 }
        searchLetterByLetter()
    }

    private fun searchLetterByLetter() {
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the field") { exists(hasTestTag(FIELD)) }
        frames(30)
        compose.onNodeWithTag(FIELD).performClick()
        fun field() = compose.onNodeWithTag(FIELD).assertIsFocused().fetchSemanticsNode().id
        val field = field()
        for (letter in "1439_7.") {
            compose.onNodeWithTag(FIELD).performTextInput(letter.toString())
            repeat(20) { frames(1); assertEquals("the same field after $letter", field, field()) }
        }
        waitFor("the one photo of that name") { tiles().size == 1 }
        compose.onNodeWithTag(FIELD).performTextInput("x")
        waitFor("a page that says nothing was found") { tiles().isEmpty() }
        frames(20)
        assertEquals("the same field on an empty page", field, field())
    }

    private fun act(tag: String, label: String) {
        val action = compose.onNodeWithTag(tag).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { assertTrue(label, action.action()) }
    }

    @Test fun foldingTheHeaderLeavesThePhotosWhereTheyAre() {
        waitFor("the day rows") { tiles().size >= 8 }
        val open = bounds(HEADER)
        // The first of these rows that lies farther down than the header is high: the header has left then.
        val row = (1..20).first { index ->
            // It goes to the top of the list, which lies under the open header.
            compose.onNodeWithTag(ROWS).performScrollToIndex(index)
            frames(40)
            bounds(HEADER).height < open.height - 10f
        }
        val tops = (compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes() +
            compose.onAllNodes(hasTestTag("atlas-day-heading"), useUnmergedTree = true).fetchSemanticsNodes())
            .map { it.positionInRoot.y }
        assertTrue("row $row stays where the open header ended (${open.bottom}): $tops",
            tops.any { abs(it - open.bottom) <= 1f })
        screenshot("pictures-startup-scrolled")
    }

    /** Turned, the rows hold more photos each: the same photo has to be there, not the same row. */
    @Test fun turningThePhoneKeepsThePhotos() {
        val line = scrolledDown()
        // The first row of a day, and one whose photos share a turned row with earlier ones.
        for (row in listOf(8, 7, 9)) {
            compose.onNodeWithTag(ROWS).performScrollToIndex(row)
            frames(40)
            val upright = firstPhoto(line)
            turn("+land")
            val shown = compose.onAllNodes(hasTestTag(upright.first), useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.boundsInRoot }.firstOrNull { it.width > 0f && it.height > 0f }
            assertTrue("${upright.first} is on the turned screen: $shown of ${tiles()}",
                shown != null && shown.top < screen().bottom && shown.bottom > bounds(HEADER).bottom)
            if (row == 8) screenshot("pictures-startup-turned")
            turn("+port")
            assertEquals("upright again, at the same height", upright, firstPhoto(line))
        }
    }

    private fun turn(way: String) {
        RuntimeEnvironment.setQualifiers(way)
        compose.activityRule.scenario.recreate()
        waitFor("the rows, $way") { tiles().size >= 4 && (screen().width > screen().height) == (way == "+land") }
        frames(60)
    }

    /** Photos added in front move every photo on, so the same row number holds others. */
    @Test fun newPhotosLeaveThePhotosInView() {
        val line = scrolledDown()
        val before = firstPhoto(line)
        repeat(12) { pictures.add(FakePicture("IMG_1439_new$it.png", "Pictures/$FOLDER/", 1_790_100_000_000L + it, COLORS[0])) }
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.runOnUiThread { vm.refresh() }
        waitFor("the scan with the new photos") { vm.publishedInventory.value.items.size == PICTURES + 12 && !vm.busy.value }
        waitFor("the rows again") { tiles().size >= 8 }
        frames(60)
        assertEquals("the same photo, where it was", before, firstPhoto(line))
    }

    /** Some rows down; answers where the list's first row starts, under the open header. */
    private fun scrolledDown(): Float {
        waitFor("the day rows") { tiles().size >= 8 }
        val line = bounds(HEADER).bottom
        compose.onNodeWithTag(ROWS).performScrollToIndex(8)
        frames(40)
        return line
    }

    /** The first photo in view and its place. */
    private fun firstPhoto(line: Float): Pair<String, Rect> = compose.onAllNodes(TILE, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }
        .filter { it.second.bottom > line + 1f }.minWith(compareBy({ it.second.top }, { it.second.left }))

    private fun screen(): Rect = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot

    private fun openFolder() {
        waitFor("the tabs") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val category = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        compose.onNode(category).performClick()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        waitFor("the folder's card") { exists(card) }
        compose.onNode(card).performClick()
        waitFor("the open folder") { exists(hasTestTag("atlas-header-back")) }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun screenshot(name: String) {
        frames(60)
        compose.onAllNodes(isRoot()).onFirst().captureRoboImage(JVM_SCREENSHOT_DIR.resolve("$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${tiles()}; " +
                "states ${compose.onAllNodes(STATED).fetchSemanticsNodes().map { it.config[SemanticsProperties.StateDescription] }}")
            frames(5)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun stateDescribed(text: String) = exists(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun tiles(): List<String> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private companion object {
        const val KEY = "photos.zoom.v1"
        const val PICTURES = 60
        const val FOLDER = "ATLAS-Start-1439"
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        const val HEADER = "atlas-scrolling-header"
        const val FIELD = "atlas-scoped-search-field"
        val COLORS = intArrayOf(0xFF2F7F86.toInt(), 0xFFB5653A.toInt(), 0xFF6A8F3C.toInt(), 0xFF7A5C9E.toInt(),
            0xFFC9A23B.toInt())
        val STATED = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                .let { it.startsWith("atlas-timeline-media-") || it.startsWith("atlas-ratio-media-") }
        }
    }
}
