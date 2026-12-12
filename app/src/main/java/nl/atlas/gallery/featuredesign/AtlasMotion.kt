package nl.atlas.gallery.featuredesign

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * FLOW (#710) + FEEL-1 (#1803): the one set of motion values every Atlas
 * movement uses. `docs/design/MOTION.md` is the table this file implements;
 * change a value there and here in the same PR.
 *
 * Every movement is one of three kinds:
 *
 * - **Rigid**: structure. Tabs, selection checks, menus, text, layout changes
 *   and zooms. Fixed duration, One UI sine in-out curve, never overshoots.
 * - **Elastic**: things under the finger. They track the finger 1:1, give
 *   with resistance past an end ([rubberBand]) and, on release, settle with a
 *   critically damped spring that starts from the finger's speed, so a throw
 *   carries and lands softly instead of restarting a fixed-length tween.
 * - **Quick**: appearance only. Fades of messages, icons and floating chrome,
 *   150 ms at most, no movement.
 *
 * Behaviour follows Samsung Gallery (parity research GRID:G3, VIEW:V14,
 * VIEW:V20, VIEW:V23; `docs/product/SAMSUNG_PARITY_SPEC.md` Motion row; raw
 * interpolators in the atlas-native samsung-rea set: `PathInterpolator` types
 * SINE_IN_OUT_70/80, the 200 ms viewer `TransitionSet`, the strip's
 * PathInterpolator(0.22, 0.25, 0, 1) and `AccelerateInterpolator(2.0)` for
 * hiding progress views). Values Samsung's code does not give are marked
 * "Atlas choice" here and in MOTION.md.
 *
 * Nothing outside this file calls `spring(` or `tween(` directly; the static
 * guard `test/additive-regressions/feel-1-motion-tokens-1803.mjs` fails if
 * one appears.
 */
object AtlasMotion {
    // ---- Curves ---------------------------------------------------------

    /** One UI SINE_IN_OUT_80: strong ease-out, for layout changes such as a pinch settle. */
    val SineInOut80: Easing = CubicBezierEasing(0.33f, 0f, 0.2f, 1f)

    /** One UI SINE_IN_OUT_70: zooms, shared-element moves and other Rigid moves. */
    val SineInOut70: Easing = CubicBezierEasing(0.33f, 0f, 0.3f, 1f)

    /** Samsung's filmstrip smooth-scroll curve (VIEW:V14). */
    val FilmstripTapEase: Easing = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)

    /** Quick appear: decelerates into view (Atlas choice: Material linear-out-slow-in). */
    val QuickInEase: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** Quick disappear: Samsung hides progress views with AccelerateInterpolator(2.0), i.e. t². */
    val QuickOutEase: Easing = Easing { t -> t * t }

    // ---- Durations ------------------------------------------------------

    /** Full-length settle of a grid pinch after release (GRID:G3, 350 ms SINE_IN_OUT_80). */
    const val PINCH_SETTLE_MS = 350

    /** Shortest pinch settle, so a nearly finished pinch still eases in (Atlas choice). */
    const val PINCH_SETTLE_MIN_MS = 120

    /** Viewer double-tap zoom (VIEW:V20, 160 ms SINE_IN_OUT_70). */
    const val DOUBLE_TAP_ZOOM_MS = 160

    /** FLOW-5 (#714): thumbnail tap lands the photo instantly, but eases the strip (Atlas choice length). */
    const val FILMSTRIP_TAP_MS = 260

    /** Grid tile ↔ viewer shared element (VIEW:V23, 200 ms `TransitionSet`). */
    const val SHARED_ELEMENT_MS = 200

    /** Rigid default: tabs, menus, checks, row folds (Samsung's 200 ms viewer/transition length). */
    const val RIGID_MS = 200

    /** Rigid small: a selection check or a single tile's state (Atlas choice). */
    const val RIGID_SMALL_MS = 150

    /** Rigid large: a sheet or a list re-placing its rows (Atlas choice, below the 350 ms layout settle). */
    const val RIGID_LARGE_MS = 250

    /**
     * FLOW-6 (#715): a sharper photo layer (the 2400 px base) fading in once
     * over the opaque preview underneath, with [SineInOut70] (brief: ≤120 ms).
     */
    const val IMAGE_ARRIVAL_MS = 120

    /**
     * FLOW-6 (#715): a video's poster dissolving over its first live frame
     * (VIEW:V17; Samsung's 200 ms viewer length, brief cap 350 ms), [SineInOut70].
     */
    const val VIDEO_FIRST_FRAME_MS = 200

    /** Quick fade in (brief: ≤150 ms). */
    const val QUICK_IN_MS = 150

    /** Quick fade out: a touch shorter, so things leave faster than they arrive (Atlas choice). */
    const val QUICK_OUT_MS = 120

    // ---- Elastic --------------------------------------------------------

    /**
     * Elastic settle: critically damped (never overshoots, so a settle never
     * shows a neighbour or a gap it should not) and soft enough that the
     * release speed carries into the landing. ~300 ms from a standstill
     * (Atlas choice; the details sheet's tuned value since #details-motion).
     */
    const val ELASTIC_DAMPING = 1f
    const val ELASTIC_STIFFNESS = 500f

    /** Elastic snap of a flung strip or row onto its resting item: a little firmer (Atlas choice). */
    const val ELASTIC_SNAP_STIFFNESS = 700f

    /** Resistance constant of [rubberBand]: 0.55 is the platform-wide "rubber band" feel (Atlas choice). */
    const val RUBBER_BAND_RESISTANCE = 0.55f

    /** Furthest a pinch past the last zoom level may still grow or shrink the grid (Atlas choice: 12 %). */
    const val PINCH_PAST_END_LIMIT = 0.12f

    // ---- Specs ----------------------------------------------------------

    /** Rigid move: fixed length, sine in-out, no overshoot. */
    fun <T> rigid(durationMs: Int = RIGID_MS, easing: Easing = SineInOut70): DurationBasedAnimationSpec<T> =
        tween(durationMs, easing = easing)

    /** Rigid layout change (pinch settle, re-flowing grid): the stronger ease-out curve. */
    fun <T> layout(durationMs: Int = PINCH_SETTLE_MS): DurationBasedAnimationSpec<T> =
        tween(durationMs, easing = SineInOut80)

    /** Elastic settle after a release; pass the release velocity to the animation that uses it. */
    fun <T> elastic(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(ELASTIC_DAMPING, ELASTIC_STIFFNESS, visibilityThreshold)

    /** Elastic snap onto a resting item (filmstrip, zoom entry). */
    fun <T> elasticSnap(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(ELASTIC_DAMPING, ELASTIC_SNAP_STIFFNESS, visibilityThreshold)

    /** Quick appear. */
    fun <T> quickIn(): DurationBasedAnimationSpec<T> = tween(QUICK_IN_MS, easing = QuickInEase)

    /** Quick disappear. */
    fun <T> quickOut(): DurationBasedAnimationSpec<T> = tween(QUICK_OUT_MS, easing = QuickOutEase)

    /**
     * A waiting loop (shimmer, pulse, loading arc). Not a movement kind: it
     * says "busy". Callers stop it under [animationsDisabled].
     */
    fun <T> loop(durationMs: Int, easing: Easing = LinearEasing): DurationBasedAnimationSpec<T> =
        tween(durationMs, easing = easing)

    /** [spec], or an instant cut when the system "Remove animations" setting is on. */
    fun <T> orCut(spec: FiniteAnimationSpec<T>, disabled: Boolean): FiniteAnimationSpec<T> =
        if (disabled) snap() else spec

    /** [spec] as a plain [AnimationSpec], or an instant cut (for APIs that take AnimationSpec). */
    fun <T> orCutAny(spec: AnimationSpec<T>, disabled: Boolean): AnimationSpec<T> =
        if (disabled) snap() else spec

    // ---- Elastic geometry -----------------------------------------------

    /**
     * How far a thing moves when the finger pulls it [overshoot] past its
     * end, with resistance: 1:1 at first, then ever stiffer, never more
     * than [limit]. Sign follows [overshoot]. `limit * (1 - 1 / (x·c/limit + 1))`.
     */
    fun rubberBand(overshoot: Float, limit: Float, resistance: Float = RUBBER_BAND_RESISTANCE): Float {
        if (!overshoot.isFinite() || !limit.isFinite() || limit <= 0f || overshoot == 0f) return 0f
        val x = kotlin.math.abs(overshoot)
        val moved = limit * (1f - 1f / (x * resistance / limit + 1f))
        return if (overshoot < 0f) -moved else moved
    }

    /**
     * The scale a pinch draws when the gesture asks for [zoom] but the grid
     * is already at its last level in that direction: the excess gives with
     * [rubberBand] up to [PINCH_PAST_END_LIMIT], then springs back on release.
     */
    fun pinchPastEnd(zoom: Float, canGrow: Boolean, canShrink: Boolean): Float {
        if (!zoom.isFinite() || zoom <= 0f) return 1f
        return when {
            zoom > 1f && !canGrow -> 1f + rubberBand(zoom - 1f, PINCH_PAST_END_LIMIT)
            zoom < 1f && !canShrink -> 1f + rubberBand(zoom - 1f, PINCH_PAST_END_LIMIT)
            else -> zoom
        }
    }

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
