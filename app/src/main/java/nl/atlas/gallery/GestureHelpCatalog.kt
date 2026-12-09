package nl.atlas.gallery

/** Human-readable gestures and verified non-gesture access paths.
 * A row never advertises a speculative View/menu command. */
internal data class GestureHelpEntry(
    val title: String,
    val alternative: String
)

internal val atlasGestureHelp = listOf(
    GestureHelpEntry("Pinch to resize pictures", "Use two fingers on the Pictures grid to change thumbnail size."),
    GestureHelpEntry("Pinch out for original proportions", "Continue pinching out from the largest square thumbnails to view original shapes."),
    GestureHelpEntry("Drag to select a range", "Long-press a picture, then drag across more. You can also tap individual pictures in selection mode."),
    GestureHelpEntry("Select a day", "Use the selection circle on a day heading to select its pictures."),
    GestureHelpEntry("Swipe up for photo details", "Open photo details with the viewer's More action."),
    GestureHelpEntry("Swipe down to close", "Use Back to leave the photo viewer."),
    GestureHelpEntry("Double-tap to zoom", "Double-tap a photo in the viewer; use a two-finger pinch to change zoom."),
    GestureHelpEntry("Hold to scrub video", "Use the video's visible seek control to move through playback."),
    GestureHelpEntry("Reorder albums", "Drag albums to reorder them when custom ordering is active."),
    GestureHelpEntry("Swipe in Clean up", "Choose the visible Keep or Delete actions instead of swiping.")
)
