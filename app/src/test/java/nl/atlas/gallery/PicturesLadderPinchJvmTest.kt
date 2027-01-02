package nl.atlas.gallery

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuregrid.CrossNeighboursPlanned
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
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
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * PINCH-FLOW-1 (#1912): in the real MainActivity a pinch runs from the real-shape rows into the
 * squares and back as one movement: both stops are drawn on the way, the photo under the fingers
 * is still there when they let go, and the next screen opens on the picture the pinch ended on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesLadderPinchJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    /** Runs after the library's own set-up, which switches animations off. */
    private val session = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                prefs.edit().clear().commit()
                if ("openedOnSquares" in description.methodName) prefs.edit().putString("photos.zoom.v1", "SMALL").commit()
                if ("Animated" in description.methodName) Settings.Global.putFloat(
                    RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                if ("Dark" in description.methodName) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in description.methodName) RuntimeEnvironment.setFontScale(2f)
                base.evaluate()
            }
        }
    }

    private val pictures = FakeMediaLibrary(List(PICTURES) { step -> picture(step + 1, 1_790_000_000_000L - step * 7_200_000L) })
    private var added = 0

    private fun picture(number: Int, at: Long) =
        FakePicture("IMG_1912_$number.png", "Pictures/ATLAS-Ladder/", at, COLORS[(number - 1) % COLORS.size])

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(pictures).around(session).around(compose)

    private val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)

    @Test fun rowsToSquaresAndBackAnimated() = roundTrip("light")
    @Test fun rowsToSquaresAndBackAnimatedDark() = roundTrip("dark")
    @Test fun rowsToSquaresAndBackAnimatedLargeText() = roundTrip("font200")
    @Test fun rowsToSquaresAndBackWithReducedMotion() = roundTrip(null)

    private fun roundTrip(name: String?) {
        waitFor("the day rows, with the squares behind them planned") { stop("Medium rows, real shape") && planned() }
        compose.onNodeWithTag(ROWS).performScrollToIndex(20)
        frames(20)
        waitFor("the stops beside the rows") { planned() }
        val header = bounds(HEADER)
        // A photo at the right-hand edge, the longest way to its new column.
        val photo = tileNear(Offset(screen().right, screen().height * .6f))

        pinch(photo, inwards = true, name?.let { "pinch-flow-rows-to-7-$it" })
        val small = landed(photo, "7 columns", SQUARES)
        assertEquals("the stop is saved", "SMALL", prefs.getString("photos.zoom.v1", null))
        assertEquals("the header did not move", header, bounds(HEADER))
        name?.let { screenshot("pinch-flow-at-7-$it") }

        waitFor("the stops beside the squares") { planned() }
        pinch(photo, inwards = false, name?.let { "pinch-flow-7-to-rows-$it" })
        val back = landed(photo, "Medium rows, real shape", ROWS)
        assertEquals("MEDIUM", prefs.getString("photos.zoom.v1", null))
        assertEquals("the header did not move", header, bounds(HEADER))
        assertTrue("the photo grew again: $small, now $back", back.width > small.width)
        name?.let { screenshot("pinch-flow-back-at-rows-$it") }
    }

    /** One movement over several stops of both kinds. */
    @Test fun onePinchPassesSeveralStopsAnimated() {
        waitFor("the day rows, with the squares behind them planned") { stop("Medium rows, real shape") && planned() }
        // Far enough down that at 12 columns too there are photos above the fingers.
        compose.onNodeWithTag(ROWS).performScrollToIndex(40)
        frames(20)
        val photo = tileNear(Offset(screen().width * .4f, screen().height * .6f))
        val at = tile(photo).center
        val from = 560f
        fingers(at, from, down = true)
        for (step in 1..40) {
            fingers(at, from * STOP.pow(-2.1f * step / 40))
            frames(2)
            assertTrue("photos at step $step", exists(TILE) || exists(LAYER))
        }
        // The month's plan is made while the pinch runs.
        waitFor("the entered stop is drawn") { exists(LAYER) }
        lift()
        landed(photo, "12 columns", SQUARES)
        assertEquals("MONTH", prefs.getString("photos.zoom.v1", null))
    }

    @Test fun aSmallPinchSettlesBackOnTheRowsAnimated() {
        waitFor("the day rows, with the squares behind them planned") { stop("Medium rows, real shape") && planned() }
        // The fingers are wide apart: from the middle of the screen neither lands on the bar at the bottom.
        val photo = tileNear(Offset(screen().width * .5f, screen().height * .5f))
        val before = tile(photo)
        // Less than a fifth of a step: not enough to change the stop.
        fingers(before.center, 700f, down = true)
        for (step in 1..8) { fingers(before.center, 700f * STOP.pow(-.19f * step / 8)); frames(1) }
        assertTrue("both stops are drawn", exists(LAYER))
        lift()
        waitFor("only the rows") { !exists(LAYER) }
        assertTrue(stop("Medium rows, real shape"))
        assertEquals("every photo is back in its place", before, tile(photo))
        assertEquals("MEDIUM", prefs.getString("photos.zoom.v1", null))
    }

    /** Pinched on before the next stop is planned: it opens a little later, with the same photos selected. */
    @Test fun aPinchBeforeTheNextStopIsPlannedKeepsTheSelectionAnimated() {
        waitFor("the day rows") { stop("Medium rows, real shape") }
        PlansHeld().use { held ->
            for ((inwards, tag, stop) in listOf(Triple(true, SQUARES, "7 columns"),
                Triple(false, ROWS, "Medium rows, real shape"))) {
                val photo = tileNear(Offset(screen().width * .4f, screen().height * .6f))
                if (inwards) {
                    val select = compose.onNodeWithTag("${PREFIX[ROWS]}$photo-photo", useUnmergedTree = true)
                        .fetchSemanticsNode().config[SemanticsActions.OnLongClick].action!!
                    compose.runOnUiThread { select() }
                    frames(2)
                }
                assertTrue("one photo selected", exists(hasTestTag("atlas-selection-count") and hasText("1 selected")))
                assertTrue("the next stop is not planned yet", !planned())
                val at = tile(photo).center
                val from = if (inwards) 560f else 380f
                fingers(at, from, down = true)
                for (step in 1..9) { fingers(at, from * STOP.pow(if (inwards) -step / 10f else step / 10f)); frames(1) }
                assertTrue("still not planned when the fingers leave", !planned())
                lift()
                frames(40)
                // The stop itself, not its neighbours: the next pinch comes just as early.
                held.letThroughWhatWaits()
                waitFor(stop) { stop(stop) && exists(hasTestTag(tag)) }
                assertTrue("still selected at $stop",
                    exists(hasTestTag("atlas-selection-count") and hasText("1 selected")))
            }
        }
    }

    /**
     * Pinched to the rows before they are planned: the squares stay until the rows can open on the photo
     * under the fingers. The rows opened on the newest photos, or where they were left, and jumped (#2673).
     */
    @Test fun openedOnSquaresAQuickPinchNeverShowsOtherPhotosAnimated() {
        waitFor("the squares") { stop("7 columns") && exists(TILE) }
        PlansHeld().use { quickPinchToTheRows(it) }
    }
    @Test fun aQuickPinchElsewhereNeverShowsTheRowsThatWereLeftAnimated() {
        openAt(rows = true).let { photo ->
            PlansHeld().use { held ->
                pinch(photo, inwards = true, name = null)
                waitFor("the squares") { stop("7 columns") && !exists(LAYER) && !exists(hasTestTag(ROWS)) }
                quickPinchToTheRows(held)
            }
        }
    }

    private fun quickPinchToTheRows(held: PlansHeld) {
        compose.onNodeWithTag(SQUARES).performScrollToIndex(250)
        frames(20)
        val photo = tileNear(Offset(screen().width * .4f, screen().height * .6f))
        val at = tile(photo).center
        fingers(at, 380f, down = true)
        for (step in 1..9) { fingers(at, 380f * STOP.pow(step / 10f)); frames(1) }
        assertTrue("the rows are not planned when the fingers leave", !planned())
        lift()
        val others = mutableListOf<String>()
        fun look(): Boolean {
            assertTrue("photos in every frame", exists(TILE) || exists(LAYER))
            val shown = tiles(ROWS).map { id(it.config[SemanticsProperties.TestTag]) }
            if (shown.isNotEmpty() && photo !in shown) others += shown.toString()
            return shown.isNotEmpty()
        }
        repeat(40) { frames(1); look() }
        held.letThroughWhatWaits()
        waitFor("the rows") { look() && stop("Medium rows, real shape") && !exists(hasTestTag(SQUARES)) }
        repeat(40) { frames(1); look() }
        assertTrue("photo $photo is in the rows", held(photo, ROWS))
        assertEquals("rows without photo $photo", emptyList<String>(), others.distinct())
    }

    /**
     * Stops are planned on the shared worker threads: while this holds them all, no plan gets done.
     * Waiting for the screen can take the clock on by a second, in which the neighbours would be planned.
     */
    private class PlansHeld : AutoCloseable {
        private var held = hold()

        private fun hold() = CountDownLatch(1).also { done ->
            repeat(maxOf(2, Runtime.getRuntime().availableProcessors())) {
                CoroutineScope(Dispatchers.Default).launch { done.await() }
            }
        }

        /** What already waits for a thread gets one first; after it they are all held again. */
        fun letThroughWhatWaits() { val before = held; held = hold(); before.countDown() }

        override fun close() = held.countDown()
    }

    /** A photo comes in while the fingers are on the screen (#1681). */
    @Test fun aNewPhotoDuringAPinchFromTheRowsAnimated() = photoDuringPinch(inwards = true)
    @Test fun aNewPhotoDuringAPinchFromTheSquaresAnimated() = photoDuringPinch(inwards = false)

    private fun photoDuringPinch(inwards: Boolean) {
        val photo = openAt(rows = inwards)
        val header = bounds(HEADER)
        val at = tile(photo).center
        val from = if (inwards) 560f else 380f
        fingers(at, from, down = true)
        for (step in 1..18) {
            fingers(at, from * STOP.pow(if (inwards) -step / 20f else step / 20f))
            if (step == 10) addPhoto()
            repeat(3) {
                frames(1)
                if (step >= 6) assertTrue("the pinch goes on at step $step", exists(LAYER))
                assertEquals("one header, in its place", listOf(header), compose.onAllNodesWithTag(HEADER,
                    useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.distinct())
            }
        }
        lift()
        val rest = if (inwards) landed(photo, "7 columns", SQUARES)
            else landed(photo, "Medium rows, real shape", ROWS)
        newPhotoComesIn(photo, rest, if (inwards) SQUARES else ROWS)
    }

    /** A photo comes in while nobody touches the screen, somewhere down the page. */
    @Test fun aNewPhotoLeavesTheRowsWhereTheyAre() = photoWhileBrowsing(rows = true)
    @Test fun aNewPhotoLeavesTheSquaresWhereTheyAre() = photoWhileBrowsing(rows = false)

    private fun photoWhileBrowsing(rows: Boolean) {
        val photo = openAt(rows)
        val place = tile(photo)
        addPhoto()
        newPhotoComesIn(photo, place, if (rows) ROWS else SQUARES)
    }

    /** The page keeps the photos it shows while a finger still selects on them, on both screens (#1681). */
    @Test fun aNewPhotoDuringADragSelectionFromTheRows() = photoDuringDragSelection(rows = true)
    @Test fun aNewPhotoDuringADragSelectionFromTheSquares() = photoDuringDragSelection(rows = false)

    private fun photoDuringDragSelection(rows: Boolean) {
        val tag = if (rows) ROWS else SQUARES
        val photo = openAt(rows)
        // The bar above the selection may move the photos a little: measure after the long press.
        longPress(photo)
        val place = tile(photo)
        root().performTouchInput { moveTo(place.center.copy(x = place.right + place.width / 2f)) }
        waitFor("the photo beside it too") { selected(2) }
        addPhoto()
        waitFor("the scan with the new photo") { scanned { it.size == PICTURES + 1 } }
        repeat(60) {
            frames(1)
            assertEquals("nothing moves under the finger", place, tile(photo, tag))
            assertTrue("still selected", selected(2) && isSelected(photo))
        }
        // Not on a day heading, which holds no photo.
        val below = tiles().map { it.boundsInRoot }.filter { it.top >= place.bottom }.minWith(compareBy({ it.top }, { it.left }))
        root().performTouchInput { moveTo(below.center) }
        waitFor("the drag goes on") { !selected(2) }
        root().performTouchInput { up() }
        waitFor("the new photo") { !keeps() }
        frames(30)
        assertTrue("still selected", isSelected(photo))
    }

    /** The fast-scroll handle too: it moves the page itself, so nothing scrolls. */
    @Test fun aNewPhotoWhileTheFastScrollHandleIsHeld() {
        openAt(rows = true)
        // The handle takes touches only once the page has scrolled a little.
        root().performTouchInput {
            down(Offset(width * .4f, height * .5f))
            moveBy(Offset(0f, -60f))
            repeat(12) { move() }
            up()
        }
        frames(10)
        root().performTouchInput { down(Offset(width - 4f, height * .5f)) }
        waitFor("the handle") { exists(hasTestTag("atlas-fast-scroll-bubble")) }
        frames(10)
        val photo = tileNear(Offset(screen().width * .4f, screen().height * .6f))
        val place = tile(photo)
        addPhoto()
        waitFor("the scan with the new photo") { scanned { it.size == PICTURES + 1 } }
        repeat(60) { frames(1); assertTrue("the page waits for the finger", keeps()) }
        assertEquals(place, tile(photo))
        root().performTouchInput { up() }
        waitFor("the new photo") { !keeps() }
    }

    /** Selected photos stay selected in every frame while newer photos are made ready. */
    @Test fun aNewPhotoLeavesTheSelectionInTheRows() = photoWhileSelecting(rows = true)
    @Test fun aNewPhotoLeavesTheSelectionInTheSquares() = photoWhileSelecting(rows = false)

    private fun photoWhileSelecting(rows: Boolean) {
        val photo = openAt(rows)
        act(photo, SemanticsActions.OnLongClick)
        waitFor("one selected") { selected(1) }
        addPhoto()
        waitFor("the new photo") {
            assertTrue("selected in every frame", selected(1) && isSelected(photo))
            scanned { it.size == PICTURES + 1 } && !keeps()
        }
        frames(30)
        assertTrue(selected(1) && isSelected(photo))
    }

    /** Deleted in another app, still drawn because a pinch holds the page. */
    @Test fun aPhotoThatIsGoneIsNeitherOpenedNorSelectedInTheRows() = photoGone(rows = true)
    @Test fun aPhotoThatIsGoneIsNeitherOpenedNorSelectedInTheSquares() = photoGone(rows = false)

    private fun photoGone(rows: Boolean) {
        val tag = if (rows) ROWS else SQUARES
        val gone = openAt(rows)
        val at = tile(gone).center
        val there = tiles(tag).map { id(it.config[SemanticsProperties.TestTag]) }.first { it != gone }
        fingers(at, 700f, down = true)
        for (step in 1..8) { fingers(at, 700f * STOP.pow(-.19f * step / 8)); frames(1) }
        pictures.delete(setOf(gone.toLong()))
        refresh()
        waitFor("the scan without the photo") { scanned { it.size == PICTURES - 1 } }
        frames(40)
        assertTrue("still drawn", held(gone, tag))
        act(gone, SemanticsActions.OnClick, tag)
        frames(20)
        assertTrue("no other photo opens for it", !exists(VIEWER))
        act(there, SemanticsActions.OnLongClick, tag)
        waitFor("a photo that is there is selected") { selected(1) && isSelected(there, tag) }
        act(gone, SemanticsActions.OnClick, tag)
        waitFor("the photo that is gone does not stay selected") { frames(10); selected(1) && !isSelected(gone, tag) }
        lift()
        waitFor("the photos without it") { !exists(LAYER) && !held(gone, tag) }
        assertTrue("the selection stays", selected(1) && isSelected(there, tag))
    }

    /** The rows are asked for while a scan is not on screen yet: they open on the photo as soon as it is. */
    @Test fun aSwitchToTheRowsDuringAScanOpensOnThePhotoInTheMiddle() {
        // The finger that selects holds the page, so the scan waits.
        longPress(openAt(rows = false))
        val scan = library.publishedInventory.value.epoch
        refresh()
        waitFor("a scan that changes nothing") { library.publishedInventory.value.epoch > scan }
        frames(20)
        assertTrue("the finger holds the page", keeps())
        val middle = bounds(SQUARES).center
        val photos = tiles().sortedBy { (it.boundsInRoot.center - middle).getDistance() }.take(3)
            .map { id(it.config[SemanticsProperties.TestTag]) }
        val switch = compose.onNodeWithTag(SQUARES).fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .first { it.label == ORIGINAL_PROPORTIONS_ACTION }.action
        compose.runOnUiThread { switch() }
        waitFor("only the rows") { !keeps() && !exists(hasTestTag(SQUARES)) }
        waitFor("$photos in the rows") { photos.any { held(it, ROWS) } }
        root().performTouchInput { up() }
    }

    /** The finger stays down. */
    private fun longPress(photo: String) {
        val at = tile(photo).center
        root().performTouchInput { down(at) }
        waitFor("the long press") { selected(1) }
        frames(20)
    }

    private fun act(photo: String, action: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>>, tag: String? = null) {
        val run = tiles(tag).first { id(it.config[SemanticsProperties.TestTag]) == photo }.config[action].action!!
        compose.runOnUiThread { run() }
        frames(2)
    }
    private fun selected(count: Int) = exists(hasTestTag("atlas-selection-count") and hasText("$count selected"))
    private fun isSelected(photo: String, tag: String? = null) = tiles(tag).first { id(it.config[SemanticsProperties.TestTag]) == photo }
        .config.getOrNull(SemanticsProperties.Selected) == true
    private fun scanned(test: (List<MediaRecord>) -> Boolean) = test(library.publishedInventory.value.items)

    private var shownBefore = 0
    private fun shownNewer() = ShadowLog.getLogsForTag("ATLAS_HOLD").count { "#1681 kept epoch" in it.msg }

    /** The page still goes on with the photos it showed before [refresh]. */
    private fun keeps() = shownNewer() == shownBefore
    private fun refresh() { shownBefore = shownNewer(); library.refresh() }

    /** Pictures in day rows or squares, scrolled down; a photo in the middle of the screen. */
    private fun openAt(rows: Boolean): String {
        waitFor("the day rows, with the squares behind them planned") { stop("Medium rows, real shape") && planned() }
        compose.onNodeWithTag(ROWS).performScrollToIndex(20)
        frames(20)
        waitFor("the stops beside the rows") { planned() }
        val photo = tileNear(Offset(screen().width * .4f, screen().height * .6f))
        if (!rows) {
            pinch(photo, inwards = true, name = null)
            landed(photo, "7 columns", SQUARES)
            waitFor("the stops beside the squares") { planned() }
        }
        return photo
    }

    private val library get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    private fun addPhoto() {
        pictures.add(picture(PICTURES + ++added, 1_790_000_100_000L))
        refresh()
    }

    /** The photos on screen stay in their places, with their pictures, until and after the new one is in. */
    private fun newPhotoComesIn(photo: String, place: Rect, tag: String) {
        fun still() {
            assertTrue("no empty screen", exists(TILE))
            assertEquals("the photos stay where they are", place(place, tag), place(tile(photo, tag), tag))
        }
        waitFor("the scan with the new photo") { still(); library.publishedInventory.value.items.size == PICTURES + 1 }
        repeat(60) { frames(1); still() }
        compose.onNodeWithTag(tag).performScrollToIndex(0)
        waitFor("the new photo at the top") { held("${PICTURES + 1}", tag) }
    }

    /** One step, with a picture at a quarter, half and three quarters. */
    private fun pinch(photo: String, inwards: Boolean, name: String?) {
        val at = tile(photo).center
        val from = if (inwards) 560f else 380f
        fingers(at, from, down = true)
        for (step in 1..18) {
            val part = step / 20f
            fingers(at, from * STOP.pow(if (inwards) -part else part))
            frames(1)
            // Below the touch slop it is no pinch yet.
            if (step >= 6) assertTrue("the entered stop is drawn at $part", exists(LAYER))
            if (name != null && step % 5 == 0) screenshot("$name-${step * 5}", settle = false)
        }
        lift()
    }

    /** Where the fingers are, and so where the photo has to stay. */
    private var focusY = 0f

    /**
     * What stays the same when photos are added above. The squares run on through the month, so
     * there one more photo moves the others a column along; their row stays at its height.
     */
    private fun place(tile: Rect, tag: String): Any =
        if (tag == SQUARES && added > 0) tile.top to tile.bottom else tile

    /** The next screen's first frame already shows the photo where it stays. */
    private fun landed(photo: String, stop: String, tag: String): Rect {
        var first: Rect? = null
        waitFor("the stop $stop") {
            assertTrue("photos in every frame", exists(TILE) || exists(LAYER))
            if (exists(hasTestTag(tag)) && first == null && held(photo, tag)) first = tile(photo, tag)
            stop(stop) && !exists(LAYER)
        }
        frames(30)
        val rest = tile(photo, tag)
        assertEquals("the photo did not move after its first frame", place(first ?: rest, tag), place(rest, tag))
        assertTrue("the photo $rest is at the fingers ($focusY)", rest.top - 1f <= focusY && rest.bottom + 1f >= focusY)
        assertTrue("on screen", rest.left >= -1f && rest.right <= screen().right + 1f)
        return rest
    }

    private fun fingers(centre: Offset, spread: Float, down: Boolean = false) = root().performTouchInput {
        focusY = centre.y
        // A little aslant, as fingers are; kept on the screen.
        val x = minOf(spread * .3f, centre.x - 2f, width - centre.x - 2f).coerceAtLeast(0f)
        val y = kotlin.math.sqrt(spread * spread - x * x)
        val a = centre + Offset(x, -y)
        val b = centre + Offset(-x, y)
        if (down) { down(0, a); down(1, b) } else { updatePointerTo(0, a); updatePointerTo(1, b); move() }
    }

    private fun lift() = root().performTouchInput { up(0); up(1) }

    private fun root() = compose.onAllNodes(isRoot()).onFirst()
    private fun screen(): Rect = root().fetchSemanticsNode().boundsInRoot

    @OptIn(ExperimentalRoborazziApi::class)
    private fun screenshot(name: String, settle: Boolean = true) {
        if (settle) frames(60)
        root().captureRoboImage(JVM_SCREENSHOT_DIR.resolve("$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; " +
                "layer ${exists(LAYER)}, planned ${planned()}, keeps ${keeps()}, " +
                "selection ${compose.onAllNodesWithTag("atlas-selection-count", useUnmergedTree = true).fetchSemanticsNodes()
                    .map { it.config.getOrNull(SemanticsProperties.Text) }}, " +
                "states ${compose.onAllNodes(STATED).fetchSemanticsNodes().map { it.config[SemanticsProperties.StateDescription] }}")
            frames(1)
        }
    }

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun stop(text: String) = exists(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
    private fun planned() = exists(SemanticsMatcher("both stops beside this one are planned") {
        it.config.getOrNull(CrossNeighboursPlanned) == true
    })
    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun tiles(tag: String? = null) = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { tag == null || it.config[SemanticsProperties.TestTag].startsWith(PREFIX.getValue(tag)) }
    private fun held(photo: String, tag: String) = tiles(tag).any { id(it.config[SemanticsProperties.TestTag]) == photo }
    private fun id(tag: String) = tag.substringAfter("-media-").substringBefore("-")
    /** The photo's whole place, also where the screen's edge cuts it. */
    private fun tile(photo: String, tag: String? = null): Rect =
        tiles(tag).first { id(it.config[SemanticsProperties.TestTag]) == photo }
            .let { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    private fun tileNear(point: Offset): String = tiles().minBy {
        hypot(it.boundsInRoot.center.x - point.x, it.boundsInRoot.center.y - point.y)
    }.let { id(it.config[SemanticsProperties.TestTag]) }

    private companion object {
        const val PICTURES = 400
        const val STOP = 1.5f
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        const val HEADER = "atlas-scrolling-header"
        val PREFIX = mapOf(ROWS to "atlas-ratio-media-", SQUARES to "atlas-timeline-media-")
        val LAYER = hasTestTag("atlas-pinch-cross-layer")
        val VIEWER = hasContentDescription("Photo viewer: ", substring = true)
        val STATED = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        val COLORS = intArrayOf(0xFF2F7F86.toInt(), 0xFFB5653A.toInt(), 0xFF6A8F3C.toInt(), 0xFF7A5C9E.toInt(),
            0xFFC9A23B.toInt())
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().let { tag -> PREFIX.values.any(tag::startsWith) }
        }
    }
}
