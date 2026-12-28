import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (path) => readFileSync(new URL(`../../app/src/main/java/nl/atlas/gallery/${path}`, import.meta.url), "utf8");
const flow = read("featureorganization/FolderRenameFlow.kt");
const runner = read("featureorganization/FolderRenameRunner.kt");
const header = read("PhotosHeader.kt");
const main = read("MainActivity.kt");

test("#1853 a plan waiting for consent is never saved, so recreation cannot replay it", () => {
  assert.match(flow, /internal var pending: FolderRenamePending\? = null/);
  assert.doesNotMatch(flow, /rememberSaveable/);
  assert.match(runner, /if \(pending == null\) \{[\s\S]*?return FolderRenameConsentOutcome\.LostPlan/);
});

test("#1853 writes happen only after RESULT_OK and a fresh requery", () => {
  assert.match(flow, /runner\.onConsent\(held, resultCode == Activity\.RESULT_OK\)/);
  const onConsent = runner.slice(runner.indexOf("fun onConsent("), runner.indexOf("private fun staleReason("));
  const denied = onConsent.indexOf("if (!resultOk)");
  const stale = onConsent.indexOf("staleReason(pending)");
  const apply = onConsent.indexOf("apply(pending)");
  assert.ok(denied >= 0 && stale > denied && apply > stale, "deny, then requery, then apply");
});

test("#1853 consent covers exactly the planned URIs and is requested after a requery", () => {
  const consent = flow.slice(flow.indexOf("private suspend fun requestConsent("), flow.indexOf("internal fun onConsentResult("));
  assert.ok(consent.indexOf("currentBeforeConsent(candidate)") < consent.indexOf("MediaStore.createWriteRequest("));
  assert.match(consent, /candidate\.plan\.uris\.distinct\(\)\.map\(Uri::parse\)/);
});

test("#1853 Rename folder lives in the folder page More, not a new popup", () => {
  assert.match(header, /AtlasHeaderMenuItem\("Rename folder",\s*"atlas-folder-rename"/);
  assert.match(main, /folderRename = renameFolderAvailability/);
  assert.match(flow, /NameSheet\(\s*title = "Rename folder"/);
});
