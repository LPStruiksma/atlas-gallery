package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

/**
 * The tap for emulator tests (docs/testing/EMULATOR_TESTS.md, rules 3 and 4).
 *
 * Compose's performClick() is a touch at the centre of the node's CLIPPED
 * bounds. For a node scrolled out of its list, or one a keyboard-padded list
 * no longer shows, the touch lands somewhere else: nothing happens and
 * nothing fails. The test times out later on whatever the tap should have
 * caused.
 *
 * tap() waits until the node exists, scrolls it into its scroll parent, and
 * requires it to be enabled, whole on screen, above the keyboard (it waits up
 * to three seconds for that: a dialog is lifted a moment after its keyboard
 * comes up) and at the same place on two frames in a row. Then it sends a
 * pointer DOWN and UP at the node's centre, so hit testing still happens and
 * an overlay that swallows the touch is caught by the missing effect. A node
 * that moves between those checks and the touch is checked again, and nothing
 * has been touched yet (#2697). If the node moved while the pointer was down it
 * fails with both positions. It never touches twice.
 *
 * Compose test pointers go straight to the Compose view. They do not pass the
 * window, so the keyboard window cannot take them and a Window.Callback never
 * sees them; only UiAutomation.injectInputEvent travels that path.
 */
fun ComposeTestRule.tap(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
    pointerTap(matcher, useUnmergedTree)
}

/**
 * [tap], then [effect] must become true within [timeoutMs]. For tests about
 * touch delivery (TOUCH-1, gestures, hit targets) and wherever the next step
 * depends on the tap having landed. No effect is a failure that says where
 * the pointer went, what was on top there at the touch and what is there now.
 * [bringIn] puts the node where nothing lies over it. It runs before the checks,
 * and again when the page moved the node after them.
 */
fun ComposeTestRule.tap(
    matcher: SemanticsMatcher,
    useUnmergedTree: Boolean = false,
    timeoutMs: Long = 10_000L,
    bringIn: () -> Unit = {},
    effect: () -> Boolean
) {
    var onTop = "nothing"
    val point = pointerTap(matcher, useUnmergedTree, bringIn) { onTop = topmostAt(it) }
    try {
        awaitThat("the effect of tap(${matcher.description})", timeoutMs, effect)
    } catch (timeout: AssertionError) {
        throw AssertionError("tap(${matcher.description}) had no effect. The pointer went " +
            "to ${point.x.toInt()},${point.y.toInt()} px; at the touch, on top there: $onTop; " +
            "now at that point: ${topmostAt(point)}. " + timeout.message, timeout)
    }
}

/** What is drawn last at [point], as far as it has semantics. A card that took a touch may be gone later. */
private fun ComposeTestRule.topmostAt(point: Offset): String = runCatching {
    onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .lastOrNull { it.boundsInRoot.contains(point) }?.let { "${it.label()} ${it.place()}" }
}.getOrNull() ?: "nothing"

/** Sends the checked pointer tap and returns the point it went to, in root px. */
private fun ComposeTestRule.pointerTap(
    matcher: SemanticsMatcher, useUnmergedTree: Boolean, bringIn: () -> Unit = {}, beforeTouch: (Offset) -> Unit = {}
): Offset {
    val autoAdvance = mainClock.autoAdvance
    val moves = ArrayList<String>()
    repeat(CHECK_AGAIN) {
        bringIn()
        val target = awaitTappable(matcher, useUnmergedTree)
        val checked = target.fetchSemanticsNode().wholeInRoot()
        beforeTouch(checked.center)
        // The click advances the Compose clock by one frame between DOWN and UP. Hold the clock
        // otherwise, from the last look on: a line that arrives above the node meanwhile waits, and the
        // position read after UP is the one the pointer met and not yet the result of the click itself.
        val before = target.fetchSemanticsNode("tap(): the node disappeared").wholeInRoot()
        mainClock.autoAdvance = false
        try {
            if (before != checked) Log.i(TEST_KIT_LOG_TAG, "old press: moved and not noticed")
            if (before.center.isSpecified) {
                target.performTouchInput { click() }
                val after = runCatching { target.fetchSemanticsNode().wholeInRoot() }.getOrNull()
                if (after != null && after != before) {
                    throw AssertionError("tap(${matcher.description}): the node moved while the pointer " +
                        "was down, from ${before.px()} to ${after.px()}. The touch may have missed it. " +
                        "Wait for the layout to finish before the tap.")
                }
                return before.center
            }
            moves += "from ${checked.px()} to ${before.px()}"
        } finally {
            mainClock.autoAdvance = autoAdvance
        }
        Log.i(TEST_KIT_LOG_TAG, "tap(${matcher.description}): the node moved ${moves.last()} before the touch; " +
            "checking it again")
    }
    throw AssertionError("tap() refused: ${matcher.description} moved after each of $CHECK_AGAIN checks, " +
        "${moves.joinToString()}. Device: ${describeDevice()}")
}

/** Fails unless the whole node is on screen and above the keyboard. */
fun SemanticsNodeInteraction.assertFullyVisible(): SemanticsNodeInteraction {
    val node = fetchSemanticsNode("assertFullyVisible(): the node does not exist")
    node.visibilityProblem()?.let { throw AssertionError("${node.label()} $it") }
    return this
}

/**
 * captureToImage() for pixel checks (rule 9): it copies only the clipped part of a
 * node, so a tile half under a header gives pixels of the wrong place.
 * Scrolls the node into view and refuses a node that is still not whole.
 */
fun SemanticsNodeInteraction.captureWhole(): ImageBitmap {
    val node = fetchSemanticsNode("captureWhole(): the node does not exist")
    if (node.visibilityProblem() != null && node.hasScrollParent()) performScrollTo()
    return assertFullyVisible().captureToImage()
}

private fun ComposeTestRule.awaitTappable(
    matcher: SemanticsMatcher, useUnmergedTree: Boolean
): SemanticsNodeInteraction {
    val what = "tap"
    awaitThat("${matcher.description} to exist before $what") {
        exists(matcher, useUnmergedTree)
    }
    awaitNavigationBarBack()
    val target = onNode(matcher, useUnmergedTree)
    var node = target.fetchSemanticsNode()
    if (node.visibilityProblem() != null && node.hasScrollParent()) {
        target.performScrollTo()
        node = target.fetchSemanticsNode("$what(): the node disappeared while scrolling to it")
    }
    fun refuse(why: String): Nothing = throw AssertionError("$what() refused: " +
        "${matcher.description} $why. Device: ${describeDevice()}")
    if (SemanticsProperties.Disabled in node.config) refuse("is disabled (${node.place()})")
    // #2365: a dialog that opens with its keyboard knows the keyboard's height a moment before
    // Android moves the dialog above it. A node that stays under the keyboard is still refused.
    val latest = SystemClock.uptimeMillis() + ABOVE_KEYBOARD_MS
    fun requireTouchable() {
        var problem = target.fetchSemanticsNode("$what(): the node disappeared").visibilityProblem()
        while (problem != null && problem.startsWith(UNDER_KEYBOARD) && SystemClock.uptimeMillis() < latest) {
            sampleOnFrames { }
            problem = target.fetchSemanticsNode("$what(): the node disappeared").visibilityProblem()
        }
        problem?.let { refuse(it) }
    }
    requireTouchable()
    node = target.fetchSemanticsNode("$what(): the node disappeared")
    // Still: the same place on two display frames in a row, checked a few times.
    var before = node.wholeInRoot()
    repeat(STILL_ATTEMPTS) {
        sampleOnFrames { }
        val after = target.fetchSemanticsNode("$what(): the node disappeared").wholeInRoot()
        if (after == before) {
            requireTouchable()
            if (target.fetchSemanticsNode("$what(): the node disappeared").wholeInRoot() == before) return target
        }
        before = after
    }
    refuse("is still moving after $STILL_ATTEMPTS checks (now at ${before.px()})")
}

private const val STILL_ATTEMPTS = 30

/** How often [tap] checks a node that moved after its checks and before the touch. */
private const val CHECK_AGAIN = 5

/** How long [tap] gives a node to come out from under a keyboard that is still opening. */
private const val ABOVE_KEYBOARD_MS = 3_000L

private const val UNDER_KEYBOARD = "is under the keyboard"

/**
 * Why a person could not see or touch the whole node, or null when they can:
 * it has no size, a scroll viewport or clipping parent cuts it, or it lies
 * under the keyboard. Other content drawn on top of it is not detected.
 */
fun SemanticsNode.visibilityProblem(): String? {
    val whole = wholeInRoot()
    val shown = boundsInRoot
    if (whole.width < 1f || whole.height < 1f) return "has no size (laid out at ${whole.px()})"
    val cut = abs(shown.left - whole.left) > 1f || abs(shown.top - whole.top) > 1f ||
        abs(shown.right - whole.right) > 1f || abs(shown.bottom - whole.bottom) > 1f
    if (cut) {
        val clipper = generateSequence(parent) { it.parent }
            .firstOrNull { !it.boundsInRoot.containsRect(whole) }
        return "is cut off: laid out at ${whole.px()}, visible part ${shown.px()}" +
            (clipper?.let { ", clipped by ${it.label()} at ${it.boundsInRoot.px()}" } ?: "")
    }
    val view = (root as? ViewRootForTest)?.view ?: return null
    val (keyboard, windowHeight) = onMainThread { view.keyboardInset() to view.rootView.height }
    if (keyboard > 0) {
        val bottom = positionInWindow.y + size.height
        val keyboardTop = windowHeight - keyboard
        if (bottom > keyboardTop + 1f) {
            return "$UNDER_KEYBOARD: its bottom is at ${bottom.toInt()} px in the " +
                "window and the keyboard starts at $keyboardTop px"
        }
    }
    return null
}

private fun SemanticsNode.wholeInRoot(): Rect = Rect(positionInRoot, size.toSize())

private fun Rect.containsRect(other: Rect): Boolean =
    other.left >= left - 1f && other.top >= top - 1f &&
        other.right <= right + 1f && other.bottom <= bottom + 1f

private fun SemanticsNode.place(): String =
    "laid out at ${wholeInRoot().px()}, visible part ${boundsInRoot.px()}"

internal fun SemanticsNode.hasScrollParent(): Boolean =
    generateSequence(parent) { it.parent }.any { SemanticsActions.ScrollBy in it.config }

internal fun SemanticsNode.label(): String {
    val tag = config.getOrNull(SemanticsProperties.TestTag)
    val text = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    return when {
        tag != null -> "'$tag'"
        !text.isNullOrEmpty() -> "'$text'"
        else -> "node #$id"
    }
}

private fun Rect.px(): String =
    "${left.toInt()},${top.toInt()}..${right.toInt()},${bottom.toInt()} px"
