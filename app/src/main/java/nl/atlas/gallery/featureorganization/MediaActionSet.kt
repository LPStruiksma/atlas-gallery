package nl.atlas.gallery.featureorganization

/**
 * QUICK-1: the one ordering policy for media actions.
 *
 * Pure Kotlin: the host offers only actions backed by a real callback, and
 * keeps authorization, Android consent and execution at click time.
 */
enum class MediaAction {
    SHARE, EDIT, SAVE_FRAME, ADD_TO_ALBUM, REMOVE_FROM_ALBUM, UNHIDE,
    NOT_THIS_PERSON, DELETE, DELETE_FOREVER, RESTORE,
    FAVOURITE, COPY_TO_FOLDER, MOVE_TO_FOLDER, FIND_SIMILAR, DETAILS
}
enum class MediaActionPlace {
    PICTURES, ALBUM, PERSON, SEARCH, TRASH, HIDDEN, VIEWER
}
enum class MediaActionKind { PHOTO, VIDEO, MIXED }
data class MediaActionContext(
    val place: MediaActionPlace,
    val kind: MediaActionKind,
    val selectedCount: Int = 1,
    val ownAlbum: Boolean = false,
    val inTrash: Boolean = false
)
data class MediaActionSet(
    val visible: List<MediaAction>,
    val more: List<MediaAction>
) {
    val hasMore: Boolean get() = more.isNotEmpty()
}

fun mediaActionSet(
    context: MediaActionContext,
    offered: Set<MediaAction>,
    visibleLimit: Int = 4
): MediaActionSet {
    require(visibleLimit >= 0)
    if (context.selectedCount <= 0) return MediaActionSet(emptyList(), emptyList())

    val trash = context.inTrash || context.place == MediaActionPlace.TRASH
    val preferred = when {
        trash -> listOf(MediaAction.RESTORE, MediaAction.DELETE_FOREVER)
        context.place == MediaActionPlace.VIEWER -> listOf(
            MediaAction.SHARE,
            if (context.kind == MediaActionKind.VIDEO) MediaAction.SAVE_FRAME else MediaAction.EDIT,
            MediaAction.ADD_TO_ALBUM, MediaAction.DELETE
        )
        context.place == MediaActionPlace.ALBUM -> listOf(
            MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
            MediaAction.REMOVE_FROM_ALBUM, MediaAction.DELETE
        )
        context.place == MediaActionPlace.PERSON -> listOf(
            MediaAction.SHARE, MediaAction.ADD_TO_ALBUM,
            MediaAction.NOT_THIS_PERSON, MediaAction.DELETE
        )
        // What people come to Hidden for is direct; Add to album comes first in More.
        context.place == MediaActionPlace.HIDDEN -> listOf(
            MediaAction.SHARE, MediaAction.UNHIDE, MediaAction.DELETE, MediaAction.FAVOURITE,
            MediaAction.ADD_TO_ALBUM
        )
        else -> listOf(MediaAction.SHARE, MediaAction.ADD_TO_ALBUM, MediaAction.DELETE,
            MediaAction.FAVOURITE)
    }
    val extras = listOf(MediaAction.FAVOURITE, MediaAction.EDIT, MediaAction.SAVE_FRAME,
        MediaAction.COPY_TO_FOLDER, MediaAction.MOVE_TO_FOLDER, MediaAction.FIND_SIMILAR,
        MediaAction.DETAILS, MediaAction.REMOVE_FROM_ALBUM, MediaAction.NOT_THIS_PERSON,
        MediaAction.ADD_TO_ALBUM, MediaAction.SHARE, MediaAction.DELETE)
    val appropriate = offered.filter { action ->
        when {
            trash -> action == MediaAction.RESTORE || action == MediaAction.DELETE_FOREVER
            action == MediaAction.RESTORE || action == MediaAction.DELETE_FOREVER -> false
            action == MediaAction.REMOVE_FROM_ALBUM -> context.place == MediaActionPlace.ALBUM &&
                context.ownAlbum
            action == MediaAction.NOT_THIS_PERSON -> context.place == MediaActionPlace.PERSON
            action == MediaAction.UNHIDE -> context.place == MediaActionPlace.HIDDEN
            action == MediaAction.EDIT || action == MediaAction.SAVE_FRAME ->
                context.selectedCount == 1 &&
                    (action != MediaAction.SAVE_FRAME || context.kind == MediaActionKind.VIDEO)
            else -> true
        }
    }.toSet()
    val ordered = (preferred + extras + MediaAction.entries).distinct().filter { it in appropriate }
    // Restore and permanent deletion are the only Trash actions; neither leaks into More elsewhere.
    val foreground = ordered.take(visibleLimit)
    return MediaActionSet(foreground, ordered.drop(visibleLimit))
}
