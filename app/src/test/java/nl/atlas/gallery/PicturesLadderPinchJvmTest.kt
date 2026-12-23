package nl.atlas.gallery

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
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
import nl.atlas.gallery.featuregrid.CrossNeighboursPlanned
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
import java.util.concurrent.CopyOnWriteArrayList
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
                if ("Animated" in description.methodName) Settings.Global.putFloat(
                    RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                if ("Dark" in description.methodName) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in description.methodName) RuntimeEnvironment.setFontScale(2f)
                base.evaluate()
            }
        }
    }

    private val pictures = CopyOnWriteArrayList(List(PICTURES) { step ->
        FakePicture("IMG_1912_${step + 1}.png", "Pictures/ATLAS-Ladder/", 1_790_000_000_000L - step * 7_200_000L,
            COLORS[step % COLORS.size])
    })

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(FakeMediaLibrary(pictures)).around(session).around(compose)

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
        val photo = tileNear(Offset(screen().width * .5f, screen().height * .6f))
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
        pictures += FakePicture("IMG_1681_new.png", "Pictures/ATLAS-Ladder/", 1_790_000_100_000L, COLORS[0])
        library.refresh()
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
        if (tag == SQUARES && pictures.size > PICTURES) tile.top to tile.bottom else tile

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
                "layer ${exists(LAYER)}, planned ${planned()}, " +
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
        val STATED = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        val COLORS = intArrayOf(0xFF2F7F86.toInt(), 0xFFB5653A.toInt(), 0xFF6A8F3C.toInt(), 0xFF7A5C9E.toInt(),
            0xFFC9A23B.toInt())
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().let { tag -> PREFIX.values.any(tag::startsWith) }
        }
    }
}
