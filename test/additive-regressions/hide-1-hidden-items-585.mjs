import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

// HIDE-1 (#585) source contract: one shared filter at the single catalogue source,
// no file operation anywhere in the feature, discovery sees the unfiltered list.
const root = new URL("../../app/src/main/java/nl/atlas/gallery/", import.meta.url);
const read = (path) => readFileSync(new URL(path, root), "utf8");
const main = read("MainActivity.kt");
const store = read("featurepersistence/HiddenMedia.kt");
const screen = read("featurealbums/HiddenMediaScreen.kt");
const viewer = read("GalleryViewer.kt");

test("the shared filter is applied once, at the catalogue every surface derives from", () => {
  assert.match(main, /val allMedia = publishedGallery\.displayItems\(grants\)/);
  assert.match(main, /HiddenMedia\.visible\(allMedia, hidden\)/);
  assert.equal(main.match(/HiddenMedia\.visible\(/g).length, 1);
  // Unknown or unreadable means nothing is shown, never "no hidden items".
  assert.match(main, /if \(hidden == null\) emptyList\(\)/);
});

test("the face index sees the unfiltered catalogue so hiding never prunes face data", () => {
  assert.match(main, /rememberPeopleDiscovery\(discoveryHost, searchGrant, allMedia\)/);
});

test("Hide is a stored key set only: no MediaStore, file or consent operation", () => {
  const code = (store + screen).replace(/\/\/.*|\/\*[\s\S]*?\*\//g, "");
  assert.doesNotMatch(code, /\bMediaStore\b|ContentResolver|createTrashRequest|File\(|renameTo|\.nomedia|Biometric|Cipher/);
  assert.match(store, /CREATE TABLE hidden_media\(media_key TEXT PRIMARY KEY NOT NULL\)/);
  assert.match(store, /beginTransaction\(\)/);
  assert.match(store, /catch \(_: SQLiteException\) \{ null \}/);
});

test("Hide and Unhide are reachable from selection More, viewer More and the Hidden row of Collections", () => {
  assert.match(main, /SelectionMoreAction\("Hide", "atlas-selection-hide"\)/);
  assert.match(main, /onHideToggle = \{ photo ->/);
  assert.match(main, /onOpenHidden = \{ hiddenOpen = true \}/);
  assert.match(viewer, /atlas-viewer-unhide/);
  assert.match(viewer, /atlas-viewer-hide/);
  assert.match(read("featuredesign/CollectionsLanding.kt"), /atlas-albums-hidden-row/);
});

test("the Hidden screen has the specified empty copy, Unhide in the one selection bar and no auth or warning", () => {
  assert.match(screen, /No hidden photos or videos\./);
  // ONE-9 (#1226): no bar of its own; the app's selection, whose bar has Unhide in Hidden.
  assert.doesNotMatch(screen, /TextButton\([\s\S]{0,200}Unhide/);
  assert.match(main, /HiddenMediaScreen\([\s\S]{0,900}selection = resultsSelection\(ResultsPlace\.HIDDEN\)/);
  assert.match(main, /SelectionMoreAction\("Unhide", SELECTION_UNHIDE_TAG\) \{ hideBatch\(hide = false\) \}/);
  assert.match(read("featureorganization/SamsungSelectionChrome.kt"), /SELECTION_UNHIDE_TAG = "atlas-hidden-unhide"/);
  assert.doesNotMatch(screen + main.slice(main.indexOf("hiddenOpen ->")), /BiometricPrompt|KeyguardManager/);
});

test("Stories, Photo DNA, search, People covers, albums and Declutter all read the filtered catalogue", () => {
  for (const call of [
    // Main's hidden-album projection (#1186) sits on top of the HIDE-1 filtered
    // catalogue; Stories and Photo DNA read that projection.
    /rememberAsyncHiddenAlbumProjection\(media, hiddenAlbums\)/,
    /val curationSource = hiddenProjection\?\.currentOrNull\(media, hiddenAlbums\)/,
    /rememberStoryDeck\(curationRecords,/,
    /rememberPhotoDna\(curationRecords,/,
    /rememberAsyncSortedCatalog\(media,/,
    /rememberAsyncAlbumCards\(media,/,
    /declutterSource = /,
  ]) assert.match(main, call);
  // Nothing derives a user-visible list from the unfiltered catalogue except the
  // face-index host and the Hidden collection itself. The thumbnail warmer also gets
  // it, only to know whose saved copies to keep: a hidden photo is not a deleted one (#2323).
  assert.match(main, /MicroThumbnailWarmer\.warm\(context\.contentResolver, media,/);
  const uses = [...main.matchAll(/\ballMedia\b/g)].length;
  assert.ok(uses <= 13, `allMedia leaked into ordinary surfaces (${uses} uses)`);
});

test("People home counts and covers skip hidden media while the face index stays unfiltered", () => {
  const host = read("PeopleDiscoveryHost.kt");
  const faceStore = read("featurepersistence/FaceIndexStore.kt");
  assert.match(main, /rememberPeopleDiscovery\(discoveryHost, searchGrant, allMedia\)/);
  assert.match(main, /discoveryHost\.setHiddenMedia\(/);
  assert.match(main, /PeopleHiddenInput\(CatalogSourceKey\(allMedia\), hiddenKeys, searchGrant\)/);
  assert.match(main, /remember\(peopleHiddenInput\)/);
  assert.match(main, /hiddenFaceMediaKeys\(hidden\)/);
  assert.doesNotMatch(main, /hiddenFaceMediaKeys\(HiddenMedia\.hiddenOnly/);
  // A home is shown only for the hidden set it was read under (#2350; behaviour: PeopleHiddenWaitTest).
  assert.match(host, /people = home\?\.takeIf \{ it\.hidden === hidden \}/);
  assert.match(host, /store\.peopleHome\(epoch, hiddenKeys\)/);
  assert.match(faceStore, /hiddenMediaKeys: Set<String> = emptySet\(\)/);
  assert.match(read("featurepersistence/PeopleHomeHidden.kt"), /object PeopleHomeHidden/);
});

test("Hidden is a row of Collections alone and the viewer shows the Hide result with Undo", () => {
  const albums = read("featurealbums/AtlasAlbumsScreen.kt");
  assert.doesNotMatch(albums, /HiddenUtilityRow\(|atlas-albums-hidden-row/);
  assert.doesNotMatch(albums, /atlas-albums-menu-hidden/);
  const viewerBranch = main.slice(main.indexOf("if (contextItems != null && currentUri != null)"));
  assert.match(viewerBranch.slice(0, viewerBranch.indexOf("return\n")), /HiddenUndoSnackbarHost\(hiddenResults/);
});

test("viewer commands do not restore captured lists after asynchronous Hidden writes", () => {
  const toggle = main.slice(main.indexOf("onHideToggle = { photo ->"), main.indexOf("hiddenMode = renderedHiddenMode,"));
  assert.match(toggle, /viewerRoute === renderedRoute/);
  assert.match(toggle, /changeHidden\(listOf\(photo\), hide = !renderedHiddenMode\)/);
  assert.doesNotMatch(toggle, /viewerItems\s*=|viewerUri\s*=|contextItems\.filterNot/);
  assert.match(main, /hiddenKeys = if \(hide\)[\s\S]*?reconcileHiddenViewer\(\)/);
  assert.match(main, /HiddenMedia\.viewerSnapshot\(rawViewerItems, viewerUri, hiddenKeys, hiddenViewer\)/);
  assert.match(main, /viewerAllowed = authorizedViewer && viewerSnapshot != null/);
});

// Regression: a fresh inventory may publish before the asynchronous Hidden read.
// Its first effect sees no visible items. A later visible catalogue must restart
// the existing probe even when the inventory epoch, cache flag and grant are unchanged.
test("cold refresh witness rechecks when the filtered catalogue becomes nonempty", () => {
  const probe = main.slice(main.indexOf("if (perfA1Probe != null) {", main.indexOf("val media = remember(CatalogSourceKey(allMedia), hiddenKeys)")));
  assert.match(probe, /LaunchedEffect\(publishedGallery\.epoch, publishedGallery\.fromCache, grants, media\.isNotEmpty\(\)\) \{\s*if \(!publishedGallery\.fromCache && media\.isNotEmpty\(\) &&\s*publishedGallery\.showable\(grants\)\) \{\s*perfA1Probe\.refreshed\(publishedGallery\)/);
});
