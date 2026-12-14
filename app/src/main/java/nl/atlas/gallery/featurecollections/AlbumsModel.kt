package nl.atlas.gallery.featurecollections

import java.text.NumberFormat
import nl.atlas.gallery.MediaRecord

/**
 * ORG-2 (#1568): what the album screens show, built from one runtime
 * snapshot. Albums are lists of references: nothing here reads, copies, moves
 * or deletes a file.
 */

/** Not a MediaStore path (NUL cannot occur in one), so it never equals a real folder. */
internal const val COLLECTION_ROUTE_PREFIX = "\u0000album:"
internal const val COLLECTION_ROUTE_VOLUME = "\u0000album"

/** The album route keeps the stable uid, never the row id (Undo of Delete makes a new row). */
internal fun collectionRoutePath(uid: String): String = COLLECTION_ROUTE_PREFIX + uid

internal fun collectionUidOfRoute(path: String?, volume: String?): String? =
    if (path != null && volume == COLLECTION_ROUTE_VOLUME && path.startsWith(COLLECTION_ROUTE_PREFIX))
        path.removePrefix(COLLECTION_ROUTE_PREFIX).takeIf { it.isNotEmpty() } else null

/** One album as the Albums home, the Add sheet and the album page show it. */
class AlbumEntry(
    val collection: AtlasCollection,
    /** Members found on this phone now, in the order they were added. */
    val shown: List<MediaRecord>,
    /** Parallel to [shown]: the reference of each shown member, for Remove. */
    val shownRefIds: List<Long>,
    /** Members that are not on this phone now (moved off or deleted). */
    val notHere: Int,
    /** ORG-LIVE (#1788): set for a living album; [shown] is then its effective membership. */
    val living: LivingAlbumState? = null,
    /** Living albums: the hand-added photos found here (the rule cannot drop them). */
    val pins: List<MediaRecord> = emptyList(),
    /** Living albums: the removed photos found here (the rule cannot bring them back). */
    val excludedRecords: List<MediaRecord> = emptyList(),
    /** Members that match more than one photo here and need a choice. */
    val needsChoice: Int = 0,
    /** Members on storage that is not connected now (a removed card or drive). */
    val notConnected: Int = 0
) {
    val title: String get() = collection.title
    val uid: String get() = collection.uid
    val isLiving: Boolean get() = collection.kind == CollectionKind.LIVING
    val photoCount: Int = shown.count { !it.isVideo }
    val videoCount: Int = shown.size - photoCount
    /** The most recently added photo that is here (a living album: its newest photo). */
    val cover: MediaRecord? get() = if (living != null) shown.firstOrNull { !it.isVideo } ?: shown.firstOrNull()
        else shown.lastOrNull { !it.isVideo } ?: shown.lastOrNull()
    val memberKeys: Set<MediaKey> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        shown.mapTo(HashSet(shown.size * 2)) { MediaKey(it.volumeName, it.id) }
    }

    fun refIdsOf(uris: Set<String>): List<Long> =
        shown.indices.filter { shown[it].uri in uris }.map { shownRefIds[it] }
}

data class MediaKey(val volumeName: String, val id: Long)

/** Most recently used first (adding counts as using), then newest. */
fun albumEntries(snapshot: CollectionsSnapshot?): List<AlbumEntry> {
    if (snapshot == null) return emptyList()
    return snapshot.collections
        .filter { it.kind == CollectionKind.LIST || it.kind == CollectionKind.LIVING }
        .sortedWith(compareByDescending<AtlasCollection> { it.updatedAtMillis }.thenByDescending { it.id })
        .map { collection ->
            val view = snapshot.views[collection.id]
            val living = if (collection.kind == CollectionKind.LIVING) LivingAlbumState.pending(snapshot.living[collection.id])
                else null
            // A living album shows its pins until the rule has been evaluated (Updating album).
            val excluded = snapshot.living[collection.id]?.excluded?.records.orEmpty()
            if (view == null) AlbumEntry(collection, emptyList(), emptyList(), 0, living)
            else AlbumEntry(collection, view.records, view.refIds, view.missing,
                living, pins = if (living != null) view.records else emptyList(), excludedRecords = excluded,
                needsChoice = view.needsChoice, notConnected = view.inaccessible)
        }
}

/** "84 photos and 2 videos", "1 photo", "No photos yet". Thousands follow the phone's language. */
fun albumCountWords(photos: Int, videos: Int): String {
    val format = NumberFormat.getIntegerInstance()
    fun part(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "${format.format(n)} $many"
    return when {
        photos == 0 && videos == 0 -> "No photos yet"
        videos == 0 -> part(photos, "photo", "photos")
        photos == 0 -> part(videos, "video", "videos")
        else -> part(photos, "photo", "photos") + " and " + part(videos, "video", "videos")
    }
}

/**
 * C5: the one quiet line for members that are not here, one sentence per kind,
 * e.g. "3 photos are not on this phone. 2 need a choice. 5 are on storage that
 * is not connected". Null when all are here.
 */
fun albumNotHereLine(notHere: Int, needsChoice: Int = 0, notConnected: Int = 0): String? {
    val format = NumberFormat.getIntegerInstance()
    val parts = listOfNotNull(
        when {
            notHere <= 0 -> null
            notHere == 1 -> "1 photo is not on this phone"
            else -> format.format(notHere) + " photos are not on this phone"
        },
        when {
            needsChoice <= 0 -> null
            needsChoice == 1 -> "1 needs a choice"
            else -> format.format(needsChoice) + " need a choice"
        },
        when {
            notConnected <= 0 -> null
            notConnected == 1 -> "1 is on storage that is not connected"
            else -> format.format(notConnected) + " are on storage that is not connected"
        }
    )
    return if (parts.isEmpty()) null else parts.joinToString(". ")
}

/** [albumNotHereLine] for this album's three kinds of absent members. */
fun AlbumEntry.notHereLine(): String? = albumNotHereLine(notHere, needsChoice, notConnected)

/** Why a typed album name cannot be used. [Blank] dims Create and says nothing. */
sealed interface AlbumNameCheck {
    data object Ok : AlbumNameCheck
    data object Blank : AlbumNameCheck
    data class Problem(val text: String) : AlbumNameCheck
}

fun checkAlbumName(typed: String, existing: List<AtlasCollection>, renaming: AtlasCollection? = null): AlbumNameCheck {
    val clean = typed.trim()
    if (clean.isEmpty()) return AlbumNameCheck.Blank
    if (clean.length > CollectionLedger.MAX_TITLE_CHARS)
        return AlbumNameCheck.Problem("Use up to ${CollectionLedger.MAX_TITLE_CHARS} characters")
    if (clean.any { it.isISOControl() }) return AlbumNameCheck.Problem("Use letters, numbers and spaces")
    val clash = existing.firstOrNull { it.id != renaming?.id && it.title.equals(clean, ignoreCase = true) }
    if (clash != null) return AlbumNameCheck.Problem("You already have an album called ${clash.title}")
    return AlbumNameCheck.Ok
}

/** D2/D3: what one Add did. Undo is offered only when something changed. */
fun addedMessage(added: Int, title: String): String =
    if (added == 0) "Already in $title" else "Added ${NumberFormat.getIntegerInstance().format(added)} to $title"

fun removedMessage(removed: Int, title: String): String =
    "Removed ${NumberFormat.getIntegerInstance().format(removed)} from $title"

fun deletedMessage(title: String): String = "Deleted $title"
