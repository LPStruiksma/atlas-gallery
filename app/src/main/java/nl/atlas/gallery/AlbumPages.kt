package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.compareAlbumMediaPriority
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featureorganization.EmptyFolder
import nl.atlas.gallery.featureorganization.FolderRenameAvailability
import nl.atlas.gallery.featureorganization.readFolderRenameAvailability
import nl.atlas.gallery.featureorganization.readFolderTrashOffer

/** What Android lets Atlas do to the files of one folder now. */
internal data class FolderOffers(val rename: FolderRenameAvailability, val delete: Boolean) {
    companion object { val None = FolderOffers(FolderRenameAvailability.Absent, false) }
}

/** Null until it is known for [folder]. A refresh of the same folder keeps the last answer meanwhile. */
@Composable
internal fun rememberFolderOffers(folder: AlbumBucketKey?, hiddenKeys: Set<String>?, refresh: Any?): FolderOffers? {
    val context = LocalContext.current
    val known by produceState<Pair<AlbumBucketKey, FolderOffers>?>(null, folder, hiddenKeys, refresh) {
        if (folder != null) value = folder to FolderOffers(
            readFolderRenameAvailability(context, folder, hiddenKeys),
            readFolderTrashOffer(context, folder, hiddenKeys))
    }
    return known?.takeIf { it.first == folder }?.second
}

/** #1227: everything Atlas can do to a folder, whether asked on its page or on its card. */
internal class FolderDeeds(
    /** Null where Android has no consent for it (Android 10). */
    val rename: ((AlbumBucketKey) -> Unit)?,
    val renameEmpty: (EmptyFolder) -> Unit,
    val deleteEmpty: (EmptyFolder) -> Unit,
    val cover: (AlbumRoute) -> Unit,
    val hide: (AlbumBucketKey) -> Unit,
    val pin: (AlbumBucketKey) -> Unit,
    val delete: (AlbumBucketKey) -> Unit
)

/**
 * The one menu of a folder: the ⋮ of its page and the sheet of its card. [onSelect] and
 * [onDeclutter] belong to the page, where the photos are. Nothing is in an [empty] folder made in
 * Atlas to choose a cover from, to hide or to put on the home screen.
 */
internal fun folderMenu(
    folder: AlbumRoute,
    empty: EmptyFolder?,
    offers: FolderOffers,
    deeds: FolderDeeds,
    onSelect: (() -> Unit)? = null,
    onDeclutter: (() -> Unit)? = null
): List<AtlasHeaderMenuItem> = buildList {
    val key = AlbumBucketKey(folder.volumeName, folder.relativePath)
    if (empty != null) {
        // #1855: Atlas's own list only; there is no file to rename or delete.
        add(AtlasHeaderMenuItem("Rename folder", "atlas-folder-rename", onClick = { deeds.renameEmpty(empty) }))
        add(AtlasHeaderMenuItem("Delete folder", "atlas-empty-folder-delete", onClick = { deeds.deleteEmpty(empty) }))
        return@buildList
    }
    if (onSelect != null) add(AtlasHeaderMenuItem("Select", "atlas-folder-select", onClick = onSelect))
    // #1853: dimmed with one line why when the folder can't be renamed now.
    val rename = offers.rename
    if (deeds.rename != null && rename != FolderRenameAvailability.Absent) add(AtlasHeaderMenuItem(
        "Rename folder", "atlas-folder-rename", enabled = rename == FolderRenameAvailability.Offer,
        subtitle = (rename as? FolderRenameAvailability.Unavailable)?.reason, onClick = { deeds.rename.invoke(key) }))
    add(AtlasHeaderMenuItem("Cover photo", "atlas-cover-picker-open", onClick = { deeds.cover(folder) }))
    add(AtlasHeaderMenuItem("Hide folder", "atlas-folder-hide",
        subtitle = "Its photos leave Pictures too", onClick = { deeds.hide(key) }))
    add(AtlasHeaderMenuItem("Add to Home screen", "atlas-album-pin-shortcut", onClick = { deeds.pin(key) }))
    if (onDeclutter != null) add(AtlasHeaderMenuItem("Keep or delete, one by one", "atlas-open-declutter", onClick = onDeclutter))
    // #1854: only a folder whose every item may go to Android's Trash.
    if (offers.delete) add(AtlasHeaderMenuItem("Delete folder", "atlas-folder-delete",
        subtitle = "Its photos and videos go to Trash", onClick = { deeds.delete(key) }))
}

/** The one menu of an album, a list that holds no files: on its page ([onSelect]) and on its card. */
internal fun listAlbumMenu(
    album: AlbumEntry,
    onEditRules: (AlbumEntry) -> Unit,
    onRename: (AlbumEntry) -> Unit,
    onDelete: (AlbumEntry) -> Unit,
    onSelect: (() -> Unit)? = null
): List<AtlasHeaderMenuItem> = buildList {
    if (onSelect != null) add(AtlasHeaderMenuItem("Select", "atlas-list-album-select", onClick = onSelect))
    if (album.living != null) add(AtlasHeaderMenuItem("Edit rules", "atlas-living-edit-rules",
        onClick = { onEditRules(album) }))
    add(AtlasHeaderMenuItem("Rename album", "atlas-list-album-rename", onClick = { onRename(album) }))
    add(AtlasHeaderMenuItem("Delete album", "atlas-list-album-delete",
        subtitle = "Photos stay on your phone", onClick = { onDelete(album) }))
}

/**
 * The menu of the card that is held. The sheet waits a moment for what Android allows, so its rows
 * do not move under a finger; longer than that it comes without those rows, and they follow.
 */
@Composable
internal fun rememberFolderCardMenu(
    folder: AlbumRoute, empty: EmptyFolder?, hiddenKeys: Set<String>?, refresh: Any?, deeds: FolderDeeds
): List<AtlasHeaderMenuItem>? {
    val offers = rememberFolderOffers(
        AlbumBucketKey(folder.volumeName, folder.relativePath).takeIf { empty == null }, hiddenKeys, refresh)
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(FOLDER_OFFERS_WAIT_MS)
        waited = true
    }
    if (empty == null && offers == null && !waited) return null
    return folderMenu(folder, empty, offers ?: FolderOffers.None, deeds)
}

private const val FOLDER_OFFERS_WAIT_MS = 300L

/**
 * The large photo of an album page: [chosen], the cover photo somebody picked, else the newest
 * photo, as on its card. Null with fewer than [PERSON_HERO_PHOTOS] photos (EDITORIAL.md, page grammar 3).
 */
internal fun albumPagePhoto(items: List<MediaRecord>, chosen: String?): MediaRecord? {
    var photos = 0
    var cover: MediaRecord? = null
    var newest: MediaRecord? = null
    items.forEach { item ->
        if (item.uri == chosen) cover = item
        if (!item.isVideo) {
            photos++
            if (newest.let { it == null || compareAlbumMediaPriority(item, it) > 0 }) newest = item
        }
    }
    return if (photos < PERSON_HERO_PHOTOS) null else cover ?: newest
}

/** #1227: the cover photo large under the headline; null on a phone on its side, where the photos are right there. */
@Composable
internal fun albumPageHero(
    items: List<MediaRecord>?, chosen: String?,
    /** The selected photos are the focus then: the large one stays and does nothing. */
    selecting: Boolean,
    onPhoto: (MediaRecord) -> Unit, onCover: (() -> Unit)?
): (@Composable () -> Unit)? {
    val photo = remember(items?.let { CatalogSourceKey(it) }, chosen) { items?.let { albumPagePhoto(it, chosen) } }
    if (photo == null || atlasShortWindow(LocalConfiguration.current.screenHeightDp)) return null
    return {
        PageCoverPhoto(photo, null, "atlas-album-hero", "atlas-album-hero-cover",
            { record, modifier -> MediaPreview(record, modifier, ContentScale.Crop, 1600) },
            onPhoto.takeUnless { selecting }, onCover.takeUnless { selecting })
    }
}
