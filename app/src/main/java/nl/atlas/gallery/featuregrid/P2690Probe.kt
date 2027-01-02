package nl.atlas.gallery.featuregrid

import android.util.Log
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize

/** PROBE ONLY: says every touch that reaches a node, when it is taken away, and when the node comes and goes. */
internal data class P2690Touch(val name: String) : ModifierNodeElement<P2690Touch.Node>() {
    class Node(var name: String) : Modifier.Node(), PointerInputModifierNode {
        private val id get() = System.identityHashCode(this).toString(16)
        private fun say(text: String) = Log.i("ATLAS_TESTKIT", "P2690 node $name@$id $text").let { }
        override fun onAttach() = say("attach")
        override fun onDetach() = say("detach")
        override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
            if (pass == PointerEventPass.Initial || pass == PointerEventPass.Final) say("$pass ${pointerEvent.type} $bounds " +
                pointerEvent.changes.joinToString { "${it.id.value} ${it.position} pressed=${it.pressed} was=${it.previousPressed} consumed=${it.isConsumed} t=${it.uptimeMillis}" })
        }
        override fun onCancelPointerInput() = say("CANCEL")
        override fun sharePointerInputWithSiblings() = true
    }
    override fun create() = Node(name)
    override fun update(node: Node) { node.name = name }
    override fun InspectorInfo.inspectableProperties() { name = "p2690" }
}
