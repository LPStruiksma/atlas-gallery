import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

// Collections must use the exact grant + refresh ticket, not Pictures' deliberately
// permissive cached display snapshot. JVM tests exercise the real predicate.
const host = readFileSync("app/src/main/java/nl/atlas/gallery/MainActivity.kt", "utf8");
const landing = host.slice(host.indexOf("tab == 1 && collectionsLandingOpen -> {"),
    host.indexOf("tab == 1 -> Column", host.indexOf("tab == 1 && collectionsLandingOpen -> {")));
assert.ok(landing.length > 0, "missing Collections host route");
assert.match(landing, /val albumMembers = if \(collectionsGrant == null\) emptyList\(\)/);
assert.match(landing, /collectionsActionCurrent\(collectionsGrant, renderedGrant, actual,/);
assert.match(landing, /renderedPublication, currentPublication, awaitingScopedRefresh,/);
assert.match(landing, /latestHiddenAlbums\.value == renderedHidden, refuse/);
assert.match(landing, /Log\.w\("AtlasCollections",/);
for (const predicate of ["albumVisible", "peopleIdentical", "reviewedMemberPresent", "nativeMemberPresent"]) {
    assert.ok(landing.includes('collectionsActionCheck("' + predicate + '"'), predicate);
}
const fence = readFileSync("app/src/main/java/nl/atlas/gallery/featurealbums/AtlasAlbumsScreen.kt", "utf8");
assert.match(fence, /currentCollectionsGrant\(currentPublication, actual, requiredEpoch\)/);
assert.match(landing, /media, renderedPeople,\s*collectionsGrant, renderedHidden/);
// #1798 rev 2: native rows keep the last good projection across a newer library
// list, but stay fenced by the exact grant, hidden albums and current roster.
assert.match(landing, /displayedNativeCollectionsRows\(\s*nativeProjection, roster, collectionsGrant, renderedHidden\)/);
// Without that grant the page is never READY: it loads, or says that the read failed.
assert.match(landing, /inventory = inventoryLoad\(collectionsGrant != null,/);
const load = readFileSync("app/src/main/java/nl/atlas/gallery/GalleryMediaGrant.kt", "utf8");
assert.match(load, /granted -> CollectionLoad\.READY\s+awaitedReadFailed\(failed, awaited\) && failed >= shown -> CollectionLoad\.FAILED\s+else -> CollectionLoad\.LOADING/);
