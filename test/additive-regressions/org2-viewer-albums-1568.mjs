import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const root = new URL('../../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const main = 'app/src/main/java/nl/atlas/gallery/';
const viewer = read(main + 'GalleryViewer.kt');
const details = read(main + 'ViewerDetailsSheet.kt');
const activity = read(main + 'MainActivity.kt');

// ORG-2 (#1568), #142: Add to album is one of the viewer's named actions, offered through the QUICK-1 policy.
assert.match(viewer, /"atlas-viewer-add-to-album", "Add to album"/);
assert.match(viewer, /if \(albumPort != null\) add\(MediaAction\.ADD_TO_ALBUM\)/,
  'the viewer asks the shared mediaActionSet policy before offering Add to album');
assert.match(viewer, /albumPort = albums\?\.takeIf \{ access == ViewerAccess\.LIBRARY \}/,
  'a caller-provided (EXTERNAL/SECURE) viewer never offers Add to album');

// Details: one "In albums" row, absent when the item is in no album.
assert.match(details, /if \(inAlbums\.isNotEmpty\(\)\) ViewerInAlbumsRow/);
assert.match(details, /Text\("In albums"/);

// Both library viewers (the main one and a photo opened from a Details layer) get the port,
// and an album opens as a layer above the viewer so Back returns to the photo.
assert.equal((activity.match(/albums = viewerAlbums,/g) || []).length, 2);
assert.match(activity, /openDetailsLayer\(DetailsLayer\.ListAlbum\(link\.uid\)\)/);
// The viewer's sheet writes list rows for an album.
assert.match(activity, /viewerAlbumActions\.add\(entry, viewerAlbumRecords\(uri\)\)/);
// ALBUM-M1e (#1966): its two folder rows are the selection's own transfer, for the sheet's one item.
for (const [row, mode] of [['Move', 'MOVE'], ['Copy', 'COPY']]) {
  assert.match(activity, new RegExp(`on${row}ToFolder = if \\(folderRowsShown\\(\\) && !batchOperating\\) \\(\\{\\s*` +
    `viewerFolders\\.pick\\(AlbumTransferMode\\.${mode}, uri\\)\\s*\\}\\) else null`));
}
assert.match(activity, /transferBatch\(picking\.mode, target, viewed = picking\.uri\)/);
assert.match(activity, /transferBatch\(pickerMode, target, viewed = null\)/);
assert.equal((activity.match(/planAlbumTransfer\(/g) || []).length, 1, 'one transfer path');
console.log('org2-viewer-albums-1568 source contract OK');
