import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const source = readFileSync(
  new URL("../../app/src/main/java/nl/atlas/gallery/featurealbums/AtlasAlbumsScreen.kt", import.meta.url),
  "utf8",
);
const start = source.indexOf("private fun AtlasAlbumOrderLine(");
const end = source.indexOf("private fun albumSortLabel(", start);
const sortLine = source.slice(start, end);

// SORT-UI #1797 replaced the #20 bottom sheet with the shared order line.
test("Albums sorts on the shared order line, not a sheet of its own", () => {
  assert.ok(start >= 0 && end > start, "Albums sort action still exists");
  assert.match(sortLine, /AtlasOrderLine\(/);
  assert.doesNotMatch(source, /ModalBottomSheet\s*\(/);
  assert.match(source, /orderLine = \{ AtlasAlbumOrderLine\(sort, onSort\) \}/);
});

test("all existing album sorts stay choices without new catalog behavior", () => {
  assert.match(sortLine, /AlbumSort\.entries\.map/);
  assert.match(sortLine, /"atlas-album-sort-" \+ it\.name\.lowercase\(\)/);
  assert.match(sortLine, /\?\.let\(onSort\)/);
  // Album sorts keep their one fixed order: no direction part is invented.
  assert.match(sortLine, /AtlasOrderDirection\.FIXED/);
  for (const choice of ["RECENT", "NAME", "COUNT", "CUSTOM"]) {
    assert.match(source, new RegExp("AlbumSort\\." + choice + "\\s*->"));
  }
});

test("a 200% font capture of the Albums sort dropdown is declared and journeyed (#20 brief item 6)", () => {
  const manifest = readFileSync(new URL("../../scripts/ui-evidence.d/12-albums-sort.txt", import.meta.url), "utf8");
  for (const mode of ["light", "dark"]) assert.match(manifest, new RegExp("^albums-12-font200-" + mode + "$", "m"));
  const journey = readFileSync(
    new URL("../../app/src/androidTest/java/nl/atlas/gallery/featurealbums/AlbumsSortSheetJourneyTest.kt", import.meta.url),
    "utf8",
  );
  assert.match(journey, /fontScale = 2f/);
  // The scale must reach the dropdown's own window, not just the screen behind it.
  assert.match(journey, /applyOverrideConfiguration/);
  assert.match(journey, /layoutInput\.density\.fontScale >= 1\.99f/);
  assert.match(journey, /lineCount in 1\.\.2/);
  assert.match(journey, /hasVisualOverflow/);
});
