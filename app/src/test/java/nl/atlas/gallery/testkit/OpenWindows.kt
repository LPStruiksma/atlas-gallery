package nl.atlas.gallery.testkit

import android.app.Dialog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowViewRootImpl
import java.io.Closeable
import java.time.Duration

/**
 * Dialogs with a focused text field on the JVM. Under the Compose test rule such a dialog never
 * comes to rest (AppNotIdle, #1245), so this drives the main looper itself, for a set time, and
 * reads the semantics of every open window.
 *
 * It has its own recomposer and frame clock: Compose's shared one keeps a "frame is coming" flag
 * across tests, while Robolectric drops that frame at the end of each test.
 */
internal class OpenWindows(content: @Composable () -> Unit) : Closeable {
    private val handler = Handler(Looper.getMainLooper())
    private val frames = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { waiting ->
            handler.postDelayed({
                val frame = runCatching { onFrame(SystemClock.uptimeMillis() * 1_000_000) }
                // As Android does it: the layout belongs to the frame, before anything goes on after
                // it. A scroll that is animated reads there how far it still has to go.
                layOut()
                waiting.resumeWith(frame)
            }, FRAME_MILLIS)
        }
    }
    private val scope = CoroutineScope(handler.asCoroutineDispatcher() + frames + SupervisorJob())
    private val recomposer = Recomposer(scope.coroutineContext)
    private var applying = false
    private val writes = Snapshot.registerGlobalWriteObserver {
        if (!applying) {
            applying = true
            handler.post { applying = false; Snapshot.sendApplyNotifications() }
        }
    }
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    init {
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        show(content)
    }

    private fun show(content: @Composable () -> Unit) {
        controller.get().setContent(recomposer, content)
        settle()
    }

    /**
     * Lets [millis] pass. The top window has the focus, as Android gives it to a new dialog, and
     * every window is laid out again, for what changed outside a frame: nothing draws here.
     */
    fun settle(millis: Long = 1_000) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat(SLICES) {
            looper.idleFor(Duration.ofMillis(millis / SLICES))
            val windows = windows()
            windows.forEach { view ->
                val focused = view === windows.last()
                if (view.hasWindowFocus() != focused) {
                    Shadow.extract<ShadowViewRootImpl>(view.rootView.parent).callWindowFocusChanged(focused)
                }
            }
            layOut()
        }
    }

    private fun layOut() = roots().forEach(RootForTest::measureAndLayoutForTest)

    fun nodes(): List<SemanticsNode> = roots().flatMap { all(it.semanticsOwner.unmergedRootSemanticsNode) }

    fun find(tag: String): SemanticsNode? =
        nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    fun node(tag: String): SemanticsNode = checkNotNull(find(tag)) {
        "no single $tag; on screen: ${nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }}"
    }

    fun text(tag: String): String = checkNotNull(node(tag).config.getOrNull(SemanticsProperties.EditableText)).text

    fun selection(tag: String): TextRange =
        checkNotNull(node(tag).config.getOrNull(SemanticsProperties.TextSelectionRange))

    fun focused(tag: String): Boolean = node(tag).config.getOrNull(SemanticsProperties.Focused) == true

    fun enabled(tag: String): Boolean = node(tag).config.getOrNull(SemanticsProperties.Disabled) == null

    /** What the keyboard does with a letter: it replaces the selection. */
    fun type(tag: String, words: String) = act(tag, SemanticsActions.InsertTextAtCursor) { it(AnnotatedString(words)) }

    /** A finger moves the list [tag] on by [px]. */
    fun scroll(tag: String, px: Float) = act(tag, SemanticsActions.ScrollBy) { it(0f, px) }

    fun select(tag: String, range: TextRange) =
        act(tag, SemanticsActions.SetSelection) { it(range.start, range.end, false) }

    /** The keyboard's Done key. [settled] false: the next step comes before the screen has reacted. */
    fun done(tag: String, settled: Boolean = true) = act(tag, SemanticsActions.OnImeAction, settled) { it() }

    fun click(tag: String) {
        // The tag may sit on the row or on the button inside it.
        val target = all(node(tag)).first { it.config.getOrNull(SemanticsActions.OnClick) != null }
        checkNotNull(target.config[SemanticsActions.OnClick].action).invoke()
        settle()
    }

    /** As [click], on the button that says [words]. */
    fun clickText(words: String) {
        val button = nodes().last { node ->
            node.config.getOrNull(SemanticsActions.OnClick) != null && all(node).any { said ->
                said.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true
            }
        }
        checkNotNull(button.config[SemanticsActions.OnClick].action).invoke()
        settle()
    }

    fun recreate(content: @Composable () -> Unit) {
        controller.recreate()
        show(content)
    }

    override fun close() {
        controller.pause().stop().destroy()
        recomposer.cancel()
        scope.cancel()
        // It ends on the main thread. Until then Compose keeps it, and with it the activity.
        shadowOf(Looper.getMainLooper()).idle()
        writes.dispose()
    }

    private fun <T : Function<Boolean>> act(
        tag: String, key: SemanticsPropertyKey<AccessibilityAction<T>>, settled: Boolean = true, call: (T) -> Unit
    ) {
        call(checkNotNull(node(tag).config[key].action) { "$tag cannot ${key.name}" })
        if (settled) settle()
    }

    private fun windows(): List<View> = listOf(controller.get().window.decorView) +
        ShadowDialog.getShownDialogs().filter(Dialog::isShowing).mapNotNull { it.window?.decorView }

    private fun roots(): List<RootForTest> = windows().flatMap(::rootsIn)

    private fun rootsIn(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) +
            ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { rootsIn(group.getChildAt(it)) } }
                ?: emptyList())

    private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)

    private companion object {
        const val FRAME_MILLIS = 16L
        const val SLICES = 10
    }
}
