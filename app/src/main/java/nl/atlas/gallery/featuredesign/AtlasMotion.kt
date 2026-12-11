package nl.atlas.gallery.featuredesign

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing

/**
 * FLOW (#710): the one set of motion values every Atlas transition uses, so
 * gestures and transitions move the same way everywhere.
 *
 * Behaviour follows Samsung Gallery (parity research GRID:G3, VIEW:V20,
 * VIEW:V23; `docs/product/SAMSUNG_PARITY_SPEC.md` Motion row): sine in-out
 * curves, 160 ms double-tap zoom, 200 ms shared element, 350 ms pinch
 * settle. The curves are the One UI sine in-out family, written as cubic
 * Béziers (0.33, 0) → (x, 1); a lower x eases out more strongly.
 */
object AtlasMotion {
    /** Strong ease-out sine in-out: layout changes such as a pinch settle. */
    val SineInOut80: Easing = CubicBezierEasing(0.33f, 0f, 0.2f, 1f)

    /** Medium sine in-out: zooms and shared-element moves. */
    val SineInOut70: Easing = CubicBezierEasing(0.33f, 0f, 0.3f, 1f)

    /** Full-length settle of a grid pinch after release (GRID:G3). */
    const val PINCH_SETTLE_MS = 350

    /** Shortest pinch settle, so a nearly finished pinch still eases in. */
    const val PINCH_SETTLE_MIN_MS = 120

    /** Viewer double-tap zoom (VIEW:V20). */
    const val DOUBLE_TAP_ZOOM_MS = 160

    /** FLOW-5 (#714): thumbnail tap lands the photo instantly, but eases the strip. */
    const val FILMSTRIP_TAP_MS = 260
    val FilmstripTapEase: Easing = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)

    /** Grid tile ↔ viewer shared element (VIEW:V23). */
    const val SHARED_ELEMENT_MS = 200

    /**
     * FLOW-7A (#1592): page push and pop. A deeper page slides in from the
     * right (10 % of the width) and fades in while the page left drifts back
     * 3 % and dims to 60 %; Back is the exact reverse and a predictive Back
     * gesture scrubs it. Within the parity spec's 200–350 ms; the offsets
     * and dim are Atlas design values (storyboard on #1592), not Samsung
     * measurements.
     */
    const val PAGE_PUSH_MS = 300
    const val PAGE_POP_MS = 250
    const val PAGE_OVER_SHIFT = 0.10f
    const val PAGE_UNDER_SHIFT = 0.03f
    const val PAGE_UNDER_ALPHA = 0.6f
    /** Material 3 emphasized curve: a quick start that settles softly. */
    val PageEase: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * True when the system "Remove animations" setting (animator duration
     * scale 0) is on. Then transitions cut straight to their end; motion that
     * follows the finger still follows it, because that is not an animation.
     */
    fun animationsDisabled(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f
    }.getOrDefault(false)
}
