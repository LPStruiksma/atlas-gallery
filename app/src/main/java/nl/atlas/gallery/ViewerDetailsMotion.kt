package nl.atlas.gallery

import android.content.Context
import androidx.compose.animation.core.AnimationSpec
import nl.atlas.gallery.featuredesign.AtlasMotion
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min

/*
 * Swipe-up Details motion: the pure geometry and release rules behind the one
 * gesture-driven details surface in GalleryViewer. JVM-tested in
 * ViewerDetailsMotionTest; no Compose state lives here.
 *
 * Samsung reference (atlas-native samsung-rea VIEW:V27): the details are one
 * bottom surface driven by the slide offset; its rows fade in over the second
 * half of the slide and the photo moves up above it. Atlas keeps that
 * behaviour with its own look (Quiet Frame: black viewer ground).
 */

/**
 * DESIGN-8 (#142): the sheet's top edge follows the photo above it, but stays
 * between these shares of the viewer height, so neither a panorama nor a tall
 * portrait leaves the photo or the details without room.
 */
internal const val VIEWER_SHEET_TOP_MIN = 0.38f
internal const val VIEWER_SHEET_TOP_MAX = 0.54f

/** Landscape: the 384 dp height holds no sheet under the photo, so it stands beside it. */
internal const val VIEWER_SHEET_SIDE_FRACTION = 0.42f

/** A release at least this fast (dp/s) settles in its direction regardless of position. */
internal const val VIEWER_DETAILS_FLING_DP = 1_100

/**
 * DESIGN-8 (#142): the share of the way the surface must be brought to change
 * state. Under half, because the photo above the sheet leaves a finger little room.
 */
internal const val VIEWER_DETAILS_TURN = 0.4f

/** How far ahead (s) a release's velocity is projected when picking the settle side. */
internal const val VIEWER_DETAILS_PROJECTION_S = 0.15f

/**
 * Critically damped (no bounce) and soft enough that a release carries the
 * finger's speed into the settle instead of starting a fixed-length tween.
 */
internal val VIEWER_DETAILS_SPRING: AnimationSpec<Float> = AtlasMotion.elastic()

/** The viewer window in px: safe edges (bars counted while hidden too) and the fixed distances. */
internal data class ViewerSheetMetrics(
    val width: Float, val height: Float,
    val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f,
    /** Height of the Back and Details row under the status bar. */
    val topRow: Float = 0f,
    val gap: Float = 0f,
    val sideMin: Float = 0f, val sideMax: Float = 0f,
    /** Height of the keyboard while a memory is typed in the sheet, else 0 (NOTE-1 #2414). */
    val keyboard: Float = 0f,
    /** What the sheet shows above that keyboard, and what stays of the photo above the sheet. */
    val typing: Float = 0f, val photoMin: Float = 0f
) {
    val valid: Boolean get() = width.isFinite() && height.isFinite() && width > 0f && height > 0f
    /** Wider than tall: the sheet stands to the right of the photo instead of under it. */
    val beside: Boolean get() = width > height
}

/** Where the photo rests and where the open sheet lies, in viewer px. */
internal data class ViewerSheetFrame(val photo: Rect, val sheet: Rect)

/** [aspect] is height / width of the media (0 when unknown: treated as full height). */
internal fun viewerSheetFrame(m: ViewerSheetMetrics, aspect: Float): ViewerSheetFrame {
    if (!m.valid) return ViewerSheetFrame(Rect.Zero, Rect.Zero)
    val photoTop = m.top + m.topRow
    if (m.beside) {
        val sheetWidth = min(max(m.width * VIEWER_SHEET_SIDE_FRACTION, m.sideMin), m.sideMax)
            .coerceAtMost(m.width * .6f)
        val sheetLeft = m.width - sheetWidth
        return ViewerSheetFrame(
            Rect(m.left, photoTop, max(sheetLeft - m.gap, m.left + 1f),
                max(m.height - m.bottom - m.gap, photoTop + 1f)),
            // Below the status bar: its white icons stay on the viewer's black.
            Rect(sheetLeft, m.top, m.width, m.height))
    }
    val fitted = if (aspect.isFinite() && aspect > 0f) m.width * aspect else m.height
    val sheetTop = (photoTop + fitted + m.gap)
        .coerceIn(m.height * VIEWER_SHEET_TOP_MIN, m.height * VIEWER_SHEET_TOP_MAX)
        // The typed line stays in sight: the sheet rises with the keyboard, but never over the whole photo.
        .let { if (m.keyboard <= 0f) it else
            min(it, max(m.height - m.keyboard - m.typing, photoTop + m.photoMin + m.gap)) }
    return ViewerSheetFrame(Rect(0f, photoTop, m.width, max(sheetTop - m.gap, photoTop + 1f)),
        Rect(0f, sheetTop, m.width, m.height))
}

/**
 * Progress after the finger moved [travelY] px (down positive) from where a
 * gesture grabbed the surface at [base]. The surface's top edge stays under
 * the finger: one pixel of travel is one pixel of surface.
 */
internal fun viewerDetailsDragProgress(base: Float, travelY: Float, panelPx: Float): Float {
    if (!base.isFinite() || !travelY.isFinite() || !panelPx.isFinite() || panelPx <= 0f)
        return base.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    return (base - travelY / panelPx).coerceIn(0f, 1f)
}

/**
 * Whether a release at [progress] with [velocityUpPx] (px/s, up positive)
 * settles open, for a surface that was [wasOpen] before the finger took it. A
 * fast flick wins outright; otherwise the position projected
 * [VIEWER_DETAILS_PROJECTION_S] ahead decides: past [VIEWER_DETAILS_TURN] of
 * the way it changes state, so a short quick swipe does and a slow
 * half-hearted one falls back.
 */
internal fun viewerDetailsSettleOpen(
    wasOpen: Boolean, progress: Float, velocityUpPx: Float, panelPx: Float, flingPx: Float
): Boolean {
    if (!progress.isFinite()) return false
    val turn = if (wasOpen) 1f - VIEWER_DETAILS_TURN else VIEWER_DETAILS_TURN
    if (!velocityUpPx.isFinite() || !panelPx.isFinite() || panelPx <= 0f) return progress >= turn
    if (velocityUpPx >= flingPx) return true
    if (velocityUpPx <= -flingPx) return false
    return progress + velocityUpPx / panelPx * VIEWER_DETAILS_PROJECTION_S >= turn
}

/**
 * Where the photo sits at [progress], as a pose around the viewer centre: from
 * fitted in the whole viewer (0) to fitted in [slot] above or beside the open
 * sheet (1), never larger than it was.
 */
internal fun viewerDetailsPhotoTransform(
    progress: Float, width: Float, height: Float, slot: Rect, aspect: Float
): ViewerPinchExitPose {
    val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    if (p == 0f || !(width > 0f) || !(height > 0f) || !(slot.width > 0f) || !(slot.height > 0f))
        return ViewerPinchExitPose()
    val shape = if (aspect.isFinite() && aspect > 0f) aspect else height / width
    val target = min(1f, min(slot.width, slot.height / shape) / min(width, height / shape))
    return ViewerPinchExitPose(1f + (target - 1f) * p,
        (slot.center.x - width / 2f) * p, (slot.center.y - height / 2f) * p)
}

/** This pose applied around an already posed photo (a drag around the sheet's slot, a pinch in it). */
internal fun ViewerPinchExitPose.around(inner: ViewerPinchExitPose): ViewerPinchExitPose =
    ViewerPinchExitPose(scale * inner.scale, x + scale * inner.x, y + scale * inner.y)

/** Rows fade in while the surface rises (Samsung: over the second half). */
internal fun viewerDetailsContentAlpha(progress: Float): Float =
    if (!progress.isFinite()) 0f else ((progress - .2f) / .55f).coerceIn(0f, 1f)

/**
 * Whether the system "remove animations" setting is on, in which case the
 * details surface cuts to its end state. Tests that measure the motion on
 * the animation-free CI emulator provide `{ false }` instead of changing
 * device-wide settings.
 */
internal val LocalViewerAnimationsDisabled =
    staticCompositionLocalOf<(Context) -> Boolean> { ::sharedPhotoAnimationDisabled }
