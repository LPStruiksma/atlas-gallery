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
console.log("PASS: LIMIT-1 old total-selection cap paths are absent");
