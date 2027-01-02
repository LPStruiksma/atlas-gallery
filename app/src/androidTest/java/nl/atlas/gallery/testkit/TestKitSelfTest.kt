package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import nl.atlas.gallery.UserEditFeedback
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.tapInList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves, on the emulator, each helper of the test kit and each fact that
 * docs/testing/EMULATOR_TESTS.md builds on. If one of these fails, the rules
 * need another look before any test is "fixed" around it.
 *
 * Every test starts and ends with the keyboard hidden and changes no setting
 * that it does not put back.
 */
@RunWith(AndroidJUnit4::class)
class TestKitSelfTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun activityKeyboardInset(): Int =
        onMainThread { compose.activity.window.decorView.keyboardInset() }

    @Before fun startsWithTheKeyboardHidden() {
        dismissSystemAnrDialog()
        assertEquals("the previous test left the keyboard up", 0, activityKeyboardInset())
    }

    @After fun leavesTheKeyboardHidden() {
        compose.hideKeyboard()
        assertEquals(0, activityKeyboardInset())
    }

    /** The app draws edge to edge, so a keyboard covers content instead of resizing the window. */
    private fun drawEdgeToEdge() = compose.runOnUiThread {
        compose.activity.window.setDecorFitsSystemWindows(false)
    }

    private fun expectFailure(containing: String, block: () -> Unit) {
        try {
            block()
        } catch (expected: AssertionError) {
            assertTrue("message should contain '$containing': ${expected.message}",
                expected.message.orEmpty().contains(containing))
            return
        }
        fail("expected a failure containing '$containing'")
    }

    private fun fieldAndBottomButton(onPress: () -> Unit) {
        drawEdgeToEdge()
        var text by mutableStateOf("")
        compose.setContent {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                BasicTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("field"))
                Button(onPress, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .testTag("bottom")) { Text("Bottom") }
            }
        }
    }

    // Rule 3. The fact first: a raw click on a cut-off node does nothing and
    // says nothing. tap() scrolls to what it can reach, fires once, and
    // refuses what it cannot reach, with the bounds in the message.
    @Test fun tapFiresOnceScrollsToItsTargetAndRefusesAClippedOne() {
        var clipped by mutableIntStateOf(0)
        var far by mutableIntStateOf(0)
        var plain by mutableIntStateOf(0)
        compose.setContent {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Button({ plain++ }, Modifier.testTag("plain")) { Text("Plain") }
                Button({}, Modifier.testTag("disabled"), enabled = false) { Text("Disabled") }
                Box(Modifier.fillMaxWidth().height(80.dp).clipToBounds()) {
                    Button({ clipped++ }, Modifier.offset(y = 240.dp).testTag("clipped")) {
                        Text("Clipped")
                    }
                }
                Column(Modifier.fillMaxWidth().height(240.dp)
                    .verticalScroll(rememberScrollState())) {
                    Spacer(Modifier.height(1_200.dp))
                    Button({ far++ }, Modifier.testTag("far")) { Text("Far") }
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
        compose.onNodeWithTag("far").performClick()
        compose.onNodeWithTag("clipped").performClick()
        compose.waitForIdle()
        assertEquals("a raw click on a node scrolled out of view is lost", 0, far)
        assertEquals("a raw click on a clipped node is lost", 0, clipped)

        compose.tap(hasTestTag("plain"))
        compose.waitForIdle()
        assertEquals("tap() on a visible button fires once", 1, plain)

        compose.tap(hasTestTag("far"))
        compose.waitForIdle()
        assertEquals("tap() scrolls the node into view and clicks it once", 1, far)
        compose.onNodeWithTag("far").assertFullyVisible()

        expectFailure("laid out at") { compose.tap(hasTestTag("clipped")) }
        assertEquals(0, clipped)
        expectFailure("is disabled") { compose.tap(hasTestTag("disabled")) }
    }

    // Rule 4: a tap can name its effect; no effect is a failure that says
    // where the pointer went. The tap is a real pointer: a scrim on top of
    // the button takes it, which a click action would not notice.
    @Test fun tapWithAnEffectFailsWhenNothingHappens() {
        var pressed by mutableIntStateOf(0)
        var covered by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                Button({ pressed++ }, Modifier.testTag("button")) { Text("Button") }
                if (covered) {
                    Box(Modifier.fillMaxSize().testTag("scrim")
                        .pointerInput(Unit) { detectTapGestures { } })
                }
            }
        }
        compose.tap(hasTestTag("button")) { pressed == 1 }
        covered = true
        compose.waitForIdle()
        expectFailure("at the touch, on top there: 'scrim'") {
            compose.tap(hasTestTag("button"), timeoutMs = 1_000L) { pressed == 2 }
        }
        assertEquals("the scrim took the second tap", 1, pressed)
    }

    // #2340: the listener drops what the app still wants to tell from the test before.
    @Test fun aMessageThatNoPageShowedIsDroppedAndOneOnAPageStays() {
        val feedback = UserEditFeedback()
        val shown = SelectionResultMessages()
        feedback.show("left by the test before")
        assertEquals("left by the test before", LeftoverMessage.drop(feedback))
        feedback.attach(shown)
        assertEquals("the next page opens without it", null, shown.current)

        feedback.show("for this page")
        assertEquals(null, LeftoverMessage.drop(feedback))
        assertEquals("for this page", shown.current?.text)
    }

    // Rule 3: a page that is still filling in can move the row at any moment.
    @Test fun aRowThatMovesDuringTheTapIsNeverMissed() {
        // #2697: in Clean up three photos come in above the rows when the look for copies ends, and every row
        // moves 260 px down. #2743: in Collections a late part pushes the row off the screen. Here that line
        // arrives at each single reading of the row, and once more while the finger is down.
        var line by mutableStateOf(0.dp)
        var coming = 0.dp
        var withThePress = false
        var rows = 0
        var bars = 0
        compose.setContent {
            Box(Modifier.size(300.dp, 400.dp).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (withThePress) line = coming
                }
            }) {
                LazyColumn(Modifier.fillMaxSize().testTag("list")) {
                    item(key = "head") { Spacer(Modifier.fillMaxWidth().height(60.dp)) }
                    if (line > 0.dp) item(key = "line") { Spacer(Modifier.fillMaxWidth().height(line)) }
                    item(key = "others") { Spacer(Modifier.fillMaxWidth().height(160.dp)) }
                    item(key = "row") {
                        Spacer(Modifier.fillMaxWidth().height(60.dp).testTag("row").clickable { rows++ })
                    }
                    item(key = "more") { Spacer(Modifier.fillMaxWidth().height(400.dp)) }
                }
                Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(100.dp)
                    .testTag("atlas-nav-pill").clickable { bars++ })
            }
        }
        var readings = 0
        var moveAt = 0
        val row = SemanticsMatcher("the row") { node ->
            (node.config.getOrNull(SemanticsProperties.TestTag) == "row").also {
                if (it && ++readings == moveAt) line = coming
            }
        }
        fun tapTheRow() = runCatching { compose.tapInList(row, "list", 1_000L) { rows == 1 } }.exceptionOrNull()
        assertEquals(null, tapTheRow())
        val all = readings
        val press = all + 1
        val outcomes = listOf(99.dp, 900.dp).flatMap { height -> (1..press).map { at ->
            line = 0.dp
            compose.waitForIdle()
            compose.onNodeWithTag("list").performScrollToIndex(0)
            rows = 0; bars = 0; readings = 0; moveAt = at; coming = height; withThePress = at == press
            val refusal = tapTheRow()
            "$height at ${if (at == press) "the press" else "$at"}: " + when {
                bars > 0 -> "the bar took the touch"
                rows != 1 -> "tapped $rows times, ${refusal?.message}"
                refusal != null -> "tapped, and then ${refusal.message}"
                else -> "landed"
            }
        } }
        Log.i(TEST_KIT_LOG_TAG, "a line at each of $all readings of the row, and at the press: $outcomes")
        assertEquals("$outcomes", emptyList<String>(), outcomes.filterNot { it.endsWith("landed") })
    }

    // A product timer that fires inside the click's own frame is the case no check before the touch can see.
    @Test fun aPressUnderWhichTheNodeMovesIsCancelledAndDoneAgain() {
        var moved by mutableStateOf(false)
        var pressed = 0
        compose.setContent {
            LaunchedEffect(Unit) {
                delay(8L)
                moved = true
            }
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                Button({ pressed++ }, Modifier.offset(y = if (moved) 300.dp else 0.dp).testTag("button")) {
                    Text("Button")
                }
            }
        }
        compose.tap(hasTestTag("button"))
        compose.waitForIdle()
        assertTrue("the button moved in the frame of the first press", moved)
        assertEquals("the press under which it moved tapped nothing, the next one tapped once", 1, pressed)
    }

    // A page that takes in new photos can make a tile anew on the same place: the press went with the old one.
    @Test fun aPressUnderWhichTheNodeIsMadeAnewIsCancelledAndDoneAgain() {
        var made by mutableIntStateOf(0)
        var again = false
        var pressed = 0
        var other = 0
        var top by mutableStateOf(0.dp)
        compose.setContent {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (again) { again = false; made++ }
                }
            }) {
                key(made) { Spacer(Modifier.offset(y = top).size(200.dp, 60.dp).testTag("tile").clickable { pressed++ }) }
                Spacer(Modifier.align(Alignment.Center).size(200.dp, 60.dp).testTag("other").clickable { other++ })
            }
        }
        for (place in listOf(100.dp, 0.dp)) {
            compose.runOnIdle { top = place; pressed = 0; other = 0; again = true }
            compose.tap(hasTestTag("tile"))
            compose.runOnIdle { assertEquals("the first press did nothing, the second one tapped once", 1, pressed) }
            compose.tap(hasTestTag("other"))
            compose.runOnIdle { assertEquals("the pointer was up again", 1, other) }
        }
        assertEquals("made anew under both first presses", 2, made)
    }

    // A card that closes on the DOWN takes its node with it; the next tap on that page still works.
    @Test fun aTapOnACardThatClosesOnTheDownLeavesNoPointerDown() {
        var open by mutableStateOf(true)
        var other = 0
        compose.setContent {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    open = false
                }
            }) {
                if (open) Spacer(Modifier.size(200.dp, 60.dp).testTag("card").clickable { })
                Spacer(Modifier.align(Alignment.Center).size(200.dp, 60.dp).testTag("other").clickable { other++ })
            }
        }
        compose.tap(hasTestTag("card")) { !open }
        compose.tap(hasTestTag("other"))
        compose.runOnIdle { assertEquals("the pointer was up again", 1, other) }
    }

    // Moving under the finger every time is no late layout but a fault of the page, and stays a failure.
    @Test fun tapFailsWhenTheNodeMovesAwayFromEveryPress() {
        var presses by mutableIntStateOf(0)
        var pressed = 0
        compose.setContent {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                Box(Modifier.offset(y = (presses * 40).dp).size(200.dp, 60.dp).testTag("shy")
                    .pointerInput(Unit) {
                        awaitEachGesture { awaitFirstDown(requireUnconsumed = false); presses++ }
                    }.clickable { pressed++ })
            }
        }
        expectFailure("while the pointer was down") { compose.tap(hasTestTag("shy")) }
        assertEquals("no press was let go", 0, pressed)
    }

    // A node that moves on the UP has been tapped, for example a strip that centres what was chosen.
    @Test fun tapFailsWhenTheNodeMovesAsThePointerIsLifted() {
        var pressed by mutableIntStateOf(0)
        val scroll = ScrollState(0)
        compose.setContent {
            Column(Modifier.size(300.dp, 400.dp).verticalScroll(scroll)) {
                Spacer(Modifier.height(200.dp))
                Box(Modifier.size(200.dp, 60.dp).testTag("jumpy").clickable {
                    pressed++
                    scroll.dispatchRawDelta(90f)
                })
                Spacer(Modifier.height(900.dp))
            }
        }
        expectFailure("moved when the pointer was lifted") { compose.tap(hasTestTag("jumpy")) }
        assertEquals("it was tapped once and not again", 1, pressed)
    }

    // Rule 2 on the emulator's own keyboard: typing leaves it hidden by
    // default; when asked for, it comes up, has a height, and a node under it
    // is neither "above the keyboard" nor tappable.
    @Test fun deviceKeyboardIsHiddenAfterTypingAndShownOnRequest() {
        var pressed by mutableIntStateOf(0)
        fieldAndBottomButton { pressed++ }
        compose.typeText(hasTestTag("field"), "Synthetic Ada")
        assertEquals("typeText leaves the keyboard hidden", 0, compose.keyboardInsetPx())
        compose.onNodeWithTag("field").assertTextEquals("Synthetic Ada")
        compose.assertAboveKeyboard(hasTestTag("bottom"))
        compose.tap(hasTestTag("bottom"))
        compose.waitForIdle()
        assertEquals(1, pressed)

        val started = SystemClock.uptimeMillis()
        compose.typeText(hasTestTag("field"), "!", KeyboardAfter.Shown)
        val height = compose.keyboardInsetPx()
        Log.i(TEST_KIT_LOG_TAG, "device keyboard: $height px after " +
            "${SystemClock.uptimeMillis() - started} ms")
        assertTrue("the keyboard has a height", height > 0)
        compose.assertAboveKeyboard(hasTestTag("field"))
        expectFailure("not above the keyboard") { compose.assertAboveKeyboard(hasTestTag("bottom")) }
        expectFailure("under the keyboard") { compose.tap(hasTestTag("bottom")) }
        assertEquals(1, pressed)

        compose.hideKeyboard()
        assertEquals(0, compose.keyboardInsetPx())
        compose.awaitWindowSettled()
    }

    // #2365: a page or dialog that is lifted a moment after its keyboard comes up can be tapped;
    // tap() waits for it instead of refusing at the first look.
    @Test fun tapWaitsForANodeThatIsLiftedAboveTheKeyboard() {
        var pressed by mutableIntStateOf(0)
        var lifted by mutableStateOf(false)
        drawEdgeToEdge()
        compose.setContent {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                BasicTextField("", { }, Modifier.fillMaxWidth().testTag("field"))
                Button({ pressed++ }, Modifier.align(if (lifted) Alignment.TopEnd else Alignment.BottomCenter)
                    .navigationBarsPadding().testTag("bottom")) { Text("Bottom") }
            }
        }
        withTestKeyboard(TestKeyboard.Fixed) {
            compose.typeText(hasTestTag("field"), "a", KeyboardAfter.Shown)
            onMainThread { compose.activity.window.decorView.postDelayed({ lifted = true }, 700L) }
            compose.tap(hasTestTag("bottom"))
            compose.waitForIdle()
            assertEquals(1, pressed)
            compose.hideKeyboard()
        }
    }

    // The fixed test keyboard opens at one known height, every time: 918 px
    // of a 2340 px display by default, or the height the test names. The
    // device's own input method is selected again afterwards.
    @Test fun fixedKeyboardOpensAtTheSameKnownHeightEveryTime() {
        val deviceKeyboard = selectedInputMethod()
        Log.i(TEST_KIT_LOG_TAG, "before: selected=$deviceKeyboard " +
            "enabled=${testShell("ime list -s").replace("\n", ",")}")
        fieldAndBottomButton { }
        val window = onMainThread { compose.activity.window.decorView.height }
        withTestKeyboard(TestKeyboard.Fixed) {
            val heights = (1..5).map { round ->
                val started = SystemClock.uptimeMillis()
                compose.typeText(hasTestTag("field"), "a", KeyboardAfter.Shown)
                val inset = compose.keyboardInsetPx()
                Log.i(TEST_KIT_LOG_TAG, "fixed keyboard round $round: inset=$inset px of " +
                    "$window after ${SystemClock.uptimeMillis() - started} ms")
                expectFailure("under the keyboard") { compose.tap(hasTestTag("bottom")) }
                compose.hideKeyboard()
                inset
            }
            assertEquals("the keyboard has one height on every open: $heights",
                1, heights.toSet().size)
            assertEquals("918 px of a 2340 px display by default",
                Math.round(window * 918f / 2340f), heights.first())
        }
        withTestKeyboard(TestKeyboard.Fixed, fixedHeightPx = 600) {
            compose.typeText(hasTestTag("field"), "b", KeyboardAfter.Shown)
            assertEquals("the height the test named", 600, compose.keyboardInsetPx())
            compose.hideKeyboard()
            // The same keyboard service, still selected, is asked for another
            // height: it reads the height on every show, not once (#502). A
            // service kept from an earlier selection meets this case.
            testShell("settings put global $FIXED_KEYBOARD_HEIGHT_SETTING 700")
            compose.typeText(hasTestTag("field"), "c", KeyboardAfter.Shown)
            assertEquals("a height named while the keyboard stays selected", 700,
                compose.keyboardInsetPx())
            compose.hideKeyboard()
        }
        assertEquals("the device's own input method is selected again",
            deviceKeyboard, selectedInputMethod())
        assertFalse("the test keyboards are disabled again",
            testShell("ime list -s").contains("nl.atlas.gallery.testkit"))
    }

    // With TestKeyboard.None typing works and the window is never inset.
    @Test fun noKeyboardTakesTextAndNeverInsetsTheWindow() {
        fieldAndBottomButton { }
        withTestKeyboard(TestKeyboard.None) {
            compose.onNodeWithTag("field").performClick()
            compose.typeText(hasTestTag("field"), "Synthetic Ada")
            compose.onNodeWithTag("field").performClick()
            var largest = 0
            val until = SystemClock.uptimeMillis() + 2_000L
            compose.awaitThat("2 s without a keyboard") {
                largest = maxOf(largest, compose.keyboardInsetPx())
                SystemClock.uptimeMillis() >= until
            }
            assertEquals("no keyboard inset in 2 s after focusing the field", 0, largest)
            compose.onNodeWithTag("field").assertTextEquals("Synthetic Ada")
        }
    }

    // Rule 1: a wait that times out names its outcome, the screen and the device.
    @Test fun awaitThatReportsWhatItWaitedForAndTheDevice() {
        compose.setContent { Text("Synthetic screen", Modifier.testTag("screen")) }
        expectFailure("waiting for: something that never happens") {
            compose.awaitThat("something that never happens", timeoutMs = 500L) { false }
        }
        expectFailure("animator scale") {
            compose.awaitThat("the device line", timeoutMs = 500L) { false }
        }
        compose.awaitWindowSettled()
    }

    /** #2259: a screen capture that finds no frame within its own 2 s ended the whole wait. */
    @Test fun awaitThatGoesOnWhenOnePollTimesOutItself() {
        compose.setContent { Text("Synthetic screen", Modifier.testTag("screen")) }
        var polls = 0
        compose.awaitThat("the third look", timeoutMs = 5_000L) {
            polls++
            if (polls == 1) throw ComposeTimeoutException("Condition still not satisfied after 2000 ms")
            // What captureToImage() throws when Android copies no pixels within 1 s.
            if (polls == 2) throw AssertionError("Failed waiting for PixelCopy!")
            true
        }
        assertEquals(3, polls)
        expectFailure("polls timed out themselves") {
            compose.awaitThat("a capture that never works", timeoutMs = 500L) {
                throw ComposeTimeoutException("Condition still not satisfied after 2000 ms")
            }
        }
        var other = 0
        expectFailure("a real fault") {
            compose.awaitThat("a condition that breaks", timeoutMs = 5_000L) {
                other++
                throw AssertionError("a real fault")
            }
        }
        assertEquals("any other failure still ends the wait at once", 1, other)
    }

    // Two clocks: delay() in composition runs on the Compose test clock. Real
    // time passing does not run it; advancing the test clock does.
    @Test fun productDelaysRunOnTheVirtualClockNotOnRealTime() {
        var fired by mutableStateOf(false)
        compose.setContent {
            LaunchedEffect(Unit) {
                delay(2_000L)
                fired = true
            }
            Text("waiting")
        }
        compose.waitForIdle()
        SystemClock.sleep(2_500L)
        compose.waitForIdle()
        assertFalse("2.5 s of real time must not run a 2 s delay()", fired)
        compose.advanceVirtualTime(2_000L)
        assertTrue("advancing the virtual clock runs it", fired)
    }

    /** #2571: a row that arrived above a photo while its picture was taken gave the pixels below that row. */
    @Test fun captureWholeShowsTheNodeThatMovesWhileItsPictureIsTaken() {
        var goal by mutableStateOf(0.dp)
        var above by mutableStateOf(0.dp)
        compose.setContent {
            // Runs in the frames that the capture itself asks for: an idle page does not pass a delay.
            LaunchedEffect(goal) {
                delay(16L)
                above = goal
            }
            Column(Modifier.fillMaxSize().background(Color.White).statusBarsPadding()) {
                Spacer(Modifier.height(above))
                Box(Modifier.size(80.dp).background(Color.Red).testTag("photo"))
            }
        }
        repeat(20) { turn ->
            val next = if (turn % 2 == 0) 160.dp else 0.dp
            compose.runOnIdle { goal = next }
            val photo = compose.onNodeWithTag("photo").captureWhole().toPixelMap()
            assertEquals("the middle of the photo, turn $turn", Color.Red, photo[photo.width / 2, photo.height / 2])
            compose.advanceVirtualTime(100L)
            assertEquals("the photo did move in turn $turn", next, above)
        }
    }

    // REAL-USE-1 (#1925): motion on means all three scales at 1 inside the
    // block, and every old value back after it, also after a failure.
    @Test fun realMotionTurnsEveryScaleOnAndPutsItBack() {
        val before = motionScales()
        withRealMotion {
            motionScales().forEach { (name, value) ->
                assertEquals("$name inside withRealMotion", 1f, value.toFloatOrNull())
            }
        }
        assertEquals("scales after withRealMotion", before, motionScales())
        expectFailure("inside") { withRealMotion { throw AssertionError("inside") } }
        assertEquals("scales after a failing block", before, motionScales())
    }

    /** #2467: fails when Android refuses the call, which the listener only logs. */
    @Test fun theCodecServicesGetMoreThanOneAnswerThread() = CodecAnswerThreads.raise()

    // REAL-USE-1 (#1925): a busy library really is busy while the block runs:
    // MediaStore keeps changing and the People scan and thumbnail warm work
    // both ran through their real schedulers. After it, no row is left.
    @Test fun busyLibraryRunsRealWorkDuringTheBlockAndCleansUp() {
        val folder = "ATLAS-Busy-SelfTest-1925"
        busyLibrary(items = 40, batch = 10, folder = folder) { busy ->
            compose.awaitThat(busy, "40 rows written and both works ran", 60_000L) {
                busy.mediaStoreWrites >= 40 && busy.ran(BusyLibrary.PEOPLE_SCAN) &&
                    busy.ran(BusyLibrary.THUMBNAIL_WARM)
            }
            val written = busy.mediaStoreWrites
            compose.awaitThat(busy, "the library keeps changing after the inserts", 10_000L) {
                busy.mediaStoreWrites > written
            }
            Log.i(TEST_KIT_LOG_TAG, busy.report())
        }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val left = context.contentResolver.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.MediaColumns._ID),
            "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("Pictures/$folder/"), null
        )?.use { it.count } ?: -1
        assertEquals("busy-library rows left after the block", 0, left)
    }
}
