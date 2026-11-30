package nl.atlas.gallery

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * ZOOM-1 (#588): one-finger quick zoom on a photo. Double-tap, keep the
 * second touch down and drag vertically: up zooms in, down zooms out, around
 * the second touch; release keeps the level. Nothing is drawn.
 *
 * Design brief rev 2 and its PASS preflight are on #588; the numbers are the
 * ZOOM-1E preflight contract (`docs/design/zoom-1-preflight/README.md`).
 *
 * Arbitration rule (one owner per gesture):
 * - A second down inside the platform double-tap window is only a candidate.
 *   Reserve sub-slop travel from the magnified pan loop until it resolves.
 *   Released inside touch slop it is today's double-tap, untouched.
 * - The candidate claims the gesture once its travel reaches touch slop and is
 *   vertically dominant (|dy| >= 1.4 |dx|) with one pointer down. From then on
 *   the viewer's close/Details drag, the pager, the pan loop and the tap
 *   detector all stand down for the rest of that gesture.
 * - Travel that reaches slop without vertical dominance rejects the candidate
 *   for the whole gesture; the existing pager/pan paths keep it.
 * - A second pointer ends quick zoom and hands the current pose to pinch.
 *
 * Primitive fields only: nothing here allocates per pointer event (PERF-14).
 */
internal object ViewerQuickScale {
    /** Drag distance that doubles (up) or halves (down) the scale. */
    const val DP_PER_DOUBLING = 240f
    /** Same vertical-dominance ratio as the viewer's close/Details drag. */
    const val VERTICAL_DOMINANCE = 1.4f
}

/** What the photo's quick-zoom loop must do with one pointer event. */
internal enum class ViewerQuickScaleStep {
    /** Not quick zoom (yet): leave the event to the existing handlers. */
    NONE,
    /** Quick zoom takes this gesture now: start scaling, consume the event. */
    CLAIM,
    /** Quick zoom owns this gesture: rescale and consume the event. */
    SCALE,
    /** Quick zoom ended (finger up, another pointer, cancel): keep the pose. */
    END
}

/**
 * Shared, allocation-free ownership flag. The photo page sets it; the
 * viewer's outer vertical-drag tracker and the photo's pan loop read it on
 * every move and on release and stand down once [claims] moved during their
 * gesture.
 */
internal class ViewerQuickScaleOwner {
    /** Second contact is reserved until slop resolves; do not pan or cancel the tap. */
    @JvmField var pending: Boolean = false
    /** True while a quick zoom is scaling. */
    @JvmField var active: Boolean = false
    /** Increments once per claimed quick zoom; never reset. */
    @JvmField var claims: Int = 0
    /** False while Details is on screen: its own vertical drag owns the photo. */
    @JvmField var enabled: Boolean = true

    fun claim() {
        active = true
        claims++
    }
}

/**
 * The quick-zoom gesture state machine, fed from the photo's pointer loop.
 * Times are pointer uptimes in ms; positions are viewport pixels.
 */
internal class ViewerQuickScaleTracker(
    private val doubleTapTimeoutMs: Long,
    private val doubleTapMinTimeMs: Long,
    private val touchSlopPx: Float
) {
    private var phase = IDLE
    private var hasTap = false
    private var tapUpMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var anchorScale = 1f
    private var anchorY = 0f

    /** The second-touch position quick zoom scales around. */
    var pivotX = 0f
        private set
    var pivotY = 0f
        private set

    val scaling: Boolean get() = phase == SCALING
    val pending: Boolean get() = phase == CANDIDATE

    /** First pointer of a gesture went down. True when it may become quick zoom. */
    fun down(uptimeMs: Long, x: Float, y: Float, enabled: Boolean = true): Boolean {
        val gap = uptimeMs - tapUpMs
        val candidate = enabled && hasTap && gap >= doubleTapMinTimeMs && gap <= doubleTapTimeoutMs
        // A second down always ends the pending tap: a third tap starts afresh.
        hasTap = false
        downX = x
        downY = y
        phase = if (candidate) CANDIDATE else FIRST
        if (candidate) {
            pivotX = x
            pivotY = y
        }
        return candidate
    }

    /**
     * The tracked pointer moved to ([x], [y]) with [pressedPointers] down.
     * Returns [ViewerQuickScaleStep.CLAIM] once, then SCALE while it owns the
     * gesture.
     */
    fun move(x: Float, y: Float, pressedPointers: Int): ViewerQuickScaleStep {
        if (pressedPointers > 1) {
            val wasScaling = phase == SCALING
            phase = REJECTED
            return if (wasScaling) ViewerQuickScaleStep.END else ViewerQuickScaleStep.NONE
        }
        val dx = x - downX
        val dy = y - downY
        val reachedSlop = !(sqrt(dx * dx + dy * dy) < touchSlopPx)
        return when (phase) {
            FIRST -> {
                if (reachedSlop) phase = REJECTED // a drag, not a tap
                ViewerQuickScaleStep.NONE
            }
            CANDIDATE -> when {
                !reachedSlop -> ViewerQuickScaleStep.NONE
                abs(dy) >= abs(dx) * ViewerQuickScale.VERTICAL_DOMINANCE &&
                    dx.isFinite() && dy.isFinite() -> {
                    phase = SCALING
                    ViewerQuickScaleStep.CLAIM
                }
                else -> {
                    phase = REJECTED
                    ViewerQuickScaleStep.NONE
                }
            }
            SCALING -> ViewerQuickScaleStep.SCALE
            else -> ViewerQuickScaleStep.NONE
        }
    }

    /** The tracked pointer lifted. A still first tap arms the next down. */
    fun up(uptimeMs: Long, x: Float, y: Float): ViewerQuickScaleStep {
        val step = if (phase == SCALING) ViewerQuickScaleStep.END else ViewerQuickScaleStep.NONE
        if (phase == FIRST) {
            val dx = x - downX
            val dy = y - downY
            if (sqrt(dx * dx + dy * dy) < touchSlopPx) {
                hasTap = true
                tapUpMs = uptimeMs
            }
        }
        phase = IDLE
        return step
    }

    /** Pointer cancelled, page or focus changed: end without a phantom tap. */
    fun cancel(): ViewerQuickScaleStep {
        val step = if (phase == SCALING) ViewerQuickScaleStep.END else ViewerQuickScaleStep.NONE
        phase = IDLE
        hasTap = false
        return step
    }

    /** Start scaling from [startScale] with the finger at [y]: no jump at the claim. */
    fun begin(startScale: Float, y: Float) {
        anchorScale = if (startScale.isFinite() && startScale > 0f) startScale else 1f
        anchorY = y
    }

    /**
     * Target scale with the finger at [y]: `anchor * 2^(-dyDp / 240)`, clamped to
     * [minScale]..[maxScale]. At a clamp the anchor moves with the finger, so
     * reversing direction responds at once instead of crossing a dead band.
     */
    fun targetScale(y: Float, pxPerDp: Float, minScale: Float, maxScale: Float): Float {
        val raw = viewerQuickScaleFor(anchorScale, y - anchorY, pxPerDp)
        if (raw >= maxScale || raw <= minScale) {
            anchorScale = raw.coerceIn(minScale, maxScale)
            anchorY = y
            return anchorScale
        }
        return raw
    }

    private companion object {
        const val IDLE = 0
        const val FIRST = 1
        const val CANDIDATE = 2
        const val SCALING = 3
        const val REJECTED = 4
    }
}

/** `start * 2^(-dyPx / (240 dp))`: up (negative dy) zooms in. Non-finite input keeps [start]. */
internal fun viewerQuickScaleFor(start: Float, dyPx: Float, pxPerDp: Float): Float {
    // No takeIf: it boxes the Float, and ART (no escape analysis) would allocate per event.
    val safeStart = if (start.isFinite() && start > 0f) start else 1f
    if (!dyPx.isFinite() || !pxPerDp.isFinite() || pxPerDp <= 0f) return safeStart
    val dyDp = dyPx / pxPerDp
    return safeStart * 2f.pow(-dyDp / ViewerQuickScale.DP_PER_DOUBLING)
}
