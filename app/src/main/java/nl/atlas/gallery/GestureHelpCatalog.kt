package nl.atlas.gallery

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
        "In the viewer, tap the info button at the top right."),
    GestureHelpEntry("Swipe down to close",
        "In the viewer, use Back."),
    GestureHelpEntry("Double-tap to zoom",
        "Double-tap a photo, or pinch. With TalkBack, use the photo's \"Zoom in\" and \"Zoom out\" actions."),
    GestureHelpEntry("Drag the seek bar to scrub video",
        "Drag along the video's seek bar to move through it."),
    GestureHelpEntry("Reorder albums",
        "Touch and hold an album, then drag it. Albums can also be sorted from the sort menu."),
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
    GestureTips.Kind.VIDEO_SCRUB -> "Drag the seek bar to scrub the video"
    GestureTips.Kind.ALBUM_REORDER -> "Touch and hold an album, then drag to reorder"
    GestureTips.Kind.CLEAN_UP -> "Swipe to keep or set aside"
    null -> null
}
