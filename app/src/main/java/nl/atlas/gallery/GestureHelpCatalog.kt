package nl.atlas.gallery

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Pinch
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.SwipeDown
import androidx.compose.material.icons.outlined.SwipeRight
import androidx.compose.material.icons.outlined.SwipeUp
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.ui.graphics.vector.ImageVector

/** Human-readable gestures and verified non-gesture access paths.
 * A row never advertises a speculative View/menu command. */
internal data class GestureHelpEntry(
    val title: String,
    val alternative: String
)

internal val atlasGestureHelp = listOf(
    GestureHelpEntry("Pinch to resize pictures",
        "Pinch on the Pictures grid. With TalkBack, use the grid's \"Larger tiles\" and \"Smaller tiles\" actions."),
    GestureHelpEntry("Pinch out for original proportions",
        "Keep pinching out from the largest square tiles. With TalkBack, use the grid's \"Original proportions\" action."),
    GestureHelpEntry("Drag to select a range",
        "Touch and hold a picture, then drag across more. You can also tap pictures one by one while selecting."),
    GestureHelpEntry("Select a whole day",
        "While selecting, tap the circle on a day heading."),
    GestureHelpEntry("Swipe up for details",
        "Swipe the photo up again to have it full screen. You can also tap the bar above the details, " +
            "and the info button at the top right."),
    GestureHelpEntry("Swipe down to close",
        "In the viewer, use Back."),
    GestureHelpEntry("Double-tap to zoom",
        "Double-tap a photo, or pinch. With TalkBack, use the photo's \"Zoom in\" and \"Zoom out\" actions."),
    GestureHelpEntry("Drag the frame strip to scrub video",
        "Drag along the frame strip under the video to move through it. With TalkBack, swipe up or down on \"Video position\"."),
    GestureHelpEntry("Reorder folders",
        "Touch and hold a folder, then drag it. You can also choose Reorder folders in the menu of Albums."),
    GestureHelpEntry("Swipe in Clean up",
        "Tap Keep or Set aside instead of swiping.")
)

/** One sentence for the shared message slot; every tip names its non-gesture path where one exists. */
internal fun gestureTipCopy(kind: GestureTips.Kind?): String? = when (kind) {
    GestureTips.Kind.GRID_SIZE -> "Pinch to change the size"
    GestureTips.Kind.ORIGINAL_PROPORTIONS -> "Pinch out again for original shapes"
    GestureTips.Kind.RANGE_SELECT -> "Drag to select more"
    GestureTips.Kind.DAY_SELECT -> "Tap a day's circle to select the day"
    GestureTips.Kind.VIEWER_DETAILS -> "Swipe up for details, or tap the info button"
    GestureTips.Kind.VIEWER_CLOSE -> "Swipe down to close, or use Back"
    GestureTips.Kind.VIEWER_ZOOM -> "Double-tap to zoom"
    GestureTips.Kind.VIDEO_SCRUB -> "Drag the frame strip to move through the video"
    GestureTips.Kind.ALBUM_REORDER -> "Touch and hold an album, then drag to reorder"
    GestureTips.Kind.CLEAN_UP -> "Swipe to keep or set aside"
    null -> null
}

/**
 * #1650 item 1: the same tip for a TalkBack user names the control or action they can
 * actually use, verified against the semantics on main (grid custom actions, the viewer's
 * "Photo or video details" button and photo "Zoom in"/"Zoom out" actions, the day circle's
 * "Select <day>" click, the video position slider, Clean up's Keep and Set aside buttons).
 */
internal fun gestureTipAccessibleCopy(kind: GestureTips.Kind?): String? = when (kind) {
    GestureTips.Kind.GRID_SIZE -> "Use Larger tiles or Smaller tiles"
    GestureTips.Kind.ORIGINAL_PROPORTIONS -> "Use Original proportions"
    GestureTips.Kind.RANGE_SELECT -> "Double-tap more pictures to add them"
    GestureTips.Kind.DAY_SELECT -> "Double-tap a day's circle to select it"
    GestureTips.Kind.VIEWER_DETAILS -> "Use Photo or video details"
    GestureTips.Kind.VIEWER_CLOSE -> "Use Back to close"
    GestureTips.Kind.VIEWER_ZOOM -> "Use the Zoom in and Zoom out actions"
    GestureTips.Kind.VIDEO_SCRUB -> "Swipe up or down on Video position"
    GestureTips.Kind.ALBUM_REORDER -> null // Reference-only: dragging has no accessible twin yet.
    GestureTips.Kind.CLEAN_UP -> "Use Keep or Set aside"
    null -> null
}

/** #1650 item 2: the approved static 20-24 dp glyph beside each tip. Never animated. */
internal fun gestureTipGlyph(kind: GestureTips.Kind?): ImageVector? = when (kind) {
    GestureTips.Kind.GRID_SIZE, GestureTips.Kind.ORIGINAL_PROPORTIONS -> Icons.Outlined.Pinch
    GestureTips.Kind.RANGE_SELECT, GestureTips.Kind.CLEAN_UP -> Icons.Outlined.Swipe
    GestureTips.Kind.DAY_SELECT, GestureTips.Kind.VIEWER_ZOOM -> Icons.Outlined.TouchApp
    GestureTips.Kind.VIEWER_DETAILS -> Icons.Outlined.SwipeUp
    GestureTips.Kind.VIEWER_CLOSE -> Icons.Outlined.SwipeDown
    GestureTips.Kind.VIDEO_SCRUB -> Icons.Outlined.SwipeRight
    GestureTips.Kind.ALBUM_REORDER -> Icons.Outlined.PanTool
    null -> null
}

/**
 * #1650 item 4: the viewer tips for the page the user is actually on. A video page has no
 * double-tap zoom (zoom lives on photo pages only), so it never offers the zoom tip, and
 * its own seek-bar tip comes first. Null (page not known yet) offers nothing.
 */
internal fun viewerTipKinds(focusedIsVideo: Boolean?): List<GestureTips.Kind> = when (focusedIsVideo) {
    true -> listOf(GestureTips.Kind.VIDEO_SCRUB, GestureTips.Kind.VIEWER_DETAILS, GestureTips.Kind.VIEWER_CLOSE)
    false -> listOf(GestureTips.Kind.VIEWER_DETAILS, GestureTips.Kind.VIEWER_CLOSE, GestureTips.Kind.VIEWER_ZOOM)
    null -> emptyList()
}
