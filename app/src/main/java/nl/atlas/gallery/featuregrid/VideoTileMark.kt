package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The mark that says "this tile is a video" (#2263): a white triangle with a
 * dark outline, so it stands out on a bright and on a dark photo in both
 * themes. It was the character "▶" in the theme's text colour, which
 * disappeared on dark photos in light mode.
 *
 * [drawVideoMark] draws it in the bottom right corner of a tile. The grids use
 * it through [VideoTileMark] and the pinch picture calls it itself, so the mark
 * has the same place and size on both and nothing jumps when a pinch ends.
 */
private val MarkWidth = 10.dp
private val MarkHeight = 12.dp
private val MarkMargin = 6.dp
private val MarkOutline = 1.5.dp
private val MarkOutlineColour = Color.Black.copy(alpha = .6f)
private const val MaxMarkScale = 1.5f

/** The mark grows with large text, but never so much that it hides a small tile's photo. */
internal fun videoMarkScale(fontScale: Float): Float = fontScale.coerceIn(1f, MaxMarkScale)

/**
 * Is a tile of this size large enough for the mark? The year's cells are not (#2708): what was left of it there
 * was a dark smear in the wrong corner, and in the pinch picture it lay over the cells beside it.
 */
internal fun DrawScope.videoMarkFits(tileWidth: Float, tileHeight: Float): Boolean {
    val scale = videoMarkScale(fontScale)
    // A tile is whole pixels wide.
    return tileWidth >= (MarkMargin + MarkWidth * scale + MarkOutline).toPx() - 1f &&
        tileHeight >= (MarkMargin + MarkHeight * scale + MarkOutline).toPx() - 1f
}

/** Draws the mark for a tile whose bottom right corner is at ([tileRight], [tileBottom]). */
internal fun DrawScope.drawVideoMark(tileRight: Float, tileBottom: Float) {
    val scale = videoMarkScale(fontScale)
    val right = tileRight - MarkMargin.toPx()
    val bottom = tileBottom - MarkMargin.toPx()
    val left = right - MarkWidth.toPx() * scale
    val top = bottom - MarkHeight.toPx() * scale
    val triangle = Path().apply {
        moveTo(left, top)
        lineTo(right, (top + bottom) / 2f)
        lineTo(left, bottom)
        close()
    }
    drawPath(triangle, MarkOutlineColour,
        style = Stroke(2 * MarkOutline.toPx(), join = StrokeJoin.Round))
    drawPath(triangle, Color.White)
}

/** Align this with the tile's bottom right corner, without padding. TalkBack reads "Video". */
@Composable
internal fun VideoTileMark(modifier: Modifier = Modifier) {
    val scale = videoMarkScale(LocalDensity.current.fontScale)
    Canvas(modifier
        .size(MarkMargin + MarkWidth * scale + MarkOutline, MarkMargin + MarkHeight * scale + MarkOutline)
        .semantics { contentDescription = "Video" }
    ) { if (videoMarkFits(size.width, size.height)) drawVideoMark(size.width, size.height) }
}
