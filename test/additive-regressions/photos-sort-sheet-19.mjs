import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const header = readFileSync(
  new URL("../../app/src/main/java/nl/atlas/gallery/PhotosHeader.kt", import.meta.url),
  "utf8",
);

// #19 asked for a compact choice that is not the overflow menu. SORT-UI #1797
// (Lukas 2026-12-10) replaced the bottom sheet with the shared order line, so
// Pictures must use AtlasOrderLine and build no sheet of its own.
test("Pictures sorts on the shared order line, not a sheet of its own", () => {
  assert.match(header, /AtlasOrderLine\(/);
  assert.doesNotMatch(header, /ModalBottomSheet\s*\(/);
  assert.doesNotMatch(header, /fun MediaSortSheet/);
  assert.match(header, /keyTag = "atlas-photos-sort"/);
});

// Every key stays reachable and Random still reshuffles explicitly.
test("all five keys and the deterministic Random reshuffle remain reachable", () => {
  for (const key of ["DATE_CREATED", "DATE_MODIFIED", "FILE_NAME", "SIZE", "RANDOM"]) {
    assert.match(header, new RegExp("MediaSortKey\\." + key));
  }
  assert.match(header, /MediaSort\.standardOptions/);
  assert.match(header, /"atlas-media-sort-" \+ it\.key/);
  assert.match(header, /if \(sort\.asStandardSort\(\)\?\.key == MediaSortKey\.RANDOM\) onShuffle\(\)/);
});
