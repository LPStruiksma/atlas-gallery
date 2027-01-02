package nl.atlas.gallery.testkit

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.isRoot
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
 * an overlay that swallows the touch is caught by the missing effect.
 *
 * A page that is still filling in can move the node at any moment (#2697). When
 * that happens before the UP, the press is cancelled, which taps nothing, and the
 * checks start again, at most five times. A node that moves on the UP itself has
 * been tapped: that fails with both positions. It never taps twice.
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
 * [bringIn] puts the node where the one matched by [clearOf], a bar that floats over
 * the page, does not lie over it. It runs before the checks, and again when the page
 * moved the node since or pushed it off the screen (#2743).
 */
fun ComposeTestRule.tap(
    matcher: SemanticsMatcher,
    useUnmergedTree: Boolean = false,
    timeoutMs: Long = 10_000L,
    clearOf: SemanticsMatcher? = null,
    bringIn: (() -> Unit)? = null,
    effect: () -> Boolean
) {
    var onTop = "nothing"
    val point = pointerTap(matcher, useUnmergedTree, clearOf, bringIn) { onTop = topmostAt(it) }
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
    matcher: SemanticsMatcher, useUnmergedTree: Boolean, clearOf: SemanticsMatcher? = null,
    bringIn: (() -> Unit)? = null, beforeTouch: (Offset) -> Unit = {}
): Offset {
    val autoAdvance = mainClock.autoAdvance
    val again = ArrayList<String>()
    while (again.size < CHECK_AGAIN) {
        if (again.isNotEmpty()) Log.i(TEST_KIT_LOG_TAG,
            "tap(${matcher.description}): ${again.last()}; nothing was tapped, checking it again")
        awaitOnPage(matcher, useUnmergedTree, bringIn)
        val (target, node) = try {
            bringIn?.invoke()
            awaitTappable(matcher, useUnmergedTree).let { it to it.fetchSemanticsNode("tap(): the node disappeared") }
        } catch (gone: AssertionError) {
            // A lazy list drops a row that a late line pushed off the screen: bring it in again.
            if (bringIn == null || exists(matcher, useUnmergedTree)) throw gone
            again += "it left the screen during the checks"
            continue
        }
        fun place() = runCatching { target.fetchSemanticsNode().wholeInRoot() }.getOrNull()
        val checked = node.wholeInRoot()
        // Read now: a node that the page throws away has no root any more.
        val root = node.root
        fun stands() = root != null && node.root === root && node.wholeInRoot() == checked
        fun gone() = place().let { now ->
            if (now == checked) "it was made anew at ${checked.px()}" else "it moved from ${checked.px()} to ${now?.px() ?: "nowhere"}"
        }
        val over = clearOf?.let { bar -> onAllNodes(bar).fetchSemanticsNodes(atLeastOneRootRequired = false) }
            ?.firstOrNull { it.boundsInRoot.contains(checked.center) }
        if (over != null) {
            again += "it lay under ${over.label()} at ${checked.px()}"
            continue
        }
        beforeTouch(checked.center)
        // The MOVE advances the Compose clock by one frame, and in that frame the page shows whatever came
        // in meanwhile. The clock is held otherwise, so a row that comes in does so before the UP or after
        // the tap. A lazy list moves its rows without that clock: so both looks are inside the gesture.
        // The pointer belongs to the page, because the node can go and the pointer must not stay down.
        val page = isRoot() and SemanticsMatcher("the page of the node") { it.root === root }
        mainClock.autoAdvance = false
        try {
            var touched = false
            if (root != null) onNode(page).performTouchInput {
                touched = stands()
                if (touched) {
                    down(checked.center)
                    move()
                }
            }
            if (!touched) {
                again += "${gone()} before the touch"
                continue
            }
            // A card can close on the DOWN itself; whether that was right is for the effect to say.
            val closed = bringIn == null && place() == null
            var lifted = closed
            if (exists(page)) onNode(page).performTouchInput {
                lifted = closed || stands()
                if (lifted) up() else cancel()
            }
            if (!lifted) {
                again += "${gone()} while the pointer was down"
                continue
            }
            val after = place()
            if (after != null && after != checked) throw AssertionError("tap(${matcher.description}): the node " +
                "moved when the pointer was lifted, from ${checked.px()} to ${after.px()}. The touch may have " +
                "missed it. Wait for the layout to finish before the tap.")
            return checked.center
        } finally {
            mainClock.autoAdvance = autoAdvance
        }
    }
    throw AssertionError("tap() refused: ${matcher.description} was not ready after $CHECK_AGAIN rounds of " +
        "checks: ${again.joinToString("; ")}. Device: ${describeDevice()}")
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
 *
 * #2571: captureToImage() reads where the node is, then runs the test clock until the window has
 * been drawn again, and copies the place it read before. A row that arrives above the node in those
 * frames moves it away, and the picture shows what is there now. So a node that is somewhere else
 * after its picture is photographed again. One that never stands still keeps its last picture.
 */
fun SemanticsNodeInteraction.captureWhole(): ImageBitmap {
    val node = fetchSemanticsNode("captureWhole(): the node does not exist")
    if (node.visibilityProblem() != null && node.hasScrollParent()) performScrollTo()
    var place = assertFullyVisible().fetchSemanticsNode().boundsInWindow
    var picture = captureToImage()
    repeat(CAPTURE_AGAIN) {
        // A node that is gone by now was there for its picture; the next look at it says so.
        val now = runCatching { fetchSemanticsNode() }.getOrNull() ?: return picture
        if (now.boundsInWindow == place) return picture
        Log.i(TEST_KIT_LOG_TAG, "captureWhole: ${now.label()} moved from ${place.px()} to " +
            "${now.boundsInWindow.px()} while its picture was taken; taking it again")
        place = assertFullyVisible().fetchSemanticsNode().boundsInWindow
        picture = captureToImage()
    }
    return picture
}

/** How often [captureWhole] starts again for a node that moved meanwhile. */
private const val CAPTURE_AGAIN = 5

/** Waits for the node; one that its list does not hold right now is brought in at every look. */
private fun ComposeTestRule.awaitOnPage(
    matcher: SemanticsMatcher, useUnmergedTree: Boolean, bringIn: (() -> Unit)?
) {
    var notBroughtIn: Throwable? = null
    try {
        awaitThat("${matcher.description} to exist before tap") {
            exists(matcher, useUnmergedTree) || bringIn != null &&
                runCatching(bringIn).onFailure { notBroughtIn = it }.isSuccess && exists(matcher, useUnmergedTree)
        }
    } catch (timeout: AssertionError) {
        notBroughtIn?.let(timeout::addSuppressed)
        throw timeout
    }
}

private fun ComposeTestRule.awaitTappable(
    matcher: SemanticsMatcher, useUnmergedTree: Boolean
): SemanticsNodeInteraction {
    val what = "tap"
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

/** How often [tap] starts its checks again for a node that moved since, or came to lie under a bar. */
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
