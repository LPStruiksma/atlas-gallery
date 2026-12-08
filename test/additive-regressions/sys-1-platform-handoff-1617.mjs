import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(path, 'utf8');
const root = 'app/src/main/java/nl/atlas/gallery/';
const activity = read(root + 'MainActivity.kt');
const viewer = read(root + 'GalleryViewer.kt');
const print = read(root + 'ViewerPrintHandoff.kt');
const shortcuts = read(root + 'featurealbums/AlbumShortcuts.kt');
const albums = read(root + 'featurealbums/AtlasAlbumsScreen.kt');
const kotlinTest = read('app/src/test/java/nl/atlas/gallery/featurealbums/AlbumShortcutsTest.kt');

test('SYS-1 shortcut waits for the grant-bound publication before resolving its album', () => {
  const helper = shortcuts.slice(shortcuts.indexOf('publicationIsFreshForShortcut'),
    shortcuts.indexOf('/** JVM-testable decoder'));
  assert.match(helper, /publicationEpoch >= requiredTicket/);
  const effectStart = activity.indexOf('LaunchedEffect(requestedShortcut, shortcutGeneration');
  const effectEnd = activity.indexOf('val pickerAlbumCards', effectStart);
  assert.ok(effectStart >= 0 && effectEnd > effectStart, 'missing bounded shortcut effect');
  const effect = activity.slice(effectStart, effectEnd);
  assert.match(effect, /publicationIsFreshForShortcut\(\s*publishedGallery\.epoch,\s*awaitingScopedRefresh\)/);
  assert.match(effect, /vm\.publishedInventory\.value\.matchesGrantedScope\(grants\)/);
  assert.match(effect, /host\?\.consumeShortcut\(key\)/);
  assert.match(kotlinTest, /shortcutWaitsForTheRequiredGrantBoundPublication/);
});

test('Print and album shortcut remain explicit OS-owned actions in existing menus', () => {
  assert.match(viewer, /if \(onPrint != null && access == ViewerAccess\.LIBRARY &&\s*!current\.isVideo\)/);
  assert.match(viewer, /text = \{ Text\("Print"\) \}/);
  assert.match(viewer, /onClick = \{ aiEditMenuOpen = false; onPrint\(current\) \}/);
  assert.match(albums, /Text\("Add to Home screen"\)/);
  assert.match(albums, /onPinAlbum\(album\)/);
  assert.match(shortcuts, /manager\.requestPinShortcut\(info, null\)/);
  assert.match(shortcuts, /value\.isEmpty\(\) \|\|/);
  assert.match(print, /manager\.print\("ATLAS photo", PhotoAdapter\(context, record\.uri\), null\)/);
});

test('failed platform handoffs retain full throwable diagnostics instead of swallowing causes', () => {
  assert.match(shortcuts, /Log\.w\("AtlasAlbumShortcut", "Shortcut intent could not be decoded", error\)/);
  assert.match(shortcuts, /Log\.e\("AtlasAlbumShortcut", "Pinned shortcut request failed", error\)/);
  assert.match(print, /Log\.w\("AtlasPrint", "Opening photo for print failed", error\)/);
  assert.match(print, /Log\.e\("AtlasPrint", "Android print handoff failed", error\)/);
  assert.match(print, /Log\.e\("AtlasPrint", "Writing print document failed", error\)/);
  assert.match(print, /callback\.onWriteFailed\(error\.stackTraceToString\(\)\)/);
  assert.doesNotMatch(shortcuts, /catch \(_:\s*(RuntimeException|Exception)\)/);
  assert.doesNotMatch(print, /catch \(_:\s*Exception\)/);
});
