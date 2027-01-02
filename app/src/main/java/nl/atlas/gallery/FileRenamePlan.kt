package nl.atlas.gallery

import java.util.Locale

/** ALBUM-M1d: edit the stem only. The original extension and media type stay fixed. */
internal sealed class FileNameRenameDecision {
    data class Ready(val targetName: String) : FileNameRenameDecision()
    data class Refused(val reason: String) : FileNameRenameDecision()
}

internal fun fileRenameExtension(original: String): String {
    val index = original.lastIndexOf('.')
    return if (index > 0 && index < original.lastIndex) original.substring(index) else ""
}

internal fun fileRenameStem(original: String): String =
    original.removeSuffix(fileRenameExtension(original))

internal fun planFileNameRename(
    original: String, typedStem: String, siblings: Set<String>
): FileNameRenameDecision {
    val stem = typedStem.trim()
    // Same wording as the folder rename check (AlbumNameProblem.DOT_NAME).
    if (stem.startsWith('.')) return FileNameRenameDecision.Refused("Names can't start with a dot")
    if (stem.isEmpty() || stem.endsWith('.') ||
        stem.any { it.isISOControl() || it in "/\\:*?\"<>|" }) {
        return FileNameRenameDecision.Refused("Enter a file name without path characters")
    }
    val target = stem + fileRenameExtension(original)
    if (target.length > 255) return FileNameRenameDecision.Refused("File name exceeds 255 characters")
    if (target == original) return FileNameRenameDecision.Refused("This file already has that name")
    if (siblings.any { it.lowercase(Locale.ROOT) == target.lowercase(Locale.ROOT) }) {
        return FileNameRenameDecision.Refused("A file with that name already exists in this folder")
    }
    return FileNameRenameDecision.Ready(target)
}
