package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import java.util.Locale

/**
 * #1190: immutable pre-consent scope for housekeeping physical folders.
 * A virtual album or a partial/hidden inventory must never be treated as a
 * complete folder just because the visible items share a display title.
 */
data class AlbumManageScope(
    val bucket: AlbumBucketKey,
    val physical: Boolean,
    val complete: Boolean,
    val hasHiddenOrExcludedMembers: Boolean,
    val systemFolder: Boolean
)

enum class AlbumManageRefusal {
    NOT_PHYSICAL, INCOMPLETE_SCOPE, HIDDEN_MEMBERS,
    SYSTEM_FOLDER, NO_MEMBERS, TOO_MANY_ITEMS, STALE_MEMBERSHIP,
    INVALID_NAME, DESTINATION_EXISTS, SOURCE_COLLISION, DUPLICATE_ITEM
}

data class AlbumManagePlan(
    val source: AlbumBucketKey,
    val destination: AlbumBucketKey?,
    val uris: List<String>,
    val expectedNames: Map<String, String>
)

sealed class AlbumManageDecision {
    data class Accepted(val plan: AlbumManagePlan) : AlbumManageDecision()
    data class Refused(val reason: AlbumManageRefusal) : AlbumManageDecision()
}

/**
 * This plan does NOT authorize a write. The caller must requery the complete
 * membership and target names immediately before Android consent AND again
 * before applying changes. A different snapshot requires a new plan.
 */
fun planAlbumRename(
    scope: AlbumManageScope,
    members: List<MediaRecord>,
    newName: String,
    existingFolders: Set<AlbumBucketKey>,
    destinationNames: Set<String>,
    maxConsentItems: Int
): AlbumManageDecision {
    val refusal = scopeRefusal(scope)
    if (refusal != null) return AlbumManageDecision.Refused(refusal)
    if (members.isEmpty()) return AlbumManageDecision.Refused(AlbumManageRefusal.NO_MEMBERS)
    if (!validPhysicalAlbumPath(scope.bucket.relativePath)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.NOT_PHYSICAL)
    }
    if (maxConsentItems <= 0 || members.size > maxConsentItems.coerceAtMost(2_000)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS)
    }
    val canonicalPath = scope.bucket.relativePath
    if (members.any {
            !sameStorageVolume(it.volumeName, scope.bucket.volumeName) ||
                it.relativePath != canonicalPath
        }) return AlbumManageDecision.Refused(AlbumManageRefusal.STALE_MEMBERSHIP)
    val ids = members.map { it.uri }
    if (ids.distinct().size != ids.size) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DUPLICATE_ITEM)
    }
    // Preserve the parent path exactly; only the last folder component changes.
    val parent = canonicalPath.dropLast(1).substringBeforeLast('/', "").
        let { if (it.isEmpty()) "" else "$it/" }
    val name = newName.trim()
    if (name.isEmpty() || name.length > MAX_ALBUM_NAME_CHARS ||
        name.startsWith('.') || name.any {
            it.isISOControl() || it in setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
        }
    ) return AlbumManageDecision.Refused(AlbumManageRefusal.INVALID_NAME)
    val destination = AlbumBucketKey(scope.bucket.volumeName, "$parent$name/")
    if (destination == scope.bucket) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DESTINATION_EXISTS)
    }
    val duplicate = existingFolders.any {
        sameStorageVolume(it.volumeName, destination.volumeName) &&
            it.relativePath.lowercase(Locale.ROOT) == destination.relativePath.lowercase(Locale.ROOT)
    }
    if (duplicate || destinationNames.isNotEmpty()) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DESTINATION_EXISTS)
    }
    if (members.map { it.name.lowercase(Locale.ROOT) }.distinct().size != members.size) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.SOURCE_COLLISION)
    }
    return AlbumManageDecision.Accepted(AlbumManagePlan(
        scope.bucket, destination, ids, members.associate { it.uri to it.name }
    ))
}

/** Exact URI membership, names, volume and path must still match. */
fun albumManageMembershipCurrent(plan: AlbumManagePlan, observed: List<MediaRecord>): Boolean =
    plan.uris.size == plan.uris.toSet().size &&
        plan.expectedNames.keys == plan.uris.toSet() &&
        observed.size == plan.uris.size &&
        observed.map { it.uri }.toSet() == plan.uris.toSet() &&
        observed.all {
            sameStorageVolume(it.volumeName, plan.source.volumeName) &&
                it.relativePath == plan.source.relativePath &&
                plan.expectedNames[it.uri] == it.name
        }

/**
 * Recheck the whole folder scope as well as URI membership before consent and
 * again before applying writes. A later hidden, excluded, virtual or partial
 * inventory invalidates an otherwise unchanged visible URI list.
 */
fun albumManageScopeCurrent(
    plan: AlbumManagePlan,
    observedScope: AlbumManageScope,
    observedMembers: List<MediaRecord>
): Boolean =
    observedScope.bucket == plan.source &&
        scopeRefusal(observedScope) == null &&
        albumManageMembershipCurrent(plan, observedMembers)

fun planAlbumTrash(
    scope: AlbumManageScope,
    members: List<MediaRecord>,
    maxConsentItems: Int
): AlbumManageDecision {
    scopeRefusal(scope)?.let { return AlbumManageDecision.Refused(it) }
    if (members.isEmpty()) return AlbumManageDecision.Refused(AlbumManageRefusal.NO_MEMBERS)
    if (!validPhysicalAlbumPath(scope.bucket.relativePath)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.NOT_PHYSICAL)
    }
    if (maxConsentItems <= 0 || members.size > maxConsentItems.coerceAtMost(2_000)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS)
    }
    if (members.any {
            !sameStorageVolume(it.volumeName, scope.bucket.volumeName) ||
                it.relativePath != scope.bucket.relativePath
        }) return AlbumManageDecision.Refused(AlbumManageRefusal.STALE_MEMBERSHIP)
    val uris = members.map { it.uri }
    if (uris.distinct().size != uris.size) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DUPLICATE_ITEM)
    }
    return AlbumManageDecision.Accepted(
        AlbumManagePlan(scope.bucket, null, uris, members.associate { it.uri to it.name })
    )
}

/** A physical folder key must denote one canonical, non-root relative directory. */
private fun validPhysicalAlbumPath(path: String): Boolean =
    path.endsWith('/') && path.split('/').dropLast(1).all { segment ->
        segment.isNotEmpty() && segment != "." && segment != ".." &&
            !segment.contains('\\') && !segment.contains(':')
    }

/**
 * #1853: retry of a partly finished rename. Only the items still in [scope]'s
 * folder are planned, into the same [destination] the first rename created.
 * The destination may now hold the moved items, but never a name one of the
 * remaining items would take (no overwrite, no merge, no auto-rename).
 */
fun planAlbumRenameRetry(
    scope: AlbumManageScope,
    members: List<MediaRecord>,
    destination: AlbumBucketKey,
    destinationNames: Set<String>,
    maxConsentItems: Int
): AlbumManageDecision {
    scopeRefusal(scope)?.let { return AlbumManageDecision.Refused(it) }
    if (members.isEmpty()) return AlbumManageDecision.Refused(AlbumManageRefusal.NO_MEMBERS)
    val source = scope.bucket.relativePath
    if (!validPhysicalAlbumPath(source) || !validPhysicalAlbumPath(destination.relativePath)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.NOT_PHYSICAL)
    }
    if (!sameStorageVolume(destination.volumeName, scope.bucket.volumeName) ||
        parentOf(destination.relativePath) != parentOf(source) ||
        destination.relativePath.lowercase(Locale.ROOT) == source.lowercase(Locale.ROOT)
    ) return AlbumManageDecision.Refused(AlbumManageRefusal.STALE_MEMBERSHIP)
    if (maxConsentItems <= 0 || members.size > maxConsentItems.coerceAtMost(2_000)) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS)
    }
    if (members.any {
            !sameStorageVolume(it.volumeName, scope.bucket.volumeName) || it.relativePath != source
        }) return AlbumManageDecision.Refused(AlbumManageRefusal.STALE_MEMBERSHIP)
    val ids = members.map { it.uri }
    if (ids.distinct().size != ids.size) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DUPLICATE_ITEM)
    }
    if (members.map { it.name.lowercase(Locale.ROOT) }.distinct().size != members.size) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.SOURCE_COLLISION)
    }
    val taken = destinationNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    if (members.any { it.name.lowercase(Locale.ROOT) in taken }) {
        return AlbumManageDecision.Refused(AlbumManageRefusal.DESTINATION_EXISTS)
    }
    return AlbumManageDecision.Accepted(AlbumManagePlan(
        scope.bucket, destination, ids, members.associate { it.uri to it.name }
    ))
}

/**
 * #1853: folders Rename folder never offers. A top-level folder (DCIM/,
 * Pictures/...) is an Android standard directory and cannot be renamed by
 * RELATIVE_PATH; Camera, Screenshots and Downloads are where other apps and
 * the system write, so renaming them would break those apps.
 */
fun albumManageSystemFolder(relativePath: String): Boolean {
    val segments = relativePath.trimEnd('/').split('/').filter { it.isNotEmpty() }
    if (segments.size <= 1) return true
    val lower = segments.map { it.lowercase(Locale.ROOT) }
    if (lower.first() in setOf("download", "downloads")) return true
    return lower.last() in setOf("camera", "screenshots", "screen recordings", "screenrecordings")
}

/** The scope check [planAlbumRename] runs first; null means the folder qualifies. */
fun albumManageScopeRefusal(scope: AlbumManageScope): AlbumManageRefusal? = scopeRefusal(scope)

private fun parentOf(path: String): String = path.dropLast(1).substringBeforeLast('/', "")

private fun scopeRefusal(scope: AlbumManageScope): AlbumManageRefusal? = when {
    !scope.physical -> AlbumManageRefusal.NOT_PHYSICAL
    !scope.complete -> AlbumManageRefusal.INCOMPLETE_SCOPE
    scope.hasHiddenOrExcludedMembers -> AlbumManageRefusal.HIDDEN_MEMBERS
    scope.systemFolder -> AlbumManageRefusal.SYSTEM_FOLDER
    else -> null
}
