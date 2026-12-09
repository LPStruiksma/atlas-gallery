package nl.atlas.gallery.featuremedia.video

import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.roundToLong

/**
 * VIDEO-V2/V3 (#961): Android-free maths for the viewer's video frame strip
 * and "Save frame". The strip maps the whole duration onto one run of frame
 * tiles that slides under a fixed playhead at the strip centre.
 */
object VideoScrubMath {
    const val MIN_FRAMES = 3
    const val MAX_FRAMES = 30

    /** Samsung `VIEW:V16` count max(3, 7·log10(seconds)), floored and capped. */
    fun frameCount(durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        val seconds = durationMs / 1_000.0
        val raw = if (seconds <= 1.0) 0.0 else 7.0 * log10(seconds)
        return floor(raw).toInt().coerceIn(MIN_FRAMES, MAX_FRAMES)
    }

    /**
     * Request time for tile [index] of [count]: the middle of the tile's slice,
     * so each tile shows what lies under it on the run.
     */
    fun frameTimeMs(durationMs: Long, count: Int, index: Int): Long {
        if (durationMs <= 0L || count <= 0) return 0L
        val i = index.coerceIn(0, count - 1)
        return ((i + 0.5) * durationMs / count).roundToLong().coerceIn(0L, durationMs)
    }

    /** All tile request times, in order. */
    fun frameTimesMs(durationMs: Long): List<Long> {
        val n = frameCount(durationMs)
        return List(n) { frameTimeMs(durationMs, n, it) }
    }

    /** Video time for a run offset [offsetPx] (0 = run start under the playhead). */
    fun timeForOffset(offsetPx: Float, runWidthPx: Float, durationMs: Long): Long {
        if (durationMs <= 0L || runWidthPx <= 0f || !offsetPx.isFinite()) return 0L
        val fraction = (offsetPx / runWidthPx).coerceIn(0f, 1f)
        return (fraction.toDouble() * durationMs).roundToLong().coerceIn(0L, durationMs)
    }

    /** Run offset that puts [timeMs] under the playhead. */
    fun offsetForTime(timeMs: Long, runWidthPx: Float, durationMs: Long): Float {
        if (durationMs <= 0L || runWidthPx <= 0f) return 0f
        val fraction = timeMs.coerceIn(0L, durationMs).toDouble() / durationMs
        return (fraction * runWidthPx).toFloat()
    }

    /** Clamp a dragged offset to the run, with no overscroll. */
    fun clampOffset(offsetPx: Float, runWidthPx: Float): Float =
        if (!offsetPx.isFinite() || runWidthPx <= 0f) 0f else offsetPx.coerceIn(0f, runWidthPx)

    /** Index of the frame tile under the playhead (for the haptic tick). */
    fun tileUnderPlayhead(offsetPx: Float, runWidthPx: Float, count: Int): Int {
        if (count <= 0 || runWidthPx <= 0f) return 0
        val tile = runWidthPx / count
        return floor(clampOffset(offsetPx, runWidthPx) / tile).toInt().coerceIn(0, count - 1)
    }

    /**
     * "Save frame" file name: `<video base>_frame_<m>-<ss>-<mmm>.jpg`. Hours are
     * folded into minutes. Characters MediaStore rejects become `_`.
     */
    fun savedFrameName(videoName: String, positionMs: Long): String {
        val base = videoName.substringBeforeLast('.', videoName)
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim().ifEmpty { "video" }
            .take(120)
        val ms = positionMs.coerceAtLeast(0L)
        val minutes = ms / 60_000L
        val seconds = (ms / 1_000L) % 60L
        val millis = ms % 1_000L
        return "%s_frame_%d-%02d-%03d.jpg".format(base, minutes, seconds, millis)
    }

    const val FALLBACK_FOLDER = "Pictures/Atlas/"

    /**
     * Where a saved frame goes: the video's own folder when an app may add
     * images there through MediaStore (DCIM/ or Pictures/), else Pictures/Atlas/.
     */
    fun saveFolder(videoRelativePath: String?): String {
        val path = videoRelativePath?.trim()?.trimStart('/')
            ?.let { if (it.endsWith("/")) it else "$it/" }
            ?: return FALLBACK_FOLDER
        val top = path.substringBefore('/')
        return if ((top == "DCIM" || top == "Pictures") && ".." !in path) path else FALLBACK_FOLDER
    }

    /** Date taken for the saved frame: the video's own moment plus the position. */
    fun savedFrameDateTaken(videoDateTakenMs: Long, positionMs: Long): Long? =
        if (videoDateTakenMs <= 0L) null else videoDateTakenMs + positionMs.coerceAtLeast(0L)
}
