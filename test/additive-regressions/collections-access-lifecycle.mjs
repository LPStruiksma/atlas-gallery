import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const upgrade = readFileSync("scripts/ci_android_upgrade_emulator.sh", "utf8");
const start = upgrade.indexOf('  source "$(dirname "${BASH_SOURCE[0]}")/ci/collections_access_lifecycle.sh"');
const privateWork = upgrade.indexOf("private_work_lifecycle ||");
assert.ok(privateWork >= 0 && start > privateWork && start < upgrade.indexOf("run_kill_phase()"),
    "missing lifecycle in the isolated upgrade block");
const block = upgrade.slice(start, upgrade.indexOf("\n\n", start));
assert.match(block, /^  collections_access_lifecycle \|\| exit "\$\?"$/m);

const script = readFileSync("scripts/ci/collections_access_lifecycle.sh", "utf8");
const steps = script.slice(script.indexOf("collections_steps()"), script.indexOf("collections_access_lifecycle()"));
for (const phase of ["seed", "selected", "full", "mounted", "unmounted", "remounted"]) {
    assert.ok(steps.includes(`collections_phase ${phase} || return 1`), phase);
}
assert.match(steps, /adb shell pm clear "\$provider".*\|\|.*return 1[\s\S]*collections_phase reset\n}/);
assert.match(script, /-e atlasCollectionsPhase "\$phase"[\s\S]*-e class nl\.atlas\.gallery\.featurecollections\.CollectionsAccessLifecycleTest/);
assert.match(script, /\$logs == \*"phase=\$phase counts="\* \]\] \|\| \{[^}]*return 1/);
assert.match(script, /\$rc == 0 && \$output == \*"OK \(1 test\)"\* \]\] \|\| \{[^}]*return 1/);
assert.match(script, /collections_steps \|\| status=1[\s\S]*collections_phase cleanup \|\| status=1[\s\S]*return "\$status"\n}\s*$/);
