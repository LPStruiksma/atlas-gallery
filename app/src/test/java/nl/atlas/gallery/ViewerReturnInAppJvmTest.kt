package nl.atlas.gallery

import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.yield
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.featureperf.GridFramePath
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * VIEW-R3 (#2301): the library changes under an open photo and Back comes in the same moment, in
 * the real MainActivity. Pictures must show the photo the user ended on, not the place it had when
 * the first photo was opened.
 *
 * "The same moment" is a handful of steps on the main thread: the new library is there, the screen
 * hears of it, draws it, and its effects run. A finger cannot aim at one of them and neither can a
 * device test, so Back is pressed at each of them in turn.
 *
 * VIEW-R4 (#2310): when the photo stays open after the change, the grid stands under it again and
 * Back travels to its tile, in each layout of Pictures.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ViewerReturnInAppJvmTest {
    private val library = ChangingMediaLibrary(List(PICTURES) { step ->
        ChangingPicture(step + 1L, "IMG_2301_${step + 1}.png", FOLDER, NEWEST - step * 1_000L)
    })
    private val compose = createAndroidComposeRule<MainActivity>()

    /** The list the open viewer pages through: the library as it was when the photo was opened. */
    private var paged = emptyList<ChangingPicture>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    /** The reported case: a heart in the viewer, with animations off. */
    @Test fun backInTheMomentAHeartLandsShowsThePhotoWithoutAnimations() {
        animations(0f)
        everyMoment(::heart)
    }

    /** A photo from the camera moves every other photo one place on. */
    @Test fun backInTheMomentAPhotoArrivesShowsThePhotoWithAnimations() {
        animations(1f)
        everyMoment(::photoArrives)
    }

    @Test fun aPhotoThatArrivesUnderTheOpenPhotoLeavesItsWayBack() =
        travelsAfter(0 to listOf(::photoArrives, ::photoArrives), FAR to listOf(::photoArrives, ::photoArrives))

    @Test fun aHeartUnderTheOpenPhotoLeavesItsWayBack() =
        travelsAfter(0 to listOf(::heart, ::heart), FAR to listOf(::heart, ::heart))

    @Test fun theGridStaysWhereItWasUnderThePhotoThatWasTapped() = staysInPlace()

    @Test fun thePlainGridStandsUnderTheOpenPhotoAgain() {
        choose("atlas-timeline-toggle", "atlas-feature-grid")
        staysInPlace()
        travelsAfter(0 to listOf(::photoArrives, ::heart), FAR to listOf(::heart, ::photoArrives))
    }

    @Test fun dayRowsStandUnderTheOpenPhotoAgain() {
        larger()
        staysInPlace(scroll = DAY_ROW)
        travelsAfter(0 to listOf(::photoArrives, ::heart), FAR to listOf(::heart, ::photoArrives))
    }

    @Test fun originalProportionsStandUnderTheOpenPhotoAgain() {
        choose("atlas-view-original", "atlas-ratio-gallery")
        staysInPlace()
        travelsAfter(0 to listOf(::photoArrives, ::heart), FAR to listOf(::heart, ::photoArrives))
    }

    /**
     * #2592: a swipe to the next photo moves the way back from one tile to another. The other tiles of the grid
     * out of sight under the photo have nothing to do with it: they used to run again three times per swipe,
     * and so did the whole app around them.
     */
    @Test fun aSwipeComposesNoTileOfTheGridUnderThePhoto() {
        swipesInPeace("squares")
        larger()
        swipesInPeace("day rows")
    }

    @Test fun aSwipeComposesNoTileOfThePlainGridUnderThePhoto() {
        choose("atlas-timeline-toggle", "atlas-feature-grid")
        swipesInPeace("plain grid")
    }

    /** #2592: the app does not run for a swipe, and still knows which photo is open when the screen turns. */
    @Test fun aScreenTurnedAfterASwipeShowsThePhotoSwipedTo() {
        animations(1f)
        open(0)
        page(1)
        frames(60)
        waitFor("the grid under the second photo") { gridUnderPhoto() }
        val second = focused()
        assertEquals(paged[1].id, second)
        compose.activityRule.scenario.recreate()
        waitFor("the viewer after the turn") { exists("atlas-photo-counter") }
        assertEquals(second, focused())
    }

    private fun swipesInPeace(grid: String) {
        animations(1f)
        open(0)
        waitFor("the grid under the first photo of the $grid") { gridUnderPhoto() }
        var tiles = 0
        var app = 0
        AtlasRecompositionProbe.onAppBody = { app++ }
        // What the app still does after its start runs it too: count from when that is over.
        var runs = -1
        var since = System.nanoTime()
        waitFor("the app at rest") {
            frames(10)
            if (app != runs) { runs = app; since = System.nanoTime() }
            System.nanoTime() - since >= 1_600_000_000L
        }
        app = 0
        GridFramePath.sink = { part, _ -> if (part == GridFramePath.TILE) tiles++ }
        try {
            for (next in 1..3) {
                page(next)
                frames(60)
                waitFor("the grid under photo ${next + 1} of the $grid") { gridUnderPhoto() }
            }
        } finally {
            GridFramePath.sink = null
            AtlasRecompositionProbe.onAppBody = null
        }
        assertEquals("tiles of the $grid composed by three swipes", 0, tiles)
        assertEquals("runs of the app over the $grid in three swipes", 0, app)
        travelsBack(paged[3].id)
    }

    /** The viewer still pages the library it was opened on: the next photo has its way back too. */
    @Test fun aPhotoReachedAfterTheLibraryChangedHasItsWayBack() {
        animations(1f)
        open(0)
        waitFor("the grid under the photo") { gridUnderPhoto() }
        publish(paged[0].id, ::photoArrives)
        page(FAR)
        frames(60)
        waitFor("the grid under the next photo") { gridUnderPhoto() }
        travelsBack(paged[FAR].id)
    }

    /** The open photo is deleted by another app: no grid under it, and the plain return finds its neighbour. */
    @Test fun aPhotoThatLeftTheLibraryStillClosesPlainly() {
        animations(1f)
        val ended = open(FAR)
        waitFor("the grid under the photo") { gridUnderPhoto() }
        publish(ended) { library.pictures = library.pictures.filter { picture -> picture.id != it } }
        // A busy machine lists and sorts the changed library later than any number of frames.
        waitFor("no grid without the photo") { !gridUnderPhoto() }
        frames(120)
        assertFalse("a grid without the photo", gridUnderPhoto())
        assertFalse("it travels to no tile", travels())
        assertTrue("its neighbour ${paged[FAR + 1].id}, on screen ${shown()}", paged[FAR + 1].id in shown())
    }

    /** Back is on its way to the tile when a screenful of photos arrives: the travel ends first, the place holds. */
    @Test fun aLibraryThatChangesDuringTheTravelWaitsForIt() {
        animations(1f)
        val ended = open(FAR)
        waitFor("the grid under the photo") { gridUnderPhoto() }
        compose.mainClock.autoAdvance = false
        try {
            back()
            handFramesUntil("the travel") { exists(TRAVEL) }
            publish(ended) { repeat(FAR) { photoArrives(ended) } }
            val widths = mutableListOf<Float>()
            handFramesUntil("Pictures") {
                if (exists(TRAVEL)) widths += compose.onNodeWithTag(TRAVEL, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot.width
                else assertFalse("let go after $widths", exists("atlas-viewer"))
                !exists("atlas-viewer")
            }
            assertTrue("it goes on: $widths", widths.size > 5)
            assertEquals("it never starts again", widths.sortedDescending(), widths)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        frames(120)
        assertTrue("photo $ended, on screen ${shown()}", ended in shown())
        scrollTo(0)
        waitFor("the photo that arrived") { library.pictures.first().id in shown() }
    }

    /** The photo hangs from the finger when another app deletes one beside it: the grid under it stands still. */
    @Test fun aLibraryThatChangesUnderADraggedPhotoWaitsForTheFinger() {
        animations(1f)
        val ended = open(0)
        waitFor("the grid under the photo") { gridUnderPhoto() }
        val gone = paged[2].id
        val viewer = compose.onNodeWithTag("atlas-viewer")
        viewer.performTouchInput { down(Offset(centerX, height * .2f)); repeat(4) { moveBy(Offset(0f, height * .02f)) } }
        publish(ended) { library.pictures = library.pictures.filter { it.id != gone } }
        frames(30)
        assertTrue("photo $gone left the grid under the finger: ${shown()}", gone in shown())
        viewer.performTouchInput { repeat(4) { moveBy(Offset(0f, -height * .02f)) }; up() }
        waitFor("the library as it is now") { gone !in shown() }
        assertTrue("the photo springs back", exists("atlas-viewer"))
        waitFor("the grid under the photo again") { gridUnderPhoto() }
        travelsBack(ended)
    }

    /** For each photo: open it, change the library under it once and once more, and go Back. */
    private fun travelsAfter(vararg journeys: Pair<Int, List<(Long) -> Unit>>) {
        animations(1f)
        for ((page, changes) in journeys) {
            val ended = open(page)
            waitFor("the grid under photo ${page + 1}") { gridUnderPhoto() }
            changes.forEachIndexed { step, change ->
                publish(ended, change)
                frames(60)
                waitFor("the grid under photo ${page + 1} after change ${step + 1}") { gridUnderPhoto() }
                assertTrue("its tile, on screen ${shown()}", ended in shown())
            }
            travelsBack(ended)
        }
    }

    /** Halfway down Pictures, its tile on screen: a changed library is no reason to scroll. */
    private fun staysInPlace(scroll: Int = HALFWAY) {
        animations(1f)
        // The app opens on what it kept, here the photos of the test before, and then finds these.
        waitFor("Pictures of this library") { shown().let { it.isNotEmpty() && library.pictures[0].id == it.first() } }
        scrollTo(scroll)
        waitFor("photos halfway") { library.pictures[HALFWAY + 1].id in shown() && !ownTop(library.pictures[0].id).isFinite() }
        frames(30)
        val tapped = shown().let { it[it.size / 2] }
        val place = ownTop(tapped)
        tap(tapped)
        waitFor("the grid under the photo") { gridUnderPhoto() }
        for (change in listOf(::photoArrives, ::heart)) {
            publish(tapped, change)
            frames(60)
            waitFor("the grid under the photo after the change") { gridUnderPhoto() }
            assertEquals("photo $tapped has moved", place, ownTop(tapped), 1f)
        }
        travelsBack(tapped)
        assertEquals("photo $tapped has moved", place, ownTop(tapped), 1f)
    }

    private fun travelsBack(ended: Long) {
        assertTrue("Back travels to photo $ended", travels())
        assertTrue("photo $ended, on screen ${shown()}", ended in shown())
    }

    /** Presses Back and waits for Pictures: true when the photo travelled to its tile on the way. */
    private fun travels(): Boolean {
        var travelled = false
        compose.mainClock.autoAdvance = false
        try {
            back()
            handFramesUntil("Pictures") {
                travelled = travelled || exists(TRAVEL)
                !exists("atlas-viewer")
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        waitFor("Pictures after Back") { shown().isNotEmpty() }
        frames(60)
        return travelled
    }

    private fun everyMoment(change: (ended: Long) -> Unit) {
        val lost = mutableListOf<String>()
        val silent = mutableListOf<String>()
        for (frame in 0..2) for (turn in (if (frame == 0) -1 else 0)..3) {
            ShadowLog.clear()
            val (ended, shown) = journey(frame, turn, change)
            val returns = ShadowLog.getLogsForTag("ATLAS_RETURN").orEmpty().map { it.msg }
            if (ended !in shown) lost += "frame $frame turn $turn: photo $ended, on screen $shown, $returns"
            else if (returns.none { "outcome=scrolled" in it || "outcome=on_screen" in it })
                silent += "frame $frame turn $turn: $returns"
        }
        assertEquals("Back lost the photo", emptyList<String>(), lost)
        assertEquals("the log says how the return ended", emptyList<String>(), silent)
    }

    /**
     * Opens the first photo, goes on to one past the first screen, publishes the changed library and presses
     * Back [frame] frames and [turn] main-thread turns later (-1: before the screen has heard of it).
     * Returns the photo the user ended on and the photos on screen afterwards.
     */
    private fun journey(frame: Int, turn: Int, change: (Long) -> Unit): Pair<Long, List<Long>> {
        val ended = open(FAR)
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val epoch = vm.publishedInventory.value.epoch
        var pressed = false
        val watch = CoroutineScope(Dispatchers.Main.immediate + Job())
        watch.launch {
            vm.publishedInventory.first { it.epoch > epoch }
            if (turn < 0) back().also { pressed = true }
            else CoroutineScope(StandardTestDispatcher(compose.mainClock.scheduler)).launch {
                delay(FRAME_MS * frame)
                repeat(turn) { yield() }
                back(); pressed = true
            }
        }
        publish(ended, change)
        waitFor("Pictures after Back") { pressed && !exists("atlas-viewer") && shown().isNotEmpty() }
        watch.cancel()
        frames(60)
        return ended to shown()
    }

    /** Opens the first photo of the grid, goes on to the one at [index] and returns its row id. */
    private fun open(index: Int): Long {
        waitFor("Pictures") { !exists("atlas-viewer") && GRIDS.any(::exists) }
        // The return of the round before may still be on its way: it puts the grid at its own photo after this.
        waitFor("the top") {
            (library.pictures[0].id in shown()).also { if (!it && GRIDS.any(::exists)) scrollTo(0) }
        }
        val before = shown()
        tap(library.pictures[0].id)
        if (index > 0) {
            page(index)
            assertTrue("past the first screen: ${focused()} in $before", focused() !in before)
        }
        return focused()
    }

    private fun tap(id: Long) {
        paged = library.pictures
        compose.onNode(tileOf(id), useUnmergedTree = true).performTouchInput { click() }
        waitFor("photo $id") { exists("atlas-photo-counter") && focused() == id }
    }

    private fun scrollTo(index: Int) {
        val action = compose.onNodeWithTag(GRIDS.first(::exists)).fetchSemanticsNode().config[SemanticsActions.ScrollToIndex]
        compose.runOnUiThread { action.action!!(index) }
    }

    /** Where the tile of photo [id] stands on screen; not a number when it does not. */
    private fun ownTop(id: Long): Float = compose.onAllNodes(tileOf(id), useUnmergedTree = true).fetchSemanticsNodes()
        .firstOrNull { it.boundsInRoot.height > 0f }?.boundsInRoot?.top ?: Float.NaN

    /** Through the photos themselves: which strip or sheet is under the photo is not this test's. */
    private fun page(index: Int) {
        compose.onNodeWithTag("atlas-main-pager").performScrollToIndex(index)
        waitFor("photo ${index + 1}") { focused() == paged[index].id }
    }

    /** Publishes the library with [change] made to it; returns before the screen has drawn it. */
    private fun publish(ended: Long, change: (Long) -> Unit) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val epoch = vm.publishedInventory.value.epoch
        change(ended)
        compose.runOnUiThread { vm.refresh() }
        val until = System.nanoTime() + 30_000_000_000L
        while (vm.publishedInventory.value.epoch == epoch) {
            check(System.nanoTime() < until) { "the changed library was not published" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
    }

    private fun heart(ended: Long) {
        library.pictures = library.pictures.map { if (it.id == ended) it.copy(favourite = !it.favourite) else it }
    }

    /** From the camera: every other photo moves one place on. */
    private fun photoArrives(@Suppress("UNUSED_PARAMETER") ended: Long) {
        val number = library.pictures.size + 1L
        library.pictures = listOf(ChangingPicture(number, "IMG_2301_$number.png", FOLDER,
            NEWEST + number * 1_000L)) + library.pictures
    }

    /** From the squares to the day rows. */
    private fun larger() {
        waitFor("Pictures in squares") { exists("atlas-timeline-grid") && shown().isNotEmpty() }
        val larger = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == LARGER_TILES_ACTION }
        compose.runOnUiThread { assertTrue("larger", larger.action()) }
        waitFor("the day rows alone") { GRIDS.filter(::exists) == listOf("atlas-ratio-gallery") && shown().isNotEmpty() }
    }

    /** Another layout of Pictures, from its View sheet. */
    private fun choose(choice: String, grid: String) {
        waitFor("Pictures") { exists("atlas-photos-view") && shown().isNotEmpty() }
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(choice) }
        compose.onNodeWithTag(choice).performScrollTo().performClick()
        waitFor("the $grid") { exists(grid) }
        compose.onNodeWithTag("one2-view-close").performClick()
        waitFor("the $grid alone") { !exists(choice) && GRIDS.count(::exists) == 1 && shown().isNotEmpty() }
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** What a drag down needs to show the grid: the photo's own tile is measured under the viewer. */
    private fun gridUnderPhoto() = compose.onAllNodes(SemanticsMatcher.expectValue(ViewerReturnRevealReadyKey, true))
        .fetchSemanticsNodes().isNotEmpty()

    /** The sharp photo's own row id, from its place in the list the viewer pages through. */
    private fun focused(): Long = paged[compose.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString("") { it.text }.substringBefore(" of ").toInt() - 1].id

    private fun animations(scale: Float) = compose.activity.contentResolver.let { resolver ->
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        Settings.Global.putFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, scale)
    }

    private fun exists(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Row ids of the photos on screen, not only composed. */
    private fun shown(): List<Long> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0f && it.boundsInRoot.width > 0f }
        .map { TILE_TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong() }

    private fun tileOf(id: Long) = SemanticsMatcher("tile $id") { node ->
        TILE_TAG.matchEntire(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())?.groupValues?.get(1) == "$id"
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** Frame by frame, each one seen: with the clock on its own a travel is over before the next look. */
    private fun handFramesUntil(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached: $what; tiles ${shown()}")
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; tiles ${shown()}")
            frames(5)
        }
    }

    private companion object {
        /** Pictures opens in squares of 7 columns, 70 photos on a screen: there is a second screen and more. */
        const val PICTURES = 160
        const val FAR = 90
        const val HALFWAY = 70
        /** The day rows hold several photos each: this one has photo [HALFWAY] on its screen. */
        const val DAY_ROW = 18
        const val FOLDER = "Pictures/ATLAS-Return-2301/"
        const val NEWEST = 1_790_000_000_000L
        const val FRAME_MS = 16L
        const val TRAVEL = "atlas-shared-photo-exit"
        val GRIDS = listOf("atlas-timeline-grid", "atlas-feature-grid", "atlas-ratio-gallery")
        val TILE_TAG = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        val TILE = SemanticsMatcher("media tile") { node ->
            TILE_TAG.matches(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
        }
    }
}
