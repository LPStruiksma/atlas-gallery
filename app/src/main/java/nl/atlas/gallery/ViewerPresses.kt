package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed

/** What a page does with a finger that is no press. A page is one video (#580) or one photo (#583). */
internal interface ViewerPressPan {
    /** A finger past the touch slop belongs to [move], not to the pager or the viewer. */
    val takesDrag: Boolean
    /** The first finger came down. */
    fun down(place: Offset)
    /** A second finger came down. */
    fun pinched()
    /** Every event of a drag or a pinch, also the last. What is not consumed here goes on to the pager. */
    fun move(event: PointerEvent, pinched: Boolean)
    /** The last finger of a drag or a pinch was lifted; not asked when the system took the touch away. */
    fun lifted(pinched: Boolean)
}

/**
 * The one press handler of the viewer: feeds a page's fingers to [gestures] and hands
 * its answers to [act], with the place of the first finger. Nothing is consumed before
 * a hold, a pinch or a drag has begun: the pager and the viewer's own drag keep every
 * ordinary swipe.
 */
internal suspend fun PointerInputScope.viewerPresses(
    gestures: ViewerVideoGestures, pan: ViewerPressPan, act: (ViewerVideoTouch, Offset) -> Unit
) = awaitPointerEventScope {
    var last = 0L
    var finger = PointerId(-1L)
    var place = Offset.Zero
    var mine = false
    // Taken until every finger is off: by a hold, or by a pinch or drag.
    var heldNow = false
    var moving = false
    var pinched = false
    while (true) {
        val until = gestures.deadline()
        val event: PointerEvent = if (until == null) awaitPointerEvent() else {
            withTimeoutOrNull((until - last).coerceAtLeast(1L)) { awaitPointerEvent() } ?: run {
                last = until
                val touch = gestures.passed(until)
                if (touch == ViewerVideoTouch.HOLD) heldNow = true
                act(touch, place)
                null
            } ?: continue
        }
        last = event.changes.maxOf { it.uptimeMillis }
        val down = event.changes.count { it.pressed }
        val fresh = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
        if (fresh != null && event.changes.none { it.id != fresh.id && (it.pressed || it.previousPressed) }) {
            finger = fresh.id
            place = fresh.position
            pan.down(place)
            heldNow = false; moving = false; pinched = false
            act(gestures.down(fresh.uptimeMillis, place.x, place.y), place)
            // A button, a bar or a strip under the finger owns this touch.
            mine = !fresh.isConsumed
            if (!mine) act(gestures.cancel(), place)
            continue
        }
        val change = event.changes.firstOrNull { it.id == finger }
        val lifted = event.liftsFinger()
        if (mine && down > 1 && !pinched) {
            pinched = true; moving = true; heldNow = false
            act(gestures.secondFinger(), place)
            pan.pinched()
        }
        when {
            !mine -> Unit
            moving -> pan.move(event, pinched)
            change == null -> Unit
            change.changedToUpIgnoreConsumed() -> {
                val taken = change.isConsumed
                if (heldNow) change.consume()
                act(if (taken) gestures.cancel() else gestures.up(change.uptimeMillis), place)
            }
            // Moving during a hold neither ends it nor swipes, also not after it was ended.
            heldNow -> event.changes.forEach { it.consume() }
            else -> {
                act(gestures.move(change.position.x, change.position.y), place)
                if (!gestures.undecided && pan.takesDrag && !change.isConsumed) {
                    moving = true
                    pan.move(event, false)
                }
            }
        }
        if (down == 0) {
            if (moving && lifted) pan.lifted(pinched)
            gestures.lifted()
            heldNow = false; moving = false
        }
    }
}
