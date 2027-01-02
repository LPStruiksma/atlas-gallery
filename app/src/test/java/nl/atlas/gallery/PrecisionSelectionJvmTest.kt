package nl.atlas.gallery

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuregrid.PRECISION_FOCUS_TAG
import nl.atlas.gallery.featuregrid.PRECISION_PILL_TAG
import nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #1441 in the real MainActivity: "Select precisely" in the month overview, over invented pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PrecisionSelectionJvmTest : PrecisionDriver("MONTH", 12) {
    @Test fun theButtonGoesToTheMiddlePhotoAndSelectsNothing() {
        scrollSome()
        val before = places()
        val middle = nearestToTheMiddle(before)
        enter()
        assertFalse("nothing is selected", exists(COUNT))
        assertEquals("the photo from the middle", middle, focused())
        assertEquals("at the same height", before.getValue(middle).y, places().getValue(middle).y, 3f)
        compose.onNode(tile(middle), useUnmergedTree = true).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            .assertIsNotSelected()

        val (one, two) = places().keys.toList().let { it[16] to it[24] }
        tap(one)
        waitFor("one") { exists(COUNT and hasText("1 selected")) }
        compose.onNode(tile(one), useUnmergedTree = true).assertIsSelected()
        tap(two)
        waitFor("two") { exists(COUNT and hasText("2 selected")) }
        assertFalse("no photo opened", exists(hasTestTag("atlas-viewer")))

        back()
        arrive(before)
        assertTrue("the selection came along", exists(COUNT and hasText("2 selected")))
        back()
        waitFor("no selection") { !exists(COUNT) }
        assertEquals("still the same overview", before, places())
    }

    /** Under the header the button lay on the first photos, and no scrolling could free them. */
    @Test fun theButtonKeepsNoPhotoFromTheFinger() = theLastRowEndsAboveTheButton("light-100")

    @Test fun norWithLargeText() {
        look(false, 2f)
        theLastRowEndsAboveTheButton("light-200")
    }

    private fun theLastRowEndsAboveTheButton(look: String) {
        waitFor("the overview") { exists(PILL) }
        repeat(2) { visit ->
            if (visit == 1) enter()
            val shown = places()
            assertTrue("the button stands below the first row", buttonTop() > shown.values.first().y)
            compose.onNodeWithTag(GRID).performScrollToIndex(MANY_IDS.size)
            frames(20)
            val (last, _) = places().entries.maxBy { it.value.y }
            val bottom = compose.onNode(tile(last), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
            assertTrue("the last row ($bottom) ends above the button (${buttonTop()})", bottom <= buttonTop())
            frame("precision-1441-month-end${if (visit == 1) "-focus" else ""}-$look")
        }
    }


    @Test fun theReturnButtonBringsChangesOfAnEarlierSelectionAlong() {
        scrollSome()
        val before = places()
        val pressed = before.keys.toList()[40]
        compose.onNode(tile(pressed), useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("a selection") { exists(COUNT and hasText("1 selected")) }
        assertEquals("a long press stays in the overview", before.keys, places().keys)
        enter()
        assertEquals("the pressed photo, still in view", pressed, focused())
        compose.onNode(tile(pressed), useUnmergedTree = true).assertIsSelected()
        tap(pressed)
        tap(places().keys.toList()[20])
        tap(places().keys.toList()[21])
        waitFor("two others") { exists(COUNT and hasText("2 selected")) }
        // Somewhere else by now: the way back is still to where it was.
        repeat(3) { drag() }
        compose.onNodeWithTag(PRECISION_PILL_TAG).performClick()
        arrive(before)
        assertTrue(exists(COUNT and hasText("2 selected")))
    }

    @Test fun aPhotoPressedAtTheFootOfTheScreenIsPointedOutAboveTheButton() {
        scrollSome()
        val before = places()
        // Beside the button, at its height.
        val pressed = before.entries.last { it.value.y < buttonTop() + 60f && it.value.x > 700f && it.value.x < 900f }.key
        compose.onNode(tile(pressed), useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("a selection") { exists(COUNT and hasText("1 selected")) }
        enter()
        assertEquals(pressed, focused())
        val edge = compose.onAllNodes(hasTestTag(PRECISION_FOCUS_TAG), useUnmergedTree = true).fetchSemanticsNodes().single()
        assertTrue("$pressed ends above the button", edge.boundsInRoot.bottom <= buttonTop())
        back()
        arrive(before)
    }

    @Test fun aPressedPhotoThatScrolledAwayDoesNotCount() {
        val pressed = places().keys.toList()[30]
        compose.onNode(tile(pressed), useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("a selection") { exists(COUNT) }
        repeat(2) { drag() }
        assertFalse(pressed in places())
        enter()
        assertNotEquals(pressed, focused())
    }

    @Test fun theCrossLeavesTheSelectionAndBackTheVisit() {
        scrollSome()
        val before = places()
        enter()
        tap(places().keys.toList()[16])
        waitFor("a selection") { exists(COUNT) }
        compose.onNodeWithTag("atlas-selection-close").performClick()
        waitFor("no selection") { !exists(COUNT) }
        assertTrue("still in the seven columns", exists(RETURN))
        back()
        arrive(before)
    }

    @Test fun thePhotoTalkBackIsOnIsPointedOut() = pointsOutWhatTalkBackReads()

    @Test fun aDragInTheOverviewStillSelectsARange() {
        val at = places().entries.toList()
        val grid = compose.onNodeWithTag(GRID).fetchSemanticsNode().boundsInRoot.topLeft
        val (from, to) = at[40].value - grid to at[44].value - grid
        compose.onNodeWithTag(GRID).performTouchInput {
            down(from); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            repeat(12) { moveTo(from + (to - from) * ((it + 1) / 12f)); advanceEventTime(16) }
            up()
        }
        waitFor("five photos") { exists(COUNT and hasText("5 selected")) }
        assertTrue("still the overview", exists(PILL))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun insideAnAlbumBackStaysInTheAlbum() {
        openAlbum(HARBOUR)
        // An album opens with four across: two sizes smaller is the month overview.
        repeat(2) {
            compose.onNodeWithTag(GRID).performCustomAccessibilityActionWithLabel(SMALLER_TILES_ACTION)
            frames(40)
        }
        scrollSome()
        val before = places()
        enter()
        tap(focused())
        waitFor("a selection") { exists(COUNT and hasText("1 selected")) }
        back()
        arrive(before)
        assertTrue(exists(COUNT and hasText("1 selected")))
        back()
        waitFor("no selection") { !exists(COUNT) }
        assertTrue("still the album", exists(hasTestTag("atlas-header-title") and hasText(HARBOUR)))
    }

    @Test fun theVisitIsNotRememberedAsASize() {
        enter()
        assertEquals("MONTH", savedStop())
        back()
        waitFor("the overview") { exists(PILL) }
        assertEquals("MONTH", savedStop())
    }

    @Test fun anotherTabAndBackOpensTheOverviewAgain() {
        scrollSome()
        val before = places()
        enter()
        repeat(2) { drag() }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        arrive(before)
    }

    @Test fun aTurnedPhoneIsStillInTheVisitAndReturnsToTheSamePhotos() {
        scrollSome()
        val before = places()
        enter()
        val focus = focused()
        tap(places().keys.toList()[16])
        waitFor("a selection") { exists(COUNT) }
        rotate()
        waitFor("the visit") { exists(RETURN) && ids().isNotEmpty() }
        assertEquals(focus, focused())
        back()
        arrive(before)
        assertTrue(exists(COUNT and hasText("1 selected")))
    }

    @Test fun aNewPhotoDuringTheVisitMovesNothing() {
        scrollSome()
        val before = places()
        enter()
        library.add(FakePicture("new.png", "Pictures/$HARBOUR/", NOW + 3_600_000L))
        waitFor("the new photo") { model.publishedInventory.value.items.size == COUNT_OF_PICTURES + 1 }
        frames(60)
        back()
        waitFor("the overview") { exists(PILL) }
        frames(30)
        val after = places()
        val kept = before.keys.filter { it in after }
        assertTrue("the same photos", kept.size > before.size * 3 / 4)
        assertEquals("as high as they were", before.getValue(kept[5]).y, after.getValue(kept[5]).y, 110f)
    }

    @Test fun choosingASizeEndsTheVisit() {
        enter()
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag("atlas-view-month")) }
        compose.onNodeWithTag("atlas-view-month").performClick()
        waitFor("twelve columns") { exists(PILL) && columns() == 12 }
        assertEquals("MONTH", savedStop())
    }

    @Test fun rendersLight() = renders("light-100")
    @Test fun rendersDark() = renders("dark-100", night = true)
    @Test fun rendersLightAt200Percent() = renders("light-200", font = 2f)
    @Test fun rendersDarkAt200Percent() = renders("dark-200", night = true, font = 2f)
}

/** #1441 from the year overview. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PrecisionSelectionFromYearJvmTest : PrecisionDriver("YEAR", 28) {
    @Test fun thereAndBackWithASelection() {
        val before = places()
        val middle = nearestToTheMiddle(before)
        enter()
        assertEquals(middle, focused())
        tap(places().keys.toList()[16])
        waitFor("a selection") { exists(COUNT and hasText("1 selected")) }
        compose.onNodeWithTag(PRECISION_PILL_TAG).performClick()
        arrive(before)
        assertTrue(exists(COUNT and hasText("1 selected")))
        assertEquals("YEAR", savedStop())
    }

    @Test fun thePhotoTalkBackIsOnIsPointedOut() = pointsOutWhatTalkBackReads()

    @Test fun rendersLight() = renders("light-100")
    @Test fun rendersDarkAt200Percent() = renders("dark-200", night = true, font = 2f)
}

/** Where there is nothing to be precise about. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PrecisionSelectionNowhereElseJvmTest : SortedPagesDriver() {
    @Test fun sevenColumnsHaveNoButtonAndATapOpens() {
        waitFor("the photos") { ids().isNotEmpty() }
        assertFalse(exists(hasTestTag(PRECISION_PILL_TAG)))
        openPhoto(ids()[3])
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PrecisionSelectionNoPhotosJvmTest : SortedPagesDriver(emptyList(), startStop = "MONTH") {
    @Test fun anEmptyOverviewHasNoButton() {
        waitFor("the empty page") { exists(hasTestTag("atlas-timeline-empty")) }
        frames(20)
        assertFalse(exists(hasTestTag(PRECISION_PILL_TAG)))
    }
}

internal abstract class PrecisionDriver(private val stop: String, private val columns: Int) :
    SortedPagesDriver(MANY, startStop = stop) {
    protected val PILL = hasTestTag(PRECISION_PILL_TAG) and hasText("Select precisely")
    protected val RETURN = hasTestTag(PRECISION_PILL_TAG) and hasText("$columns columns")

    protected fun savedStop() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("atlas_featuregrid_density", 0).getString("photos.zoom.v1", null)

    protected fun columns() = compose.onNodeWithTag(GRID).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.StateDescription)?.substringBefore(' ')?.toInt()

    /** Every photo on screen and where its middle is, in reading order. */
    protected fun places(): Map<Int, Offset> {
        waitFor("photos") { ids().isNotEmpty() }
        frames(10)
        return compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .associate { TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() to
                it.positionInRoot + Offset(it.size.width / 2f, it.size.height / 2f) }
    }

    protected fun scrollSome() {
        waitFor("the overview") { exists(PILL) }
        drag()
    }

    /**
     * Up by 700 px, and held still before letting go: while a fling runs the app asks for frame after
     * frame (GridScrollFrameCounter), and this test's clock then never comes to rest.
     */
    protected fun drag() {
        compose.onNodeWithTag(GRID).performTouchInput {
            down(Offset(width * .6f, height * .8f))
            repeat(20) { moveBy(Offset(0f, -35f)); advanceEventTime(30) }
            advanceEventTime(300); up()
        }
        frames(30)
    }

    protected fun nearestToTheMiddle(places: Map<Int, Offset>): Int {
        val grid = compose.onNodeWithTag(GRID).fetchSemanticsNode().boundsInRoot
        val top = if (1 in places) compose.onNodeWithTag("atlas-scrolling-header").fetchSemanticsNode().boundsInRoot.bottom
            else compose.onNodeWithTag("atlas-header").fetchSemanticsNode().boundsInRoot.bottom
        // The grid runs on behind the bar; the button stands 8 dp above that.
        val bottom = compose.onNodeWithTag(PRECISION_PILL_TAG).fetchSemanticsNode().boundsInRoot.bottom +
            with(compose.density) { 8.dp.toPx() }
        assertTrue("$bottom is above the foot of the grid, ${grid.bottom}", bottom < grid.bottom)
        val middle = Offset(grid.center.x, (top + bottom) / 2)
        return places.minWith(compareBy({ (it.value - middle).getDistanceSquared() }, { it.key })).key
    }

    protected fun focused(): Int {
        val edge = compose.onAllNodes(hasTestTag(PRECISION_FOCUS_TAG), useUnmergedTree = true).fetchSemanticsNodes().single()
        val middle = edge.boundsInRoot.center
        return compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
            .single { it.boundsInRoot.contains(middle) }
            .let { TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }
    }

    protected fun enter() {
        waitFor("the button") { exists(PILL) }
        compose.onNodeWithTag(PRECISION_PILL_TAG).assertHeightIsAtLeast(48.dp).performClick()
        waitFor("the seven columns") { exists(RETURN) && columns() == 7 }
        assertTrue(exists(hasContentDescription("Back to $columns columns")))
        compose.onNodeWithTag(PRECISION_PILL_TAG).assertHeightIsAtLeast(48.dp)
        frames(20)
    }

    protected fun buttonTop() = compose.onNodeWithTag(PRECISION_PILL_TAG).fetchSemanticsNode().boundsInRoot.top

    protected fun tap(id: Int) = compose.onNode(tile(id), useUnmergedTree = true).performTouchInput { click() }

    /** Exactly the overview that was left: the same photos at the same places. */
    protected fun arrive(at: Map<Int, Offset>) {
        waitFor("the overview") { exists(PILL) && columns() == columns }
        frames(30)
        assertEquals(at, places())
    }

    protected fun pointsOutWhatTalkBackReads() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).apply {
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true); setTouchExplorationEnabled(true)
        }
        scrollSome()
        val before = places()
        val read = before.keys.toList().let { it[it.size / 3] }
        assertNotEquals("not the one in the middle", read, nearestToTheMiddle(before))
        val node = compose.onNode(tile(read), useUnmergedTree = true).fetchSemanticsNode()
        val view = (node.root as androidx.compose.ui.platform.ViewRootForTest).view
        compose.runOnUiThread {
            assertTrue(view.accessibilityNodeProvider.performAction(node.id,
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
        }
        frames(5)
        enter()
        assertEquals(read, focused())
        assertFalse("nothing is selected by it", exists(COUNT))
    }

    protected fun renders(look: String, night: Boolean = false, font: Float = 1f) {
        look(night, font)
        val name = "precision-1441-${stop.lowercase()}"
        waitFor("the overview") { exists(PILL) }
        frame("$name-top-$look")
        scrollSome()
        frame("$name-$look")
        enter()
        frame("$name-focus-$look")
        val middle = focused()
        // The one pointed out first: with large text the selection bar is taller than the tab bar, and the button stands on it.
        val over = places().keys.toList().let { it.subList(0, it.indexOf(middle)) }
        tap(middle); tap(over[over.size - 9]); tap(over[over.size - 18])
        waitFor("a selection") { exists(COUNT and hasText("3 selected")) }
        frame("$name-selected-$look")
        back()
        waitFor("the overview") { exists(PILL) }
        frame("$name-back-$look")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    protected fun frame(name: String) {
        frames(40)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex]
            .captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(name, file.length() > 0)
    }

    protected companion object {
        const val GRID = "atlas-timeline-grid"
        const val COUNT_OF_PICTURES = 700
        val COUNT = hasTestTag("atlas-selection-count")
        val MANY_IDS = (1..COUNT_OF_PICTURES).toList()
        /** Three hours apart, so about three months; the colour goes round slowly to show a place on a render. */
        val MANY get() = MANY_IDS.map { n ->
            FakePicture("photo_%03d.png".format(n), "Pictures/$HARBOUR/", NOW - n * 3 * 3_600_000L,
                color = android.graphics.Color.HSVToColor(floatArrayOf(n * 1.7f % 360f, 0.45f, 0.5f + n % 7 / 16f)))
        }
    }
}
