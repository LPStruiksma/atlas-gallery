package nl.atlas.gallery.testkit

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.test.platform.app.InstrumentationRegistry

/** Throwaway (#2340): who is in the way of a touch, read out of Compose itself. */
internal object TouchPathProbe {
    private fun any(type: Class<*>, name: String) = generateSequence(type) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }.first { it.name == name }.apply { isAccessible = true }

    fun say(line: String) = line.chunked(3500).forEach { Log.i("ATLAS_TOUCH1", "PROBE $it") }

    fun dump(moment: String, node: SemanticsNode, at: Offset) {
        val view = (node.root as? ViewRootForTest)?.view ?: return say("$moment: no view")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            runCatching {
                val processor = any(view.javaClass, "pointerInputEventProcessor").get(view)!!
                val busy = any(processor.javaClass, "isProcessing").get(processor)
                val tracker = any(processor.javaClass, "hitPathTracker").get(processor)!!
                val producer = any(processor.javaClass, "pointerInputChangeEventProducer").get(processor)!!
                val down = any(producer.javaClass, "previousPointerInputData").get(producer)
                val known = down!!.javaClass.methods.first { it.name == "size" }.invoke(down)
                val last = any(view.javaClass, "previousMotionEvent").get(view)
                val place = IntArray(2).also { view.getLocationOnScreen(it) }
                say("$moment: attached=${view.isAttachedToWindow} view=${view.width}x${view.height} on screen " +
                    "${place.toList()} processing=$busy dispatching=${any(tracker.javaClass, "dispatchingEvent").get(tracker)} " +
                    "pointers known=$known last=$last")
                val root = view.javaClass.getMethod("getRoot").invoke(view)!!
                val resultType = Class.forName("androidx.compose.ui.node.HitTestResult")
                val result = resultType.getConstructor().newInstance() as List<*>
                val hit = root.javaClass.declaredMethods.first { it.name.startsWith("hitTest-") && !it.name.endsWith("default") }
                hit.isAccessible = true
                hit.invoke(root, java.lang.Float.floatToRawIntBits(at.x).toLong().shl(32) or
                    (java.lang.Float.floatToRawIntBits(at.y).toLong() and 0xffffffffL), result, 1, true)
                say("$moment: hit path at $at has ${result.size}")
                result.forEachIndexed { index, hitNode -> say("$moment:   $index ${describe(hitNode!!)}") }
            }.onFailure { say("$moment: probe failed ${it.stackTraceToString().take(900)}") }
        }
    }

    private fun describe(hitNode: Any): String {
        val handler = runCatching { any(hitNode.javaClass, "_pointerInputEventHandler").get(hitNode)?.javaClass?.name }.getOrNull()
        val job = runCatching { any(hitNode.javaClass, "pointerInputJob").get(hitNode)?.toString() }.getOrNull()
        val scope = runCatching { any(hitNode.javaClass, "scope").get(hitNode)?.toString() }.getOrNull()
        val coordinator = runCatching { any(hitNode.javaClass, "coordinator").get(hitNode) }.getOrNull()
        val layout = runCatching { coordinator!!.javaClass.methods.first { it.name == "getLayoutNode" }.invoke(coordinator).toString() }.getOrNull()
        return "${hitNode.javaClass.name.substringAfterLast('.')} handler=$handler job=$job scope=${scope?.take(160)} " +
            "at ${runCatching { (coordinator as LayoutCoordinates).boundsInRoot() }.getOrNull()} in ${layout?.take(200)}"
    }
}
