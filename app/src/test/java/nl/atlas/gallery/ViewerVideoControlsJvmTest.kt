package nl.atlas.gallery

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import java.util.Locale
import nl.atlas.gallery.featuremedia.video.VideoScrubMath
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** VIDEO-1 (#580): every touch, action and sheet of docs/design/video-580-target/behavior.md in the real viewer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
internal class ViewerVideoControlsJvmTest : ViewerVideoStage() {
    private val speed get() = fake.speed.speed
    private fun controlsShown() = there("atlas-viewer-top-chrome") && there("atlas-viewer-bottom-chrome")
    private fun chosen(value: String) { more(); rule.onNodeWithTag("atlas-video-speed").performClick(); after(100)
        rule.onNodeWithTag("atlas-video-speed-$value").performClick(); after(700) }
    private fun nextItem() { rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.PageRight))
        .performSemanticsAction(SemanticsActions.PageRight) { it() }; rule.waitForIdle() }

    // ---- under the folder picker (#1966) --------------------------------------------

    private fun picker(open: Boolean) {
        rule.runOnIdle {
            if (open) folders.pick(AlbumTransferMode.COPY, library()[2].uri) else folders.closePicker()
        }
        after(300)
    }

    @Test fun aVideoWaitsUnderTheFolderPickerAndThenGoesOn() {
        show()
        picker(open = true)
        assertFalse("silent under the picker", fake.playWhenReady)
        assertEquals("and where it was", 30_000L, fake.position)
        picker(open = false)
        assertTrue("it goes on", fake.playWhenReady)
    }

    @Test fun aPausedVideoStaysPausedAfterTheFolderPicker() {
        show(playing = false)
        fake.log.clear()
        picker(open = true)
        picker(open = false)
        assertFalse(fake.playWhenReady)
        assertFalse("not even for a moment", "play" in fake.log)
    }

    /** A turn under the picker makes a new viewer, which starts the video that was playing. */
    @Test fun aVideoStillWaitsAfterATurnUnderTheFolderPicker() {
        val memory = ViewerRotationPlayback()
        turned = memory
        val restoration = StateRestorationTester(rule)
        show(restoration = restoration)
        picker(open = true)
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        memory.armAutoPlay()
        fake.log.clear()
        restoration.emulateSavedInstanceStateRestore()
        after(700)
        assertTrue("the new viewer has loaded it", fake.log.any { it.startsWith("load") })
        assertFalse("silent under the picker", "play" in fake.log)
        picker(open = false)
        assertTrue("it goes on", fake.playWhenReady)
    }

    // ---- 2x while held -------------------------------------------------------------

    @Test fun holdingPlaysAtTwiceTheSpeedUntilTheFingerIsLifted() {
        show()
        touch { down(at(.8f)) }
        after(longPressMs - 60)
        assertEquals("not before the phone's touch-and-hold time", 1f, speed, 0f)
        after(110)
        assertEquals(2f, speed, 0f)
        assertEquals("voices keep their height", 1f, fake.speed.pitch, 0f)
        assertTrue(there("atlas-video-mark-2x"))
        after(200)
        assertFalse("the controls make room", there("atlas-viewer-top-chrome") || there("atlas-viewer-bottom-chrome"))
        // Moving neither ends the hold, nor swipes, closes or opens Details.
        touch { moveBy(Offset(-width * .5f, 0f)); moveBy(Offset(0f, height * .3f)) }
        after(300)
        assertEquals(2f, speed, 0f)
        touch { up() }
        assertEquals(1f, speed, 0f)
        after(600)
        assertFalse(there("atlas-video-mark-2x"))
        assertTrue("the controls are back", controlsShown())
        assertEquals("3 of 8", counter())
        assertEquals(0, closed)
        assertFalse(there("atlas-viewer-details"))
        assertTrue("still playing", fake.playWhenReady)
    }

    @Test fun aHoldGoesBackToTheChosenSpeedAndLeavesHiddenControlsHidden() {
        show()
        chosen("0.5")
        assertEquals(.5f, speed, 0f)
        fold(); tap(.5f); after(doubleTapMs + 400)
        assertFalse(controlsShown())
        hold()
        assertEquals("exactly 2x, not twice the chosen speed", 2f, speed, 0f)
        touch { up() }
        after(600)
        assertEquals(.5f, speed, 0f)
        assertFalse(controlsShown())
    }

    @Test fun aPausedVideoIgnoresAHoldAndAnOrdinarySwipeStaysASwipe() {
        show(playing = false)
        hold()
        assertEquals(1f, speed, 0f)
        assertFalse(there("atlas-video-mark-2x"))
        assertTrue(controlsShown())
        touch { up() }
        after(doubleTapMs + 300)
        assertTrue("a long press is not a tap", controlsShown())
        rule.runOnIdle { fake.play(true) }; after(200)
        touch { swipe(at(.9f), at(.1f), 150) }
        after(700)
        assertEquals("4 of 8", counter())
        assertEquals(1f, speed, 0f)
    }

    /** One hold per cause; after each the speed is 1x again and the finger does nothing more. */
    @Test fun everythingElseThatEndsAHold() {
        show()
        fun ends(cause: String, playing: Boolean = true, end: () -> Unit) {
            rule.runOnIdle { fake.position = 30_000L; fake.play(true) }; after(200)
            hold()
            assertEquals("$cause: held", 2f, speed, 0f)
            end(); after(400)
            assertEquals(cause, 1f, speed, 0f)
            assertFalse("$cause: mark", there("atlas-video-mark-2x"))
            assertEquals("$cause: playing", playing, fake.playWhenReady)
            // The finger that stays has no second hold in it.
            after(longPressMs * 2)
            assertEquals("$cause, still down", 1f, speed, 0f)
        }
        fun lift() { touch { up() }; after(doubleTapMs + 300) }
        ends("another app takes the sound") { rule.runOnIdle { fake.loseSound(true) } }
        rule.runOnIdle { fake.loseSound(false) }; lift()
        ends("headphones out", playing = false) { rule.runOnIdle { fake.play(false) } }; lift()
        ends("the system takes the touch") { touch { cancel() } }
        ends("the end of the video") { rule.runOnIdle { fake.end() } }; lift()
        assertEquals("it stays at the end", fake.durationMs, fake.position)
        rule.runOnIdle { fake.player.seekTo(30_000L) }; after(400)
        ends("a second finger") { touch { down(1, at(.2f, .3f)) } }
        touch { up(1); up(0) }; after(400)
        assertEquals("3 of 8", counter())
        assertTrue(controlsShown())
    }

    @Test fun theNextVideoNeverHearsTheHeldOrTheChosenSpeed() {
        show()
        chosen("3")
        hold()
        assertEquals(2f, speed, 0f)
        val from = fake.log.size
        nextItem(); after(900)
        assertEquals("4 of 8", counter())
        val next = fake.log.drop(from)
        val loaded = next.indexOfFirst { it.startsWith("load") }
        assertTrue("$next", loaded >= 0 && "media/3" in next[loaded])
        assertEquals("the next video is loaded at 1x", "at 1.0x", next[loaded].takeLast(7))
        assertTrue("and stays there: $next", next.drop(loaded).none { it.startsWith("speed") && !it.startsWith("speed 1.0") })
        // The old finger is still down on the glass.
        rule.runOnIdle { fake.play(true) }; after(longPressMs * 2)
        assertEquals(1f, speed, 0f)
        touch { up() }; after(500)
        assertEquals(1f, speed, 0f)
        more()
        assertEquals("1 times, normal speed", state("atlas-video-speed"))
    }

    @Test fun aSheetEndsAHold() {
        show()
        hold()
        val details = rule.onAllNodesWithTag("atlas-video-surface").fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }.first { it.label == "Show details" }
        val from = fake.log.size
        rule.runOnIdle { details.action() }; after(700)
        assertTrue(there("atlas-viewer-details"))
        assertTrue("${fake.log.drop(from)}", fake.log.drop(from).first().startsWith("speed 1.0"))
        assertEquals(1f, speed, 0f)
    }

    @Test fun theAppLeavingEndsAHoldAndPauses() {
        show()
        hold()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(1f, speed, 0f)
        assertFalse(fake.playWhenReady)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        after(900)
        assertEquals(1f, speed, 0f)
        assertFalse(there("atlas-video-mark-2x"))
    }

    // ---- double-taps ---------------------------------------------------------------

    @Test fun doubleTapsOnTheSidesMoveTenSeconds() {
        show()
        doubleTap(.2f)
        assertEquals(20_000L, fake.position)
        assertTrue(there("atlas-video-mark-back"))
        assertTrue("the controls stay as they were", controlsShown())
        assertTrue(fake.playWhenReady)
        after(300)
        // A third quick tap on a mark is no tap of its own; a pair moves on again.
        doubleTap(.2f)
        assertEquals(10_000L, fake.position)
        assertTrue("the second pair starts the mark's time again", there("atlas-video-mark-back"))
        tap(.2f); after(doubleTapMs + 300)
        assertFalse(there("atlas-video-mark-back"))
        assertTrue("a tap on a mark leaves the controls", controlsShown())

        doubleTap(.2f); after(900)
        assertEquals(0L, fake.position)
        doubleTap(.2f)
        assertEquals("not before the start", 0L, fake.position)
        assertTrue("and the mark still says what was asked", there("atlas-video-mark-back"))
        after(900)

        rule.runOnIdle { fake.position = 55_000L }
        doubleTap(.8f)
        assertEquals("not past the last frame", 59_999L, fake.position)
        assertTrue(there("atlas-video-mark-forward"))
        assertEquals("3 of 8", counter())
        assertEquals(1f, speed, 0f)
    }

    @Test fun aPausedVideoMovesTenSecondsAndStaysPaused() {
        show(playing = false)
        doubleTap(.8f); after(900)
        assertEquals(40_000L, fake.position)
        assertFalse(fake.playWhenReady)
    }

    @Test fun aDoubleTapInTheMiddleZoomsInAndOut() {
        show()
        doubleTap(.5f); after(400)
        assertEquals(30_000L, fake.position)
        assertFalse(there("atlas-video-mark-back") || there("atlas-video-mark-forward"))
        assertTrue(videoActions().any { it.label == "Zoom out" })
        // Zoomed: a drag moves the picture, a hold still plays at 2x, the pager stays.
        touch { swipe(at(.7f), at(.4f), 300) }; after(400)
        assertEquals("3 of 8", counter())
        hold(); assertEquals(2f, speed, 0f)
        touch { up() }; after(500)
        doubleTap(.5f); after(400)
        assertTrue(videoActions().any { it.label == "Zoom in" })
    }

    /** The page asks for its TalkBack actions while it is composed. */
    @Test fun aPinchComposesThePageOnlyWhenItsActionsChange() {
        val controls = ViewerVideoControls(ViewerSpeedMemory(mutableStateOf(ViewerSpeedMemory.NONE)))
        controls.zoom.measured(IntSize(1_080, 2_340), IntSize(1_080, 1_920))
        var composed = 0
        rule.setContent {
            controls.actions("content://a", playing = false, ready = false, rememberCoroutineScope(), cut = true)
            SideEffect { composed++ }
        }
        rule.waitForIdle()
        val before = composed
        repeat(10) {
            rule.runOnIdle { controls.zoom.step(1.05f, Offset.Zero, Offset(540f, 1_170f)) }
            after(32)
        }
        assertTrue("${controls.zoom.pose}", controls.zoom.pose.scale > 1.5f)
        assertEquals("only for Zoom out instead of Zoom in", before + 1, composed)
    }

    /** The pager laid this video out while the photo before it was on screen; no finger has touched it. */
    @Test fun talkBackZoomsAVideoThatWasSwipedTo() {
        show(start = 1)
        nextItem(); after(700)
        assertEquals("3 of 8", counter())
        act("Zoom in"); after(400)
        assertTrue("${videoActions().map { it.label }}", videoActions().any { it.label == "Zoom out" })
        assertEquals("Zoomed in", said())
        act("Zoom out"); after(400)
        assertTrue(videoActions().any { it.label == "Zoom in" })
        assertEquals("Zoomed out", said())
    }

    /** Info on a zoomed video: it stands whole over its details, and swiping goes on. */
    @Test fun detailsOnAZoomedVideoLeaveItWholeAndThePagerFree() {
        show()
        doubleTap(.5f); after(400)
        assertTrue(videoActions().any { it.label == "Zoom out" })
        rule.onNodeWithTag("atlas-viewer-details-open").performClick(); after(700)
        assertTrue(there("atlas-viewer-details"))
        touch { swipe(at(.9f, .25f), at(.1f, .25f), 200) }; after(700)
        assertEquals("4 of 8", counter())
        // Back on the first one it plays whole again.
        touch { swipe(at(.1f, .25f), at(.9f, .25f), 200) }; after(700)
        assertEquals("3 of 8", counter())
        assertTrue(videoActions().any { it.label == "Zoom in" })
    }

    /** Pulls what stands at its right edge further, slowly, and ends the touch with [end]. */
    private fun pullPastTheEdge(end: TouchInjectionScope.() -> Unit) {
        touch {
            down(at(.8f, .3f))
            for (i in 1..10) { advanceEventTime(20); moveTo(at(.8f - .05f * i, .3f)) }
            end()
        }
        after(700)
    }

    private fun assertOnlyALiftedFingerTurnsThePage(here: String, next: String) {
        doubleTap(.5f); after(400)
        // To the edge first: a pull counts only from a touch that begins there.
        touch { swipe(at(.9f, .3f), at(.1f, .3f), 300) }; after(400)
        assertEquals("only moved to its edge", here, counter())
        pullPastTheEdge { cancel() }
        assertEquals("the system took the touch away", here, counter())
        pullPastTheEdge { up() }
        assertEquals("the finger was lifted", next, counter())
    }

    @Test fun aPullTheSystemTakesAwayDoesNotLeaveAZoomedVideo() {
        show()
        assertOnlyALiftedFingerTurnsThePage("3 of 8", "4 of 8")
    }

    @Test fun aPullTheSystemTakesAwayDoesNotLeaveAZoomedPhoto() {
        show(start = 1)
        assertOnlyALiftedFingerTurnsThePage("2 of 8", "3 of 8")
    }

    @Test fun aPinchTheSystemTakesAwayDoesNotCloseThePhoto() {
        show(start = 1)
        fun pinch(end: TouchInjectionScope.() -> Unit) {
            touch {
                fun put(apart: Float) { updatePointerTo(0, at(.5f - apart, .25f)); updatePointerTo(1, at(.5f + apart, .25f)) }
                down(0, at(.1f, .25f)); down(1, at(.9f, .25f))
                for (i in 1..10) { put(.4f - .03f * i); move() }
                end()
            }
            after(700)
        }
        pinch { cancel() }
        assertEquals(0, closed)
        assertEquals("2 of 8", counter())
        pinch { up(0); up(1) }
        assertEquals(1, closed)
    }

    /** Pulls what is on screen half the window down and ends the touch with [end]. */
    private fun pullDown(end: TouchInjectionScope.() -> Unit) {
        touch {
            down(at(.5f, .3f))
            for (i in 1..10) { advanceEventTime(16); moveTo(at(.5f, .3f + .05f * i)) }
            end()
        }
        after(700)
    }

    private fun assertAPullDownTheSystemTakesAwayStays(here: String) {
        val place = bounds("atlas-viewer-drag-photo")
        pullDown { cancel() }
        assertEquals("the system took the touch away", 0, closed)
        assertEquals(here, counter())
        assertEquals("back in its place", place, bounds("atlas-viewer-drag-photo"))
    }

    @Test fun aSwipeDownTheSystemTakesAwayDoesNotCloseAVideo() {
        show()
        assertAPullDownTheSystemTakesAwayStays("3 of 8")
    }

    @Test fun aSwipeDownTheSystemTakesAwayDoesNotCloseAPhoto() {
        show(start = 1)
        assertAPullDownTheSystemTakesAwayStays("2 of 8")
    }

    @Test fun aSwipeDownWithALiftedFingerStillCloses() {
        show()
        pullDown { up() }
        assertEquals(1, closed)
    }

    @Test fun twoQuickTapsBeforeTheVideoHasSettledAreOneTapAndNothingMore() {
        show(playing = false)
        nextItem()
        rule.mainClock.advanceTimeByFrame()
        // Still on its way, or not yet 180 ms still.
        doubleTap(.2f)
        after(900)
        assertEquals("Gallery controls hidden", state("atlas-video-surface"))
        assertTrue("${fake.log}", fake.log.none { it.startsWith("seek") })
        assertFalse(there("atlas-video-mark-back"))
    }

    /** In the test's own clock: 600 ms and the fade, counted again from every new pair. */
    @Test fun aMarkStandsForSixHundredMilliseconds() {
        show(playing = false); fold()
        /** From the last finger up to the moment the mark is gone. */
        fun stands(pairs: Int): Long {
            rule.mainClock.autoAdvance = false
            repeat(pairs) { n ->
                if (n > 0) rule.mainClock.advanceTimeBy(400)
                rule.onNodeWithTag("atlas-viewer").performTouchInput {
                    down(at(.8f)); advanceEventTime(40); up(); advanceEventTime(80); down(at(.8f)); advanceEventTime(40); up() }
            }
            val lifted = rule.mainClock.currentTime
            rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
            assertTrue(there("atlas-video-mark-forward"))
            while (there("atlas-video-mark-forward") && rule.mainClock.currentTime - lifted < 2_000L)
                rule.mainClock.advanceTimeByFrame()
            val stood = rule.mainClock.currentTime - lifted
            rule.mainClock.autoAdvance = true
            after(700)
            return stood
        }
        val once = stands(1)
        val again = stands(2)
        println("ATLAS_580 mark until gone: $once ms, after a second pair $again ms")
        for (stood in listOf(once, again)) assertTrue("$stood ms", stood in 560L..900L)
    }

    /** How long one tap waits before the controls go, in the test's own clock. */
    @Test fun aSingleTapWaitsOnlyForAPossibleSecondTap() {
        show(); fold()
        fun delay(x: Float): Long {
            val before = state("atlas-video-surface")
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("atlas-viewer").performTouchInput { down(at(x)); advanceEventTime(40); up() }
            val lifted = rule.mainClock.currentTime
            while (state("atlas-video-surface") == before && rule.mainClock.currentTime - lifted < 1_000L)
                rule.mainClock.advanceTimeByFrame()
            val waited = rule.mainClock.currentTime - lifted
            rule.mainClock.autoAdvance = true
            after(700)
            return waited
        }
        val middle = delay(.5f)
        val side = delay(.2f)
        println("ATLAS_580 single tap to controls: middle $middle ms, side $side ms, double-tap time $doubleTapMs ms")
        for (waited in listOf(middle, side))
            assertTrue("$waited ms", waited in doubleTapMs - 60..doubleTapMs + 60)
        // At the very edge, where a Back swipe starts, no second tap can count.
        val edge = delay(.02f)
        println("ATLAS_580 single tap at the edge: $edge ms")
        assertTrue("$edge ms", edge <= 50)
    }

    // ---- speed ---------------------------------------------------------------------

    @Test fun moreShowsTheSpeedFirstAndAChoiceAppliesAtOnce() {
        show()
        more()
        rule.onNodeWithTag("atlas-viewer-more-menu").assertIsDisplayed()
        assertFalse("the video keeps the place above the sheet", there("atlas-viewer-bottom-chrome"))
        assertEquals("1 times, normal speed", state("atlas-video-speed"))
        assertTrue("first row", bounds("atlas-video-speed").top < bounds("atlas-viewer-favourite").top)
        rule.onAllNodesWithTag("atlas-video-speeds").assertCountEquals(0)
        rule.onNodeWithTag("atlas-video-speed").performClick(); after(100)
        val cells = VIEWER_VIDEO_SPEEDS.map { "atlas-video-speed-${viewerSpeedLabel(it, Locale.ROOT).dropLast(1)}" }
        cells.forEach { rule.onNodeWithTag(it).assertIsDisplayed()
            assertTrue("$it ${bounds(it)}", bounds(it).height >= 48 * dp - 1 && bounds(it).width >= 48 * dp) }
        rule.onNodeWithTag("atlas-video-speed-1").assertIsSelected()
        // A second tap on the row closes the choices, a choice closes the sheet.
        rule.onNodeWithTag("atlas-video-speed").performClick(); after(100)
        assertFalse(there("atlas-video-speeds"))
        rule.onNodeWithTag("atlas-video-speed").performClick(); after(100)
        rule.onNodeWithTag("atlas-video-speed-1.5").performClick()
        assertEquals("at once", 1.5f, speed, 0f)
        assertEquals(1f, fake.speed.pitch, 0f)
        after(700)
        assertFalse(there("atlas-viewer-more-menu"))
        assertTrue(controlsShown())
        assertTrue("goes on playing", fake.playWhenReady)
        more()
        assertEquals("1.5 times", state("atlas-video-speed"))
    }

    @Test fun aPausedVideoStaysPausedAndEveryWayOutChangesNothing() {
        show(playing = false)
        chosen("2")
        assertEquals(2f, speed, 0f)
        assertFalse(fake.playWhenReady)
        val before = fake.log.toList()
        fun gone(how: String) { after(700); assertFalse(how, there("atlas-viewer-more-menu")); assertTrue(how, controlsShown()) }
        more(); back(); gone("Back")
        more(); touch("atlas-video-more-beside") { down(Offset(centerX, height * .2f)); up() }; gone("a tap beside it")
        more(); touch("atlas-viewer-more-menu") { swipe(Offset(centerX, height * .3f), Offset(centerX, height * .95f), 150) }
        gone("a swipe down")
        more(); rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); gone("the handle")
        assertEquals(before, fake.log.toList())
        assertEquals(0, closed)
        assertEquals("3 of 8", counter())
    }

    @Test fun theSpeedRowWaitsForThePlayer() {
        fake.durationMs = 0L
        show(playing = false)
        more()
        rule.onNodeWithTag("atlas-video-speed").assertIsNotEnabled()
        assertEquals("Available when the video has loaded", state("atlas-video-speed"))
        rule.runOnIdle { fake.durationMs = 60_000L }; after(400)
        assertEquals("1 times, normal speed", state("atlas-video-speed"))
    }

    @Test fun theOtherRowsOfMoreStillWorkAndPhotosKeepTheirMenu() {
        show()
        more()
        rule.onNodeWithTag("atlas-viewer-find-similar").performScrollTo().performClick(); after(700)
        assertEquals(listOf("find similar"), asked)
        assertFalse(there("atlas-viewer-more-menu"))
        more()
        rule.onNodeWithTag("atlas-viewer-menu-details").performScrollTo().performClick(); after(900)
        assertTrue("Details takes the sheet's place", there("atlas-viewer-details"))
        assertFalse(there("atlas-video-speed"))
    }

    /** A video from another app, or behind the lock screen: the speed, and nothing of the library. */
    @Test fun aVideoFromAnotherAppHasItsSpeedAndNothingElse() {
        show(access = ViewerAccess.EXTERNAL)
        more()
        assertEquals("1 times, normal speed", state("atlas-video-speed"))
        for (tag in listOf("atlas-viewer-favourite", "atlas-viewer-hide", "atlas-viewer-trash", "atlas-share-media",
            "atlas-video-save-frame", "atlas-viewer-add-to-album")) assertFalse(tag, there(tag))
    }

    @Test fun aPhotoHasNoSpeedRow() {
        show(start = 0)
        rule.onNodeWithTag("atlas-viewer-more").performClick(); after(500)
        assertTrue(there("atlas-viewer-print"))
        assertFalse(there("atlas-video-speed"))
        assertFalse(there("atlas-video-more-beside"))
    }

    @Test fun theSpeedSurvivesARotationAndEndsWithTheVideo() {
        val restoration = StateRestorationTester(rule)
        show(restoration = restoration)
        chosen("0.75")
        restoration.emulateSavedInstanceStateRestore()
        loaded()
        assertEquals("3 of 8", counter())
        assertEquals(.75f, speed, 0f)
        more()
        assertEquals("0.75 times", state("atlas-video-speed"))
        back()
        nextItem(); after(900)
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.PageLeft))
            .performSemanticsAction(SemanticsActions.PageLeft) { it() }; after(900)
        assertEquals("3 of 8", counter())
        assertEquals("back on it, it starts at 1x", 1f, speed, 0f)
    }

    @Test fun aDutchPhoneReadsDutchNumbers() {
        Locale.setDefault(Locale.forLanguageTag("nl-NL"))
        show()
        chosen("0.25")
        assertEquals(.25f, speed, 0f)
        more()
        assertEquals("0,25 times", state("atlas-video-speed"))
    }

    // ---- frames --------------------------------------------------------------------

    @Test fun holdingTheVideoTileOpensTheFramesAndTheSameFingerMovesThroughThem() {
        show()
        fold()
        assertEquals("Back folds the strip that opened by itself", 0, closed)
        rule.onNodeWithTag("atlas-thumbnail-2").assertIsDisplayed()
        val tile = bounds("atlas-thumbnail-2").center
        touch { down(tile) }
        after(VIDEO_SEEKER_PRESS_MS + 60)
        assertFalse("the video waits", fake.playWhenReady)
        after(400)
        touch { moveBy(Offset(-60 * dp, 0f)) }; after(100)
        touch { up() }; after(200)
        assertTrue("further on: ${fake.position}", fake.position > 31_000L)
        assertTrue("plays on", fake.playWhenReady)
        assertEquals("3 of 8", counter())
        assertEquals(1f, speed, 0f)
        rule.onNodeWithTag("atlas-video-frame-strip").assertIsDisplayed()
    }

    @Test @Config(qualifiers = NARROW_LANDSCAPE) fun holdingTheSeekBarPutsTheFramesInItsPlace() {
        show()
        // A drag that starts at once is an ordinary seek.
        touch("atlas-video-seek") { swipe(center, Offset(width * .75f, centerY), 120) }; after(300)
        assertFalse(there("atlas-video-frame-strip"))
        assertTrue("${fake.position}", fake.position in 42_000L..48_000L)
        assertTrue(fake.playWhenReady)
        val bar = bounds("atlas-video-seek")
        touch { down(bar.center) }
        after(VIDEO_SEEKER_PRESS_MS + 60)
        assertFalse(fake.playWhenReady)
        after(400)
        assertTrue(there("atlas-video-frame-strip"))
        val strip = bounds("atlas-video-frame-strip")
        assertTrue("$strip in place of $bar", kotlin.math.abs(strip.left - bar.left) < 2 && kotlin.math.abs(strip.bottom - bar.bottom) < 2)
        val held = fake.position
        touch { moveBy(Offset(60 * dp, 0f)) }; after(100)
        touch { up() }; after(300)
        assertTrue("back in time: $held to ${fake.position}", fake.position < held - 1_000L)
        assertTrue("plays on", fake.playWhenReady)
        back()
        assertEquals("Back folds the frames first", 0, closed)
        assertFalse(there("atlas-video-frame-strip"))
        rule.onNodeWithTag("atlas-video-seek").assertIsDisplayed()
        // TalkBack's way there.
        val show = rule.onNodeWithTag("atlas-video-seek").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == "Show frames" }
        rule.runOnIdle { show.action() }; after(500)
        assertEquals("Video position", rule.onNodeWithTag("atlas-video-frame-strip").fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].joinToString())
    }

    /** 1:23:45 has 25 frames, far wider than any place for them: the line still stands on the frame of its moment. */
    private fun theLineStandsOnItsFrame() {
        val count = VideoScrubMath.frameCount(fake.durationMs)
        for (at in listOf(0L, 700_000L, 2_110_000L, 5_020_000L)) {
            rule.runOnIdle { fake.position = at }; after(500)
            val line = bounds("atlas-video-playhead").center.x
            val tile = rule.onNodeWithTag("atlas-video-frame-tile-${(at * count / fake.durationMs).toInt()}", useUnmergedTree = true)
                .fetchSemanticsNode()
            val left = tile.positionInRoot.x
            assertTrue("$at ms: line $line, its frame from $left, ${tile.size.width} wide", line in left - 1f..left + tile.size.width + 1f)
        }
    }

    @Test fun theLineStandsOnTheFrameOfItsMomentUnderALongVideo() {
        fake = FakeViewerPlayer(5_025_000L)
        show(playing = false)
        theLineStandsOnItsFrame()
    }

    @Test @Config(qualifiers = NARROW_LANDSCAPE) fun theLineStandsOnTheFrameOfItsMomentInTheSeekBarsPlace() {
        fake = FakeViewerPlayer(5_025_000L)
        show(playing = false)
        val show = rule.onNodeWithTag("atlas-video-seek").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == "Show frames" }
        rule.runOnIdle { show.action() }; after(500)
        theLineStandsOnItsFrame()
    }

    // ---- TalkBack ------------------------------------------------------------------

    @Test fun talkBackHasTheSameResultsAsActions() {
        shadowOf(app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).setTouchExplorationEnabled(true)
        show()
        assertEquals(listOf("Play at 2×", "Back 10 seconds", "Forward 10 seconds", "Zoom in"), videoActions().map { it.label })
        act("Play at 2×")
        assertEquals(2f, speed, 0f); assertEquals("2 times", said())
        after(400)
        assertTrue("the controls stay in reach", controlsShown())
        act("Play at 1×")
        assertEquals(1f, speed, 0f); assertEquals("1 times", said())
        act("Back 10 seconds"); assertEquals(20_000L, fake.position); assertEquals("Back 10 seconds", said())
        act("Forward 10 seconds"); assertEquals(30_000L, fake.position); assertEquals("Forward 10 seconds", said())
        act("Zoom in"); after(300); assertEquals("Zoomed in", said())
        act("Zoom out"); after(300); assertEquals("Zoomed out", said())
        after(2_500); assertEquals("said once", "", said())
        // Holds and double-taps are TalkBack's own.
        hold(); assertEquals(1f, speed, 0f); touch { up() }; after(600)
        doubleTap(.2f); after(900); assertEquals(30_000L, fake.position)
        // "Play at 2x" ends for the same reasons as the hold.
        act("Play at 2×"); rule.runOnIdle { fake.play(false) }; after(300)
        assertEquals(1f, speed, 0f)
        assertEquals("a paused video has nothing to speed up",
            listOf("Back 10 seconds", "Forward 10 seconds", "Zoom in"), videoActions().map { it.label })
    }

    @Test fun talkBackLandsBackOnMore() {
        shadowOf(app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).setTouchExplorationEnabled(true)
        show()
        more()
        rule.onNodeWithTag("atlas-video-speed").assertIsFocused()
        rule.onNodeWithTag("atlas-video-speed").performClick(); after(100)
        rule.onNodeWithTag("atlas-video-speed-4").performClick(); after(900)
        assertEquals("4 times", said())
        rule.onNodeWithTag("atlas-viewer-more").assertIsFocused()
    }
}
