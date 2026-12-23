import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const root = "app/src/main/java/nl/atlas/gallery/featureorganization/";
const policy = readFileSync(root + "BatchSelectionPolicy.kt", "utf8");
const gate = readFileSync(root + "BatchTransferGate.kt", "utf8");
const bar = readFileSync(root + "AtlasBatchSelectionBar.kt", "utf8");

// The independent Share payload bound must not restrict Copy/Move, and the
// native MediaStore per-request round size must not restrict total selection.
// Runtime behavior and consent correlation also require JVM and emulator tests.
assert.doesNotMatch(policy, /BatchSelectionAction\.TRASH\s*->\s*state\.selectedCount\s*<=/);
assert.doesNotMatch(gate, /selection\.count\s*>\s*MAX_BATCH_SHARE_ITEMS/);
assert.doesNotMatch(bar, /Trash supports up to/);

// The host has no total limit of its own either: one refusal is left, Share's.
const main = readFileSync("app/src/main/java/nl/atlas/gallery/MainActivity.kt", "utf8");
assert.doesNotMatch(main, /MAX_BATCH_|items to Trash at a time|Favourite up to|"Copy" else "Move"\) \+\s*" up to/);
const body = (name) => {
  const start = main.indexOf(`    fun ${name}(`);
  assert.notEqual(start, -1, `missing ${name}`);
  return main.slice(start, main.indexOf("\n    }\n", start));
};
for (const name of ["trashBatch", "favouriteBatch", "transferBatch"]) {
  assert.doesNotMatch(body(name), /batchShareLimit|selection\.count\s*>/, `${name} refuses by number of items`);
}
assert.match(body("shareBatch"), /batchShareLimitText\(batchShareLimit\(selection\.uris\)\)/);

// One MediaStore request is bounded, and only MediaStoreBatchRounds.kt builds one from a round.
const rounds = readFileSync(root + "BatchRoundCoordinator.kt", "utf8");
assert.match(rounds, /const val MAX_NATIVE_BATCH_ROUND_URIS = 2_000\b/);
const store = readFileSync(root + "MediaStoreBatchRounds.kt", "utf8");
assert.match(store, /val uris = round\.identities\.map\(Uri::parse\)/);
// A confirmation is matched to its own round, and never replayed into another one.
assert.match(store, /now == null \|\| now\.token != token \|\| !now\.launched/);
// A finished batch decides what stays selected, so the copy kept for a rebuilt activity goes with the selection.
assert.match(main, /select = \{[^}]*if \(it == null\) pendingSelectionRestore = null[^}]*\}/);
console.log("PASS: LIMIT-1 old total-selection cap paths are absent");
