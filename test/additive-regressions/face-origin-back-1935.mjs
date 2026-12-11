import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = path => readFileSync(new URL("../../" + path, import.meta.url), "utf8");
const main = read("app/src/main/java/nl/atlas/gallery/MainActivity.kt");
const resolver = read("app/src/main/java/nl/atlas/gallery/FaceOriginReturn.kt");
const unit = read("app/src/test/java/nl/atlas/gallery/FaceOriginReturnTest.kt");

test("#1935 Back from face results resolves the origin against the live authorized source", () => {
  assert.match(main, /resolveFaceOriginReturn\(/);
  assert.match(main, /onClose = \\{\\s*\\/\\/ The visible list while this route is open[\\s\\S]*?val returnTo = resolveFaceOriginReturn\\([\\s\\S]*?closeFaceSearch\\(\\)/);
  assert.doesNotMatch(main, /origin\.first === visible/);
  assert.match(resolver, /source\.firstOrNull \{ it\.uri == origin\.second \}/);
  assert.match(resolver, /origin\.first\.firstOrNull \{ it\.uri == origin\.second \}/);
  assert.match(resolver, /HiddenMedia\.isVisibleToAtlas/);
  assert.match(main, /publishedNow\.displayItems\(grants\) === allMedia/);
});

test("#1935 origin return rejects revoked, hidden, removed and wrong-source media", () => {
  for (const fragment of [
    "replacedListWithSameUriStillReturnsStartingPhoto",
    "hiddenOrDeletedOriginNeverReopensViewer",
    "originAbsentFromCurrentRouteNeverReopensViewer",
    "revokedOrChangedGrantNeverReopensViewer",
  ]) assert.ok(unit.includes(fragment), "missing " + fragment);
});
