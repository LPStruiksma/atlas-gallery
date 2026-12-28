import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = path => readFileSync(new URL("../../" + path, import.meta.url), "utf8");
const main = read("app/src/main/java/nl/atlas/gallery/MainActivity.kt");
const unit = () => read("app/src/test/java/nl/atlas/gallery/FaceOriginReturnTest.kt");

test("#1935 Back from face results resolves the origin against the live authorized source", () => {
  assert.match(main, /resolveFaceOriginReturn\(/, "Face results must resolve its original photo against the live browsing projection");
  const resolver = read("app/src/main/java/nl/atlas/gallery/FaceOriginReturn.kt");
  assert.match(main, /onClose = \{\s*\/\/ The visible list while this route is open[\s\S]*?val returnTo = resolveFaceOriginReturn\([\s\S]*?closeFaceSearch\(\)/);
  assert.doesNotMatch(main, /origin\.first === visible/);
  assert.match(resolver, /source\.firstOrNull \{ it\.uri == origin\.second \}/);
  assert.match(resolver, /origin\.first\.firstOrNull \{ it\.uri == origin\.second \}/);
  assert.match(resolver, /HiddenMedia\.isVisibleToAtlas/);
  const route = main.match(/onClose = \{\s*\/\/ The visible list while this route is open[\s\S]*?closeFaceSearch\(\)/)?.[0];
  assert.ok(route, "missing face-results onClose");
  assert.match(route, /faceOrigin, scopedVisible, hiddenKeys,\s*authorized = currentCoverSourceOrNull\(\) != null &&\s*galleryAccessCurrent\(\) && !browsingPending/);
  assert.match(main, /val browsingPending = sortPending \|\| albumSelectionPending \|\| scopedPending \|\| personAlbumPending/);
});

const currentCoverSource = /val actual = readGalleryMediaGrant\(context\)[\s\S]*?if \(!actual\.hasAny \|\| actual != grants\) return null[\s\S]*?if \(publishedNow\.epoch != publishedGallery\.epoch \|\|\s*!publishedNow\.showable\(actual\)\) return null[\s\S]*?return media\.takeIf \{ publishedNow\.displayItems\(actual\) === allMedia \}/;

test("#1935 shared source gate rejects revoked, stale and noncanonical inputs", () => {
  const helper = main.match(/fun currentCoverSourceOrNull\(\): List<MediaRecord>\? \{[\s\S]*?\n    \}/)?.[0];
  assert.ok(helper, "missing shared source gate");
  assert.match(helper, currentCoverSource);
  for (const [check, weakened] of [
    ["!actual.hasAny || actual != grants", "false"],
    ["publishedNow.epoch != publishedGallery.epoch", "false"],
    ["!publishedNow.showable(actual)", "false"],
    ["=== allMedia", "== allMedia"],
  ]) {
    assert.ok(helper.includes(check), "missing current guard check: " + check);
    assert.doesNotMatch(helper.replace(check, weakened), currentCoverSource);
  }
});

test("#1935 origin return rejects revoked, hidden, removed and wrong-source media", () => {
  for (const fragment of [
    "replacedListWithSameUriStillReturnsStartingPhoto",
    "hiddenOrDeletedOriginNeverReopensViewer",
    "originAbsentFromCurrentRouteNeverReopensViewer",
    "revokedOrChangedGrantNeverReopensViewer",
  ]) assert.ok(unit().includes(fragment), "missing " + fragment);
});

test("#1935 instrumented evidence presses real Back twice and matches the original fixture Name", () => {
  const proof = read("app/src/androidTest/java/nl/atlas/gallery/FaceOriginSecondBack1935JourneyTest.kt");
  assert.equal([...proof.matchAll(/^        pressHardwareBack\(\)$/gm)].length, 2);
  assert.match(proof, /sendKeyDownUpSync\(KeyEvent\.KEYCODE_BACK\)/);
  assert.match(proof, /val original = name and hasText\(names\.getValue\(first\)\)/);
  assert.match(proof, /Wrong fixture Name must not appear/);
  assert.match(proof, /gone\("Pictures timeline after second Back"/);
  const manifest = read("scripts/ui-evidence.d/face-origin-back-1935.txt").trim().split("\n");
  assert.deepEqual(manifest, ["light-100", "dark-100", "dark-200"].flatMap(variant =>
    ["face-results-after-first-back", "original-details-after-second-back"]
      .map(stage => `face-origin-back-1935-${variant}-${stage}`)));
});
