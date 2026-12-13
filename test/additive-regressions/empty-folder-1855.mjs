import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (path) => readFileSync(new URL(`../../app/src/main/java/nl/atlas/gallery/${path}`, import.meta.url), "utf8");
const registry = read("featureorganization/EmptyFolderRegistry.kt");
const albums = read("featurealbums/AtlasAlbumsScreen.kt");
const header = read("PhotosHeader.kt");
const main = read("MainActivity.kt");

test("#1855 an empty folder writes no file and no album-ledger entry", () => {
  assert.doesNotMatch(registry, /ContentResolver|contentResolver|java\.io\.File|insert\(|CollectionsRuntime|vm\.collections/);
  assert.match(registry, /getSharedPreferences\(FILE, Context\.MODE_PRIVATE\)/);
});

test("#1855 only create adds an entry; reconcile only removes", () => {
  const reconcile = registry.slice(registry.indexOf("fun reconcile("), registry.indexOf("private fun save("));
  assert.match(reconcile, /save\(now - filled\.toSet\(\)\)/);
  assert.doesNotMatch(reconcile, /listOf\(folder\) \+ now/);
});

test("#1855 New folder lives in Albums More and the folder page More, not a new popup", () => {
  assert.match(albums, /AtlasHeaderMenuItem\(\s*"New folder", "atlas-albums-menu-new-folder"/);
  assert.match(header, /"Delete folder", "atlas-empty-folder-delete"/);
  assert.match(main, /NameSheet\(\s*title = "New folder"/);
  assert.match(main, /withEmptyFolders\(it, emptyFolders\.entries\)/);
});
